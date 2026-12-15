package app.matchup.soccer;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.matchup.soccer.analysis.Model;

/** 選手モード：設定 → 記録 → データを送る。 */
public class PlayerActivity extends Activity {
    private EditText codeIn, numberIn;
    private RadioGroup teamIn, roleIn, vCountIn, vStrIn;
    private LinearLayout setupCard, virtCard, recCard, filesCard;
    private TextView recStatus, recHeard, recError;
    private RadarView radar;
    private static boolean lastWasVirtual;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("選手モード");
        LinearLayout p = Ui.page(this);
        p.addView(Ui.title(this, "試合を記録する"));
        p.addView(Ui.small(this, "試合の前に、全員が同じ試合コードを入れてください。記録中はスマホを背中のポーチに入れ、画面は消して構いません。"));

        // ---- 設定 ----
        setupCard = Ui.card(this);
        setupCard.addView(Ui.h2(this, "1. 試合前の設定"));
        setupCard.addView(Ui.small(this, "試合コード（4桁の数字。監督が決めて全員に伝える）"));
        codeIn = Ui.input(this, "例：1234", true, false);
        codeIn.setText(Store.getStr(this, "code", ""));
        setupCard.addView(codeIn);
        setupCard.addView(Ui.gap(this, 8));
        setupCard.addView(Ui.small(this, "チーム"));
        teamIn = Ui.choices(this, new String[]{"チームA", "チームB"}, Store.getInt(this, "team", 0));
        setupCard.addView(teamIn);
        setupCard.addView(Ui.small(this, "背番号"));
        numberIn = Ui.input(this, "例：7", true, false);
        int num = Store.getInt(this, "number", -1);
        if (num >= 0) numberIn.setText(String.valueOf(num));
        setupCard.addView(numberIn);
        setupCard.addView(Ui.gap(this, 8));
        setupCard.addView(Ui.small(this, "役割"));
        roleIn = Ui.choices(this, new String[]{"アタッカー", "ディフェンダー"}, Store.getInt(this, "role", 0));
        setupCard.addView(roleIn);
        setupCard.addView(Ui.button(this, "記録を始める", true, v -> tryStart(false)));
        p.addView(setupCard);

        // ---- 仮想の相手と実験 ----
        virtCard = Ui.card(this);
        virtCard.addView(Ui.badge(this, "スマホ1台で試せる", Ui.TEAM_B));
        virtCard.addView(Ui.gap(this, 6));
        virtCard.addView(Ui.h2(this, "仮想の相手と実験する"));
        virtCard.addView(Ui.small(this, "あなたの本物のGPSと加速度で記録しながら、画面の中の仮想の相手があなたを追いかけます。役割がアタッカーなら仮想ディフェンダーがゴール側について来て、ディフェンダーなら仮想アタッカーが抜きに来ます。広い場所で走って試してください。"));
        virtCard.addView(Ui.gap(this, 6));
        virtCard.addView(Ui.small(this, "仮想の相手の人数"));
        vCountIn = Ui.choices(this, new String[]{"1人", "2人", "3人"}, Store.getInt(this, "vcount", 0));
        virtCard.addView(vCountIn);
        virtCard.addView(Ui.small(this, "相手の強さ（速さと反応の速さ）"));
        vStrIn = Ui.choices(this, new String[]{"弱い", "普通", "強い"}, Store.getInt(this, "vstrength", 1));
        virtCard.addView(vStrIn);
        virtCard.addView(Ui.button(this, "仮想の相手と実験を始める", true, v -> tryStart(true)));
        p.addView(virtCard);

        // ---- 記録中 ----
        recCard = Ui.card(this);
        recCard.addView(Ui.h2(this, "2. 記録中"));
        recStatus = Ui.text(this, "", 20, Ui.INK, true);
        recCard.addView(recStatus);
        recHeard = Ui.small(this, "");
        recCard.addView(recHeard);
        recError = Ui.text(this, "", 14, Ui.LOSE, false);
        recCard.addView(recError);
        radar = new RadarView(this);
        recCard.addView(radar);
        recCard.addView(Ui.button(this, "記録を止める", false, v -> { RecordService.stop(this); ui.postDelayed(this::refresh, 600); }));
        p.addView(recCard);

