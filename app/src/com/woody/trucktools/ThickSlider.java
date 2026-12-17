package com.woody.trucktools;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** A thick, rounded, finger-sized slider (phone control-center style). Value 0..max. */
final class ThickSlider extends View {
    interface OnChange { void changed(int value); }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path clip = new Path();
    private int max = 100, value;
    private OnChange listener;

    ThickSlider(Context c, int max, int value, OnChange l) {
        super(c);
        this.max = Math.max(1, max);
        this.value = Math.min(this.max, Math.max(0, value));
        this.listener = l;
        track.setColor(0xFF2A323B);
        fill.setColor(Ui.TEXT);
    }

    int value() { return value; }

    /** Moves the slider without telling the listener. */
    void set(int v) {
        value = Math.min(max, Math.max(0, v));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float r = getHeight() / 2.6f;
        box.set(0, 0, getWidth(), getHeight());
        clip.reset();
        clip.addRoundRect(box, r, r, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        c.drawRect(box, track);
        c.drawRect(0, 0, getWidth() * (value / (float) max), getHeight(), fill);
        c.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                // fall through
            case MotionEvent.ACTION_MOVE:
                int v = Math.round(max * Math.min(1f, Math.max(0f, e.getX() / Math.max(1, getWidth()))));
                if (v != value) {
                    value = v;
                    invalidate();
                    if (listener != null) listener.changed(v);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
