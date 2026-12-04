package com.yg.shelf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

/**
 * 竖向连续阅读：所有页由一个 View 自己布局、绘制、处理触摸。
 * 不依赖 ListView，所以缩放 / 拖动 / 点击全部由这里说了算。
 */
public class VerticalReader extends View {

    public interface Host {
        int pageCount();

        /** 1 起的页码，未解码好返回 null */
        Bitmap bitmap(int page);

        /** 高宽比 h/w */
        float aspect(int page);

        void onPageChanged(int page);
    }

    private final Host host;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint bgPaint = new Paint();
    private final OverScroller scroller;

    private float zoom = 1f;
    private float scroll;
    private float[] tops = new float[0];
    private float[] heights = new float[0];
    private float contentH;
    private int width;
    private int currentPage = 1;

    private float downX, downY, lastY;
    private long downTime;
    private boolean dragged;
    private boolean scaling;
    private VelocityTracker vt;

    private OnPageTurn onPageTurn;
    private OnTapAt onTap;
    private ScaleGestureDetector scaleDetector;

    public VerticalReader(Context c, Host host) {
        super(c);
        this.host = host;
        this.scroller = new OverScroller(c);
        this.vt = VelocityTracker.obtain();
        this.scaleDetector = new ScaleGestureDetector(c,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        setZoom(getZoom() * d.getScaleFactor());
                        return true;
                    }
                });
        bgPaint.setColor(Color.BLACK);
        setBackgroundColor(Color.BLACK);
    }

    public void setOnPageTurn(OnPageTurn l) {
        onPageTurn = l;
    }

    public void setOnTap(OnTapAt r) {
        onTap = r;
    }

    public interface OnPageTurn {
        void turn(int dir);   // -1 上一页，+1 下一页
    }

    public interface OnTapAt {
        void tap(float x, float width);
    }

    public float getZoom() {
        return zoom;
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public void setZoom(float z) {
        float old = zoom;
        zoom = Math.max(1f, Math.min(3f, z));
        if (Math.abs(zoom - old) < 0.001f) {
            return;
        }
        float anchor = currentPage >= 1 && currentPage <= tops.length
                ? tops[currentPage - 1] : scroll;
        float ratio = scroll - anchor;
        layoutPages();
        scroll = tops[Math.max(0, Math.min(tops.length - 1, currentPage - 1))] + ratio * (zoom / old);
        clampScroll();
        invalidate();
        report();
    }

    public void jumpTo(int page) {
        if (tops.length == 0) {
            return;
        }
        int p = Math.max(1, Math.min(tops.length, page));
        scroll = tops[p - 1];
        clampScroll();
        invalidate();
        report();
    }

    private void layoutPages() {
        int n = host.pageCount();
        if (width <= 0) {
            return;
        }
        tops = new float[n];
        heights = new float[n];
        float y = 0;
        float pw = width * zoom;
        for (int i = 0; i < n; i++) {
            float aspect = host.aspect(i + 1);
            float h = pw * aspect;
            tops[i] = y;
            heights[i] = h;
            y += h;
        }
        contentH = y;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        width = w;
        layoutPages();
        jumpTo(Math.max(1, currentPage));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), bgPaint);
        int n = tops.length;
        for (int i = 0; i < n; i++) {
            float top = tops[i] - scroll;
            float bottom = top + heights[i];
            if (bottom < 0 || top > getHeight()) {
                continue;
            }
            Bitmap bm = host.bitmap(i + 1);
            if (bm == null) {
                paint.setColor(Color.parseColor("#151A20"));
                canvas.drawRect(0, top, getWidth(), bottom, paint);
                paint.setColor(Color.parseColor("#5B636D"));
                paint.setTextSize(28f);
                canvas.drawText("加载中…", getWidth() / 2f - 40, top + 60, paint);
                continue;
            }
            Rect dst = new Rect(0, Math.round(top), getWidth(), Math.round(bottom));
            canvas.drawBitmap(bm, null, dst, paint);
        }
    }

    private void clampScroll() {
        float max = Math.max(0, contentH - getHeight());
        if (scroll < 0) {
            scroll = 0;
        }
        if (scroll > max) {
            scroll = max;
        }
    }

    private void report() {
        if (tops.length == 0) {
            return;
        }
        float mid = scroll + getHeight() / 2f;
        int page = 1;
        for (int i = 0; i < tops.length; i++) {
            if (mid >= tops[i]) {
                page = i + 1;
            } else {
                break;
            }
        }
        if (page != currentPage) {
            currentPage = page;
            host.onPageChanged(page);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scroller.forceFinished(true);
                downX = e.getX();
                downY = e.getY();
                lastY = downY;
                downTime = System.currentTimeMillis();
                dragged = false;
                scaling = false;
                vt.clear();
                vt.addMovement(e);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                scaling = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                vt.addMovement(e);
                if (e.getPointerCount() > 1) {
                    scaling = true;
                    return true;
                }
                float dy = e.getY() - lastY;
                lastY = e.getY();
                if (Math.abs(e.getY() - downY) > Ui.dp(getContext(), 8)
                        || Math.abs(e.getX() - downX) > Ui.dp(getContext(), 8)) {
                    dragged = true;
                }
                scroll -= dy;
                clampScroll();
                invalidate();
                report();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                scaling = e.getPointerCount() > 2;
                lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                vt.addMovement(e);
                vt.computeCurrentVelocity(1000);
                float vy = vt.getYVelocity();
                long dt = System.currentTimeMillis() - downTime;
                boolean tap = !dragged && !scaling && dt < 320;
                if (tap) {
                    handleTap(e.getX());
                    return true;
                }
                scroller.fling(0, (int) scroll, 0, (int) -vy, 0, 0,
                        (int) -Math.max(0, contentH - getHeight()), 0);
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                vt.clear();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void handleTap(float x) {
        float w = getWidth();
        if (onTap != null) {
            onTap.tap(x, w);
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scroll = scroller.getCurrY();
            clampScroll();
            invalidate();
            report();
        }
    }
}
