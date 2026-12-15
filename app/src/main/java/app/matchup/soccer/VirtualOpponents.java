package app.matchup.soccer;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import app.matchup.soccer.analysis.LogIO;
import app.matchup.soccer.analysis.Model;

/**
 * 仮想の相手（1〜3人）を、自分の本物のGPS位置のまわりで動かす。
 * ・自分がアタッカーなら仮想ディフェンダーがゴール側について追いかける
 * ・自分がディフェンダーなら仮想アタッカーが横に揺さぶりながら抜きに来る
 * 仮想選手の電波・GPS・加速度を、本物の選手と同じ形式のファイルに書く。
 * これで、スマホ1台でも記録→取り込み→解析の流れをそのまま試せる。
 */
final class VirtualOpponents {
    static final int NUM_BASE = 91;
    private static final double K = 111320.0, TX = -60, PATH_N = 2.2;

    /** 画面表示用：仮想選手ごとの {前後(m), 左右(m), 距離(m)}。自分が原点、攻める向きが +前後。 */
    static volatile float[][] view = new float[0][];
    static volatile String[] labels = new String[0];

    private final int userTeam, userNumber, userRole, count, vTeam, vRole;
    private final double vmax, amax, lagSec;
    private final BufferedWriter[] out;
    final List<File> files = new ArrayList<>();
    private final Consumer<String> own;
    private final Runnable onMatch;
    private final Random rnd = new Random();

    // 原点（最初のよいGPS）と、攻める向き（方位角・度）
    private boolean ready; private int waitFixes;
    private double lat0, lon0, cosLat;
    private final double az;
    // 自分
    private double ux, uy, uvx, uvy; private long uT;
    private final ArrayDeque<double[]> hist = new ArrayDeque<>();
    // 仮想選手
    private final double[] px, py, vx, vy;
    private final int[] state;       // アタッカー: 0=仕掛け中, 1=押し戻されて下がる, 2=抜けた後の待ち
    private final double[] stateSec, nearSec, farSec;
    private final boolean[] buzzed;
    private long lastStep, lastG;

