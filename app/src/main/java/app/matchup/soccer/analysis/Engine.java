package app.matchup.soccer.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static app.matchup.soccer.analysis.Model.*;

/**
 * 近接マッチングの解析エンジン。
 * 0.25秒刻みの時間軸に全選手のデータを並べ、相手チームの選手ペアごとに
 * 「近い」状態の続き方からマッチを検出し、終わり方で勝敗を判定する。
 */
public final class Engine {
    private Engine() {}

    public static final double DT = 0.25;
    private static final long TICK_MS = 250;

    public static Result run(List<PlayerLog> input, Field field, Params p) {
        Result res = new Result();

        // ---- 同じ選手のデータが重複していたら1つにする ----
        List<PlayerLog> logs = new ArrayList<>();
        Map<Integer, Integer> idxOf = new HashMap<>();
        for (PlayerLog l : input) {
            if (idxOf.containsKey(l.key())) { res.warnings.add(l.label() + " のデータが2つあったため、1つ目だけを使いました"); continue; }
            idxOf.put(l.key(), logs.size());
            logs.add(l);
        }
        final int n = logs.size();
        if (n < 2) { res.warnings.add("選手2人以上のデータが必要です"); return res; }
        res.matchCode = logs.get(0).matchCode;
        for (PlayerLog l : logs) if (!l.matchCode.equals(res.matchCode)) { res.warnings.add("試合コードが違うデータが混ざっています（" + l.label() + "：" + l.matchCode + "）"); break; }

        long t0 = Long.MAX_VALUE, t1 = Long.MIN_VALUE;
        for (PlayerLog l : logs) { t0 = Math.min(t0, l.firstMs()); t1 = Math.max(t1, l.lastMs()); }
        if (t1 - t0 > 4L * 3600 * 1000) { // 別の日のファイルが混ざった等でメモリを使い切らないように
            res.warnings.add("記録の時間が4時間を超えているため、最初の4時間だけを解析しました（別の日の記録が混ざっていないか確認してください）");
            t1 = t0 + 4L * 3600 * 1000;
        }
        final int T = (int) ((t1 - t0) / TICK_MS) + 1;
        res.durationSec = T * DT;

        int[] team = new int[n], role = new int[n];
        for (int i = 0; i < n; i++) { team[i] = logs.get(i).team; role[i] = logs.get(i).role; }

        // ---- 位置（ゴール1→ゴール2 を x 軸にしたピッチ座標、m） ----
        boolean hasField = field != null && field.valid();
        float[][] X = new float[n][T], Y = new float[n][T], VX = new float[n][T], VY = new float[n][T];
        for (int i = 0; i < n; i++) { Arrays.fill(X[i], Float.NaN); Arrays.fill(Y[i], Float.NaN); Arrays.fill(VX[i], Float.NaN); Arrays.fill(VY[i], Float.NaN); }
        double L = 105;
        if (hasField) {
            final double k = 111320.0, cos = Math.cos(Math.toRadians(field.g1Lat));
            double e2 = (field.g2Lon - field.g1Lon) * k * cos, n2 = (field.g2Lat - field.g1Lat) * k;
            L = Math.hypot(e2, n2);
            double ux = e2 / L, uy = n2 / L;
            for (int i = 0; i < n; i++) {
                PlayerLog l = logs.get(i);
                int m = l.gT.n;
                double[] gx = new double[m], gy = new double[m], gvx = new double[m], gvy = new double[m];
                for (int f = 0; f < m; f++) {
                    double e = (l.gLon.a[f] - field.g1Lon) * k * cos, no = (l.gLat.a[f] - field.g1Lat) * k;
                    gx[f] = e * ux + no * uy; gy[f] = -e * uy + no * ux;
                    float br = l.gBearing.n > f ? l.gBearing.a[f] : Float.NaN;
                    float sp = l.gSpeed.n > f ? l.gSpeed.a[f] : Float.NaN;
                    if (!Float.isNaN(br) && !Float.isNaN(sp)) {
                        double ve = sp * Math.sin(Math.toRadians(br)), vn = sp * Math.cos(Math.toRadians(br));
                        gvx[f] = ve * ux + vn * uy; gvy[f] = -ve * uy + vn * ux;
                    } else if (!Float.isNaN(sp) && sp < 0.7f) { gvx[f] = 0; gvy[f] = 0; // ほぼ止まっている（方位が出ない）
                    } else { gvx[f] = Double.NaN; gvy[f] = Double.NaN; }
                }
                int f = 0;
                for (int t = 0; t < T && m > 0; t++) {
                    long ms = t0 + t * TICK_MS;
                    while (f + 1 < m && l.gT.a[f + 1] <= ms) f++;
                    if (l.gT.a[f] > ms) continue;
                    if (f + 1 < m && l.gT.a[f + 1] - l.gT.a[f] <= 5000) {
                        double w = (double) (ms - l.gT.a[f]) / (l.gT.a[f + 1] - l.gT.a[f]);
                        X[i][t] = (float) (gx[f] + (gx[f + 1] - gx[f]) * w);
                        Y[i][t] = (float) (gy[f] + (gy[f + 1] - gy[f]) * w);
                        if (!Double.isNaN(gvx[f]) && !Double.isNaN(gvx[f + 1])) {
                            VX[i][t] = (float) (gvx[f] + (gvx[f + 1] - gvx[f]) * w);
                            VY[i][t] = (float) (gvy[f] + (gvy[f + 1] - gvy[f]) * w);
                        }
                    } else if (ms - l.gT.a[f] <= 1500) {
                        X[i][t] = (float) gx[f]; Y[i][t] = (float) gy[f];
                        if (!Double.isNaN(gvx[f])) { VX[i][t] = (float) gvx[f]; VY[i][t] = (float) gvy[f]; }
                    }
                }
                // 方位が無いときは位置の差から速度を出す（2秒幅）
                for (int t = 4; t < T - 4; t++) {
                    if (Float.isNaN(VX[i][t]) && !Float.isNaN(X[i][t - 4]) && !Float.isNaN(X[i][t + 4])) {
                        VX[i][t] = (float) ((X[i][t + 4] - X[i][t - 4]) / (8 * DT));
                        VY[i][t] = (float) ((Y[i][t + 4] - Y[i][t - 4]) / (8 * DT));
                    }
                }
            }
        } else {
            res.warnings.add("ゴールが登録されていないため、突破・押し戻し・攻勢の判定と走りの数値は出せません。マッチの検出とマッチアップは出せます");
        }
        final double pitchL = L;

        // ---- 加速度（0.25秒ごとの最大値） ----
        float[][] ACC = new float[n][T];
        for (int i = 0; i < n; i++) {
            Arrays.fill(ACC[i], Float.NaN);
            PlayerLog l = logs.get(i);
            for (int r = 0; r < l.aT.n; r++) {
                int t = (int) ((l.aT.a[r] - t0) / TICK_MS);
                if (t < 0 || t >= T) continue;
                float v = l.aMax.a[r];
                if (Float.isNaN(ACC[i][t]) || v > ACC[i][t]) ACC[i][t] = v;
            }
        }

        // ---- 攻撃方向と攻勢 ----
        final int halfTick = field != null && field.secondHalfStartMin > 0 ? (int) (field.secondHalfStartMin * 60 / DT) : Integer.MAX_VALUE;
        final int aBase = (field == null || field.aAttacksInFirstHalf == 2) ? 1 : -1;
        int[][] dirOf = new int[2][T];
        for (int t = 0; t < T; t++) {
            int d = t >= halfTick ? -aBase : aBase;
            dirOf[TEAM_A][t] = d; dirOf[TEAM_B][t] = -d;
        }
        byte[] phase = new byte[T];
        Arrays.fill(phase, (byte) -1);
        if (hasField && !field.noPhase) {
            double[] diff = new double[T]; boolean[] ok = new boolean[T];
            for (int t = 0; t < T; t++) {
                double[] s = new double[2]; int[] c = new int[2];
                for (int i = 0; i < n; i++) {
                    if (Float.isNaN(X[i][t])) continue;
                    double fwd = dirOf[team[i]][t] > 0 ? X[i][t] / pitchL : (pitchL - X[i][t]) / pitchL;
                    s[team[i]] += fwd; c[team[i]]++;
                }
                if (c[0] > 0 && c[1] > 0) { diff[t] = s[0] / c[0] - s[1] / c[1]; ok[t] = true; }
            }
            for (int t = 0; t < T; t++) {
                double sum = 0; int cnt = 0;
                for (int u = Math.max(0, t - 20); u <= Math.min(T - 1, t + 20); u++) if (ok[u]) { sum += diff[u]; cnt++; }
                if (cnt < 10) continue;
                double d = sum / cnt;
                if (d > 0.03) phase[t] = TEAM_A; else if (d < -0.03) phase[t] = TEAM_B;
            }
            for (int t = 0; t < T; t++) { if (phase[t] == TEAM_A) res.aAttackSec += DT; else if (phase[t] == TEAM_B) res.bAttackSec += DT; }
        }
        res.phase = phase;

        // ---- 相手チームの選手ペアごとの電波 → 推定距離 ----
        List<int[]> pairs = new ArrayList<>();
        int[][] pairId = new int[n][n];
        for (int[] row : pairId) Arrays.fill(row, -1);
        for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) if (team[i] != team[j]) {
            pairId[i][j] = pairId[j][i] = pairs.size(); pairs.add(new int[]{i, j});
        }
        final int P = pairs.size();
        float[][] dist = new float[P][T];   // まずは受信強度の合計、あとで推定距離に置き換える
        byte[][] cnt = new byte[P][T];
        for (int r = 0; r < n; r++) {
            PlayerLog l = logs.get(r);
            for (int q = 0; q < l.rT.n; q++) {
                Integer s = idxOf.get(l.rPeer.a[q]);
                if (s == null || s == r) continue;
                int pid = pairId[r][s];
                if (pid < 0) continue;
                int t = (int) ((l.rT.a[q] - t0) / TICK_MS);
                if (t < 0 || t >= T) continue;
                dist[pid][t] += l.rRssi.a[q];
                if (cnt[pid][t] < 120) cnt[pid][t]++;
            }
        }
        final int win = (int) Math.round(p.get("smoothN"));
        final double tx = p.get("txPower"), pathN = p.get("pathN");
        final double nearM = p.get("nearM"), midM = p.get("midM");
        float[] tmp = new float[T];
        for (int pid = 0; pid < P; pid++) {
            for (int t = 0; t < T; t++) tmp[t] = cnt[pid][t] > 0 ? dist[pid][t] / cnt[pid][t] : Float.NaN;
            for (int t = 0; t < T; t++) {
                double sum = 0; int c = 0;
                for (int u = Math.max(0, t - win + 1); u <= t; u++) if (!Float.isNaN(tmp[u])) { sum += tmp[u]; c++; }
                dist[pid][t] = c == 0 ? Float.POSITIVE_INFINITY : (float) Math.pow(10, (tx - sum / c) / (10 * pathN));
            }
        }
        cnt = null;

