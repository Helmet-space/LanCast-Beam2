package com.lancast.screenlink.receiver;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/** Centers a child (the SurfaceView) at a fixed video aspect ratio, letterboxing it. */
public final class AspectRatioLayout extends FrameLayout {
    private float aspectRatio;

    public AspectRatioLayout(Context context) {
        super(context);
    }

    public AspectRatioLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AspectRatioLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setAspectRatio(int width, int height) {
        if (width > 0 && height > 0) {
            aspectRatio = width / (float) height;
        } else {
            aspectRatio = 0f;
        }
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);

        if (getChildCount() == 0) {
            return;
        }
        View child = getChildAt(0);
        int childWidth = width;
        int childHeight = height;
        if (aspectRatio > 0f) {
            float parentRatio = width / (float) height;
            if (parentRatio > aspectRatio) {
                childHeight = height;
                childWidth = Math.round(height * aspectRatio);
            } else {
                childWidth = width;
                childHeight = Math.round(width / aspectRatio);
            }
        }
        child.measure(MeasureSpec.makeMeasureSpec(Math.max(1, childWidth), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(1, childHeight), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (getChildCount() == 0) {
            return;
        }
        View child = getChildAt(0);
        int childWidth = child.getMeasuredWidth();
        int childHeight = child.getMeasuredHeight();
        int x = (getWidth() - childWidth) / 2;
        int y = (getHeight() - childHeight) / 2;
        child.layout(x, y, x + childWidth, y + childHeight);
    }
}