        // ---- 記録ファイル ----
        filesCard = Ui.card(this);
        p.addView(filesCard);
        refresh();
    }

    @Override protected void onResume() { super.onResume(); ui.post(ticker); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(ticker); }

    private final Runnable ticker = new Runnable() {
        @Override public void run() { refresh(); ui.postDelayed(this, 1000); }
    };

    private void refresh() {
        boolean rec = RecordService.running;
        boolean virt = rec && RecordService.virtualMode;
        setupCard.setAlpha(rec ? 0.4f : 1f);
        setEnabled(setupCard, !rec);
        virtCard.setVisibility(rec ? LinearLayout.GONE : LinearLayout.VISIBLE);
        radar.setVisibility(virt ? LinearLayout.VISIBLE : LinearLayout.GONE);
        if (virt) { radar.setOpponentColor(Ui.teamColor(1 - Store.getInt(this, "team", 0))); radar.invalidate(); }
        recCard.setVisibility(rec ? LinearLayout.VISIBLE : LinearLayout.GONE);
        if (rec) {
            long s = (System.currentTimeMillis() - RecordService.startedAt) / 1000;
            recStatus.setText(String.format(Locale.ROOT, "%s　%d:%02d 経過", RecordService.selfLabel, s / 60, s % 60));
            List<String> heard = RecordService.heardLabels();
            float acc = RecordService.gpsAccuracy;
            String gps = "GPSの精度：" + (Float.isNaN(acc) ? "測定中…" : Math.round(acc) + " m") + "　記録した行数：" + RecordService.lines;
            if (virt) {
                float[][] vv = VirtualOpponents.view;
                StringBuilder sb = new StringBuilder();
                if (vv.length == 0) sb.append("GPSが安定するのを待っています（空が開けた場所で少し待ってください）");
                for (int k = 0; k < vv.length; k++) {
                    float dd = vv[k][2];
                    sb.append(k > 0 ? "\n" : "").append(VirtualOpponents.labels[k]).append("：")
                            .append(String.format(Locale.ROOT, "%.1f m", dd)).append(dd <= 2 ? "（近い）" : dd <= 5 ? "（中間）" : "（遠い）");
                }
                recHeard.setText(sb + "\n" + gps + "\n近いが続くとスマホが震えます（マッチ成立の目安）");
            } else {
                recHeard.setText("受信できている選手：" + (heard.isEmpty() ? "まだいません" : heard.size() + "人（" + String.join("、", heard) + "）") + "\n" + gps);
            }
            String err = RecordService.error;
            recError.setText(err == null ? "" : err);
        }
        if (!rec) renderFiles();
    }

    private void setEnabled(LinearLayout l, boolean on) {
        for (int i = 0; i < l.getChildCount(); i++) l.getChildAt(i).setEnabled(on);
        for (int i = 0; i < teamIn.getChildCount(); i++) teamIn.getChildAt(i).setEnabled(on);
        for (int i = 0; i < roleIn.getChildCount(); i++) roleIn.getChildAt(i).setEnabled(on);
    }

    private File[] lastShown;

    private void renderFiles() {
        File[] fs = Store.sortedFiles(Store.logDir(this));
        if (lastShown != null && java.util.Arrays.equals(lastShown, fs)) return;
        lastShown = fs;
        filesCard.removeAllViews();
        if (lastWasVirtual && !RecordService.lastFiles.isEmpty()) {
            filesCard.addView(Ui.h2(this, "仮想実験の結果"));
            filesCard.addView(Ui.small(this, "あなたの記録と仮想の相手の記録を合わせて、このスマホで解析します。"));
            filesCard.addView(Ui.button(this, "この実験の結果を見る", true, v -> openVirtualResult()));
            filesCard.addView(Ui.gap(this, 16));
        }
        filesCard.addView(Ui.h2(this, "3. 記録したデータを監督に送る"));
        if (fs.length == 0) { filesCard.addView(Ui.small(this, "まだ記録はありません。")); return; }
        filesCard.addView(Ui.small(this, "「送る」でLINE・Googleドライブ・クイック共有などを選べます。監督は受け取ったファイルを監督モードで取り込みます。"));
        int shown = 0;
        for (File f : fs) {
            if (shown++ >= 10) break;
            LinearLayout r = Ui.row(this);
            r.setPadding(0, Ui.dp(this, 10), 0, 0);
            TextView name = Ui.text(this, f.getName() + "\n" + Math.max(1, f.length() / 1024) + " KB", 13, Ui.INK, false);
            r.addView(name, Ui.weight(1));
            Button send = new Button(this); send.setText("送る"); send.setAllCaps(false);
            send.setOnClickListener(v -> share(f));
            Button del = new Button(this); del.setText("削除"); del.setAllCaps(false);
            del.setOnClickListener(v -> confirmDelete(f));
            r.addView(send); r.addView(del);
            filesCard.addView(r);
        }
    }

    private void confirmDelete(File f) {
        new android.app.AlertDialog.Builder(this).setMessage(f.getName() + " を削除しますか？（元に戻せません）")
                .setPositiveButton("削除", (d, w) -> { //noinspection ResultOfMethodCallIgnored
                    f.delete(); lastShown = null; refresh(); })
                .setNegativeButton("やめる", null).show();
    }

    private void share(File f) {
        Uri uri = LogProvider.uriFor(f.getName());
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, f.getName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(f.getName(), uri));
        startActivity(Intent.createChooser(send, "記録ファイルを送る"));
    }

    private void openVirtualResult() {
        List<File> files = new ArrayList<>();
        for (File f : RecordService.lastFiles) if (f.exists()) files.add(f);
        if (files.size() < 2) { toast("実験のファイルが見つかりません"); return; }
        new Thread(() -> {
            String err = null;
            try { Store.useFiles(files, true); } catch (Exception e) { err = e.getMessage(); }
            final String errF = err;
            runOnUiThread(() -> {
                if (errF != null) { toast("読み込めませんでした：" + errF); return; }
                startActivity(new Intent(this, ResultsActivity.class));
            });
        }).start();
    }

    // ---------- 攻める向きをコンパスで決める ----------
    private void askDirectionThenStart(int code, int team, int number, int role) {
        android.hardware.SensorManager sm = getSystemService(android.hardware.SensorManager.class);
        android.hardware.Sensor rv = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR);
        final double[] az = {0};
        TextView msg = Ui.body(this, "");
        msg.setPadding(Ui.dp(this, 24), Ui.dp(this, 12), Ui.dp(this, 24), 0);
        android.hardware.SensorEventListener l = new android.hardware.SensorEventListener() {
            final float[] m = new float[9], o = new float[3];
            @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                android.hardware.SensorManager.getRotationMatrixFromVector(m, e.values);
                android.hardware.SensorManager.getOrientation(m, o);
                az[0] = (Math.toDegrees(o[0]) + 360) % 360;
                msg.setText("スマホの上側を、攻める向き（相手ゴールの方向）に向けて「開始」を押してください。\n\nいまの向き：北から " + Math.round(az[0]) + "°");
            }
            @Override public void onAccuracyChanged(android.hardware.Sensor s, int a) {}
        };
        if (rv != null) sm.registerListener(l, rv, android.hardware.SensorManager.SENSOR_DELAY_UI);
        msg.setText(rv != null ? "スマホの上側を、攻める向き（相手ゴールの方向）に向けて「開始」を押してください。"
                : "このスマホは向きを測れないため、北を攻める向きとします。北に向かって走ってください。");
        new android.app.AlertDialog.Builder(this).setTitle("攻める向きを決める").setView(msg)
                .setPositiveButton("開始", (d, w) -> {
                    RecordService.start(this, code, team, number, role, true, Ui.checkedIndex(vCountIn) + 1, Math.max(0, Ui.checkedIndex(vStrIn)), az[0]);
                    lastWasVirtual = true; lastShown = null;
                    ui.postDelayed(this::refresh, 500);
                    toast("仮想の相手と実験を始めました。GPSが安定すると相手が現れます");
                })
                .setNegativeButton("やめる", null)
                .setOnDismissListener(d -> { if (sm != null) sm.unregisterListener(l); })
                .show();
    }

    // ---------- 開始前のチェック ----------
    private boolean pendingVirtual;

    private void tryStart(boolean virtual) {
        pendingVirtual = virtual;
        if (virtual && codeIn.getText().toString().trim().isEmpty()) codeIn.setText("0000");
        String codeS = codeIn.getText().toString().trim(), numS = numberIn.getText().toString().trim();
        if (!codeS.matches("\\d{1,4}")) { toast("試合コードを4桁までの数字で入れてください"); return; }
        if (!numS.matches("\\d{1,2}")) { toast("背番号を1〜99の数字で入れてください"); return; }
        int code = Integer.parseInt(codeS), number = Integer.parseInt(numS);
        int team = Math.max(0, Ui.checkedIndex(teamIn)), role = Math.max(0, Ui.checkedIndex(roleIn));
        Store.put(this, "code", codeS); Store.put(this, "number", number); Store.put(this, "team", team); Store.put(this, "role", role);
        Store.put(this, "vcount", Math.max(0, Ui.checkedIndex(vCountIn))); Store.put(this, "vstrength", Math.max(0, Ui.checkedIndex(vStrIn)));

        List<String> missing = new ArrayList<>();
        for (String perm : neededPermissions()) if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) missing.add(perm);
        if (!missing.isEmpty()) { requestPermissions(missing.toArray(new String[0]), 1); return; }

        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (!virtual) { // 仮想実験は Bluetooth がオフでも試せる
            if (ad == null) { toast("このスマホはBluetoothが使えません"); return; }
            if (!ad.isEnabled()) { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return; }
        }
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            toast("位置情報（GPS）をオンにしてください");
            startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        if (virtual) { askDirectionThenStart(code, team, number, role); return; }
        RecordService.start(this, code, team, number, role);
        lastWasVirtual = false; lastShown = null;
        ui.postDelayed(this::refresh, 500);
        toast("記録を始めました：" + Model.teamName(team) + "-" + number);
    }

    static List<String> neededPermissions() {
        List<String> l = new ArrayList<>();
        l.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 31) {
            l.add(Manifest.permission.BLUETOOTH_SCAN);
            l.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            l.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS);
        return l;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        for (int i = 0; i < results.length; i++) {
            if (results[i] != PackageManager.PERMISSION_GRANTED && !permissions[i].equals(Manifest.permission.POST_NOTIFICATIONS)) {
                toast("記録には「位置情報」と「付近のデバイス」の許可が必要です");
                return;
            }
        }
        tryStart(pendingVirtual);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
