package app.matchup.soccer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;

/** 最初の画面：選手モードか監督モードを選ぶ。 */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("マッチアップ分析");
        LinearLayout p = Ui.page(this);

        p.addView(Ui.title(this, "マッチアップ分析"));
        p.addView(Ui.small(this, "選手どうしの「近さ」から、誰と誰が競り合い、どちらが勝ったかを記録します。"));

        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.badge(this, "選手", Ui.PITCH));
        c1.addView(Ui.gap(this, 8));
        c1.addView(Ui.h2(this, "試合を記録する"));
        c1.addView(Ui.small(this, "試合に出る選手が使います。チーム・背番号・役割を選んで記録を始め、終わったらデータを監督に送ります。"));
        c1.addView(Ui.button(this, "選手モード", true, v -> startActivity(new Intent(this, PlayerActivity.class))));
        p.addView(c1);

        LinearLayout c2 = Ui.card(this);
        c2.addView(Ui.badge(this, "監督・分析担当", Ui.PITCH_DARK));
        c2.addView(Ui.gap(this, 8));
        c2.addView(Ui.h2(this, "データを集めて解析する"));
        c2.addView(Ui.small(this, "ゴールの位置を登録し、選手から届いた記録ファイルを取り込んで、マッチ一覧・マッチアップ表・選手カードを見ます。デモ試合でも試せます。"));
        c2.addView(Ui.button(this, "監督モード", true, v -> startActivity(new Intent(this, CoachActivity.class))));
        p.addView(c2);

        p.addView(Ui.gap(this, 16));
        p.addView(Ui.small(this, "試作版 0.1。公式戦では競技規則により電子機器を身につけられません。練習試合・紅白戦で使ってください。"));
    }
}
