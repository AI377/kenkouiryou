package app.matchup.soccer;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import app.matchup.soccer.analysis.LogIO;
import app.matchup.soccer.analysis.Model;

/**
 * 試合中の記録（前面サービス）。
 * ・自分の「チーム・背番号・役割」を Bluetooth で発信し続ける
 * ・同じ試合コードの他の選手の電波を受信し、0.25秒ごとに平均の強さを書く
 * ・GPS（1秒ごと）と加速度（0.25秒ごとの平均・最大）を書く
 */
public class RecordService extends Service {

    static final UUID SERVICE_UUID = UUID.fromString("6d1a0c52-3f7e-4c8a-9b1e-5a2f8e7c4d10");
    static final String EXTRA_CODE = "code", EXTRA_TEAM = "team", EXTRA_NUMBER = "number", EXTRA_ROLE = "role";
    static final String EXTRA_VIRTUAL = "virtual", EXTRA_VCOUNT = "vcount", EXTRA_VSTRENGTH = "vstrength", EXTRA_AZIMUTH = "azimuth";
    private static final String CHANNEL = "recording";
    private static final long FLUSH_MS = 250, SCAN_RESTART_MS = 25 * 60 * 1000L;

    // 画面に表示するための状態
    static volatile boolean running;
    static volatile long startedAt;
    static volatile long lines;
    static volatile float gpsAccuracy = Float.NaN;
    static volatile String error;
    static volatile String fileName;
    static volatile String selfLabel = "";
    static final Map<Integer, Long> lastHeard = new ConcurrentHashMap<>();
    static volatile boolean virtualMode;
    /** 直前の記録で作ったファイル（仮想実験の結果をこのスマホで見るため）。 */
    static volatile List<File> lastFiles = new ArrayList<>();

    private VirtualOpponents virt;
    private boolean fieldSaved;
    private int vCount, vStrength; private double azimuth;

    private HandlerThread thread;
    private Handler h;
    private BufferedWriter out;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothLeScanner scanner;
    private LocationManager lm;
    private SensorManager sm;
    private PowerManager.WakeLock wake;
    private int code, team, number, role;
    private final Map<Integer, float[]> rssiAgg = new HashMap<>(); // key -> {合計, 回数}
    private final float[] accAgg = new float[3];                    // 合計, 回数, 最大
    private boolean gravityFallback;
    private final float[] gravity = new float[3];

    static List<String> heardLabels() {
        long now = System.currentTimeMillis();
        List<String> l = new ArrayList<>();
        for (Map.Entry<Integer, Long> e : lastHeard.entrySet()) if (now - e.getValue() < 3000) l.add(Model.teamName(e.getKey() / 100) + "-" + (e.getKey() % 100));
        Collections.sort(l);
        return l;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running || intent == null) return START_NOT_STICKY;
        code = intent.getIntExtra(EXTRA_CODE, 0);
        team = intent.getIntExtra(EXTRA_TEAM, 0);
        number = intent.getIntExtra(EXTRA_NUMBER, 0);
        role = intent.getIntExtra(EXTRA_ROLE, 0);
        virtualMode = intent.getBooleanExtra(EXTRA_VIRTUAL, false);
        vCount = intent.getIntExtra(EXTRA_VCOUNT, 1);
        vStrength = intent.getIntExtra(EXTRA_VSTRENGTH, 1);
        azimuth = intent.getDoubleExtra(EXTRA_AZIMUTH, 0);
        fieldSaved = false;
        selfLabel = Model.teamName(team) + "-" + number;
        error = null; lines = 0; gpsAccuracy = Float.NaN; lastHeard.clear();

        goForeground();
        running = true;
        startedAt = System.currentTimeMillis();

