package app.matchup.soccer.analysis;

import java.util.LinkedHashMap;
import java.util.Map;

/** 判定ルール（画面から変更できる数値）。 */
public final class Params {

    public static final class Spec {
        public final String key, group, label, help, unit;
        public final double min, max, step, def;
        public final String[] choices; // 選択式のとき
        Spec(String key, String group, String label, String help, double min, double max, double step, double def, String unit) {
            this.key = key; this.group = group; this.label = label; this.help = help;
            this.min = min; this.max = max; this.step = step; this.def = def; this.unit = unit; this.choices = null;
        }
        Spec(String key, String group, String label, String help, String[] choices, int def) {
            this.key = key; this.group = group; this.label = label; this.help = help;
            this.min = 0; this.max = choices.length - 1; this.step = 1; this.def = def; this.unit = ""; this.choices = choices;
        }
    }

    public static final Spec[] SPECS = {
        new Spec("matchSec", "マッチの成立と終了", "マッチ成立の秒数", "「近い」状態がこの秒数続いたらマッチ成立とする", 0.5, 5, 0.25, 1.0, "秒"),
        new Spec("mergeSec", "マッチの成立と終了", "同じ相手をまとめる秒数", "離れてもこの秒数以内に同じ相手と再び近づいたら、1つのマッチとして扱う", 0, 30, 1, 10, "秒"),
        new Spec("nearM", "マッチの成立と終了", "「近い」の距離", "電波から推定した距離がこれ以下なら「近い」", 0.5, 6, 0.5, 2.0, "m"),
        new Spec("midM", "マッチの成立と終了", "「中間」の距離", "これより遠いと「遠い」。振り切りの判定にも使う", 2, 15, 0.5, 5.0, "m"),
        new Spec("smoothN", "マッチの成立と終了", "移動平均の回数", "電波の強さを直近何回分で平均するか（1回＝0.25秒）", 1, 12, 1, 4, "回"),

        new Spec("sideMode", "攻守の決め方", "攻める側・守る側の決め方",
                "場面優先：その時間帯に押し込んでいるチームの選手を攻める側にする（FWが前から守備をした場面も「守る側」になる）。役割優先：事前に選んだ役割どおりにする",
                new String[]{"場面優先", "役割優先"}, 0),
        new Spec("breakM", "勝敗の判定", "突破とみなす前後の差", "終了時、アタッカーが相手よりこの距離以上ゴール側に出ていれば突破", 1, 15, 0.5, 5, "m"),
        new Spec("shakeSec", "勝敗の判定", "振り切りの秒数", "マッチ終了からこの秒数以内に「遠い」まで離れ、前向きに動いていれば振り切り", 1, 10, 0.5, 3, "秒"),
        new Spec("markSec", "勝敗の判定", "マーク維持の秒数", "この秒数以上「近い」を保ち、終わったときに守る側がゴール側にいればマーク維持", 3, 30, 1, 10, "秒"),
        new Spec("marginM", "勝敗の判定", "判定不能にする位置の誤差", "前後の差がこの距離未満なら、GPSの誤差の範囲として判定しない", 0, 6, 0.5, 2, "m"),

        new Spec("initAcc", "選手カードの点数", "「自分から寄せた」の加速度", "マッチ直前にこの加速度以上で距離を詰めた選手を「自分から寄せた」とする", 0.5, 8, 0.5, 2.0, "m/s²"),
        new Spec("partPts", "選手カードの点数", "参加点", "役割外マッチ（自分から寄せたもの）が10分あたり1回につき何点か", 0, 50, 1, 10, "点"),
        new Spec("winPts", "選手カードの点数", "勝利点", "役割外マッチで1回勝つごとに何点か", 0, 50, 1, 8, "点"),
        new Spec("eloK", "選手カードの点数", "レーティングの変動幅", "1回の勝敗でレーティングが動く大きさ（チェスのK値）", 4, 64, 4, 24, ""),

        new Spec("txPower", "電波の補正", "1m地点の受信強度", "スマホ同士を1m離したときの電波の強さ。実測して合わせる", -80, -40, 1, -60, "dBm"),
        new Spec("pathN", "電波の補正", "電波の減衰係数", "距離による弱まり方。屋外はおよそ2〜3", 1.5, 4, 0.1, 2.2, ""),

        new Spec("binMin", "表示", "タイムラインの区切り", "試合の流れを何分ごとに集計するか", 1, 15, 1, 5, "分"),
        new Spec("sprintKmh", "表示", "スプリントとみなす速度", "この速さ以上で1秒以上走ったらスプリント", 15, 30, 0.5, 20, "km/h"),
    };

    private final Map<String, Double> v = new LinkedHashMap<>();

    public Params() { for (Spec s : SPECS) v.put(s.key, s.def); }

    public double get(String key) { Double d = v.get(key); if (d == null) throw new IllegalArgumentException(key); return d; }

    public void set(String key, double value) {
        for (Spec s : SPECS) if (s.key.equals(key)) {
            value = Math.max(s.min, Math.min(s.max, value));
            v.put(key, value); return;
        }
    }

    public static Spec spec(String key) { for (Spec s : SPECS) if (s.key.equals(key)) return s; return null; }

    public static String format(Spec s, double value) {
        if (s.choices != null) return s.choices[(int) Math.round(value)];
        String num = (Math.abs(value - Math.rint(value)) < 1e-9) ? String.valueOf((long) Math.rint(value))
                : (Math.abs(value * 10 - Math.rint(value * 10)) < 1e-9 ? String.format(java.util.Locale.ROOT, "%.1f", value)
                : String.format(java.util.Locale.ROOT, "%.2f", value));
        return s.unit.isEmpty() ? num : num + " " + s.unit;
    }
}
