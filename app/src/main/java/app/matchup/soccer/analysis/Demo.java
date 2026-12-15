package app.matchup.soccer.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static app.matchup.soccer.analysis.Model.*;

/**
 * デモ試合（11人対11人）の記録データを作る。
 * 実際の選手の動きを簡単にまねたシミュレーションで、電波の強さには
 * 体による遮蔽やばらつきも入れてある。試作・発表用のサンプル。
 */
public final class Demo {
    private Demo() {}

    public static final class Data {
        public final List<PlayerLog> logs = new ArrayList<>(); public final Field field = new Field();
        // 検証用の「正解」：本当の位置（0.25秒ごと、m）と、本当にボールを持っていたチーム
        public float[][] trueX, trueY; public byte[] possession; public double[] pressTrait;
    }

    /** センサーの誤差の大きさ（検証実験で変える）。初期値はデモ試合と同じ。 */
    public static final class Noise {
        public double rssiSigma = 3.0, shadowProb = 0.35, shadowMin = 5, shadowRange = 7, dropProb = 0.05;
        public double gpsSigma = 0.8, gpsBiasStep = 0.15, gpsBiasMax = 3, speedSigma = 0.15, bearingSigma = 4;
        /** 機種による電波の強さの差（送信・受信それぞれ、dBの標準偏差）。0なら全員同じ機種。 */
        public double deviceSigma = 0;
        public static Noise perfect() {
            Noise n = new Noise();
            n.rssiSigma = 0; n.shadowProb = 0; n.dropProb = 0; n.gpsSigma = 0; n.gpsBiasStep = 0; n.gpsBiasMax = 0; n.speedSigma = 0; n.bearingSigma = 0;
            return n;
        }
    }

    public static Data generate(long seed, int minutesPerHalf) { return generate(seed, minutesPerHalf, new Noise()); }

    // 背番号, 役割, 前後位置(自陣ゴールからの割合), 左右位置(m)
    private static final int[] NUM = {1, 2, 3, 4, 5, 6, 8, 10, 7, 9, 11};
    private static final int[] ROLE = {1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0};
    private static final double[] BF = {0.04, 0.22, 0.20, 0.20, 0.22, 0.38, 0.45, 0.47, 0.62, 0.66, 0.62};
    private static final double[] BY = {34, 8, 25, 43, 60, 34, 18, 50, 10, 34, 58};
    // 前線からの守備の積極性（アタッカーのみ）: A-7 よく守る / A-9 守らない、B-9 よく守る / B-7 守らない
    private static final double[][] PRESS = {
            {0, 0, 0, 0, 0, 0, 0.4, 0.5, 0.95, 0.1, 0.5},
            {0, 0, 0, 0, 0, 0, 0.5, 0.4, 0.1, 0.9, 0.5}};
    // 攻撃参加（ディフェンダー）: A-2, B-5 がよく上がる
    private static final double[][] OVERLAP = {
            {0, 0.9, 0.1, 0.1, 0.3, 0.3, 0, 0, 0, 0, 0},
            {0, 0.3, 0.1, 0.1, 0.9, 0.3, 0, 0, 0, 0, 0}};
    // 個人の能力（0〜1）: アタッカーは仕掛けの強さ、ディフェンダーはマークの強さ
    private static final double[][] SKILL = {
            {0.5, 0.6, 0.8, 0.7, 0.5, 0.6, 0.6, 0.9, 0.7, 0.6, 0.5},
            {0.5, 0.5, 0.6, 0.9, 0.6, 0.7, 0.7, 0.5, 0.6, 0.8, 0.7}};

