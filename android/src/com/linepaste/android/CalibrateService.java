package com.linepaste.android;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Calibration overlay: a draggable crosshair (and a small bottom bar) placed above everything.
 * The user drags the crosshair onto the game's input box and send button and taps "设为…" for each.
 * The two windows are WRAP_CONTENT + NOT_TOUCH_MODAL, so all other touches still go to the game.
 */
public class CalibrateService extends Service {
    public static boolean isRunning = false;

    private static final int TEAL = 0xFF00746F;
    private static final int INK = 0xFF1B2A3A;
    private static final int BORDER = 0xFFC8D2DC;

    private WindowManager wm;
    private View crossView;
    private LinearLayout barView;
    private WindowManager.LayoutParams crossLp;
    private TextView posView;
    private TextView savedView;

    private int crossX, crossY; // screen px of the crosshair centre
    private int size, half;

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private GradientDrawable box(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        size = dp(64);
        half = size / 2;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        crossX = dm.widthPixels / 2;
        crossY = dm.heightPixels / 3;

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

        // ---- crosshair window ----
        crossView = new CrossView(this, size);
        crossLp = new WindowManager.LayoutParams(size, size, type, baseFlags, PixelFormat.TRANSLUCENT);
        crossLp.gravity = Gravity.TOP | Gravity.START;
        crossLp.x = crossX - half;
        crossLp.y = crossY - half;
        crossView.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;

            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = crossLp.x;
                        startY = crossLp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int nx = startX + (int) (e.getRawX() - downRawX);
                        int ny = startY + (int) (e.getRawY() - downRawY);
                        android.util.DisplayMetrics d = getResources().getDisplayMetrics();
                        if (nx < 0) nx = 0;
                        if (ny < 0) ny = 0;
                        if (nx > d.widthPixels - size) nx = d.widthPixels - size;
                        if (ny > d.heightPixels - size) ny = d.heightPixels - size;
                        crossLp.x = nx;
                        crossLp.y = ny;
                        crossX = nx + half;
                        crossY = ny + half;
                        try {
                            wm.updateViewLayout(crossView, crossLp);
                        } catch (Exception ignored) {
                        }
                        updatePosText();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        crossX = crossLp.x + half;
                        crossY = crossLp.y + half;
                        updatePosText();
                        return true;
                }
                return false;
            }
        });

        // ---- bottom control bar window ----
        barView = new LinearLayout(this);
        barView.setOrientation(LinearLayout.VERTICAL);
        barView.setBackground(box(Color.WHITE, TEAL, 14));
        barView.setPadding(dp(12), dp(10), dp(12), dp(12));

        TextView title = new TextView(this);
        title.setText("坐标校准：把准星拖到目标上，再点对应按钮（可先拖到屏幕边缘让出视野）");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        title.setTextColor(INK);
        title.setMaxWidth(dp(320));
        barView.addView(title);

        posView = new TextView(this);
        posView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        posView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        posView.setTextColor(TEAL);
        posView.setPadding(0, dp(4), 0, dp(2));
        barView.addView(posView);

        savedView = new TextView(this);
        savedView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        savedView.setTextColor(0xFF6B7280);
        savedView.setPadding(0, 0, 0, dp(6));
        barView.addView(savedView);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button setInput = makeButton("设为输入框", true);
        Button setSend = makeButton("设为发送按钮", true);
        Button done = makeButton("完成", false);
        row.addView(setInput);
        row.addView(setSend);
        row.addView(done);
        barView.addView(row);

        setInput.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                QueueStore.setInt(CalibrateService.this, AutoEngine.K_X, crossX);
                QueueStore.setInt(CalibrateService.this, AutoEngine.K_Y, crossY);
                toast("已记录输入框位置 (" + crossX + ", " + crossY + ")");
                updatePosText();
            }
        });
        setSend.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                QueueStore.setInt(CalibrateService.this, AutoEngine.K_SEND_X, crossX);
                QueueStore.setInt(CalibrateService.this, AutoEngine.K_SEND_Y, crossY);
                toast("已记录发送按钮位置 (" + crossX + ", " + crossY + ")");
                updatePosText();
            }
        });
        done.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean ok = AutoEngine.hasPoints(CalibrateService.this);
                toast(ok ? "坐标已保存" : "还缺坐标：请分别点「设为输入框」「设为发送按钮」");
                stopSelf();
            }
        });

        WindowManager.LayoutParams barLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type, baseFlags, PixelFormat.TRANSLUCENT);
        barLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        barLp.y = dp(40);

        try {
            wm.addView(crossView, crossLp);
            wm.addView(barView, barLp);
            isRunning = true;
            updatePosText();
        } catch (Exception e) {
            toast("校准浮层添加失败：" + e.getClass().getSimpleName());
            stopSelf();
        }
    }

    private Button makeButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setBackground(box(primary ? TEAL : Color.WHITE, primary ? TEAL : BORDER, 10));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setMinimumHeight(dp(42));
        b.setMinHeight(dp(42));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void updatePosText() {
        if (posView != null) posView.setText("准星位置：(" + crossX + ", " + crossY + ")");
        if (savedView != null) {
            int ix = QueueStore.getInt(this, AutoEngine.K_X, -1);
            int iy = QueueStore.getInt(this, AutoEngine.K_Y, -1);
            int sx = QueueStore.getInt(this, AutoEngine.K_SEND_X, -1);
            int sy = QueueStore.getInt(this, AutoEngine.K_SEND_Y, -1);
            String in = ix < 0 ? "未设置" : "(" + ix + ", " + iy + ")";
            String sd = sx < 0 ? "未设置" : "(" + sx + ", " + sy + ")";
            savedView.setText("已保存  输入框：" + in + "   发送按钮：" + sd);
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        try {
            if (crossView != null) wm.removeView(crossView);
        } catch (Exception ignored) {
        }
        try {
            if (barView != null) wm.removeView(barView);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    /** Ring + crosshair drawn with a thick outline so it stays visible on any background. */
    private static class CrossView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int s;

        CrossView(Context c, int size) {
            super(c);
            s = size;
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x5500746F);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Math.max(2f, size * 0.06f));
            ring.setColor(Color.WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Math.max(2f, size * 0.055f));
            line.setColor(TEAL);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = s / 2f, cy = s / 2f;
            float r = s / 2f - s * 0.08f;
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);
            canvas.drawLine(cx, s * 0.02f, cx, s * 0.30f, line);
            canvas.drawLine(cx, s * 0.70f, cx, s * 0.98f, line);
            canvas.drawLine(s * 0.02f, cy, s * 0.30f, cy, line);
            canvas.drawLine(s * 0.70f, cy, s * 0.98f, cy, line);
            canvas.drawCircle(cx, cy, s * 0.05f, line);
        }
    }
}