        thread = new HandlerThread("record");
        thread.start();
        h = new Handler(thread.getLooper());
        h.post(this::begin);
        return START_NOT_STICKY;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "試合の記録", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, PlayerActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle((virtualMode ? "仮想の相手と実験中：" : "記録中：") + selfLabel)
                .setContentText("試合コード " + String.format(Locale.ROOT, "%04d", code) + "　スマホはポーチに入れたままでOK")
                .setOngoing(true).setContentIntent(pi).build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION | ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(1, n);
        }
    }

    @SuppressLint("MissingPermission")
    private void begin() {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "matchup:record");
            wake.acquire(4 * 60 * 60 * 1000L);

            String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date());
            File f = new File(Store.logDir(this), "match_" + String.format(Locale.ROOT, "%04d", code) + "_" + selfLabel + "_" + stamp + ".csv");
            fileName = f.getName();
            out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8), 1 << 16);
            writeLine(LogIO.MAGIC);
            writeLine(LogIO.metaLine(String.format(Locale.ROOT, "%04d", code), team, number, role, startedAt));
            List<File> made = new ArrayList<>();
            made.add(f);
            if (virtualMode) {
                virt = new VirtualOpponents(Store.logDir(this), String.format(Locale.ROOT, "%04d", code), stamp, team, number, role,
                        vCount, vStrength, azimuth, this::writeLine, this::buzz);
                made.addAll(virt.files);
            }
            lastFiles = made;

            startBluetooth();
            startGps();
            startSensors();
            h.postDelayed(flusher, FLUSH_MS);
            h.postDelayed(scanRestarter, SCAN_RESTART_MS);
        } catch (Exception e) {
            error = "記録を始められませんでした：" + e.getMessage();
        }
    }

    // ---------- Bluetooth ----------
    @SuppressLint("MissingPermission")
    private void startBluetooth() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null || !ad.isEnabled()) { if (!virtualMode) error = "Bluetoothがオフです"; return; }
        advertiser = ad.getBluetoothLeAdvertiser();
        if (advertiser == null || !ad.isMultipleAdvertisementSupported()) {
            error = "このスマホはBluetoothの発信（アドバタイズ）に対応していません。受信だけ行います";
        } else {
            AdvertiseSettings s = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(false).setTimeout(0).build();
            byte[] payload = {(byte) (code >> 8), (byte) code, (byte) team, (byte) number, (byte) role};
            AdvertiseData d = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false).setIncludeTxPowerLevel(false)
                    .addServiceData(new ParcelUuid(SERVICE_UUID), payload).build();
            advertiser.startAdvertising(s, d, advCallback);
        }
        scanner = ad.getBluetoothLeScanner();
        startScan();
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        if (scanner == null) return;
        ScanFilter filter = new ScanFilter.Builder()
                .setServiceData(new ParcelUuid(SERVICE_UUID), new byte[]{(byte) (code >> 8), (byte) code}, new byte[]{(byte) 0xFF, (byte) 0xFF})
                .build();
        ScanSettings s = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setReportDelay(0).build();
        List<ScanFilter> fl = new ArrayList<>();
        fl.add(filter);
        scanner.startScan(fl, s, scanCallback);
    }

    private final AdvertiseCallback advCallback = new AdvertiseCallback() {
        @Override public void onStartFailure(int errorCode) { error = "Bluetoothの発信に失敗しました（コード " + errorCode + "）"; }
    };

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int callbackType, ScanResult r) { handle(r); }
        @Override public void onBatchScanResults(List<ScanResult> results) { for (ScanResult r : results) handle(r); }
        @Override public void onScanFailed(int errorCode) { error = "Bluetoothの受信に失敗しました（コード " + errorCode + "）"; }
    };

    private void handle(ScanResult r) {
        ScanRecord rec = r.getScanRecord();
        if (rec == null) return;
        byte[] d = rec.getServiceData(new ParcelUuid(SERVICE_UUID));
        if (d == null || d.length < 5) return;
        int c = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
        if (c != code) return;
        int key = (d[2] & 0xFF) * 100 + (d[3] & 0xFF);
        if (key == team * 100 + number) return;
        synchronized (rssiAgg) {
            float[] a = rssiAgg.get(key);
            if (a == null) { a = new float[2]; rssiAgg.put(key, a); }
            a[0] += r.getRssi(); a[1]++;
        }
        lastHeard.put(key, System.currentTimeMillis());
    }

    private final Runnable scanRestarter = new Runnable() {
        @SuppressLint("MissingPermission")
        @Override public void run() {
            // 30分を超える連続スキャンは低優先度に落とされるため、25分ごとに張り直す
            try { if (scanner != null) { scanner.stopScan(scanCallback); startScan(); } } catch (Exception ignored) {}
            h.postDelayed(this, SCAN_RESTART_MS);
        }
    };

    // ---------- GPS ----------
    @SuppressLint("MissingPermission")
    private void startGps() {
        lm = getSystemService(LocationManager.class);
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { error = "位置情報（GPS）がオフです"; return; }
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsListener, thread.getLooper());
    }

    private final LocationListener gpsListener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            long now = System.currentTimeMillis();
            gpsAccuracy = loc.hasAccuracy() ? loc.getAccuracy() : Float.NaN;
            float speed = loc.hasSpeed() ? loc.getSpeed() : Float.NaN;
            float bearing = loc.hasBearing() && loc.hasSpeed() && loc.getSpeed() > 0.5f ? loc.getBearing() : Float.NaN;
            writeLine(LogIO.gLine(now, loc.getLatitude(), loc.getLongitude(), gpsAccuracy, speed, bearing));
            // 端末の時計とGPS時刻のずれ（届くまでの遅れを差し引く）
            long ageMs = (SystemClock.elapsedRealtimeNanos() - loc.getElapsedRealtimeNanos()) / 1_000_000L;
            long offset = loc.getTime() - (now - ageMs);
            writeLine(LogIO.sLine(now, offset));
            if (virt != null) {
                virt.onSync(now, offset);
                virt.onFix(now, loc.getLatitude(), loc.getLongitude(), gpsAccuracy, speed, bearing);
                if (virt.isReady() && !fieldSaved) { Store.saveField(RecordService.this, virt.field()); fieldSaved = true; }
            }
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onProviderDisabled(String provider) { error = "位置情報（GPS）がオフになりました"; }
    };

    // ---------- 加速度 ----------
    private void startSensors() {
        sm = getSystemService(SensorManager.class);
        if (sm == null) return;
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (s == null) { s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); gravityFallback = true; }
        if (s != null) sm.registerListener(sensorListener, s, SensorManager.SENSOR_DELAY_GAME, h);
    }

    private final SensorEventListener sensorListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            float x = e.values[0], y = e.values[1], z = e.values[2];
            if (gravityFallback) { // 重力をゆっくり追いかけて差し引く
                for (int i = 0; i < 3; i++) gravity[i] = 0.9f * gravity[i] + 0.1f * e.values[i];
                x -= gravity[0]; y -= gravity[1]; z -= gravity[2];
            }
            float m = (float) Math.sqrt(x * x + y * y + z * z);
            synchronized (accAgg) { accAgg[0] += m; accAgg[1]++; if (m > accAgg[2]) accAgg[2] = m; }
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    // ---------- 0.25秒ごとの書き出し ----------
    private final Runnable flusher = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            if (virt != null) virt.onTick(now);
            synchronized (rssiAgg) {
                for (Map.Entry<Integer, float[]> e : rssiAgg.entrySet()) {
                    float[] a = e.getValue();
                    writeLine(LogIO.rLine(now, e.getKey() / 100, e.getKey() % 100, a[0] / a[1]));
                }
                rssiAgg.clear();
            }
            synchronized (accAgg) {
                if (accAgg[1] > 0) writeLine(LogIO.aLine(now, accAgg[0] / accAgg[1], accAgg[2]));
                accAgg[0] = accAgg[1] = accAgg[2] = 0;
            }
            if (running) h.postDelayed(this, FLUSH_MS);
        }
    };

    private void writeLine(String s) {
        BufferedWriter w = out;
        if (w == null) return;
        try { w.write(s); w.write('\n'); lines++; } catch (IOException e) { error = "書き込みに失敗しました：" + e.getMessage(); }
    }

    @SuppressLint("MissingPermission")
    @Override public void onDestroy() {
        running = false;
        if (h != null) {
            h.removeCallbacksAndMessages(null);
            h.post(() -> {
                try { if (advertiser != null) advertiser.stopAdvertising(advCallback); } catch (Exception ignored) {}
                try { if (scanner != null) scanner.stopScan(scanCallback); } catch (Exception ignored) {}
                try { if (lm != null) lm.removeUpdates(gpsListener); } catch (Exception ignored) {}
                try { if (sm != null) sm.unregisterListener(sensorListener); } catch (Exception ignored) {}
                try { if (out != null) { out.flush(); out.close(); } } catch (IOException ignored) {}
                if (virt != null) { virt.close(); virt = null; }
                out = null;
                if (wake != null && wake.isHeld()) wake.release();
                thread.quitSafely();
            });
        }
        super.onDestroy();
    }

    static void start(Context c, int code, int team, int number, int role) { start(c, code, team, number, role, false, 0, 0, 0); }

    static void start(Context c, int code, int team, int number, int role, boolean virtual, int vCount, int vStrength, double azimuth) {
        Intent i = new Intent(c, RecordService.class)
                .putExtra(EXTRA_CODE, code).putExtra(EXTRA_TEAM, team).putExtra(EXTRA_NUMBER, number).putExtra(EXTRA_ROLE, role)
                .putExtra(EXTRA_VIRTUAL, virtual).putExtra(EXTRA_VCOUNT, vCount).putExtra(EXTRA_VSTRENGTH, vStrength).putExtra(EXTRA_AZIMUTH, azimuth);
        c.startForegroundService(i);
    }

    /** 仮想の相手とマッチが成立したら短く震える。 */
    private void buzz() {
        try {
            android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
            if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(180, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {}
    }

    static void stop(Context c) { c.stopService(new Intent(c, RecordService.class)); }
}