    VirtualOpponents(File dir, String code, String stamp, int userTeam, int userNumber, int userRole, int count, int strength, double azimuthDeg,
                     Consumer<String> ownWriter, Runnable onMatch) throws IOException {
        this.userTeam = userTeam; this.userNumber = userNumber; this.userRole = userRole;
        this.count = Math.max(1, Math.min(3, count));
        this.vTeam = 1 - userTeam; this.vRole = 1 - userRole;
        this.vmax = new double[]{5.5, 6.6, 7.6}[strength];
        this.amax = new double[]{3.0, 4.0, 5.0}[strength];
        this.lagSec = new double[]{0.9, 0.5, 0.25}[strength];
        this.az = azimuthDeg;
        this.own = ownWriter; this.onMatch = onMatch;
        px = new double[this.count]; py = new double[this.count]; vx = new double[this.count]; vy = new double[this.count];
        state = new int[this.count]; stateSec = new double[this.count]; nearSec = new double[this.count]; farSec = new double[this.count];
        buzzed = new boolean[this.count];
        out = new BufferedWriter[this.count];
        String[] lb = new String[this.count];
        for (int k = 0; k < this.count; k++) {
            int num = NUM_BASE + k;
            lb[k] = Model.teamName(vTeam) + "-" + num;
            File f = new File(dir, "match_" + code + "_" + lb[k] + "_virtual_" + stamp + ".csv");
            files.add(f);
            out[k] = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8), 1 << 15);
            out[k].write(LogIO.MAGIC + "\n");
            out[k].write(LogIO.metaLine(code, vTeam, num, vRole, System.currentTimeMillis()) + "\n");
        }
        labels = lb;
        view = new float[0][];
    }

    boolean isReady() { return ready; }

    /** 自分の攻める向きに合わせたゴール（スタート地点の前後50m）。 */
    Model.Field field() {
        Model.Field f = new Model.Field();
        double fe = Math.sin(Math.toRadians(az)), fn = Math.cos(Math.toRadians(az));
        f.g1Lat = lat0 - 50 * fn / K; f.g1Lon = lon0 - 50 * fe / (K * cosLat);
        f.g2Lat = lat0 + 50 * fn / K; f.g2Lon = lon0 + 50 * fe / (K * cosLat);
        // 自分のチームはゴール2（前）を攻める
        f.aAttacksInFirstHalf = userTeam == Model.TEAM_A ? 2 : 1;
        f.secondHalfStartMin = 0;
        return f;
    }

    // ---------- 座標の変換（前＝攻める向き、左＝その左） ----------
    private double[] toLocal(double lat, double lon) {
        double e = (lon - lon0) * K * cosLat, n = (lat - lat0) * K, a = Math.toRadians(az);
        return new double[]{e * Math.sin(a) + n * Math.cos(a), -e * Math.cos(a) + n * Math.sin(a)};
    }
    private double[] toLatLon(double x, double y) {
        double a = Math.toRadians(az);
        double e = x * Math.sin(a) - y * Math.cos(a), n = x * Math.cos(a) + y * Math.sin(a);
        return new double[]{lat0 + n / K, lon0 + e / (K * cosLat)};
    }
    private double[] velToSpeedBearing(double x, double y) {
        double a = Math.toRadians(az);
        double ve = x * Math.sin(a) - y * Math.cos(a), vn = x * Math.cos(a) + y * Math.sin(a);
        return new double[]{Math.hypot(ve, vn), (Math.toDegrees(Math.atan2(ve, vn)) + 360) % 360};
    }

    /** 自分のGPSが届いたとき。 */
    void onFix(long t, double lat, double lon, float acc, float speed, float bearing) {
        if (!ready) {
            if (!(acc <= 25) && ++waitFixes < 6) return;
            lat0 = lat; lon0 = lon; cosLat = Math.cos(Math.toRadians(lat)); ready = true;
            for (int k = 0; k < count; k++) spawn(k, 0, 0, true);
            lastStep = t; lastG = t;
        }
        double[] p = toLocal(lat, lon);
        ux = p[0]; uy = p[1]; uT = t;
        if (!Float.isNaN(bearing) && !Float.isNaN(speed)) {
            double a = Math.toRadians(bearing - az);
            uvx = speed * Math.cos(a); uvy = -speed * Math.sin(a);
        } else { uvx = 0; uvy = 0; }
        hist.addLast(new double[]{t, ux, uy});
        while (hist.size() > 12) hist.removeFirst();
    }

    /** 端末の時計とGPS時刻のずれ。仮想選手のファイルにも同じ値を書き、読み込み時に一緒にずらす。 */
    void onSync(long t, long offset) { for (BufferedWriter w : out) write(w, LogIO.sLine(t, offset)); }

    private void spawn(int k, double ex, double ey, boolean first) {
        if (vRole == Model.ROLE_DEFENDER) { px[k] = ex + 7 + 2 * k; py[k] = ey + (k == 0 ? 0 : (k == 1 ? 5 : -5)); }
        else { px[k] = ex + 12 + 3 * k; py[k] = ey + (k - (count - 1) / 2.0) * 6 + (first ? 0 : (rnd.nextDouble() - 0.5) * 6); }
        vx[k] = 0; vy[k] = 0; state[k] = 0; stateSec[k] = 0; farSec[k] = 0; nearSec[k] = 0; buzzed[k] = false;
    }

    /** 自分の今の位置（最後のGPSから最大1.5秒だけ先読み）。 */
    private double[] userNow(long t) {
        double s = Math.min(1.5, Math.max(0, (t - uT) / 1000.0));
        return new double[]{ux + uvx * s, uy + uvy * s};
    }
    /** 反応の遅れぶん前の自分の位置。 */
    private double[] userLagged(long t) {
        long want = t - (long) (lagSec * 1000);
        double[] best = null;
        for (double[] h : hist) if (h[0] <= want) best = h;
        if (best == null) return userNow(t);
        double s = Math.min(1.5, (want - best[0]) / 1000.0);
        return new double[]{best[1] + uvx * s, best[2] + uvy * s};
    }

    /** 0.25秒ごと：仮想選手を動かし、電波・加速度・GPSを書く。 */
    void onTick(long t) {
        if (!ready) return;
        double dt = Math.max(0.05, Math.min(0.5, (t - lastStep) / 1000.0));
        lastStep = t;
        double[] u = userNow(t), ul = userLagged(t);
        boolean writeG = t - lastG >= 1000;
        if (writeG) lastG = t;
        float[][] v = new float[count][];
        for (int k = 0; k < count; k++) {
            double tx, ty;
            if (vRole == Model.ROLE_DEFENDER) {
                // ゴール側（自分が攻める向きの前）に立ってついていく。2人目・3人目は少し離れてカバー
                tx = ul[0] + 1.5 + 2.5 * k; ty = ul[1] + (k == 0 ? 0 : (k == 1 ? 3.5 : -3.5));
            } else {
                stateSec[k] += dt;
                double dx = px[k] - u[0];
                if (state[k] == 0) { // 仕掛け：横に揺さぶりながら自分の後ろ（ゴール側）へ抜けようとする
                    tx = u[0] - 14; ty = u[1] + 4 * Math.sin(stateSec[k] * 2 * Math.PI / 5 + k * 2);
                    if (nearSec[k] > 6) { state[k] = 1; stateSec[k] = 0; }
                    if (dx < -10) { state[k] = 2; stateSec[k] = 0; }
                } else if (state[k] == 1) { // 押し戻された：いったん前へ下がる
                    tx = u[0] + 9; ty = u[1] + (k - 1) * 5;
                    if (stateSec[k] > 3) { state[k] = 0; stateSec[k] = 0; nearSec[k] = 0; }
                } else { // 抜けた後：少し待ってから次の仕掛け
                    tx = px[k] - 3; ty = py[k];
                    if (stateSec[k] > 3) spawn(k, u[0], u[1], false);
                }
            }
            double dvx = (tx - px[k]) / 0.7, dvy = (ty - py[k]) / 0.7, sp = Math.hypot(dvx, dvy);
            if (sp > vmax) { dvx *= vmax / sp; dvy *= vmax / sp; }
            double ax = (dvx - vx[k]) / dt, ay = (dvy - vy[k]) / dt, am = Math.hypot(ax, ay);
            if (am > amax) { ax *= amax / am; ay *= amax / am; am = amax; }
            vx[k] += ax * dt; vy[k] += ay * dt;
            px[k] += vx[k] * dt; py[k] += vy[k] * dt;

            double d = Math.max(0.3, Math.hypot(px[k] - u[0], py[k] - u[1]));
            // 離れすぎたら（振り切られたら）少し後に前へ出し直す
            farSec[k] = d > 30 ? farSec[k] + dt : 0;
            if (farSec[k] > 4) spawn(k, u[0], u[1], false);
            nearSec[k] = d <= 2 ? nearSec[k] + dt : (d > 5 ? 0 : nearSec[k]);
            if (nearSec[k] >= 1 && !buzzed[k]) { buzzed[k] = true; if (onMatch != null) onMatch.run(); }
            if (d > 5) buzzed[k] = false;

            int num = NUM_BASE + k;
            if (rnd.nextDouble() > 0.05) own.accept(LogIO.rLine(t, vTeam, num, rssi(d)));
            if (rnd.nextDouble() > 0.05) write(out[k], LogIO.rLine(t, userTeam, userNumber, rssi(d)));
            float a = (float) (am + Math.abs(rnd.nextGaussian() * 0.3));
            write(out[k], LogIO.aLine(t, a * 0.7f, a * 1.25f));
            if (writeG) {
                double[] ll = toLatLon(px[k] + rnd.nextGaussian() * 1.0, py[k] + rnd.nextGaussian() * 1.0);
                double[] sb = velToSpeedBearing(vx[k], vy[k]);
                write(out[k], LogIO.gLine(t, ll[0], ll[1], 4f, (float) sb[0], sb[0] > 0.5 ? (float) sb[1] : Float.NaN));
            }
            v[k] = new float[]{(float) (px[k] - u[0]), (float) (py[k] - u[1]), (float) d};
        }
        view = v;
    }

    private float rssi(double d) {
        double shadow = rnd.nextDouble() < 0.3 ? 5 + rnd.nextDouble() * 7 : 0; // 体による遮蔽
        return (float) (TX - 10 * PATH_N * Math.log10(d) + rnd.nextGaussian() * 3 - shadow);
    }

    private static void write(BufferedWriter w, String s) {
        try { w.write(s); w.write('\n'); } catch (IOException ignored) {}
    }

    void close() {
        for (BufferedWriter w : out) try { w.flush(); w.close(); } catch (IOException ignored) {}
        view = new float[0][];
    }
}
