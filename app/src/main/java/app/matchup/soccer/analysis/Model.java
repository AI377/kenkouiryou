package app.matchup.soccer.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 記録データと解析結果のデータ型。Android に依存しない純Javaコード。 */
public final class Model {
    private Model() {}

    public static final int TEAM_A = 0, TEAM_B = 1;
    public static final int ROLE_ATTACKER = 0, ROLE_DEFENDER = 1;

    public static String teamName(int t) { return t == TEAM_A ? "A" : "B"; }
    public static String roleName(int r) { return r == ROLE_ATTACKER ? "アタッカー" : "ディフェンダー"; }

    // ---------- 可変長の配列（大量の記録を軽く持つため） ----------
    public static final class LongList {
        public long[] a = new long[1024]; public int n;
        public void add(long v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    }
    public static final class IntList {
        public int[] a = new int[1024]; public int n;
        public void add(int v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    }
    public static final class FloatList {
        public float[] a = new float[1024]; public int n;
        public void add(float v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    }
    public static final class DoubleList {
        public double[] a = new double[256]; public int n;
        public void add(double v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    }

    /** 選手1人のスマホが記録したデータ。 */
    public static final class PlayerLog {
        public String matchCode = "";
        public int team, number, role;
        public long startMs;
        public long clockOffsetMs; // GPS時刻に合わせるために足した値
        // 受信した他の選手の電波（0.25秒ごとの平均）
        public final LongList rT = new LongList();
        public final IntList rPeer = new IntList();   // team*100 + number
        public final FloatList rRssi = new FloatList();
        // GPS
        public final LongList gT = new LongList();
        public final DoubleList gLat = new DoubleList(), gLon = new DoubleList();
        public final FloatList gAcc = new FloatList(), gSpeed = new FloatList(), gBearing = new FloatList(); // 方位が無いときは NaN
        // 加速度（0.25秒ごとの平均と最大、m/s²）
        public final LongList aT = new LongList();
        public final FloatList aMean = new FloatList(), aMax = new FloatList();

        public int key() { return team * 100 + number; }
        public String label() { return teamName(team) + "-" + number; }
        public long firstMs() {
            long m = Long.MAX_VALUE;
            if (rT.n > 0) m = Math.min(m, rT.a[0]);
            if (gT.n > 0) m = Math.min(m, gT.a[0]);
            if (aT.n > 0) m = Math.min(m, aT.a[0]);
            return m == Long.MAX_VALUE ? startMs : m;
        }
        public long lastMs() {
            long m = Long.MIN_VALUE;
            if (rT.n > 0) m = Math.max(m, rT.a[rT.n - 1]);
            if (gT.n > 0) m = Math.max(m, gT.a[gT.n - 1]);
            if (aT.n > 0) m = Math.max(m, aT.a[aT.n - 1]);
            return m == Long.MIN_VALUE ? startMs : m;
        }
    }

    /** ゴール位置と攻撃方向。 */
    public static final class Field {
        public double g1Lat = Double.NaN, g1Lon = Double.NaN, g2Lat = Double.NaN, g2Lon = Double.NaN;
        /** 前半にチームAが攻めるゴール（1 または 2）。 */
        public int aAttacksInFirstHalf = 2;
        /** 後半の開始（記録開始からの分）。0以下なら後半なし。 */
        public double secondHalfStartMin = 45;
        /** 攻勢を推定しない（仮想の相手との1対1の実験など、チームの形が無いとき）。 */
        public boolean noPhase;
        public boolean valid() {
            return !Double.isNaN(g1Lat) && !Double.isNaN(g1Lon) && !Double.isNaN(g2Lat) && !Double.isNaN(g2Lon)
                    && (Math.abs(g1Lat - g2Lat) + Math.abs(g1Lon - g2Lon)) > 1e-5;
        }
    }

    // ---------- 結果 ----------
    public enum Outcome {
        BREAK("突破", true), SHAKE("振り切り", true), MARK("マーク維持", false), PUSH("押し戻し", false),
        UNDECIDED("判定不能", false), NEUTRAL("中立", false);
        public final String jp; public final boolean attackerWins;
        Outcome(String jp, boolean atk) { this.jp = jp; this.attackerWins = atk; }
        public boolean decisive() { return this == BREAK || this == SHAKE || this == MARK || this == PUSH; }
        public boolean defenderWins() { return this == MARK || this == PUSH; }
    }

    public static final class MatchRec {
        public double startSec, endSec;
        public int atk = -1, def = -1;      // 選手インデックス（中立のときは p1, p2 を入れる）
        public int p1, p2;
        public boolean neutral;
        public boolean atkOutside, defOutside; // 本来の役割と違う側でマッチしたか
        public boolean twoOnOne;              // アタッカーが同時に2人以上を引きつけた
        public int initiator = -1;            // 自分から寄せた選手
        public int handoverTo = -1;           // 受け渡し先のディフェンダー
        public Outcome outcome = Outcome.UNDECIDED;
        public double durationSec() { return endSec - startSec; }
        public boolean isOutsideFor(int p) { return (p == atk && atkOutside) || (p == def && defOutside); }
    }

    public static final class PlayerStat {
        public int idx, team, number, role;
        public String label;
        public double playedMin;
        // 役割スコアと＋α
        public double rating = 1500, partPts, winPts, total;
        public int roleWins, roleLosses;
        public int breaks, shakes, marks, pushes, handovers, attracts;
        public int outsideMatches, outsideInitiated, outsideWins, outsideLosses;
        public double outsideRatePer10;
        public boolean alphaIsReference;
        public int matches, undecided;
        // 参考数値
        public double matchesPer10, oppStrength, approachSec, half1WinRate = Double.NaN, half2WinRate = Double.NaN;
        public int sprints, forwardSprints, lineBreaks, entries;
        public double maxSpeedKmh, distanceM, forwardM;
        // データ品質
        public double rssiPerSec, gpsPerSec;
        // マッチアップ
        public int mainOpp = -1, secondOpp = -1, mainCount;
        public double mainSec, secondSec;
        public boolean mainIsMultiple;

        public double roleWinRate() { int d = roleWins + roleLosses; return d == 0 ? Double.NaN : (double) roleWins / d; }
        public double undecidedRate() { return matches == 0 ? Double.NaN : (double) undecided / matches; }
    }

    public static final class Bin {
        public double startMin, endMin;
        public double aAttackShare, bAttackShare;
        public int matches, sprintsA, sprintsB, entriesA, entriesB;
    }

    public static final class Result {
        public final List<PlayerStat> players = new ArrayList<>();
        public final List<MatchRec> matches = new ArrayList<>();
        public final List<Bin> bins = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public double durationSec, aAttackSec, bAttackSec;
        public int[] outcomeCounts = new int[Outcome.values().length];
        public int nOutside, nTwoOnOne;
        public String matchCode = "";
        /** 0.25秒ごとの攻勢（0=A, 1=B, -1=どちらでもない）。検証用。 */
        public byte[] phase;
    }
}
