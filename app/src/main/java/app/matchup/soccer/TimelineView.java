package app.matchup.soccer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

import java.util.List;

import app.matchup.soccer.analysis.Model.Bin;

/** 試合の流れ：上の帯が攻勢（A青・B橙）、下の棒がマッチ数。 */
public class TimelineView extends View {
    private List<Bin> bins;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TimelineView(Context c) {
        super(c);
        text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
        text.setColor(Ui.MUTED);
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void setBins(List<Bin> b) { bins = b; invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(getContext(), 210));
    }

    @Override protected void onDraw(Canvas c) {
        if (bins == null || bins.isEmpty()) return;
        float W = getWidth(), H = getHeight();
        float d = getResources().getDisplayMetrics().density;
        float top = 18 * d, bandH = 22 * d, gapY = 26 * d, labelH = 20 * d;
        float barTop = top + bandH + gapY, barBottom = H - labelH;
        int n = bins.size();
        float colW = W / n, inner = Math.max(2 * d, colW * 0.18f);
        int max = 1;
        for (Bin b : bins) max = Math.max(max, b.matches);

        text.setTextAlign(Paint.Align.LEFT);
        c.drawText("攻勢（A青・B橙）", 0, top - 5 * d, text);
        c.drawText("マッチ数", 0, barTop - 8 * d, text);
        text.setTextAlign(Paint.Align.CENTER);

        for (int i = 0; i < n; i++) {
            Bin b = bins.get(i);
            float x0 = i * colW + inner / 2, x1 = (i + 1) * colW - inner / 2, w = x1 - x0;
            // 攻勢の帯
            float aW = (float) (w * b.aAttackShare), bW = (float) (w * b.bAttackShare);
            fill.setColor(0xFFE6E9EF); c.drawRoundRect(new RectF(x0, top, x1, top + bandH), 4 * d, 4 * d, fill);
            fill.setColor(Ui.TEAM_A); c.drawRect(x0, top, x0 + aW, top + bandH, fill);
            fill.setColor(Ui.TEAM_B); c.drawRect(x1 - bW, top, x1, top + bandH, fill);
            // マッチ数の棒
            float bh = (barBottom - barTop - 16 * d) * b.matches / max;
            fill.setColor(Ui.PITCH);
            c.drawRoundRect(new RectF(x0, barBottom - bh, x1, barBottom), 3 * d, 3 * d, fill);
            text.setColor(Ui.INK);
            c.drawText(String.valueOf(b.matches), (x0 + x1) / 2, barBottom - bh - 4 * d, text);
            text.setColor(Ui.MUTED);
            if (n <= 12 || i % 2 == 0) c.drawText(Math.round(b.startMin) + "分", (x0 + x1) / 2, H - 4 * d, text);
        }
    }
}
