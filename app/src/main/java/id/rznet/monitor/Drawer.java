package id.rznet.monitor;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

/** Menu samping geser, tanpa library tambahan. */
final class Drawer extends FrameLayout {
    private final View shade, panel;
    private final int width, edge;
    private float downX, downY;
    private boolean open;

    Drawer(Context c, View content, View panel) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        width = (int) (250 * d);
        edge = (int) (48 * d);
        this.panel = panel;
        shade = new View(c);
        shade.setBackgroundColor(0x99000000);
        shade.setOnClickListener(v -> close());
        addView(content, new LayoutParams(-1, -1));
        addView(shade, new LayoutParams(-1, -1));
        addView(panel, new LayoutParams(width, -1));
        panel.setClickable(true);
        panel.setTranslationX(-width);
        panel.setVisibility(INVISIBLE);
        shade.setVisibility(GONE);
    }

    boolean isOpen() { return open; }

    void open() {
        open = true;
        panel.setVisibility(VISIBLE);
        shade.setVisibility(VISIBLE);
        shade.setAlpha(0);
        shade.animate().alpha(1).setDuration(220).withEndAction(null);
        panel.animate().translationX(0).setDuration(220).withEndAction(null);
    }

    void close() {
        open = false;
        shade.animate().alpha(0).setDuration(200).withEndAction(() -> shade.setVisibility(GONE));
        panel.animate().translationX(-width).setDuration(200)
                .withEndAction(() -> panel.setVisibility(INVISIBLE));
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            float dx = e.getX() - downX, dy = Math.abs(e.getY() - downY);
            if (Math.abs(dx) > edge / 2f && Math.abs(dx) > dy * 1.5f) {
                if (!open && downX < edge && dx > 0) { open(); return true; }
                if (open && dx < 0) { close(); return true; }
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) { return true; }
}
