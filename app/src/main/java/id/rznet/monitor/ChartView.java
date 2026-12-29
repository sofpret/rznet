package id.rznet.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.List;

/** Grafik garis trafik masuk dan keluar. Setiap titik: {masuk, keluar} dalam bit per detik. */
final class ChartView extends View {
    static final int IN = 0xFF2F6BFF, OUT = 0xFF0E9F8E;
    static final int POINTS = 60;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<double[]> data;

    ChartView(Context c, List<double[]> data) {
        super(c);
        this.data = data;
        setContentDescription("Grafik trafik masuk dan keluar");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float w = getWidth(), top = 18 * d, h = getHeight() - top - 4 * d;
        double max = 1_000_000;
        for (double[] p : data) max = Math.max(max, Math.max(p[0], p[1]));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(d);
        paint.setColor(0xFFE6EAF2);
        for (int i = 0; i <= 2; i++) canvas.drawLine(0, top + h * i / 2, w, top + h * i / 2, paint);
        for (int series = 0; series < 2; series++) {
            Path path = new Path();
            for (int i = 0; i < data.size(); i++) {
                float x = w * (POINTS - data.size() + i) / (POINTS - 1);
                float y = top + h - (float) (data.get(i)[series] / max) * h;
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            paint.setStrokeWidth(2.5f * d);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(series == 0 ? IN : OUT);
            canvas.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF65718A);
        paint.setTextSize(11 * d);
        canvas.drawText(Customer.speed(max) + "bps", 0, 12 * d, paint);
    }
}