        // ---- マッチ検出 ----
        final int need = Math.max(1, (int) Math.ceil(p.get("matchSec") / DT - 1e-9));
        final int mergeTicks = (int) Math.round(p.get("mergeSec") / DT);
        List<List<int[]>> contacts = new ArrayList<>();
        List<MatchRec> matches = res.matches;
        for (int pid = 0; pid < P; pid++) {
            List<int[]> runs = new ArrayList<>();
            int s = -1;
            for (int t = 0; t <= T; t++) {
                boolean near = t < T && dist[pid][t] <= nearM;
                if (near && s < 0) s = t;
                if (!near && s >= 0) { if (t - s >= need) runs.add(new int[]{s, t - 1}); s = -1; }
            }
            contacts.add(runs);
            List<int[]> merged = new ArrayList<>();
            int[] cur = null;
            for (int[] r : runs) {
                if (cur != null && r[0] - cur[1] - 1 <= mergeTicks) cur[1] = r[1];
                else { if (cur != null) merged.add(cur); cur = new int[]{r[0], r[1]}; }
            }
            if (cur != null) merged.add(cur);
            // 攻勢が入れ替わったら別のマッチに分ける（マークでずっと近くにいる2人の対戦を、場面ごとに数えるため）
            for (int[] mg : merged) {
                int segStart = mg[0], curPh = -1, flip = 0;
                for (int t = mg[0]; t <= mg[1]; t++) {
                    int ph = phase[t];
                    if (ph < 0) continue;
                    if (curPh < 0) { curPh = ph; continue; }
                    if (ph != curPh) {
                        if (++flip >= 8) { // 2秒続いたら入れ替わりとみなす
                            int cut = t - flip;
                            if (cut - segStart + 1 >= need) matches.add(newMatch(pairs.get(pid), new int[]{segStart, cut}));
                            segStart = cut + 1; curPh = ph; flip = 0;
                        }
                    } else flip = 0;
                }
                if (mg[1] - segStart + 1 >= need) matches.add(newMatch(pairs.get(pid), new int[]{segStart, mg[1]}));
            }
        }
        matches.sort(Comparator.comparingDouble(m -> m.startSec));

