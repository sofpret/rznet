package id.rznet.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Grafik kecil riwayat redaman (dBm) satu pelanggan. Setiap titik: {waktu, rx}. */
final class SignalChart extends View {
    private static final int TEXT = 0xFF65718A, LINE = 0xFF2F6BFF,
            OK = 0xFF12936B, WARN = 0xFFD97706, BAD = 0xFFE5484D;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<double[]> data;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.ROOT),
            day = new SimpleDateFormat("d/M HH:mm", Locale.ROOT);

    SignalChart(Context c, List<double[]> data) {
        super(c);
        this.data = data;
        setContentDescription("Grafik riwayat redaman");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float w = getWidth(), top = 14 * d, bottom = 16 * d, h = getHeight() - top - bottom;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(TEXT);
        paint.setTextSize(11 * d);
        if (data.isEmpty() || h <= 0) {
            canvas.drawText("Belum ada data redaman", 0, 12 * d, paint);
            return;
        }
        double best = -60, worst = 0;                     // best = paling atas
        for (double[] p : data) {
            best = Math.max(best, p[1]);
            worst = Math.min(worst, p[1]);
        }
        double pad = Math.max(2, (best - worst) * 0.1);
        best += pad;
        worst -= pad;

        // Garis batas: di bawah -24 mulai jelek, di bawah -27 gawat.
        paint.setTextSize(10 * d);
        for (double[] limit : new double[][]{{-24, WARN}, {-27, BAD}}) {
            float y = y(limit[0], top, h, best, worst);
            if (y <= top || y >= top + h) continue;
            paint.setColor((int) limit[1]);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(d);
            canvas.drawLine(0, y, w, y, paint);
            paint.setStyle(Paint.Style.FILL);
            String t = (int) limit[0] + " dBm";
            canvas.drawText(t, w - paint.measureText(t), y - 2 * d, paint);
        }

        Path path = new Path();
        float lastX = 0, lastY = 0;
        for (int i = 0; i < data.size(); i++) {
            lastX = data.size() == 1 ? w / 2 : w * i / (data.size() - 1);
            lastY = y(data.get(i)[1], top, h, best, worst);
            if (i == 0) path.moveTo(lastX, lastY); else path.lineTo(lastX, lastY);
        }
        paint.setStrokeWidth(2.5f * d);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(LINE);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(lastX, lastY, 3 * d, paint);

        double last = data.get(data.size() - 1)[1];
        paint.setColor(last <= -27 ? BAD : last <= -24 ? WARN : OK);
        paint.setFakeBoldText(true);
        String now = String.format(Locale.ROOT, "%.1f dBm", last);
        canvas.drawText(now, w - paint.measureText(now), 11 * d, paint);
        paint.setFakeBoldText(false);
        paint.setColor(TEXT);
        canvas.drawText(span((long) data.get(0)[0]), 0, top + h + 12 * d, paint);
        String end = span((long) data.get(data.size() - 1)[0]);
        canvas.drawText(end, w - paint.measureText(end), top + h + 12 * d, paint);
    }

    private float y(double rx, float top, float h, double best, double worst) {
        return (float) (top + h - (rx - worst) / (best - worst) * h);
    }

    private String span(long at) {
        return (android.text.format.DateUtils.isToday(at) ? clock : day).format(new Date(at));
    }
}
