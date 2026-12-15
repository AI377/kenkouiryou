package app.matchup.soccer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.matchup.soccer.analysis.Engine;
import app.matchup.soccer.analysis.Model;
import app.matchup.soccer.analysis.Model.MatchRec;
import app.matchup.soccer.analysis.Model.Outcome;
import app.matchup.soccer.analysis.Model.PlayerStat;
import app.matchup.soccer.analysis.Model.Result;
import app.matchup.soccer.analysis.Params;

/** 結果画面：サマリー／マッチ一覧／マッチアップ／選手カード。 */
public class ResultsActivity extends Activity {
    private static final String[] TABS = {"サマリー", "マッチ一覧", "マッチアップ", "選手カード"};
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout tabRow, content;
    private ScrollView scroll;
    private int tab = 0, matchFilter = 0, cardFilter = 0;
    private Result res;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("結果");
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        tabRow = Ui.row(this);
        tabRow.setBackgroundColor(Ui.PITCH);
        tabRow.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        root.addView(tabRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll = new ScrollView(this);
        content = Ui.column(this);
        int pad = Ui.dp(this, 16);
        content.setPadding(pad, pad / 2, pad, Ui.dp(this, 32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        buildTabs();
    }

    @Override protected void onResume() {
        super.onResume();
        Object cached = Store.cachedResult();
        if (cached instanceof Result) { res = (Result) cached; render(); return; }
        content.removeAllViews();
        content.addView(Ui.gap(this, 24));
        if (Store.logs() == null || Store.logs().size() < 2) {
            content.addView(Ui.body(this, "データがありません。監督モードでデータを取り込むか、デモ試合を読み込んでください。"));
            return;
        }
        content.addView(Ui.body(this, "計算しています…"));
        bg.execute(() -> {
            Params params = Store.loadParams(this);
            if (Store.isVirtual()) params.set("sideMode", 1); // 仮想実験：攻守は事前の役割どおり
            app.matchup.soccer.analysis.Model.Field field = Store.fieldFor(this);
            if (Store.isVirtual()) field.noPhase = true; // 1対1の実験ではチームの攻勢を推定しない
            Result r = Engine.run(Store.logs(), field, params);
            Store.cacheResult(r);
            ui.post(() -> { res = r; render(); });
        });
    }

    @Override protected void onDestroy() { super.onDestroy(); bg.shutdown(); }

    private void buildTabs() {
        tabRow.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, TABS[i], 14, i == tab ? Ui.PITCH : Color.WHITE, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(this, 40));
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(this, 10));
            g.setColor(i == tab ? Color.WHITE : 0x00000000);
            t.setBackground(g);
            t.setOnClickListener(v -> { tab = idx; buildTabs(); render(); scroll.scrollTo(0, 0); });
            tabRow.addView(t, Ui.weight(1));
        }
    }

    private void render() {
        if (res == null) return;
        content.removeAllViews();
        switch (tab) {
            case 0: summary(); break;
            case 1: matchList(); break;
            case 2: matchups(); break;
            default: cards(); break;
        }
    }

    private String label(int idx) { return idx < 0 ? "—" : res.players.get(idx).label; }

    // ================= サマリー =================
    private void summary() {
        Params p = Store.loadParams(this);
        LinearLayout head = Ui.column(this);
        head.addView(Ui.title(this, "試合のまとめ"));
        if (Store.isVirtual()) head.addView(Ui.text(this, "仮想の相手との実験（あなたの本物の動き＋仮想選手）。攻守は事前の役割どおりに決めています。", 13, Ui.TEAM_B, true));
        head.addView(Ui.small(this, (Store.isDemo() ? "デモ試合（サンプルデータ）" : "試合コード " + res.matchCode)
                + "　・　マッチ成立 " + Params.format(Params.spec("matchSec"), p.get("matchSec"))
                + "・「近い」" + Params.format(Params.spec("nearM"), p.get("nearM"))
                + "・攻守は" + Params.format(Params.spec("sideMode"), Store.isVirtual() ? 1 : p.get("sideMode"))));
        content.addView(head);
        content.addView(Ui.button(this, "判定ルールを変える", false, v -> startActivity(new Intent(this, SettingsActivity.class))));

        int n = res.matches.size();
        int undecided = res.outcomeCounts[Outcome.UNDECIDED.ordinal()] + res.outcomeCounts[Outcome.NEUTRAL.ordinal()];
        LinearLayout c = Ui.card(this);
        LinearLayout r1 = Ui.row(this);
        r1.addView(Ui.stat(this, "試合時間", Engine.clock(res.durationSec), Ui.INK), Ui.weight(1));
        r1.addView(Ui.stat(this, "マッチ数", String.valueOf(n), Ui.PITCH), Ui.weight(1));
        r1.addView(Ui.stat(this, "役割外マッチ", String.valueOf(res.nOutside), Ui.INK), Ui.weight(1));
        c.addView(r1);
        LinearLayout r2 = Ui.row(this);
        r2.addView(Ui.stat(this, "2対1", String.valueOf(res.nTwoOnOne), Ui.INK), Ui.weight(1));
        r2.addView(Ui.stat(this, "判定不能の割合", n == 0 ? "—" : Ui.pct((double) undecided / n), undecided > n * 0.4 ? Ui.LOSE : Ui.INK), Ui.weight(1));
        r2.addView(Ui.stat(this, "選手", res.players.size() + "人", Ui.INK), Ui.weight(1));
        c.addView(r2);
        content.addView(c);

        LinearLayout oc = Ui.card(this);
        oc.addView(Ui.h2(this, "マッチの結果"));
        int atkW = res.outcomeCounts[Outcome.BREAK.ordinal()] + res.outcomeCounts[Outcome.SHAKE.ordinal()];
        int defW = res.outcomeCounts[Outcome.MARK.ordinal()] + res.outcomeCounts[Outcome.PUSH.ordinal()];
        oc.addView(shareBar("攻める側の勝ち " + atkW, atkW, "守る側の勝ち " + defW, defW, "判定なし " + undecided, undecided));
        StringBuilder sb = new StringBuilder();
        for (Outcome o : Outcome.values()) sb.append(o.jp).append(' ').append(res.outcomeCounts[o.ordinal()]).append("　");
        oc.addView(Ui.small(this, sb.toString().trim()));
        content.addView(oc);

        LinearLayout tc = Ui.card(this);
        tc.addView(Ui.h2(this, "試合の流れ"));
        double tot = res.aAttackSec + res.bAttackSec;
        if (tot > 0) tc.addView(Ui.body(this, String.format(Locale.ROOT, "攻勢の時間　チームA %s ・ チームB %s", Engine.clock(res.aAttackSec), Engine.clock(res.bAttackSec))));
        TimelineView tl = new TimelineView(this);
        tl.setBins(res.bins);
        tc.addView(tl);
        StringBuilder bins = new StringBuilder();
        for (Model.Bin b : res.bins) bins.append(String.format(Locale.ROOT, "%.0f〜%.0f分：スプリント A%d・B%d、相手陣の奥への侵入 A%d・B%d%n", b.startMin, b.endMin, b.sprintsA, b.sprintsB, b.entriesA, b.entriesB));
        tc.addView(Ui.small(this, bins.toString().trim()));
        tc.addView(Ui.small(this, "攻勢＝両チームの位置から推定した「押し込んでいる側」。ボールの保持ではありません。"));
        content.addView(tc);

        if (!res.warnings.isEmpty()) {
            LinearLayout wc = Ui.card(this);
            wc.addView(Ui.h2(this, "注意"));
            for (String w : res.warnings) wc.addView(Ui.text(this, "・" + w, 14, Ui.LOSE, false));
            content.addView(wc);
        }

        LinearLayout dq = Ui.card(this);
        dq.addView(Ui.h2(this, "データの品質"));
        dq.addView(Ui.small(this, "受信＝他の選手の電波を1秒に何件記録できたか。GPS＝1秒に何回位置が取れたか（1.0が理想）。"));
        for (PlayerStat s : res.players) {
            LinearLayout r = Ui.row(this);
            r.addView(Ui.badge(this, s.label, Ui.teamColor(s.team)));
            boolean weak = s.rssiPerSec < 4 || s.gpsPerSec < 0.7;
            TextView t = Ui.text(this, String.format(Locale.ROOT, "　受信 %.1f件/秒　GPS %.2f回/秒　%.0f分", s.rssiPerSec, s.gpsPerSec, s.playedMin), 13, weak ? Ui.LOSE : Ui.INK, false);
            r.addView(t);
            r.setPadding(0, Ui.dp(this, 4), 0, 0);
            dq.addView(r);
        }
        content.addView(dq);
    }

    /** 3色の割合バー＋凡例。 */
    private View shareBar(String la, int a, String lb, int b, String lc, int cN) {
        LinearLayout box = Ui.column(this);
        LinearLayout bar = Ui.row(this);
        int tot = Math.max(1, a + b + cN);
        int[] vals = {a, b, cN}; int[] cols = {Ui.TEAM_A, Ui.TEAM_B, Ui.NEUTRAL};
        for (int i = 0; i < 3; i++) {
            if (vals[i] == 0) continue;
            View v = new View(this); v.setBackgroundColor(cols[i]);
            bar.addView(v, new LinearLayout.LayoutParams(0, Ui.dp(this, 18), (float) vals[i] / tot));
        }
        box.addView(bar);
        LinearLayout leg = Ui.row(this);
        leg.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        String[] ls = {la, lb, lc};
        for (int i = 0; i < 3; i++) { TextView t = Ui.text(this, "■ " + ls[i] + "　", 13, cols[i], true); leg.addView(t); }
        box.addView(leg);
        return box;
    }

    // ================= マッチ一覧 =================
    private void matchList() {
        content.addView(Ui.title(this, "マッチ一覧"));
        content.addView(filterRow(new String[]{"すべて", "1対1", "2対1", "役割外", "判定あり"}, matchFilter, i -> { matchFilter = i; render(); }));
        List<MatchRec> list = new ArrayList<>();
        for (MatchRec m : res.matches) {
            boolean ok;
            switch (matchFilter) {
                case 1: ok = !m.neutral && !m.twoOnOne; break;
                case 2: ok = m.twoOnOne; break;
                case 3: ok = m.atkOutside || m.defOutside; break;
                case 4: ok = m.outcome.decisive(); break;
                default: ok = true;
            }
            if (ok) list.add(m);
        }
        content.addView(Ui.small(this, list.size() + "件" + (list.size() > 400 ? "（最初の400件を表示）" : "")));
        LinearLayout c = Ui.card(this);
        int shown = 0;
        for (MatchRec m : list) {
            if (shown++ >= 400) break;
            LinearLayout row = Ui.column(this);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            LinearLayout top = Ui.row(this);
            top.addView(Ui.text(this, Engine.clock(m.startSec) + "  ", 14, Ui.MUTED, false));
            if (m.neutral) {
                top.addView(Ui.badge(this, label(m.p1), Ui.teamColor(res.players.get(m.p1).team)));
                top.addView(Ui.text(this, " と ", 14, Ui.INK, false));
                top.addView(Ui.badge(this, label(m.p2), Ui.teamColor(res.players.get(m.p2).team)));
            } else {
                top.addView(Ui.badge(this, label(m.atk) + " 攻", Ui.teamColor(res.players.get(m.atk).team)));
                top.addView(Ui.text(this, " 対 ", 14, Ui.INK, false));
                top.addView(Ui.badge(this, label(m.def) + " 守", Ui.teamColor(res.players.get(m.def).team)));
            }
            row.addView(top);
            String winner = "";
            if (m.outcome.decisive()) winner = "→ " + (m.outcome.attackerWins ? label(m.atk) : label(m.def)) + " の勝ち";
            List<String> tags = new ArrayList<>();
            tags.add(String.format(Locale.ROOT, "%.1f秒", m.durationSec()));
            tags.add(m.twoOnOne ? "2対1" : "1対1");
            if (m.atkOutside) tags.add(label(m.atk) + "は役割外");
            if (m.defOutside) tags.add(label(m.def) + "は役割外");
            if (m.initiator >= 0) tags.add("寄せた：" + label(m.initiator));
            if (m.handoverTo >= 0) tags.add("受け渡し→" + label(m.handoverTo));
            int col = m.outcome.decisive() ? (m.outcome.attackerWins ? Ui.teamColor(res.players.get(m.atk).team) : Ui.teamColor(res.players.get(m.def).team)) : Ui.NEUTRAL;
            row.addView(Ui.text(this, m.outcome.jp + "　" + winner, 15, col, true));
            row.addView(Ui.small(this, String.join("・", tags)));
            c.addView(row);
            View line = new View(this); line.setBackgroundColor(Ui.LINE);
            c.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        content.addView(c);
    }

    // ================= マッチアップ =================
    private void matchups() {
        content.addView(Ui.title(this, "マッチアップ表"));
        content.addView(Ui.small(this, "選手ごとに、試合中いちばん長く近くにいた相手（主なマッチアップ）。2番目との差が小さいときは「複数」と表示します。"));
        for (int team = 0; team < 2; team++) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.h2(this, "チーム" + Model.teamName(team)));
            for (PlayerStat s : res.players) {
                if (s.team != team) continue;
                LinearLayout row = Ui.column(this);
                row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                LinearLayout top = Ui.row(this);
                top.addView(Ui.badge(this, s.label, Ui.teamColor(s.team)));
                top.addView(Ui.text(this, "  " + Model.roleName(s.role) + "  →  ", 14, Ui.MUTED, false));
                if (s.mainOpp >= 0) {
                    PlayerStat o = res.players.get(s.mainOpp);
                    top.addView(Ui.badge(this, o.label, Ui.teamColor(o.team)));
                    top.addView(Ui.text(this, "  " + Model.roleName(o.role), 14, Ui.MUTED, false));
                } else top.addView(Ui.text(this, "マッチなし", 14, Ui.MUTED, false));
                row.addView(top);
                if (s.mainOpp >= 0) {
                    String detail = String.format(Locale.ROOT, "近くにいた時間 %.0f秒・%d回", s.mainSec, s.mainCount);
                    if (s.secondOpp >= 0) detail += String.format(Locale.ROOT, "　／ 2番目 %s（%.0f秒）", label(s.secondOpp), s.secondSec);
                    if (s.mainIsMultiple) detail += "　※複数の相手と同じくらい";
                    row.addView(Ui.small(this, detail));
                }
                c.addView(row);
            }
            content.addView(c);
        }
    }

    // ================= 選手カード =================
    private void cards() {
        content.addView(Ui.title(this, "選手カード"));
        content.addView(Ui.small(this, "合計＝役割スコア（対人レーティング）＋参加点＋勝利点。参加点と勝利点は、本来の役割と逆の側でマッチした場面（アタッカーの守備、ディフェンダーの攻撃参加）の評価です。"));
        content.addView(filterRow(new String[]{"全員", "チームA", "チームB", "アタッカー", "ディフェンダー"}, cardFilter, i -> { cardFilter = i; render(); }));

        // ポジション別の平均
        LinearLayout avg = Ui.card(this);
        avg.addView(Ui.h2(this, "役割ごとの平均（合計点）"));
        for (int team = 0; team < 2; team++) {
            LinearLayout r = Ui.row(this);
            r.addView(Ui.badge(this, "チーム" + Model.teamName(team), Ui.teamColor(team)));
            for (int role = 0; role < 2; role++) {
                double s = 0; int c = 0;
                for (PlayerStat p : res.players) if (p.team == team && p.role == role) { s += p.total; c++; }
                r.addView(Ui.text(this, "　" + Model.roleName(role) + " " + (c == 0 ? "—" : Math.round(s / c)), 14, Ui.INK, false));
            }
            r.setPadding(0, Ui.dp(this, 4), 0, 0);
            avg.addView(r);
        }
        content.addView(avg);

        for (PlayerStat s : Engine.sortedByTotal(res)) {
            if (cardFilter == 1 && s.team != 0 || cardFilter == 2 && s.team != 1) continue;
            if (cardFilter == 3 && s.role != 0 || cardFilter == 4 && s.role != 1) continue;
            content.addView(card(s));
        }
    }

    private View card(PlayerStat s) {
        LinearLayout c = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.badge(this, s.label, Ui.teamColor(s.team)));
        head.addView(Ui.text(this, "  " + Model.roleName(s.role), 15, Ui.INK, true), Ui.weight(1));
        LinearLayout tot = Ui.column(this);
        tot.setGravity(Gravity.END);
        tot.addView(Ui.text(this, String.valueOf(Math.round(s.total)), 28, Ui.PITCH, true));
        tot.addView(Ui.small(this, "合計"));
        head.addView(tot);
        c.addView(head);

        LinearLayout r = Ui.row(this);
        r.addView(Ui.stat(this, "役割スコア", String.valueOf(Math.round(s.rating)), Ui.INK), Ui.weight(1));
        r.addView(Ui.stat(this, "＋参加点", "+" + Math.round(s.partPts), Ui.INK), Ui.weight(1));
        r.addView(Ui.stat(this, s.alphaIsReference ? "＋勝利点（参考値）" : "＋勝利点", "+" + Math.round(s.winPts), s.alphaIsReference ? Ui.MUTED : Ui.INK), Ui.weight(1));
        c.addView(r);

        String roleLine = String.format(Locale.ROOT, "役割どおりのマッチ：%d勝%d敗（勝率 %s）", s.roleWins, s.roleLosses, Ui.pct(s.roleWinRate()));
        String detail = s.role == Model.ROLE_ATTACKER
                ? String.format(Locale.ROOT, "突破 %d・振り切り %d・2対1で引きつけ %d", s.breaks, s.shakes, s.attracts)
                : String.format(Locale.ROOT, "マーク維持 %d・押し戻し %d・受け渡し %d", s.marks, s.pushes, s.handovers);
        c.addView(Ui.body(this, roleLine));
        c.addView(Ui.small(this, detail));
        String outLine = String.format(Locale.ROOT, "%s：%d回（自分から寄せた %d回＝10分あたり %.1f回）・%d勝%d敗",
                s.role == Model.ROLE_ATTACKER ? "守備に回ったマッチ（役割外）" : "攻撃に出たマッチ（役割外）",
                s.outsideMatches, s.outsideInitiated, s.outsideRatePer10, s.outsideWins, s.outsideLosses);
        c.addView(Ui.gap(this, 6));
        c.addView(Ui.body(this, outLine));

        c.addView(Ui.gap(this, 8));
        c.addView(Ui.text(this, "参考数値", 13, Ui.MUTED, true));
        String[][] ref = {
                {"マッチ（10分あたり）", Ui.num(s.matchesPer10, 1)},
                {"対戦相手の強さ", Ui.num(s.oppStrength, 0)},
                {"寄せの速さ（中間→近い）", Double.isNaN(s.approachSec) ? "—" : Ui.num(s.approachSec, 1) + "秒"},
                {"勝率 前半／後半", Ui.pct(s.half1WinRate) + "／" + Ui.pct(s.half2WinRate)},
                {"スプリント（前向き）", s.sprints + "（" + s.forwardSprints + "）"},
                {"最高速度", Ui.num(s.maxSpeedKmh, 1) + " km/h"},
                {"走行距離／前進距離", Math.round(s.distanceM) + "／" + Math.round(s.forwardM) + " m"},
                {"最終ライン越え／敵陣奥への侵入", s.lineBreaks + "／" + s.entries},
                {"判定不能の割合", Ui.pct(s.undecidedRate())},
        };
        for (String[] kv : ref) {
            LinearLayout row = Ui.row(this);
            row.addView(Ui.text(this, kv[0], 13, Ui.MUTED, false), Ui.weight(1));
            row.addView(Ui.text(this, kv[1], 14, Ui.INK, true));
            row.setPadding(0, Ui.dp(this, 2), 0, 0);
            c.addView(row);
        }
        return c;
    }

    // ================= 共通 =================
    interface OnPick { void pick(int i); }

    private View filterRow(String[] labels, int selected, OnPick pick) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, labels[i], 14, i == selected ? Color.WHITE : Ui.PITCH, true);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(this, 18));
            g.setColor(i == selected ? Ui.PITCH : Color.WHITE);
            g.setStroke(Ui.dp(this, 1), Ui.PITCH);
            t.setBackground(g);
            t.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
            t.setOnClickListener(v -> pick.pick(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(this, 8);
            r.addView(t, lp);
        }
        hs.addView(r);
        return hs;
    }
}