        // ---- 攻める側・守る側と勝敗 ----
        final int sideMode = (int) Math.round(p.get("sideMode"));
        final double breakM = p.get("breakM"), marginM = p.get("marginM");
        final int shakeTicks = (int) Math.round(p.get("shakeSec") / DT);
        final double markSec = p.get("markSec"), initAcc = p.get("initAcc");
        for (MatchRec m : matches) {
            int s = (int) Math.round(m.startSec / DT), e = (int) Math.round(m.endSec / DT) - 1;
            int a = m.p1, b = m.p2;
            int atk = -1;
            int ph = majorityPhase(phase, s - 4, s + 4);
            Integer byPhase = ph >= 0 ? (team[a] == ph ? a : b) : null;
            Integer byMove = null;
            double fa = fwdVel(VX[a], dirOf[team[a]], s - 4, s + 4), fb = fwdVel(VX[b], dirOf[team[b]], s - 4, s + 4);
            if (!Double.isNaN(fa) && !Double.isNaN(fb) && Math.max(fa, fb) >= 0.3 && Math.abs(fa - fb) >= 0.2) byMove = fa > fb ? a : b;
            Integer byRole = role[a] != role[b] ? (role[a] == ROLE_ATTACKER ? a : b) : null;
            Integer[] order = sideMode == 0 ? new Integer[]{byPhase, byMove, byRole} : new Integer[]{byRole, byPhase, byMove};
            for (Integer c : order) if (c != null) { atk = c; break; }
            int pid = pairId[a][b];
            m.initiator = initiator(a, b, s, X, Y, VX, VY, ACC, initAcc);
            if (atk < 0) { m.neutral = true; m.outcome = Outcome.NEUTRAL; continue; }
            int def = atk == a ? b : a;
            m.atk = atk; m.def = def;
            m.atkOutside = role[atk] != ROLE_ATTACKER;
            m.defOutside = role[def] != ROLE_DEFENDER;
            // 2対1（アタッカーが同時に別の相手も引きつけた）
            for (int q = 0; q < n && !m.twoOnOne; q++) {
                if (q == def || team[q] == team[atk]) continue;
                int qp = pairId[atk][q];
                for (int[] r : contacts.get(qp)) {
                    int ov = Math.min(r[1], e) - Math.max(r[0], s) + 1;
                    if (ov >= need) { m.twoOnOne = true; break; }
                }
            }
            // 勝敗
            if (!hasField) { m.outcome = Outcome.UNDECIDED; continue; }
            double xa = avg(X[atk], e - 2, e), xd = avg(X[def], e - 2, e);
            if (Double.isNaN(xa) || Double.isNaN(xd)) { m.outcome = Outcome.UNDECIDED; continue; }
            int dA = dirOf[team[atk]][Math.min(T - 1, e)];
            double adv = (xa - xd) * dA;
            if (adv >= breakM) { m.outcome = Outcome.BREAK; continue; }
            int sepTick = -1;
            for (int t = e + 1; t <= Math.min(T - 1, e + shakeTicks); t++) if (dist[pid][t] > midM) { sepTick = t; break; }
            double fwdAfter = fwdVel(VX[atk], dirOf[team[atk]], e, sepTick > 0 ? sepTick : Math.min(T - 1, e + 4));
            if (sepTick > 0 && !Double.isNaN(fwdAfter) && fwdAfter > 0.3) { m.outcome = Outcome.SHAKE; continue; }
            // 押し戻し：攻勢が変わっていない（チームとしては攻め続けている）のに、アタッカーが下がった
            double fwdEnd = fwdVel(VX[atk], dirOf[team[atk]], e - 2, Math.min(T - 1, e + 4));
            int phEnd = majorityPhase(phase, e - 4, Math.min(T - 1, e + 8));
            boolean transition = phEnd >= 0 && phEnd != team[atk];
            if (!transition && !Double.isNaN(fwdEnd) && fwdEnd < -0.5) { m.outcome = Outcome.PUSH; continue; }
            if (m.durationSec() >= markSec && adv <= 0) { m.outcome = Outcome.MARK; continue; }
            m.outcome = Outcome.UNDECIDED;
        }

