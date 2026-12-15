package app.matchup.soccer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import app.matchup.soccer.analysis.Params;

/** 判定ルールの調整画面（マッチ成立の秒数など）。 */
public class SettingsActivity extends Activity {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("判定ルール");
        build();
    }

    private void build() {
        LinearLayout p = Ui.page(this);
        p.addView(Ui.title(this, "判定ルールの調整"));
        p.addView(Ui.small(this, "値を変えると、結果画面を開いたときに新しいルールで計算し直します。紅白戦の映像と見比べて、いちばん合う値を探してください。"));
        Params params = Store.loadParams(this);
        String group = null;
        LinearLayout card = null;
        for (Params.Spec s : Params.SPECS) {
            if (!s.group.equals(group)) {
                group = s.group;
                card = Ui.card(this);
                card.addView(Ui.h2(this, group));
                p.addView(card);
            }
            card.addView(item(s, params.get(s.key)));
        }
        p.addView(Ui.button(this, "すべて初期値に戻す", false, v ->
                new AlertDialog.Builder(this).setMessage("判定ルールをすべて初期値に戻しますか？")
                        .setPositiveButton("戻す", (d, w) -> { Store.resetParams(this); build(); })
                        .setNegativeButton("やめる", null).show()));
    }

    private LinearLayout item(Params.Spec s, double value) {
        LinearLayout box = Ui.column(this);
        box.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        LinearLayout head = Ui.row(this);
        TextView label = Ui.text(this, s.label, 15, Ui.INK, true);
        head.addView(label, Ui.weight(1));
        TextView val = Ui.text(this, Params.format(s, value), 17, Ui.PITCH, true);
        head.addView(val);
        box.addView(head);
        if (s.choices != null) {
            RadioGroup g = Ui.choices(this, s.choices, (int) Math.round(value));
            g.setOnCheckedChangeListener((grp, id) -> {
                int idx = Ui.checkedIndex(grp);
                Store.saveParam(this, s.key, idx);
                val.setText(Params.format(s, idx));
            });
            box.addView(g);
        } else {
            SeekBar bar = new SeekBar(this);
            final int steps = (int) Math.round((s.max - s.min) / s.step);
            bar.setMax(steps);
            bar.setProgress((int) Math.round((value - s.min) / s.step));
            bar.setMinimumHeight(Ui.dp(this, 40));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int pr, boolean fromUser) { val.setText(Params.format(s, s.min + pr * s.step)); }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) { Store.saveParam(SettingsActivity.this, s.key, s.min + sb.getProgress() * s.step); }
            });
            box.addView(bar);
        }
        box.addView(Ui.small(this, s.help + (s.choices == null ? "（初期値 " + Params.format(s, s.def) + "）" : "")));
        return box;
    }
}