    public static Data generate(long seed, int minutesPerHalf, Noise nz) {
        final double L = 105, W = 68, dt = 0.25;
        final double tx = -60, pathN = 2.2;
        final Random rnd = new Random(seed);
        final int N = 22, T = (int) (minutesPerHalf * 2 * 60 / dt);
        final int halfTick = (int) (minutesPerHalf * 60 / dt);
        final long start = 1765170000000L;

        int[] team = new int[N], slot = new int[N];
        double[] x = new double[N], y = new double[N], vx = new double[N], vy = new double[N], vmax = new double[N];
        double[] tight = new double[N];
        int[] runLeft = new int[N]; double[] runDir = new double[N];
        for (int i = 0; i < N; i++) {
            team[i] = i < 11 ? TEAM_A : TEAM_B; slot[i] = i % 11;
            vmax[i] = 6.6 + rnd.nextDouble() * 1.9;
            tight[i] = 0.55 + 0.4 * SKILL[team[i]][slot[i]];
            int d = dirOf(team[i], 0, halfTick);
            x[i] = d > 0 ? BF[slot[i]] * L : L - BF[slot[i]] * L; y[i] = BY[slot[i]];
        }
        float[][] PX = new float[N][T], PY = new float[N][T], PVX = new float[N][T], PVY = new float[N][T], PA = new float[N][T];

        int poss = TEAM_A; double possTimer = 10, bx = L / 2, by = W / 2;
        byte[] possLog = new byte[T];
        for (int t = 0; t < T; t++) {
            if (t == halfTick) { // ハーフタイム：陣地を入れ替えて中央から再開
                poss = TEAM_B; possTimer = 10; bx = L / 2; by = W / 2;
                for (int i = 0; i < N; i++) { int d = dirOf(team[i], t, halfTick); x[i] = d > 0 ? BF[slot[i]] * L : L - BF[slot[i]] * L; y[i] = BY[slot[i]]; vx[i] = vy[i] = 0; }
            }
            possTimer -= dt;
            int dP = dirOf(poss, t, halfTick);
            double goalX = dP > 0 ? L : 0;
            if (Math.abs(bx - goalX) < 12 && possTimer > 2) possTimer = 2;
            if (possTimer <= 0) { poss = 1 - poss; possTimer = 5 + rnd.nextDouble() * 14; dP = -dP; }
            // ボールは攻める側のゴールへ進みつつ、中央へ戻る力もかける（片方の陣地に張り付かないように）
            bx += dP * (0.4 + rnd.nextDouble() * 3.2) * dt + (L / 2 - bx) * 0.06 * dt + rnd.nextGaussian() * 0.6;
            by += rnd.nextGaussian() * 1.2;
            bx = clamp(bx, 4, L - 4); by = clamp(by, 4, W - 4);
            possLog[t] = (byte) poss;

            for (int i = 0; i < N; i++) {
                int T_ = team[i], s = slot[i], d = dirOf(T_, t, halfTick);
                boolean inPoss = T_ == poss;
                double baseX = d > 0 ? BF[s] * L : L - BF[s] * L;
                double tx_ = baseX + (bx - L / 2) * 0.55 + (inPoss ? 6 : -6) * d;
                double ty = BY[s] + (by - W / 2) * 0.35;
                boolean attackerRole = ROLE[s] == ROLE_ATTACKER;
                if (s == 0) { double own = d > 0 ? 0 : L; tx_ = own + d * (5 + 0.08 * Math.abs(bx - own)); ty = 34 + (by - 34) * 0.15; }
                else if (inPoss) {
                    if (runLeft[i] <= 0) {
                        double chance = attackerRole ? 0.06 * SKILL[T_][s] : 0.03 * OVERLAP[T_][s];
                        if (rnd.nextDouble() < chance * dt) { runLeft[i] = (int) ((3 + rnd.nextDouble() * 2) / dt); runDir[i] = d; }
                    }
                    if (runLeft[i] > 0) { tx_ += runDir[i] * (attackerRole ? 18 : 22); runLeft[i]--; }
                } else {
                    runLeft[i] = 0;
                    if (attackerRole) {
                        double press = PRESS[T_][s];
                        if (press < 0.2) tx_ += 9 * d; // 守備に戻らない
                        int q = nearestOpp(i, x, y, team, -1, 22);
                        if (q >= 0 && rnd.nextDouble() < press) { // 前から寄せる
                            double w = 0.35 + 0.6 * press;
                            tx_ = tx_ * (1 - w) + (x[q] + d * 0.8) * w; ty = ty * (1 - w) + y[q] * w;
                        }
                    } else {
                        int q = nearestOpp(i, x, y, team, ROLE_ATTACKER, 18);
                        if (q >= 0) { // ゴール側に立ってマーク
                            double mx = x[q] - d * 1.4, my = y[q];
                            tx_ = tx_ * (1 - tight[i]) + mx * tight[i]; ty = ty * (1 - tight[i]) + my * tight[i];
                        }
                    }
                }
                tx_ = clamp(tx_, 1, L - 1); ty = clamp(ty, 1, W - 1);
                double dvx = (tx_ - x[i]) / 0.8, dvy = (ty - y[i]) / 0.8;
                double sp = Math.hypot(dvx, dvy), cap = vmax[i] * (runLeft[i] > 0 ? 1 : 0.8);
                if (sp > cap) { dvx *= cap / sp; dvy *= cap / sp; }
                double ax = (dvx - vx[i]) / dt, ay = (dvy - vy[i]) / dt, am = Math.hypot(ax, ay);
                if (am > 4.5) { ax *= 4.5 / am; ay *= 4.5 / am; am = 4.5; }
                vx[i] += ax * dt + rnd.nextGaussian() * 0.05; vy[i] += ay * dt + rnd.nextGaussian() * 0.05;
                x[i] = clamp(x[i] + vx[i] * dt, 0.5, L - 0.5); y[i] = clamp(y[i] + vy[i] * dt, 0.5, W - 0.5);
                PX[i][t] = (float) x[i]; PY[i][t] = (float) y[i]; PVX[i][t] = (float) vx[i]; PVY[i][t] = (float) vy[i]; PA[i][t] = (float) am;
            }
        }

        Data out = new Data();
        out.trueX = PX; out.trueY = PY; out.possession = possLog;
        out.pressTrait = new double[N];
        for (int i = 0; i < N; i++) out.pressTrait[i] = PRESS[team[i]][slot[i]];
        final double k = 111320.0, lat0 = 34.7000, lon0 = 135.5000, cos = Math.cos(Math.toRadians(lat0));
        out.field.g1Lat = lat0 + (W / 2) / k; out.field.g1Lon = lon0;
        out.field.g2Lat = lat0 + (W / 2) / k; out.field.g2Lon = lon0 + L / (k * cos);
        out.field.aAttacksInFirstHalf = 2;
        out.field.secondHalfStartMin = minutesPerHalf;

        boolean[][] shadow = new boolean[N][N];
        double[] txOff = new double[N], rxOff = new double[N];
        if (nz.deviceSigma > 0) { // 別の乱数を使い、他の値の並びは変えない
            Random dev = new Random(seed * 31 + 7);
            for (int i = 0; i < N; i++) { txOff[i] = dev.nextGaussian() * nz.deviceSigma; rxOff[i] = dev.nextGaussian() * nz.deviceSigma; }
        }
        for (int i = 0; i < N; i++) {
            PlayerLog l = new PlayerLog();
            l.matchCode = "DEMO"; l.team = team[i]; l.number = NUM[slot[i]]; l.role = ROLE[slot[i]]; l.startMs = start;
            out.logs.add(l);
        }
        double[] bxs = new double[N], bys = new double[N];
        for (int t = 0; t < T; t++) {
            long ms = start + t * 250L;
            for (int i = 0; i < N; i++) {
                PlayerLog l = out.logs.get(i);
                for (int j = 0; j < N; j++) {
                    if (j == i) continue;
                    if (rnd.nextDouble() < 0.12) shadow[i][j] = rnd.nextDouble() < nz.shadowProb;
                    double d = Math.max(0.3, Math.hypot(PX[i][t] - PX[j][t], PY[i][t] - PY[j][t]));
                    if (rnd.nextDouble() < nz.dropProb) continue; // 取りこぼし
                    double r = tx - 10 * pathN * Math.log10(d) + rnd.nextGaussian() * nz.rssiSigma - (shadow[i][j] ? nz.shadowMin + rnd.nextDouble() * nz.shadowRange : 0);
                    r += txOff[j] + rxOff[i];
                    if (r < -96) continue;
                    l.rT.add(ms); l.rPeer.add(team[j] * 100 + NUM[slot[j]]); l.rRssi.add((float) r);
                }
                float am = PA[i][t] + (float) Math.abs(rnd.nextGaussian() * 0.3);
                l.aT.add(ms); l.aMean.add(am * 0.7f); l.aMax.add(am * 1.25f + (float) Math.abs(rnd.nextGaussian() * 0.2));
                if (t % 4 == 0) {
                    bxs[i] = clamp(bxs[i] + rnd.nextGaussian() * nz.gpsBiasStep, -nz.gpsBiasMax, nz.gpsBiasMax); bys[i] = clamp(bys[i] + rnd.nextGaussian() * nz.gpsBiasStep, -nz.gpsBiasMax, nz.gpsBiasMax);
                    double gx = PX[i][t] + bxs[i] + rnd.nextGaussian() * nz.gpsSigma, gy = PY[i][t] + bys[i] + rnd.nextGaussian() * nz.gpsSigma;
                    double sp = Math.max(0, Math.hypot(PVX[i][t], PVY[i][t]) + rnd.nextGaussian() * nz.speedSigma);
                    float bearing = sp > 0.5 ? (float) ((Math.toDegrees(Math.atan2(PVX[i][t], PVY[i][t])) + rnd.nextGaussian() * nz.bearingSigma + 360) % 360) : Float.NaN;
                    l.gT.add(ms); l.gLat.add(lat0 + gy / k); l.gLon.add(lon0 + gx / (k * cos));
                    l.gAcc.add((float) (3 + Math.abs(rnd.nextGaussian()))); l.gSpeed.add((float) sp); l.gBearing.add(bearing);
                }
            }
        }
        return out;
    }

    private static int dirOf(int team, int t, int halfTick) {
        int d = team == TEAM_A ? 1 : -1; // 前半: A は x が大きい方（ゴール2）を攻める
        return t >= halfTick ? -d : d;
    }

    private static int nearestOpp(int i, double[] x, double[] y, int[] team, int roleFilter, double maxD) {
        int best = -1; double bd = maxD;
        for (int j = 0; j < x.length; j++) {
            if (team[j] == team[i] || j % 11 == 0) continue;
            if (roleFilter >= 0 && ROLE[j % 11] != roleFilter) continue;
            double d = Math.hypot(x[j] - x[i], y[j] - y[i]);
            if (d < bd) { bd = d; best = j; }
        }
        return best;
    }

    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