        // 受け渡し
        for (MatchRec m1 : matches) {
            if (m1.neutral) continue;
            for (MatchRec m2 : matches) {
                if (m2 == m1 || m2.neutral || m2.atk != m1.atk || m2.def == m1.def || team[m2.def] != team[m1.def]) continue;
                if (m2.startSec >= m1.endSec - 2 && m2.startSec <= m1.endSec + 3) { m1.handoverTo = m2.def; break; }
            }
        }

        // ---- 選手ごとの集計 ----
        for (int i = 0; i < n; i++) {
            PlayerLog l = logs.get(i);
            PlayerStat st = new PlayerStat();
            st.idx = i; st.team = l.team; st.number = l.number; st.role = l.role; st.label = l.label();
            double played = Math.max(1, (l.lastMs() - l.firstMs()) / 1000.0);
            st.playedMin = played / 60;
            st.rssiPerSec = l.rT.n / played;
            st.gpsPerSec = l.gT.n / played;
            if (l.rT.n == 0) res.warnings.add(st.label + "：他の選手の電波を1回も受信していません");
            if (hasField && l.gT.n == 0) res.warnings.add(st.label + "：GPSの記録がありません");
            res.players.add(st);
        }
        final double K = p.get("eloK");
        List<MatchRec> byEnd = new ArrayList<>(matches);
        byEnd.sort(Comparator.comparingDouble(m -> m.endSec));
        int[] h1w = new int[n], h1d = new int[n], h2w = new int[n], h2d = new int[n];
        List<List<Integer>> opps = new ArrayList<>();
        double[] apSum = new double[n]; int[] apCnt = new int[n];
        for (int i = 0; i < n; i++) opps.add(new ArrayList<>());
        double halfSec = halfTick == Integer.MAX_VALUE ? Double.MAX_VALUE : halfTick * DT;
        for (MatchRec m : byEnd) {
            res.outcomeCounts[m.outcome.ordinal()]++;
            if (m.twoOnOne) res.nTwoOnOne++;
            if (m.atkOutside || m.defOutside) res.nOutside++;
            int pid = pairId[m.p1][m.p2];
            double ap = approachSec(dist[pid], (int) Math.round(m.startSec / DT), midM);
            for (int who : new int[]{m.p1, m.p2}) {
                PlayerStat st = res.players.get(who);
                int other = who == m.p1 ? m.p2 : m.p1;
                st.matches++;
                opps.get(who).add(other);
                if (!Double.isNaN(ap)) { apSum[who] += ap; apCnt[who]++; }
                if (!m.outcome.decisive()) st.undecided++;
                if (m.neutral) continue;
                boolean isAtk = who == m.atk;
                boolean outside = m.isOutsideFor(who);
                boolean decisive = m.outcome.decisive();
                boolean won = decisive && (isAtk ? m.outcome.attackerWins : m.outcome.defenderWins());
                if (decisive) {
                    if (m.endSec < halfSec) { h1d[who]++; if (won) h1w[who]++; } else { h2d[who]++; if (won) h2w[who]++; }
                }
                if (isAtk && m.twoOnOne) st.attracts++;
                if (!isAtk && m.handoverTo >= 0) st.handovers++;
                if (!isAtk) for (MatchRec m1 : matches) if (m1.handoverTo == who && m1.atk == m.atk && m1 != m && Math.abs(m1.endSec - m.startSec) <= 3) { st.handovers++; break; }
                if (!outside) {
                    if (decisive) {
                        if (won) st.roleWins++; else st.roleLosses++;
                        double ro = res.players.get(other).rating;
                        double exp = 1.0 / (1 + Math.pow(10, (ro - st.rating) / 400.0));
                        st.rating += K * ((won ? 1 : 0) - exp);
                        if (won) {
                            if (m.outcome == Outcome.BREAK) st.breaks++; else if (m.outcome == Outcome.SHAKE) st.shakes++;
                            else if (m.outcome == Outcome.MARK) st.marks++; else if (m.outcome == Outcome.PUSH) st.pushes++;
                        }
                    }
                } else {
                    st.outsideMatches++;
                    if (m.initiator == who) st.outsideInitiated++;
                    if (decisive) { if (won) st.outsideWins++; else st.outsideLosses++; }
                }
            }
        }

