package id.rznet.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.widget.LinearLayout;

/** Menu bawah bergaya kaca. Blur asli di Android 12+, selain itu putih tembus pandang. */
final class GlassBar extends LinearLayout {
    private final View behind;
    private final Path clip = new Path();
    private RenderNode node;
    private boolean broken;

    GlassBar(Context c, View behind) {
        super(c);
        this.behind = behind;
        setWillNotDraw(false);
        getViewTreeObserver().addOnScrollChangedListener(this::invalidate);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float radius = 28 * getResources().getDisplayMetrics().density;
        clip.rewind();
        clip.addRoundRect(new RectF(0, 0, getWidth(), getHeight()), radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        boolean blurred = false;
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated() && !broken) {
            try {
                drawBlur(canvas);
                blurred = true;
            } catch (RuntimeException e) {
                broken = true;
            }
        }
        canvas.drawColor(blurred ? 0xA6FFFFFF : 0xEBFFFFFF);
        canvas.restore();
    }

    private void drawBlur(Canvas canvas) {
        if (node == null) {
            node = new RenderNode("glass");
            node.setRenderEffect(RenderEffect.createBlurEffect(40, 40, Shader.TileMode.CLAMP));
        }
        node.setPosition(0, 0, getWidth(), getHeight());
        RecordingCanvas c = node.beginRecording();
        try {
            c.drawColor(0xFFF3F6FB);
            c.translate(behind.getLeft() - getLeft(), behind.getTop() - getTop());
            behind.draw(c);
        } finally {
            node.endRecording();
        }
        canvas.drawRenderNode(node);
    }
}
