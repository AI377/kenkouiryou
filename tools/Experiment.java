package app.matchup.soccer.analysis;

import app.matchup.soccer.analysis.Model.*;
import java.util.*;

/**
 * 仮想空間での検証実験。
 * 同じ仮想試合を「誤差なしのセンサー」と「誤差ありのセンサー」で記録し、
 * 誤差なしの解析結果を正解として、誤差ありの結果がどれだけ合うかを測る。
 */
public class Experiment {
    static final int SEEDS = 6, MIN_PER_HALF = 10;

    static Demo.Noise standard() { return new Demo.Noise(); }
    static Demo.Noise harsh() {
        Demo.Noise n = new Demo.Noise();
        n.rssiSigma = 5; n.shadowProb = 0.5; n.shadowMin = 8; n.shadowRange = 7; n.dropProb = 0.2;
        n.gpsSigma = 2.0; n.gpsBiasStep = 0.3; n.gpsBiasMax = 5; n.speedSigma = 0.4; n.bearingSigma = 10;
        return n;
    }

    static final class Score {
        int truth, det, hitT, hitD, decisiveT, winnerAgree, exactAgree, sideAgree, sidePairs, mainT, mainAgree, phaseTicks, phaseAgree, phaseCovered, ticks, undecided;
        double spearman, pressCorrDet, pressCorrTruth; int n;
        void add(Score o) {
            truth += o.truth; det += o.det; hitT += o.hitT; hitD += o.hitD; decisiveT += o.decisiveT; winnerAgree += o.winnerAgree; exactAgree += o.exactAgree;
            sideAgree += o.sideAgree; sidePairs += o.sidePairs; mainT += o.mainT; mainAgree += o.mainAgree; phaseTicks += o.phaseTicks; phaseAgree += o.phaseAgree;
            phaseCovered += o.phaseCovered; ticks += o.ticks; undecided += o.undecided;
            spearman += o.spearman; pressCorrDet += o.pressCorrDet; pressCorrTruth += o.pressCorrTruth; n++;
        }
        double recall() { return (double) hitT / truth; }
        double precision() { return (double) hitD / det; }
        String row(String name) {
            return String.format(Locale.ROOT, "%-22s truth %5d det %5d | 再現率 %5.1f%% 適合率 %5.1f%% | 勝敗一致 %5.1f%% (完全一致 %5.1f%%) 攻守一致 %5.1f%% | 判定不能 %5.1f%% | 主マッチアップ %5.1f%% | 順位相関 %.2f | 守備性との相関 検出%.2f/正解%.2f | 攻勢=保持 %5.1f%% (判定あり %4.1f%%)",
                    name, truth, det, 100 * recall(), 100 * precision(), 100.0 * winnerAgree / Math.max(1, decisiveT), 100.0 * exactAgree / Math.max(1, decisiveT),
                    100.0 * sideAgree / Math.max(1, sidePairs), 100.0 * undecided / Math.max(1, det), 100.0 * mainAgree / Math.max(1, mainT), spearman / n,
                    pressCorrDet / n, pressCorrTruth / n, 100.0 * phaseAgree / Math.max(1, phaseTicks), 100.0 * phaseCovered / Math.max(1, ticks));
        }
    }

    static int winnerClass(Outcome o) { return o.attackerWins ? 1 : (o.defenderWins() ? 2 : 0); }

    static Score compare(Result truth, Result det, Demo.Data d) {
        Score s = new Score();
        s.truth = truth.matches.size(); s.det = det.matches.size();
        // 同じ選手ペアで時間が重なるものを1対1で対応づける（重なりが大きい順）
        List<double[]> cand = new ArrayList<>();
        for (int i = 0; i < truth.matches.size(); i++) {
            MatchRec g = truth.matches.get(i);
            for (int j = 0; j < det.matches.size(); j++) {
                MatchRec m = det.matches.get(j);
                if (!((m.p1 == g.p1 && m.p2 == g.p2) || (m.p1 == g.p2 && m.p2 == g.p1))) continue;
                double ov = Math.min(g.endSec, m.endSec) - Math.max(g.startSec, m.startSec);
                if (ov > 0) cand.add(new double[]{ov, i, j});
            }
        }
        cand.sort((x, y) -> Double.compare(y[0], x[0]));
        boolean[] ut = new boolean[s.truth], ud = new boolean[s.det];
        for (double[] c : cand) {
            int i = (int) c[1], j = (int) c[2];
            if (ut[i] || ud[j]) continue;
            ut[i] = ud[j] = true; s.hitT++; s.hitD++;
            MatchRec g = truth.matches.get(i), m = det.matches.get(j);
            if (!g.neutral && !m.neutral) { s.sidePairs++; if (g.atk == m.atk) s.sideAgree++; }
            if (g.outcome.decisive()) {
                s.decisiveT++;
                // 勝者（選手）が同じか
                int gw = g.outcome.attackerWins ? g.atk : g.def, mw = m.outcome.decisive() ? (m.outcome.attackerWins ? m.atk : m.def) : -1;
                if (gw == mw) s.winnerAgree++;
                if (g.outcome == m.outcome && g.atk == m.atk) s.exactAgree++;
            }
        }
        for (MatchRec m : det.matches) if (!m.outcome.decisive()) s.undecided++;
        // 主マッチアップ
        for (int i = 0; i < truth.players.size(); i++) {
            PlayerStat g = truth.players.get(i), m = det.players.get(i);
            if (g.mainOpp < 0) continue;
            s.mainT++; if (g.mainOpp == m.mainOpp) s.mainAgree++;
        }
        // 選手カードの合計点の順位相関
        int n = truth.players.size();
        double[] a = new double[n], b = new double[n];
        for (int i = 0; i < n; i++) { a[i] = truth.players.get(i).total; b[i] = det.players.get(i).total; }
        s.spearman = spearman(a, b);
        // アタッカーの「前から守備をする性格」と参加点の相関（デモ試合で決めた本当の性格と合うか）
        List<Double> tr = new ArrayList<>(), pd = new ArrayList<>(), pt = new ArrayList<>();
        for (int i = 0; i < n; i++) if (det.players.get(i).role == Model.ROLE_ATTACKER) {
            tr.add(d.pressTrait[i]); pd.add(det.players.get(i).partPts); pt.add(truth.players.get(i).partPts);
        }
        s.pressCorrDet = spearman(tr, pd); s.pressCorrTruth = spearman(tr, pt);
        // 攻勢と本当のボール保持
        byte[] ph = det.phase;
        int T = Math.min(ph.length, d.possession.length);
        s.ticks = T;
        for (int t = 0; t < T; t++) if (ph[t] >= 0) { s.phaseCovered++; s.phaseTicks++; if (ph[t] == d.possession[t]) s.phaseAgree++; }
        return s;
    }

