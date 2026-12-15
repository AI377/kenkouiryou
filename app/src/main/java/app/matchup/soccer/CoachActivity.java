package app.matchup.soccer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.matchup.soccer.analysis.Model.Field;
import app.matchup.soccer.analysis.Model.PlayerLog;

/** 監督モード：データの取り込み、ゴール登録、判定ルール、結果。 */
public class CoachActivity extends Activity {
    private static final int REQ_IMPORT = 10, REQ_PERM_GOAL = 11;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView dataStatus, goalStatus, demoNote;
    private EditText g1Lat, g1Lon, g2Lat, g2Lon, halfMin;
    private RadioGroup attacks;
    private int pendingGoal;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("監督モード");
        LinearLayout p = Ui.page(this);
        p.addView(Ui.title(this, "データを集めて解析する"));

        // ---- データ ----
        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.h2(this, "1. 試合データ"));
        dataStatus = Ui.body(this, "");
        c1.addView(dataStatus);
        c1.addView(Ui.button(this, "選手の記録ファイルを取り込む", true, v -> pickFiles()));
        c1.addView(Ui.button(this, "デモ試合を読み込む（11対11・20分）", false, v -> loadDemo()));
        c1.addView(Ui.button(this, "取り込んだデータを消す", false, v -> confirmClear()));
        c1.addView(Ui.gap(this, 6));
        c1.addView(Ui.small(this, "選手全員から届いたファイルをまとめて選べます（同じ選手のファイルが2つあると1つ目だけ使います）。"));
        p.addView(c1);

        // ---- ゴール ----
        Field f = Store.loadField(this);
        LinearLayout c2 = Ui.card(this);
        c2.addView(Ui.h2(this, "2. ゴールの位置と攻める向き"));
        c2.addView(Ui.small(this, "ゴールの前に立って「ここをゴール1にする」を押すと、10秒間GPSを測って登録します。地図アプリで調べた緯度・経度を入れても構いません。"));
        demoNote = Ui.text(this, "", 13, Ui.TEAM_B, true);
        c2.addView(demoNote);
        g1Lat = Ui.input(this, "ゴール1 緯度", true, true); g1Lon = Ui.input(this, "ゴール1 経度", true, true);
        g2Lat = Ui.input(this, "ゴール2 緯度", true, true); g2Lon = Ui.input(this, "ゴール2 経度", true, true);
        setNum(g1Lat, f.g1Lat); setNum(g1Lon, f.g1Lon); setNum(g2Lat, f.g2Lat); setNum(g2Lon, f.g2Lon);
        LinearLayout r1 = Ui.row(this); r1.addView(g1Lat, Ui.weight(1)); r1.addView(g1Lon, Ui.weight(1)); c2.addView(r1);
        c2.addView(Ui.button(this, "ここをゴール1にする（GPS 10秒）", false, v -> measureGoal(1)));
        LinearLayout r2 = Ui.row(this); r2.addView(g2Lat, Ui.weight(1)); r2.addView(g2Lon, Ui.weight(1)); c2.addView(r2);
        c2.addView(Ui.button(this, "ここをゴール2にする（GPS 10秒）", false, v -> measureGoal(2)));
        goalStatus = Ui.small(this, "");
        c2.addView(goalStatus);
        c2.addView(Ui.gap(this, 8));
        c2.addView(Ui.small(this, "前半にチームAが攻めるゴール（後半は自動で入れ替わります）"));
        attacks = Ui.choices(this, new String[]{"ゴール1", "ゴール2"}, f.aAttacksInFirstHalf == 1 ? 0 : 1);
        c2.addView(attacks);
        c2.addView(Ui.small(this, "後半が始まる時刻（記録開始から何分後か。後半が無ければ0）"));
        halfMin = Ui.input(this, "例：45", true, true);
        setNum(halfMin, f.secondHalfStartMin);
        c2.addView(halfMin);
        c2.addView(Ui.button(this, "ゴールと向きを保存", true, v -> saveField()));
        p.addView(c2);

        // ---- ルールと結果 ----
        LinearLayout c3 = Ui.card(this);
        c3.addView(Ui.h2(this, "3. 判定ルールと結果"));
        c3.addView(Ui.small(this, "マッチ成立の秒数や「近い」の距離などを変えられます。変えると結果はすぐ計算し直されます。"));
        c3.addView(Ui.button(this, "判定ルールを調整する", false, v -> startActivity(new Intent(this, SettingsActivity.class))));
        c3.addView(Ui.button(this, "結果を見る", true, v -> openResults()));
        p.addView(c3);

        if (Store.logs() == null && Store.sortedFiles(Store.importDir(this)).length > 0) reloadImports(false);
        renderStatus();
    }

    @Override protected void onDestroy() { super.onDestroy(); bg.shutdown(); stopGps(); }

    private static void setNum(EditText e, double v) { if (!Double.isNaN(v)) e.setText(String.format(Locale.ROOT, v == Math.rint(v) && Math.abs(v) < 1000 ? "%.0f" : "%.7f", v)); }
    private static double parse(EditText e) { try { return Double.parseDouble(e.getText().toString().trim()); } catch (Exception x) { return Double.NaN; } }

    private void renderStatus() {
        List<PlayerLog> l = Store.logs();
        if (l == null || l.isEmpty()) dataStatus.setText("まだデータがありません。");
        else if (Store.isDemo()) dataStatus.setText("デモ試合を読み込み済み（" + l.size() + "人分）");
        else {
            int a = 0, bb = 0;
            for (PlayerLog x : l) if (x.team == 0) a++; else bb++;
            dataStatus.setText("取り込み済み：" + l.size() + "人分（チームA " + a + "人・チームB " + bb + "人、試合コード " + l.get(0).matchCode + "）");
        }
        demoNote.setText(Store.isDemo() ? "デモ試合の解析では、デモ用のゴール位置を使います。" : "");
        Field f = Store.loadField(this);
        goalStatus.setText(f.valid() ? String.format(Locale.ROOT, "登録済み：ゴール間の距離 %.0f m", goalDistance(f)) : "ゴールが未登録です（未登録でもマッチの検出とマッチアップは見られます）");
    }

    private static double goalDistance(Field f) {
        double k = 111320, cos = Math.cos(Math.toRadians(f.g1Lat));
        return Math.hypot((f.g2Lon - f.g1Lon) * k * cos, (f.g2Lat - f.g1Lat) * k);
    }

    private void saveField() {
        Field f = new Field();
        f.g1Lat = parse(g1Lat); f.g1Lon = parse(g1Lon); f.g2Lat = parse(g2Lat); f.g2Lon = parse(g2Lon);
        f.aAttacksInFirstHalf = Ui.checkedIndex(attacks) == 0 ? 1 : 2;
        double h = parse(halfMin);
        f.secondHalfStartMin = Double.isNaN(h) ? 0 : h;
        if (f.valid()) {
            double d = goalDistance(f);
            if (d < 20 || d > 150) { toast(String.format(Locale.ROOT, "ゴール間が %.0f m になっています。位置を確かめてください", d)); }
        }
        Store.saveField(this, f);
        renderStatus();
        toast("保存しました");
    }

    // ---------- GPSでゴール位置を測る ----------
    private LocationManager lm;
    private LocationListener goalListener;

    @SuppressLint("MissingPermission")
    private void measureGoal(int which) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            pendingGoal = which;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM_GOAL);
            return;
        }
        lm = getSystemService(LocationManager.class);
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { toast("位置情報（GPS）をオンにしてください"); return; }
        stopGps();
        final List<Location> fixes = new ArrayList<>();
        final long until = System.currentTimeMillis() + 10_000;
        goalListener = new LocationListener() {
            @Override public void onLocationChanged(Location loc) {
                fixes.add(loc);
                goalStatus.setText("ゴール" + which + "を計測中… " + fixes.size() + "回取得（精度 " + Math.round(loc.getAccuracy()) + " m）");
            }
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, goalListener, Looper.getMainLooper());
        goalStatus.setText("ゴール" + which + "を計測中…（空が開けた場所で動かずに待ってください）");
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (System.currentTimeMillis() < until) { ui.postDelayed(this, 500); return; }
                stopGps();
                double la = 0, lo = 0; int n = 0;
                for (Location x : fixes) if (x.getAccuracy() <= 25) { la += x.getLatitude(); lo += x.getLongitude(); n++; }
                if (n == 0) for (Location x : fixes) { la += x.getLatitude(); lo += x.getLongitude(); n++; }
                if (n == 0) { goalStatus.setText("GPSが取れませんでした。屋外で、もう一度試してください"); return; }
                setNum(which == 1 ? g1Lat : g2Lat, la / n); setNum(which == 1 ? g1Lon : g2Lon, lo / n);
                goalStatus.setText("ゴール" + which + "を測りました（" + n + "回の平均）。「保存」を押してください");
            }
        }, 500);
    }

    @SuppressLint("MissingPermission")
    private void stopGps() { if (lm != null && goalListener != null) lm.removeUpdates(goalListener); goalListener = null; }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_PERM_GOAL && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) measureGoal(pendingGoal);
    }

    // ---------- データの取り込み ----------
    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        dataStatus.setText("取り込み中…");
        bg.execute(() -> {
            int ok = 0; StringBuilder bad = new StringBuilder();
            for (Uri u : uris) {
                String name = displayName(u);
                try {
                    if (!looksLikeLog(u)) { bad.append(name).append("：記録ファイルではありません\n"); continue; }
                    String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
                    if (!safe.endsWith(".csv")) safe += ".csv";
                    File dest = new File(Store.importDir(this), safe);
                    try (InputStream in = getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(dest)) {
                        if (in == null) throw new Exception("開けませんでした");
                        byte[] buf = new byte[1 << 16]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    ok++;
                } catch (Exception e) { bad.append(name).append("：").append(e.getMessage()).append('\n'); }
            }
            final int okF = ok; final String badF = bad.toString().trim();
            ui.post(() -> { toast(okF + "件を取り込みました"); if (!badF.isEmpty()) alert("取り込めなかったファイル", badF); });
            reloadImports(true);
        });
    }

    private boolean looksLikeLog(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return false;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String first = r.readLine();
            return first != null && first.trim().startsWith("#MATCHUP");
        } catch (Exception e) { return false; }
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) { String s = c.getString(0); if (s != null) return s; }
        } catch (Exception ignored) {}
        String s = u.getLastPathSegment();
        return s == null ? "file.csv" : s;
    }

    private void reloadImports(boolean fromBg) {
        Runnable job = () -> {
            String err = null;
            try { Store.useImports(this); } catch (Exception e) { err = e.getMessage(); }
            final String errF = err;
            ui.post(() -> { renderStatus(); if (errF != null) alert("読めなかったファイル", errF); });
        };
        if (fromBg) job.run(); else { dataStatus.setText("読み込み中…"); bg.execute(job); }
    }

    private void loadDemo() {
        dataStatus.setText("デモ試合を作っています…");
        bg.execute(() -> { Store.useDemo(); ui.post(() -> { renderStatus(); toast("デモ試合を読み込みました"); }); });
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setMessage("取り込んだ記録ファイルをすべて消しますか？（選手のスマホにある元のファイルは消えません）")
                .setPositiveButton("消す", (d, w) -> {
                    for (File f : Store.sortedFiles(Store.importDir(this))) //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    reloadImports(false);
                })
                .setNegativeButton("やめる", null).show();
    }

    private void openResults() {
        List<PlayerLog> l = Store.logs();
        if (l == null || l.size() < 2) { toast("先にデータを取り込むか、デモ試合を読み込んでください"); return; }
        startActivity(new Intent(this, ResultsActivity.class));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private void alert(String t, String m) { new AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("OK", null).show(); }
}
