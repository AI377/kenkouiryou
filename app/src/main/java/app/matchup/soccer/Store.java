package app.matchup.soccer;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.matchup.soccer.analysis.Demo;
import app.matchup.soccer.analysis.LogIO;
import app.matchup.soccer.analysis.Model.Field;
import app.matchup.soccer.analysis.Model.PlayerLog;
import app.matchup.soccer.analysis.Params;

/** 設定とデータの置き場所。 */
final class Store {
    private Store() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("matchup", Context.MODE_PRIVATE); }

    // ---------- 選手モードの入力 ----------
    static String getStr(Context c, String k, String def) { return prefs(c).getString(k, def); }
    static int getInt(Context c, String k, int def) { return prefs(c).getInt(k, def); }
    static void put(Context c, String k, String v) { prefs(c).edit().putString(k, v).apply(); }
    static void put(Context c, String k, int v) { prefs(c).edit().putInt(k, v).apply(); }

    // ---------- 判定ルール ----------
    static Params loadParams(Context c) {
        Params p = new Params();
        SharedPreferences sp = prefs(c);
        for (Params.Spec s : Params.SPECS) if (sp.contains("p_" + s.key)) p.set(s.key, sp.getFloat("p_" + s.key, (float) s.def));
        return p;
    }
    static void saveParam(Context c, String key, double v) { prefs(c).edit().putFloat("p_" + key, (float) v).apply(); invalidate(); }
    static void resetParams(Context c) {
        SharedPreferences.Editor e = prefs(c).edit();
        for (Params.Spec s : Params.SPECS) e.remove("p_" + s.key);
        e.apply(); invalidate();
    }

    // ---------- ゴール位置 ----------
    static Field loadField(Context c) {
        SharedPreferences sp = prefs(c);
        Field f = new Field();
        f.g1Lat = Double.longBitsToDouble(sp.getLong("g1lat", Double.doubleToLongBits(Double.NaN)));
        f.g1Lon = Double.longBitsToDouble(sp.getLong("g1lon", Double.doubleToLongBits(Double.NaN)));
        f.g2Lat = Double.longBitsToDouble(sp.getLong("g2lat", Double.doubleToLongBits(Double.NaN)));
        f.g2Lon = Double.longBitsToDouble(sp.getLong("g2lon", Double.doubleToLongBits(Double.NaN)));
        f.aAttacksInFirstHalf = sp.getInt("aAttacks", 2);
        f.secondHalfStartMin = sp.getFloat("halfMin", 45f);
        return f;
    }
    static void saveField(Context c, Field f) {
        prefs(c).edit()
                .putLong("g1lat", Double.doubleToLongBits(f.g1Lat)).putLong("g1lon", Double.doubleToLongBits(f.g1Lon))
                .putLong("g2lat", Double.doubleToLongBits(f.g2Lat)).putLong("g2lon", Double.doubleToLongBits(f.g2Lon))
                .putInt("aAttacks", f.aAttacksInFirstHalf).putFloat("halfMin", (float) f.secondHalfStartMin).apply();
        invalidate();
    }

    // ---------- ファイルの置き場所 ----------
    /** 選手モードで記録したファイル（共有できる場所）。 */
    static File logDir(Context c) {
        File base = c.getExternalFilesDir(null);
        File d = new File(base != null ? base : c.getFilesDir(), "logs");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }
    /** 監督モードで取り込んだファイル。 */
    static File importDir(Context c) {
        File d = new File(c.getFilesDir(), "imports");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }
    static File[] sortedFiles(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".csv"));
        if (fs == null) return new File[0];
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return fs;
    }

    // ---------- 解析するデータ（メモリに保持） ----------
    private static List<PlayerLog> logs;
    private static Field demoField;
    private static boolean demo, virtual;
    private static Object result; // Model.Result（Ui側でキャスト）

    static synchronized boolean isDemo() { return demo; }
    /** 仮想の相手との実験データを解析中か（攻守は事前の役割どおりに決める）。 */
    static synchronized boolean isVirtual() { return virtual; }
    static synchronized void invalidate() { result = null; }
    static synchronized Object cachedResult() { return result; }
    static synchronized void cacheResult(Object r) { result = r; }

    static synchronized void useDemo() {
        Demo.Data d = Demo.generate(42, 10);
        logs = d.logs; demoField = d.field; demo = true; virtual = false; result = null;
    }

    static synchronized void useImports(Context c) throws Exception {
        List<PlayerLog> l = new ArrayList<>();
        StringBuilder errors = new StringBuilder();
        for (File f : sortedFiles(importDir(c))) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
                l.add(LogIO.read(r));
            } catch (Exception e) {
                errors.append(f.getName()).append("：").append(e.getMessage()).append('\n');
            }
        }
        logs = l; demo = false; virtual = false; demoField = null; result = null;
        if (errors.length() > 0) throw new Exception(errors.toString().trim());
    }

    /** 指定したファイルだけを解析する（このスマホでの仮想実験の結果を見るとき）。 */
    static synchronized void useFiles(List<File> files, boolean isVirtual) throws Exception {
        List<PlayerLog> l = new ArrayList<>();
        for (File f : files) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
                l.add(LogIO.read(r));
            }
        }
        logs = l; demo = false; virtual = isVirtual; demoField = null; result = null;
    }

    static synchronized List<PlayerLog> logs() { return logs; }
    static synchronized Field fieldFor(Context c) { return demo && demoField != null ? demoField : loadField(c); }
}
