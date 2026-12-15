package app.matchup.soccer;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

/** 画面部品をコードで作るための小さな道具箱（XMLレイアウトを使わない）。 */
final class Ui {
    private Ui() {}

    static final int BG = 0xFFF3F5F9, CARD = 0xFFFFFFFF, INK = 0xFF111827, MUTED = 0xFF5B6475, LINE = 0xFFDDE2EA;
    static final int PITCH = 0xFF0E6B3A, PITCH_DARK = 0xFF0A4F2B;
    static final int TEAM_A = 0xFF1F5EFF, TEAM_B = 0xFFE8590C;
    static final int WIN = 0xFF0F8A4C, LOSE = 0xFFC62828, NEUTRAL = 0xFF8A94A6;

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static int teamColor(int team) { return team == 0 ? TEAM_A : TEAM_B; }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** 画面全体：スクロールできる縦並び。返り値は中身を入れる LinearLayout。 */
    static LinearLayout page(android.app.Activity a) {
        ScrollView sv = new ScrollView(a);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        LinearLayout col = column(a);
        int pad = dp(a, 16);
        col.setPadding(pad, pad, pad, dp(a, 32));
        sv.addView(col, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        a.setContentView(sv);
        return col;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD); g.setCornerRadius(dp(c, 14)); g.setStroke(dp(c, 1), LINE);
        l.setBackground(g);
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 12);
        l.setLayoutParams(lp);
        return l;
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView title(Context c, String s) { TextView t = text(c, s, 26, INK, true); t.setPadding(0, 0, 0, dp(c, 4)); return t; }
    static TextView h2(Context c, String s) { TextView t = text(c, s, 18, INK, true); t.setPadding(0, 0, 0, dp(c, 6)); return t; }
    static TextView body(Context c, CharSequence s) { return text(c, s, 15, INK, false); }
    static TextView small(Context c, CharSequence s) { return text(c, s, 13, MUTED, false); }

    static Button button(Context c, String label, boolean primary, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setMinHeight(dp(c, 48));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 12));
        if (primary) { g.setColor(PITCH); b.setTextColor(Color.WHITE); }
        else { g.setColor(CARD); g.setStroke(dp(c, 1), PITCH); b.setTextColor(PITCH); }
        b.setBackground(g);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    static EditText input(Context c, String hint, boolean numberOnly, boolean decimal) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setSingleLine(true);
        if (numberOnly) e.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED : 0));
        return e;
    }

    /** 横並びの選択ボタン。checked はインデックス。 */
    static RadioGroup choices(Context c, String[] labels, int checked) {
        RadioGroup g = new RadioGroup(c);
        g.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            RadioButton r = new RadioButton(c);
            r.setId(View.generateViewId());
            r.setText(labels[i]);
            r.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            r.setPadding(0, 0, dp(c, 16), 0);
            r.setMinHeight(dp(c, 44));
            g.addView(r);
            if (i == checked) g.check(r.getId());
        }
        return g;
    }

    static int checkedIndex(RadioGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).getId() == g.getCheckedRadioButtonId()) return i;
        return -1;
    }

    /** 小さな色付きラベル（チーム名など）。 */
    static TextView badge(Context c, String s, int color) {
        TextView t = text(c, s, 13, Color.WHITE, true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(c, 8));
        t.setBackground(g);
        t.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        return t;
    }

    static View gap(Context c, int dpH) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dpH)));
        return v;
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    /** 大きな数字＋小さな見出し（統計の1マス）。 */
    static LinearLayout stat(Context c, String label, String value, int color) {
        LinearLayout l = column(c);
        l.addView(text(c, value, 22, color, true));
        l.addView(small(c, label));
        l.setPadding(0, dp(c, 4), dp(c, 8), dp(c, 4));
        return l;
    }

    static String pct(double v) { return Double.isNaN(v) ? "—" : Math.round(v * 100) + "%"; }
    static String num(double v, int digits) {
        if (Double.isNaN(v)) return "—";
        return digits == 0 ? String.valueOf(Math.round(v)) : String.format(java.util.Locale.ROOT, "%." + digits + "f", v);
    }
}
