package app.matchup.soccer.analysis;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.util.Locale;

import static app.matchup.soccer.analysis.Model.*;

/**
 * 記録ファイルの読み書き（CSV形式）。
 * <pre>
 * #MATCHUP,1
 * #META,code=1234,team=A,number=7,role=ATTACKER,start=1733630000000
 * R,時刻ms,相手チーム(A/B),相手の背番号,受信強度dBm
 * G,時刻ms,緯度,経度,精度m,速度m/s,方位度(無いときは空)
 * A,時刻ms,平均加速度,最大加速度
 * S,時刻ms,GPS時刻とのずれms（端末どうしの時計合わせ用）
 * </pre>
 */
public final class LogIO {
    private LogIO() {}

    public static final String MAGIC = "#MATCHUP,1";

    public static String metaLine(String code, int team, int number, int role, long startMs) {
        return "#META,code=" + code + ",team=" + teamName(team) + ",number=" + number
                + ",role=" + (role == ROLE_ATTACKER ? "ATTACKER" : "DEFENDER") + ",start=" + startMs;
    }

    public static String rLine(long t, int peerTeam, int peerNumber, float rssi) {
        return "R," + t + "," + teamName(peerTeam) + "," + peerNumber + "," + String.format(Locale.ROOT, "%.1f", rssi);
    }

    public static String gLine(long t, double lat, double lon, float acc, float speed, float bearing) {
        return "G," + t + "," + String.format(Locale.ROOT, "%.7f,%.7f,%.1f,%.2f,", lat, lon, acc, speed)
                + (Float.isNaN(bearing) ? "" : String.format(Locale.ROOT, "%.1f", bearing));
    }

    public static String sLine(long t, long offsetMs) { return "S," + t + "," + offsetMs; }

    public static String aLine(long t, float mean, float max) {
        return "A," + t + "," + String.format(Locale.ROOT, "%.2f,%.2f", mean, max);
    }

    /** 1人分のファイルを読む。形式が違えば IOException。 */
    public static PlayerLog read(BufferedReader in) throws IOException {
        PlayerLog l = new PlayerLog();
        String line = in.readLine();
        if (line == null || !line.trim().startsWith("#MATCHUP")) throw new IOException("マッチアップ分析の記録ファイルではありません");
        boolean meta = false;
        int lineNo = 1;
        Model.LongList offsets = new Model.LongList();
        while ((line = in.readLine()) != null) {
            lineNo++;
            if (line.isEmpty()) continue;
            try {
                if (line.startsWith("#META")) {
                    for (String kv : line.split(",")) {
                        int eq = kv.indexOf('=');
                        if (eq < 0) continue;
                        String k = kv.substring(0, eq), v = kv.substring(eq + 1);
                        switch (k) {
                            case "code": l.matchCode = v; break;
                            case "team": l.team = "B".equals(v) ? TEAM_B : TEAM_A; break;
                            case "number": l.number = Integer.parseInt(v); break;
                            case "role": l.role = "DEFENDER".equals(v) ? ROLE_DEFENDER : ROLE_ATTACKER; break;
                            case "start": l.startMs = Long.parseLong(v); break;
                            default: break;
                        }
                    }
                    meta = true;
                    continue;
                }
                String[] f = line.split(",", -1);
                switch (f[0]) {
                    case "R": {
                        int peerTeam = "B".equals(f[2]) ? TEAM_B : TEAM_A;
                        if (meta && peerTeam == l.team) break; // 味方どうしの電波は解析に使わないので読み飛ばす（メモリ節約）
                        long t = Long.parseLong(f[1]); int num = Integer.parseInt(f[3]); float rssi = Float.parseFloat(f[4]);
                        l.rT.add(t); l.rPeer.add(peerTeam * 100 + num); l.rRssi.add(rssi); // 全部読めてから追加する（途中で壊れた行で列がずれないように）
                        break;
                    }
                    case "G":
                    {
                        long t = Long.parseLong(f[1]); double la = Double.parseDouble(f[2]), lo = Double.parseDouble(f[3]);
                        float acc = Float.parseFloat(f[4]);
                        float sp = f[5].isEmpty() ? Float.NaN : Float.parseFloat(f[5]);
                        float br = f.length < 7 || f[6].isEmpty() ? Float.NaN : Float.parseFloat(f[6]);
                        l.gT.add(t); l.gLat.add(la); l.gLon.add(lo); l.gAcc.add(acc); l.gSpeed.add(sp); l.gBearing.add(br);
                        break;
                    }
                    case "S":
                        offsets.add(Long.parseLong(f[2]));
                        break;
                    case "A":
                    {
                        long t = Long.parseLong(f[1]); float mean = Float.parseFloat(f[2]), max = Float.parseFloat(f[3]);
                        l.aT.add(t); l.aMean.add(mean); l.aMax.add(max);
                        break;
                    }
                    default: break;
                }
            } catch (RuntimeException e) {
                // 記録途中で電池が切れた等で最後の行が壊れていることがあるので、その行だけ飛ばす
                if (lineNo < 3) throw new IOException("ファイルの形式が正しくありません（" + lineNo + "行目）");
            }
        }
        if (!meta) throw new IOException("選手情報（チーム・背番号）が見つかりません");
        if (offsets.n >= 3) { // スマホの時計のずれをGPS時刻で補正する（中央値）
            long[] o = java.util.Arrays.copyOf(offsets.a, offsets.n);
            java.util.Arrays.sort(o);
            long off = o[o.length / 2];
            l.clockOffsetMs = off;
            for (int i = 0; i < l.rT.n; i++) l.rT.a[i] += off;
            for (int i = 0; i < l.gT.n; i++) l.gT.a[i] += off;
            for (int i = 0; i < l.aT.n; i++) l.aT.a[i] += off;
            l.startMs += off;
        }
        return l;
    }

    /** 1人分のデータをファイル形式で書き出す（デモデータの保存・テスト用）。 */
    public static void write(PlayerLog l, Writer w) throws IOException {
        w.write(MAGIC); w.write('\n');
        w.write(metaLine(l.matchCode, l.team, l.number, l.role, l.startMs)); w.write('\n');
        for (int i = 0; i < l.rT.n; i++) { int k = l.rPeer.a[i]; w.write(rLine(l.rT.a[i], k / 100, k % 100, l.rRssi.a[i])); w.write('\n'); }
        for (int i = 0; i < l.gT.n; i++) { w.write(gLine(l.gT.a[i], l.gLat.a[i], l.gLon.a[i], l.gAcc.a[i], l.gSpeed.a[i], l.gBearing.a[i])); w.write('\n'); }
        for (int i = 0; i < l.aT.n; i++) { w.write(aLine(l.aT.a[i], l.aMean.a[i], l.aMax.a[i])); w.write('\n'); }
    }
}