        // ---- 走り・前進性（位置が分かるときだけ） ----
        int binTicks = Math.max(1, (int) Math.round(p.get("binMin") * 60 / DT));
        int nb = (T + binTicks - 1) / binTicks;
        for (int b = 0; b < nb; b++) {
            Bin bin = new Bin();
            bin.startMin = b * binTicks * DT / 60; bin.endMin = Math.min(T, (b + 1) * binTicks) * DT / 60;
            int a = 0, bb = 0, c = 0;
            for (int t = b * binTicks; t < Math.min(T, (b + 1) * binTicks); t++) { c++; if (phase[t] == TEAM_A) a++; else if (phase[t] == TEAM_B) bb++; }
            bin.aAttackShare = c == 0 ? 0 : (double) a / c; bin.bAttackShare = c == 0 ? 0 : (double) bb / c;
            res.bins.add(bin);
        }
        for (MatchRec m : matches) { int b = (int) (m.startSec / DT) / binTicks; if (b < nb) res.bins.get(b).matches++; }
        double sprintV = p.get("sprintKmh") / 3.6;
        if (hasField) {
            for (int i = 0; i < n; i++) {
                PlayerStat st = res.players.get(i);
                int run = 0; double runSp = 0, runFwd = 0; boolean wasBack = true;
                double maxSp = 0;
                double distToGoalPrev = Double.NaN;
                for (int t = 0; t < T; t++) {
                    if (Float.isNaN(X[i][t])) { run = 0; continue; }
                    int d = dirOf[team[i]][t];
                    if (!Float.isNaN(VX[i][t])) { // 距離は速度（ドップラー）から積算：位置の揺れで距離が増えないように
                        double v = Math.hypot(VX[i][t], VY[i][t]);
                        if (v < 12) { st.distanceM += v * DT; double fw = VX[i][t] * d; if (fw > 0) st.forwardM += fw * DT; }
                    }
                    if (t % 4 == 0) {
                        // 相手の最終ライン越え（ゴールキーパーを除くため、相手ゴールに2番目に近い選手をラインとする）
                        double myDist = d > 0 ? pitchL - X[i][t] : X[i][t];
                        double first = Double.MAX_VALUE, second = Double.MAX_VALUE; int cntOpp = 0;
                        for (int q = 0; q < n; q++) {
                            if (team[q] == team[i] || Float.isNaN(X[q][t])) continue;
                            double qd = d > 0 ? pitchL - X[q][t] : X[q][t];
                            cntOpp++;
                            if (qd < first) { second = first; first = qd; } else if (qd < second) second = qd;
                        }
                        if (cntOpp >= 3) {
                            if (!Double.isNaN(distToGoalPrev) && distToGoalPrev > second && myDist < second - 1) st.lineBreaks++;
                            distToGoalPrev = myDist;
                        }
                    }
                    double sp = Float.isNaN(VX[i][t]) ? Double.NaN : Math.hypot(VX[i][t], VY[i][t]);
                    if (!Double.isNaN(sp) && sp < 12) maxSp = Math.max(maxSp, sp);
                    if (!Double.isNaN(sp) && sp >= sprintV) {
                        run++; runSp += sp; runFwd += VX[i][t] * d;
                        if (run == 4) {
                            st.sprints++;
                            int b = t / binTicks;
                            if (b < nb) { if (team[i] == TEAM_A) res.bins.get(b).sprintsA++; else res.bins.get(b).sprintsB++; }
                        }
                    } else {
                        if (run >= 4 && runFwd / run >= 0.7 * runSp / run) st.forwardSprints++;
                        run = 0; runSp = 0; runFwd = 0;
                    }
                    double fwdFrac = d > 0 ? X[i][t] / pitchL : (pitchL - X[i][t]) / pitchL;
                    if (fwdFrac < 0.6) wasBack = true;
                    if (wasBack && fwdFrac >= 2.0 / 3) {
                        wasBack = false; st.entries++;
                        int b = t / binTicks;
                        if (b < nb) { if (team[i] == TEAM_A) res.bins.get(b).entriesA++; else res.bins.get(b).entriesB++; }
                    }
                }
                st.maxSpeedKmh = maxSp * 3.6;
            }
        }

