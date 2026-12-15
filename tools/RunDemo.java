import app.matchup.soccer.analysis.*;
import app.matchup.soccer.analysis.Model.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** デモ試合を生成 → ファイルに書く → 読み戻す → 解析、を確認する。 */
public class RunDemo {
    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();
        Demo.Data demo = Demo.generate(42, 10);
        System.out.println("generate ms=" + (System.currentTimeMillis() - t0));

        Path dir = Paths.get("test/out"); Files.createDirectories(dir);
        List<PlayerLog> back = new ArrayList<>();
        long bytes = 0;
        for (PlayerLog l : demo.logs) {
            Path f = dir.resolve("match_DEMO_" + l.label() + ".csv");
            try (Writer w = Files.newBufferedWriter(f)) { LogIO.write(l, w); }
            bytes += Files.size(f);
            try (BufferedReader r = Files.newBufferedReader(f)) { back.add(LogIO.read(r)); }
        }
        System.out.println("files total MB=" + bytes / 1e6 + " per player MB=" + bytes / 22 / 1e6);
        PlayerLog a = demo.logs.get(0), b = back.get(0);
        System.out.println("roundtrip (味方の電波は読み飛ばす) R " + a.rT.n + "/" + b.rT.n + " G " + a.gT.n + "/" + b.gT.n + " A " + a.aT.n + "/" + b.aT.n + " meta " + b.label() + " role " + b.role);

        for (double ms : new double[]{1.0, 2.0}) {
            for (int mode : new int[]{0, 1}) {
                Params p = new Params(); p.set("matchSec", ms); p.set("sideMode", mode);
                long s = System.currentTimeMillis();
                Result r = Engine.run(back, demo.field, p);
                System.out.println("\n=== matchSec=" + ms + " sideMode=" + mode + " (" + (System.currentTimeMillis() - s) + " ms) ===");
                print(r, ms == 1.0 && mode == 0);
            }
        }
        // ゴール未登録
        Result r = Engine.run(back, new Field(), new Params());
        System.out.println("\nno field: matches=" + r.matches.size() + " warnings=" + r.warnings);
    }

    static void print(Result r, boolean detail) {
        System.out.printf("duration %.1f min, matches %d, outside %d, 2v1 %d, A attack %.0fs, B attack %.0fs%n",
                r.durationSec / 60, r.matches.size(), r.nOutside, r.nTwoOnOne, r.aAttackSec, r.bAttackSec);
        StringBuilder sb = new StringBuilder();
        for (Outcome o : Outcome.values()) sb.append(o.jp).append('=').append(r.outcomeCounts[o.ordinal()]).append(' ');
        System.out.println(sb);
        if (!r.warnings.isEmpty()) System.out.println("warnings " + r.warnings);
        if (!detail) return;
        System.out.println("label role     total  rating part  win   roleW-L outM init outW-L  m/10 dist  maxkmh spr fwdSpr lineBr entr  main");
        for (PlayerStat s : Engine.sortedByTotal(r)) {
            System.out.printf("%-5s %-8s %6.0f %6.0f %5.1f %5.1f %3d-%-3d %4d %4d %3d-%-3d %5.1f %5.0f %5.1f %3d %3d %3d %3d  %s%s (%.0fs)%n",
                    s.label, s.role == 0 ? "ATK" : "DEF", s.total, s.rating, s.partPts, s.winPts, s.roleWins, s.roleLosses,
                    s.outsideMatches, s.outsideInitiated, s.outsideWins, s.outsideLosses, s.matchesPer10, s.distanceM, s.maxSpeedKmh,
                    s.sprints, s.forwardSprints, s.lineBreaks, s.entries,
                    s.mainOpp >= 0 ? r.players.get(s.mainOpp).label : "-", s.mainIsMultiple ? "(複数)" : "", s.mainSec);
        }
        int shown = 0;
        for (MatchRec m : r.matches) {
            if (shown++ >= 12) break;
            String a = m.neutral ? r.players.get(m.p1).label + " / " + r.players.get(m.p2).label
                    : r.players.get(m.atk).label + "(攻" + (m.atkOutside ? "・役割外" : "") + ") vs " + r.players.get(m.def).label + "(守" + (m.defOutside ? "・役割外" : "") + ")";
            System.out.printf("%s-%s %-40s %4.1fs %s %s init=%s%n", Engine.clock(m.startSec), Engine.clock(m.endSec), a, m.durationSec(),
                    m.outcome.jp, m.twoOnOne ? "2対1" : "1対1", m.initiator >= 0 ? r.players.get(m.initiator).label : "-");
        }
        for (Bin b : r.bins) System.out.printf("bin %.0f-%.0f A%.0f%% B%.0f%% matches %d sprA %d sprB %d entA %d entB %d%n",
                b.startMin, b.endMin, b.aAttackShare * 100, b.bAttackShare * 100, b.matches, b.sprintsA, b.sprintsB, b.entriesA, b.entriesB);
    }
}
