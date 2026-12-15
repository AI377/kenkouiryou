package app.matchup.soccer;

import app.matchup.soccer.analysis.*;
import app.matchup.soccer.analysis.Model.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * 仮想の相手との実験を、パソコン上で「走る人」をまねて確かめる。
 * 本物の記録サービスと同じ順番（G行→S行→仮想にS→仮想にGPS、0.25秒ごとに仮想を動かす）で呼ぶ。
 */
public class VirtualTest {
    public static void main(String[] a) throws Exception {
        for (int role : new int[]{Model.ROLE_ATTACKER, Model.ROLE_DEFENDER})
            for (int strength : new int[]{0, 2})
                run(role, strength, 1);
        run(Model.ROLE_ATTACKER, 1, 3);
    }

    static void run(int role, int strength, int count) throws Exception {
        Path dir = Files.createTempDirectory("virt");
        long t0 = 1765170000000L;
        double lat0 = 34.70, lon0 = 135.50, az = 30, K = 111320, cos = Math.cos(Math.toRadians(lat0));
        Random rnd = new Random(7);
        File ownF = dir.resolve("own.csv").toFile();
        BufferedWriter own = new BufferedWriter(new FileWriter(ownF));
        own.write(LogIO.MAGIC + "\n" + LogIO.metaLine("0000", 0, 7, role, t0) + "\n");
        final int[] buzz = {0};
        VirtualOpponents v = new VirtualOpponents(dir.toFile(), "0000", "test", 0, 7, role, count, strength, az, s -> {
            try { own.write(s); own.write('\n'); } catch (IOException e) { throw new UncheckedIOException(e); }
        }, () -> buzz[0]++);
        // 走るパターン（3分）：ジョグ10秒 → 横に切って全力5秒 → 止まる5秒 を繰り返す
        double x = 0, y = 0, vx = 0, vy = 0, lastVx = 0, lastVy = 0;
        for (int tick = 0; tick < 3 * 60 * 4; tick++) {
            long t = t0 + tick * 250L;
            double sec = tick * 0.25, ph = sec % 20;
            double tvx, tvy;
            if (ph < 10) { tvx = 3; tvy = 0; }
            else if (ph < 15) { tvx = role == 0 ? 7.2 : -2; tvy = (ph < 11.5 ? 3 : -1) * (((int) (sec / 20)) % 2 == 0 ? 1 : -1); }
            else { tvx = 0; tvy = 0; }
            if (role == Model.ROLE_DEFENDER && VirtualOpponents.view.length > 0) { // 相手の前（自分のゴール側）に入るように寄せる
                float[] o = VirtualOpponents.view[0];
                double dx = o[0] - 1.2, dy = o[1], dd = Math.hypot(dx, dy), sp = Math.min(6.0, dd / 0.6);
                tvx = dd < 0.1 ? 0 : dx / dd * sp; tvy = dd < 0.1 ? 0 : dy / dd * sp;
                if (sec % 30 > 22) { tvx = 0; tvy = 0; } // ときどき止まって抜かれる
            }
            vx += (tvx - vx) * 0.35; vy += (tvy - vy) * 0.35;
            x += vx * 0.25; y += vy * 0.25;
            double acc = Math.hypot(vx - lastVx, vy - lastVy) / 0.25; lastVx = vx; lastVy = vy;
            own.write(LogIO.aLine(t, (float) (acc * 0.7), (float) (acc * 1.25)) + "\n");
            if (tick % 4 == 0) { // GPS 1秒ごと（誤差 約1.5m）
                double gx = x + rnd.nextGaussian() * 1.5, gy = y + rnd.nextGaussian() * 1.5, ar = Math.toRadians(az);
                double e = gx * Math.sin(ar) - gy * Math.cos(ar), n = gx * Math.cos(ar) + gy * Math.sin(ar);
                double lat = lat0 + n / K, lon = lon0 + e / (K * cos);
                double ve = vx * Math.sin(ar) - vy * Math.cos(ar), vn = vx * Math.cos(ar) + vy * Math.sin(ar), sp = Math.hypot(ve, vn);
                float br = sp > 0.5 ? (float) ((Math.toDegrees(Math.atan2(ve, vn)) + 360) % 360) : Float.NaN;
                own.write(LogIO.gLine(t, lat, lon, 4f, (float) sp, br) + "\n");
                own.write(LogIO.sLine(t, 300) + "\n");
                v.onSync(t, 300);
                v.onFix(t, lat, lon, 4f, (float) sp, br);
            }
            v.onTick(t);
        }
        own.close(); v.close();
        List<PlayerLog> logs = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(ownF))) { logs.add(LogIO.read(r)); }
        for (File f : v.files) try (BufferedReader r = new BufferedReader(new FileReader(f))) { logs.add(LogIO.read(r)); }
        Params p = new Params(); p.set("sideMode", 1);
        Result res = Engine.run(logs, v.field(), p);
        StringBuilder oc = new StringBuilder();
        for (Outcome o : Outcome.values()) if (res.outcomeCounts[o.ordinal()] > 0) oc.append(o.name()).append('=').append(res.outcomeCounts[o.ordinal()]).append(' ');
        PlayerStat me = res.players.get(0);
        System.out.printf("自分=%s 強さ=%d 人数=%d | 震えた %d回 | マッチ %d件 %s| 自分 %d勝%d敗 rating %.0f | 警告 %s%n",
                role == 0 ? "ATK" : "DEF", strength, count, buzz[0], res.matches.size(), oc, me.roleWins, me.roleLosses, me.rating, res.warnings);
        int shown = 0;
        for (MatchRec m : res.matches) {
            if (shown++ >= 4) break;
            System.out.printf("   %s %4.1fs %s vs %s → %s%n", Engine.clock(m.startSec), m.durationSec(),
                    m.atk >= 0 ? res.players.get(m.atk).label + "(攻)" : "-", m.def >= 0 ? res.players.get(m.def).label + "(守)" : "-", m.outcome.jp);
        }
    }
}
