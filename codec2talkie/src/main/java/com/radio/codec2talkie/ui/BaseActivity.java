package com.radio.codec2talkie.ui;

import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

public abstract class BaseActivity extends AppCompatActivity {

    private View statusBarBackground;

    private int baseLeft;
    private int baseTop;
    private int baseRight;
    private int baseBottom;
    private boolean haveBasePadding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        int primaryColor = getPrimaryColor();
        boolean primaryIsLight =
                ColorUtils.calculateLuminance(primaryColor) > 0.5;

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(
                        getWindow(),
                        getWindow().getDecorView());

        controller.setAppearanceLightStatusBars(primaryIsLight);
        applyInsets();
    }

    private int getPrimaryColor() {
        TypedValue value = new TypedValue();

        boolean found = getTheme().resolveAttribute(
                androidx.appcompat.R.attr.colorPrimary,
                value,
                true);

        if (!found) {
            throw new IllegalStateException(
                    "The activity theme must define colorPrimary.");
        }

        if (value.resourceId != 0) {
            return ContextCompat.getColor(this, value.resourceId);
        }

        return value.data;
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        applyInsets();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applyInsets();
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        applyInsets();
    }

    private void applyInsets() {
        View content = findViewById(android.R.id.content);
        if (content == null) return;

        if (!haveBasePadding) {
            baseLeft = content.getPaddingLeft();
            baseTop = content.getPaddingTop();
            baseRight = content.getPaddingRight();
            baseBottom = content.getPaddingBottom();
            haveBasePadding = true;
        }

        ensureStatusBarBackground();

        ViewCompat.setOnApplyWindowInsetsListener(content, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());

            view.setPadding(
                    baseLeft + bars.left,
                    baseTop + bars.top,
                    baseRight + bars.right,
                    baseBottom + bars.bottom);

            ViewGroup.LayoutParams params =
                    statusBarBackground.getLayoutParams();

            if (params.height != bars.top) {
                params.height = bars.top;
                statusBarBackground.setLayoutParams(params);
            }

            return windowInsets;
        });

        ViewCompat.requestApplyInsets(content);
    }

    private void ensureStatusBarBackground() {
        if (statusBarBackground != null) return;

        View decor = getWindow().getDecorView();
        if (!(decor instanceof ViewGroup)) return;

        statusBarBackground = new View(this);
        statusBarBackground.setBackgroundColor(getPrimaryColor());
        statusBarBackground.setClickable(false);
        statusBarBackground.setFocusable(false);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                Gravity.TOP);

        //((ViewGroup) decor).addView(statusBarBackground, params);
        ((ViewGroup) decor).addView(statusBarBackground, 0, params);
    }
}