    static double spearman(List<Double> x, List<Double> y) {
        double[] a = new double[x.size()], b = new double[y.size()];
        for (int i = 0; i < a.length; i++) { a[i] = x.get(i); b[i] = y.get(i); }
        return spearman(a, b);
    }
    static double spearman(double[] a, double[] b) { return pearson(rank(a), rank(b)); }
    static double[] rank(double[] v) {
        Integer[] idx = new Integer[v.length];
        for (int i = 0; i < v.length; i++) idx[i] = i;
        Arrays.sort(idx, (i, j) -> Double.compare(v[i], v[j]));
        double[] r = new double[v.length];
        for (int k = 0; k < v.length; ) { int e = k; while (e + 1 < v.length && v[idx[e + 1]] == v[idx[k]]) e++; for (int q = k; q <= e; q++) r[idx[q]] = (k + e) / 2.0; k = e + 1; }
        return r;
    }
    static double pearson(double[] a, double[] b) {
        double ma = 0, mb = 0; for (int i = 0; i < a.length; i++) { ma += a[i]; mb += b[i]; } ma /= a.length; mb /= b.length;
        double sab = 0, saa = 0, sbb = 0; for (int i = 0; i < a.length; i++) { sab += (a[i] - ma) * (b[i] - mb); saa += (a[i] - ma) * (a[i] - ma); sbb += (b[i] - mb) * (b[i] - mb); }
        return saa == 0 || sbb == 0 ? 0 : sab / Math.sqrt(saa * sbb);
    }

    static Params params(String key, double v) { Params p = new Params(); if (key != null) p.set(key, v); return p; }
    static Params truthParams(Params p) { Params t = new Params(); for (Params.Spec s : Params.SPECS) t.set(s.key, p.get(s.key)); t.set("smoothN", 1); return t; }

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        Demo.Data[] perfect = new Demo.Data[SEEDS], std = new Demo.Data[SEEDS], hard = new Demo.Data[SEEDS];
        for (int k = 0; k < SEEDS; k++) {
            long seed = 100 + k;
            perfect[k] = Demo.generate(seed, MIN_PER_HALF, Demo.Noise.perfect());
            std[k] = Demo.generate(seed, MIN_PER_HALF, standard());
            hard[k] = Demo.generate(seed, MIN_PER_HALF, harsh());
        }
        System.out.println("生成 " + (System.currentTimeMillis() - t0) + " ms  試合数 " + SEEDS + " × " + (2 * MIN_PER_HALF) + "分");

        System.out.println("\n== ノイズ条件（初期設定のルール） ==");
        Demo.Data[] dev = new Demo.Data[SEEDS];
        for (int k = 0; k < SEEDS; k++) { Demo.Noise n = standard(); n.deviceSigma = 4; dev[k] = Demo.generate(100 + k, MIN_PER_HALF, n); }
        String[] names = {"誤差なし（確認用）", "標準の誤差", "厳しい誤差", "標準＋機種差(各4dB)"};
        Demo.Data[][] sets = {perfect, std, hard, dev};
        for (int c = 0; c < 4; c++) {
            Score tot = new Score();
            for (int k = 0; k < SEEDS; k++) {
                Params p = new Params();
                Result truth = Engine.run(perfect[k].logs, perfect[k].field, truthParams(p));
                Result det = Engine.run(sets[c][k].logs, sets[c][k].field, p);
                tot.add(compare(truth, det, perfect[k]));
            }
            System.out.println(tot.row(names[c]));
        }

        String[][] sweeps = {{"matchSec", "0.5", "1", "1.5", "2", "3"}, {"nearM", "1.5", "2", "2.5", "3"}, {"smoothN", "1", "2", "4", "8"}, {"markSec", "5", "10"}};
        for (String[] sw : sweeps) {
            System.out.println("\n== " + sw[0] + "（標準の誤差） ==");
            for (int i = 1; i < sw.length; i++) {
                double v = Double.parseDouble(sw[i]);
                Score tot = new Score();
                for (int k = 0; k < SEEDS; k++) {
                    Params p = params(sw[0], v);
                    // 正解は「同じ定義（秒数・距離）」で誤差なしのデータから作る。移動平均の比較では正解を初期設定に固定
                    Params tp = sw[0].equals("smoothN") ? truthParams(new Params()) : truthParams(p);
                    Result truth = Engine.run(perfect[k].logs, perfect[k].field, tp);
                    Result det = Engine.run(std[k].logs, std[k].field, p);
                    tot.add(compare(truth, det, perfect[k]));
                }
                System.out.println(tot.row(sw[0] + "=" + sw[i]));
            }
        }
        System.out.println("\n合計 " + (System.currentTimeMillis() - t0) + " ms");
    }
}
