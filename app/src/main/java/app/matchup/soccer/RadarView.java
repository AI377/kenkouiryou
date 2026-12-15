package app.matchup.soccer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.TypedValue;
import android.view.View;

/**
 * 仮想実験中の「まわりの様子」：自分が中央、上が攻める向き。
 * 円は 2m（近い）・5m（中間）・10m・20m。近いほど広く見えるよう平方根の目盛り。
 */
public class RadarView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int oppColor = Ui.TEAM_B;

    public RadarView(Context c) {
        super(c);
        tx.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
        tx.setTextAlign(Paint.Align.CENTER);
    }

    void setOpponentColor(int c) { oppColor = c; }

    @Override protected void onMeasure(int w, int h) {
        int size = Math.min(MeasureSpec.getSize(w), Ui.dp(getContext(), 300));
        setMeasuredDimension(MeasureSpec.getSize(w), size);
    }

    private float r(float meters, float R) { return (float) (R * Math.sqrt(Math.min(meters, 20f) / 20f)); }

    @Override protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight(), cx = W / 2, cy = H / 2, R = Math.min(W, H) / 2 - Ui.dp(getContext(), 14);
        float d = getResources().getDisplayMetrics().density;
        p.setStyle(Paint.Style.FILL); p.setColor(Ui.PITCH);
        c.drawCircle(cx, cy, R + 10 * d, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f * d);
        float[] rings = {2, 5, 10, 20};
        String[] names = {"2m 近い", "5m 中間", "10m", "20m"};
        tx.setColor(0xCCFFFFFF);
        for (int i = 0; i < rings.length; i++) {
            p.setColor(i < 2 ? 0xFFFFFFFF : 0x66FFFFFF);
            c.drawCircle(cx, cy, r(rings[i], R), p);
            c.drawText(names[i], cx + r(rings[i], R) * 0.72f, cy - r(rings[i], R) * 0.72f, tx);
        }
        // 攻める向き
        p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
        Path a = new Path();
        a.moveTo(cx, cy - R - 6 * d); a.lineTo(cx - 7 * d, cy - R + 6 * d); a.lineTo(cx + 7 * d, cy - R + 6 * d); a.close();
        c.drawPath(a, p);
        tx.setColor(Color.WHITE);
        c.drawText("攻める向き", cx, cy - R + 20 * d, tx);
        // 自分
        p.setColor(Color.WHITE); c.drawCircle(cx, cy, 8 * d, p);
        c.drawText("自分", cx, cy + 24 * d, tx);
        // 仮想の相手
        float[][] v = VirtualOpponents.view;
        String[] lb = VirtualOpponents.labels;
        for (int k = 0; k < v.length; k++) {
            float fx = v[k][0], fy = v[k][1], dist = v[k][2];
            float rr = r(dist, R), ang = (float) Math.atan2(fy, fx); // fx=前、fy=左
            float x = cx - rr * (float) Math.sin(ang), y = cy - rr * (float) Math.cos(ang);
            p.setColor(oppColor); c.drawCircle(x, y, 9 * d, p);
            p.setColor(Color.WHITE); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); c.drawCircle(x, y, 9 * d, p); p.setStyle(Paint.Style.FILL);
            tx.setColor(Color.WHITE);
            c.drawText((k < lb.length ? lb[k] : "") + " " + String.format(java.util.Locale.ROOT, "%.1fm", dist), x, y - 13 * d, tx);
        }
    }
}
