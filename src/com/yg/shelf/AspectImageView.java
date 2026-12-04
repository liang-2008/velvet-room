package com.yg.shelf;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * 按真实宽高比定高的 ImageView：父容器给多宽，就自己算多高，
 * 不再依赖「屏幕宽 × 比例」估算（对话框有留白时那个估算会差 8%，看着就像图被切了）。
 */
public class AspectImageView extends ImageView {

    private float ratio;   // 宽 / 高

    public AspectImageView(Context c) {
        super(c);
    }

    public AspectImageView(Context c, AttributeSet a) {
        super(c, a);
    }

    public void setAspect(int w, int h) {
        ratio = (w <= 0 || h <= 0) ? 0f : (float) w / (float) h;
        requestLayout();
    }

    public float aspect() {
        return ratio;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        if (ratio > 0f) {
            int w = getMeasuredWidth();
            if (w > 0) {
                int h = Math.round(w / ratio);
                setMeasuredDimension(w, h);
            }
        }
    }
}