        // ---- ＋α・参考数値・マッチアップ ----
        final double partPts = p.get("partPts"), winPts = p.get("winPts");
        for (int i = 0; i < n; i++) {
            PlayerStat st = res.players.get(i);
            double playedSec = st.playedMin * 60;
            double phaseSec = st.role == ROLE_ATTACKER ? (team[i] == TEAM_A ? res.bAttackSec : res.aAttackSec)
                    : (team[i] == TEAM_A ? res.aAttackSec : res.bAttackSec);
            if (phaseSec < 60) phaseSec = playedSec / 2;
            st.outsideRatePer10 = st.outsideInitiated / (phaseSec / 600.0);
            st.partPts = st.outsideRatePer10 * partPts;
            st.winPts = st.outsideWins * winPts;
            st.alphaIsReference = st.outsideMatches < 3;
            st.total = st.rating + st.partPts + st.winPts;
            st.matchesPer10 = st.matches / Math.max(0.1, st.playedMin / 10);
            st.approachSec = apCnt[i] == 0 ? Double.NaN : apSum[i] / apCnt[i];
            if (h1d[i] > 0) st.half1WinRate = (double) h1w[i] / h1d[i];
            if (h2d[i] > 0) st.half2WinRate = (double) h2w[i] / h2d[i];
            double os = 0; for (int o : opps.get(i)) os += res.players.get(o).rating;
            st.oppStrength = opps.get(i).isEmpty() ? Double.NaN : os / opps.get(i).size();
            double[] secBy = new double[n]; int[] cntBy = new int[n];
            for (MatchRec m : matches) if (m.p1 == i || m.p2 == i) { int o = m.p1 == i ? m.p2 : m.p1; secBy[o] += m.durationSec(); cntBy[o]++; }
            for (int o = 0; o < n; o++) {
                if (secBy[o] <= 0) continue;
                if (st.mainOpp < 0 || secBy[o] > st.mainSec) { st.secondOpp = st.mainOpp; st.secondSec = st.mainSec; st.mainOpp = o; st.mainSec = secBy[o]; st.mainCount = cntBy[o]; }
                else if (st.secondOpp < 0 || secBy[o] > st.secondSec) { st.secondOpp = o; st.secondSec = secBy[o]; }
            }
            st.mainIsMultiple = st.secondOpp >= 0 && st.secondSec >= 0.8 * st.mainSec;
        }
        return res;
    }

    private static MatchRec newMatch(int[] pair, int[] run) {
        MatchRec m = new MatchRec();
        m.p1 = pair[0]; m.p2 = pair[1];
        m.startSec = run[0] * DT; m.endSec = (run[1] + 1) * DT;
        return m;
    }

    private static int majorityPhase(byte[] ph, int from, int to) {
        int a = 0, b = 0;
        for (int t = Math.max(0, from); t <= Math.min(ph.length - 1, to); t++) { if (ph[t] == TEAM_A) a++; else if (ph[t] == TEAM_B) b++; }
        if (a == 0 && b == 0) return -1;
        return a >= b ? TEAM_A : TEAM_B;
    }

    /** 相手ゴール方向の速度の平均（m/s）。 */
    private static double fwdVel(float[] vx, int[] dir, int from, int to) {
        double s = 0; int c = 0;
        for (int t = Math.max(0, from); t <= Math.min(vx.length - 1, to); t++) if (!Float.isNaN(vx[t])) { s += vx[t] * dir[t]; c++; }
        return c == 0 ? Double.NaN : s / c;
    }

    private static double avg(float[] x, int from, int to) {
        double s = 0; int c = 0;
        for (int t = Math.max(0, from); t <= Math.min(x.length - 1, to); t++) if (!Float.isNaN(x[t])) { s += x[t]; c++; }
        return c == 0 ? Double.NaN : s / c;
    }

    /** マッチ直前2秒で「自分から寄せた」選手。 */
    private static int initiator(int a, int b, int s, float[][] X, float[][] Y, float[][] VX, float[][] VY, float[][] ACC, double initAcc) {
        double[] ap = new double[2], acc = new double[2];
        int[] who = {a, b};
        for (int k = 0; k < 2; k++) {
            int i = who[k], o = who[1 - k];
            double sum = 0; int c = 0; double mx = Double.NaN;
            for (int t = Math.max(0, s - 8); t <= Math.min(X[i].length - 1, s); t++) {
                if (!Float.isNaN(ACC[i][t])) mx = Double.isNaN(mx) ? ACC[i][t] : Math.max(mx, ACC[i][t]);
                if (Float.isNaN(X[i][t]) || Float.isNaN(X[o][t]) || Float.isNaN(VX[i][t])) continue;
                double dx = X[o][t] - X[i][t], dy = Y[o][t] - Y[i][t], d = Math.hypot(dx, dy);
                if (d < 0.3) continue;
                sum += (VX[i][t] * dx + VY[i][t] * dy) / d; c++;
            }
            ap[k] = c == 0 ? Double.NaN : sum / c;
            acc[k] = mx;
        }
        boolean[] ok = new boolean[2];
        for (int k = 0; k < 2; k++) ok[k] = !Double.isNaN(acc[k]) && acc[k] >= initAcc && (Double.isNaN(ap[k]) || ap[k] >= 0.5);
        if (ok[0] && ok[1]) {
            if (!Double.isNaN(ap[0]) && !Double.isNaN(ap[1])) return ap[0] >= ap[1] ? a : b;
            return acc[0] >= acc[1] ? a : b;
        }
        if (ok[0]) return a;
        if (ok[1]) return b;
        return -1;
    }

    /** 「中間」に入ってから「近い」になるまでの秒数（寄せの速さ）。 */
    private static double approachSec(float[] dist, int s, double midM) {
        int lo = Math.max(0, s - 40);
        int farTick = -1;
        for (int t = s - 1; t >= lo; t--) if (dist[t] > midM) { farTick = t; break; }
        if (farTick < 0) return Double.NaN;
        return (s - farTick - 1) * DT;
    }

    /** 試合時間を「分:秒」に。 */
    public static String clock(double sec) {
        int s = (int) Math.round(sec);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    public static List<PlayerStat> sortedByTotal(Result r) {
        List<PlayerStat> l = new ArrayList<>(r.players);
        Collections.sort(l, (x, y) -> Double.compare(y.total, x.total));
        return l;
    }
}
