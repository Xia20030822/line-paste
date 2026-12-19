package com.linepaste.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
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
 * Floating window (overlay): a draggable bubble that expands into a small panel showing the
 * current line with a "copy next line" button, so the queue can be driven without leaving
 * the game. Kept alive by a foreground service.
 */
public class FloatingService extends Service {
    public static boolean isRunning = false;

    private static final String CHANNEL_ID = "linepaste_float";
    private static final int NOTIFICATION_ID = 101;
    private static final String POS_PREFS = "linepaste_float_pos";

    private static final int INK = 0xFF1B2A3A;
    private static final int TEAL = 0xFF00746F;
    private static final int MUTED = 0xFF6B7280;
    private static final int BORDER = 0xFFC8D2DC;
    private static final int SOFT = 0xFFEEF8F7;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout rootView;
    private TextView bubbleView;
    private LinearLayout panelView;
    private TextView counterView;
    private TextView currentView;
    private Button copyBtn;
    private Button prevBtn;
    private Button resetBtn;
    private Button autoBtn;
    private boolean attached = false;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences.OnSharedPreferenceChangeListener prefListener;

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
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());

        prefListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
            public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                main.post(new Runnable() {
                    public void run() { refresh(); }
                });
            }
        };
        getSharedPreferences("linepaste_queue", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener);
        AutoEngine.listener = new Runnable() {
            public void run() { refresh(); }
        };

        if (Settings.canDrawOverlays(this)) {
            attachOverlay();
        } else {
            toast("没有悬浮窗权限，请回到 App 开启");
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!attached && Settings.canDrawOverlays(this)) attachOverlay();
        refresh();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        AutoEngine.listener = null;
        if (AutoEngine.running) AutoEngine.stop(null);
        if (prefListener != null) {
            try {
                getSharedPreferences("linepaste_queue", MODE_PRIVATE)
                        .unregisterOnSharedPreferenceChangeListener(prefListener);
            } catch (Exception ignored) {
            }
        }
        if (attached && rootView != null) {
            try {
                wm.removeView(rootView);
            } catch (Exception ignored) {
            }
        }
        attached = false;
        rootView = null;
        super.onDestroy();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "悬浮窗", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_linepaste)
                .setContentTitle("梗力收购工具 悬浮窗运行中")
                .setContentText("点按回到 App；可在 App 内关闭悬浮窗")
                .setContentIntent(pi)
                .setOngoing(true);
        return b.build();
    }

    // ---------------------------------------------------------------- overlay UI

    private void attachOverlay() {
        if (attached) return;

        rootView = new FrameLayout(this);

        // ---- collapsed bubble ----
        bubbleView = new TextView(this);
        bubbleView.setText("粘");
        bubbleView.setTextColor(Color.WHITE);
        bubbleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bubbleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setBackground(box(TEAL, 0, 24));
        bubbleView.setPadding(dp(14), dp(11), dp(14), dp(11));
        bubbleView.setElevation(dp(6));
        bubbleView.setMinWidth(dp(60));
        bubbleView.setOnTouchListener(new DragListener(true));
        rootView.addView(bubbleView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- expanded panel ----
        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setBackground(box(Color.WHITE, TEAL, 14));
        panelView.setElevation(dp(8));
        panelView.setPadding(dp(12), dp(10), dp(12), dp(12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        counterView = new TextView(this);
        counterView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        counterView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        counterView.setTextColor(TEAL);
        header.addView(counterView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView collapseBtn = new TextView(this);
        collapseBtn.setText("—");
        collapseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        collapseBtn.setTextColor(TEAL);
        collapseBtn.setPadding(dp(10), dp(2), dp(4), dp(4));
        collapseBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { collapse(); }
        });
        header.addView(collapseBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panelView.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        currentView = new TextView(this);
        currentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        currentView.setTextColor(INK);
        currentView.setBackground(box(SOFT, 0, 8));
        currentView.setPadding(dp(10), dp(6), dp(10), dp(6));
        currentView.setMaxLines(3);
        currentView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams curLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        curLp.setMargins(0, dp(6), 0, dp(8));
        panelView.addView(currentView, curLp);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        copyBtn = makeButton("复制下一条", true, 48, 16);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doCopy(); }
        });
        prevBtn = makeButton("上一条", false, 48, 14);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doPrev(); }
        });
        row1.addView(copyBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(dp(64), dp(48));
        prevLp.setMargins(dp(6), 0, 0, 0);
        row1.addView(prevBtn, prevLp);
        panelView.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        resetBtn = makeButton("重置", false, 36, 13);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doReset(); }
        });
        row2.addView(resetBtn, new LinearLayout.LayoutParams(dp(64), dp(36)));
        TextView hint = new TextView(this);
        hint.setText("复制后：到输入框长按 → 粘贴");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(MUTED);
        hint.setGravity(Gravity.END);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hintLp.setMargins(dp(6), 0, 0, 0);
        row2.addView(hint, hintLp);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.setMargins(0, dp(6), 0, 0);
        panelView.addView(row2, row2Lp);

        autoBtn = makeButton("▶ 自动发送", true, 44, 15);
        autoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleAuto(); }
        });
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        autoLp.setMargins(0, dp(8), 0, 0);
        panelView.addView(autoBtn, autoLp);

        counterView.setOnTouchListener(new DragListener(false));
        panelView.setVisibility(View.GONE);
        rootView.addView(panelView, new FrameLayout.LayoutParams(dp(268), ViewGroup.LayoutParams.WRAP_CONTENT));

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences pos = getSharedPreferences(POS_PREFS, MODE_PRIVATE);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.x = pos.getInt("x", Math.max(0, dm.widthPixels - dp(84)));
        lp.y = pos.getInt("y", Math.max(0, dm.heightPixels / 3));

        try {
            wm.addView(rootView, lp);
            attached = true;
            isRunning = true;
            refresh();
        } catch (Exception e) {
            toast("悬浮窗添加失败：" + e.getClass().getSimpleName());
            stopSelf();
        }
    }

    private Button makeButton(String text, boolean primary, float heightDp, float textSp) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setTypeface(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL);
        b.setBackground(box(primary ? TEAL : Color.WHITE, primary ? TEAL : BORDER, 10));
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setMinimumHeight(dp(heightDp));
        b.setMinHeight(dp(heightDp));
        return b;
    }

    /** Drag to move the overlay; a tap (movement below touch slop) toggles expand on the bubble. */
    private final class DragListener implements View.OnTouchListener {
        private final boolean tapToggles;
        private float downRawX, downRawY;
        private int startX, startY;
        private boolean moved;

        DragListener(boolean tapToggles) {
            this.tapToggles = tapToggles;
        }

        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) (e.getRawX() - downRawX);
                    int dy = (int) (e.getRawY() - downRawY);
                    if (!moved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) moved = true;
                    if (moved) {
                        lp.x = startX + dx;
                        lp.y = startY + dy;
                        clampPosition();
                        try {
                            wm.updateViewLayout(rootView, lp);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved) {
                        if (tapToggles) expand();
                    } else {
                        savePosition();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (moved) savePosition();
                    return true;
            }
            return false;
        }
    }

    private void clampPosition() {
        if (rootView == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = rootView.getWidth();
        int h = rootView.getHeight();
        int maxX = Math.max(0, dm.widthPixels - w);
        int maxY = Math.max(0, dm.heightPixels - h);
        if (lp.x < 0) lp.x = 0;
        if (lp.y < 0) lp.y = 0;
        if (lp.x > maxX) lp.x = maxX;
        if (lp.y > maxY) lp.y = maxY;
    }

    private void savePosition() {
        if (lp == null) return;
        getSharedPreferences(POS_PREFS, MODE_PRIVATE).edit()
                .putInt("x", lp.x).putInt("y", lp.y).apply();
    }

    private void expand() {
        if (rootView == null) return;
        bubbleView.setVisibility(View.GONE);
        panelView.setVisibility(View.VISIBLE);
        refresh();
        // after the wider panel is laid out, keep it on screen
        rootView.post(new Runnable() {
            public void run() {
                clampPosition();
                try {
                    if (attached) wm.updateViewLayout(rootView, lp);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void collapse() {
        if (rootView == null) return;
        panelView.setVisibility(View.GONE);
        bubbleView.setVisibility(View.VISIBLE);
        savePosition();
        refresh();
    }

    // ---------------------------------------------------------------- actions

    private void refresh() {
        if (rootView == null) return;
        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        int n = lines.length;
        if (bubbleView != null) {
            if (AutoEngine.running) {
                String tag = AutoEngine.waitingTurn ? "等待 " : "自动 ";
                bubbleView.setText(tag + Math.min(idx + 1, Math.max(n, 1)) + "/" + n);
            }
            else if (n == 0) bubbleView.setText("粘 0/0");
            else if (idx >= n) bubbleView.setText("粘 ✓");
            else bubbleView.setText("粘 " + (idx + 1) + "/" + n);
        }
        if (counterView == null || copyBtn == null) return;
        if (autoBtn != null) autoBtn.setText(AutoEngine.running ? "■ 停止自动发送" : "▶ 自动发送");
        if (n == 0) {
            counterView.setText("还没有文本");
            currentView.setText("请先打开「鹊可の梗力收购工具」App，粘贴文本并点「保存并启用」。");
            copyBtn.setEnabled(false);
            copyBtn.setText("复制下一条");
            prevBtn.setEnabled(false);
            resetBtn.setEnabled(false);
        } else if (idx >= n) {
            counterView.setText("全部 " + n + " 条已完成");
            currentView.setText("最后一条：" + lines[n - 1]);
            copyBtn.setEnabled(false);
            copyBtn.setText("已全部完成");
            prevBtn.setEnabled(true);
            resetBtn.setEnabled(true);
        } else {
            counterView.setText("第 " + (idx + 1) + " / " + n + " 条" + (idx > 0 ? " · 已复制 " + idx + " 条" : ""));
            currentView.setText(lines[idx]);
            copyBtn.setEnabled(true);
            copyBtn.setText("复制下一条");
            prevBtn.setEnabled(idx > 0);
            resetBtn.setEnabled(true);
        }
    }

    /**
     * Direct clipboard write is only allowed for the focused app or the active IME on Android 10+.
     * So: on Android 9- always write directly; on Android 10+ write directly only when
     * 「鹊可の梗力收购工具」：悬浮窗面板的「复制下一条」。
     * Writing the clipboard is allowed from any app on Android 10+ (only reading is restricted
     * to the focused app / default IME), so the overlay always writes directly — no activity is
     * launched, nothing pops over the game.
     */
    private void doCopy() {
        String[] lines = QueueStore.lines(this);
        int n = lines.length;
        if (n == 0) {
            toast("请先在「鹊可の梗力收购工具」App 中导入文本");
            return;
        }
        int idx = QueueStore.index(this);
        if (idx >= n) {
            toast("全部 " + n + " 条已完成，点「重置」重新开始");
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                toast("系统剪贴板不可用");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("梗力收购", lines[idx]));
            QueueStore.advance(this);
            refresh();
            toast("已复制第 " + (idx + 1) + " 条，请到输入框长按 → 粘贴");
        } catch (Exception e) {
            toast("写入剪贴板失败，请改用「梗力收购键盘」输入");
        }
    }

    private void toggleAuto() {
        if (AutoEngine.running) {
            AutoEngine.stop("已停止自动发送");
            refresh();
            return;
        }
        AutoEngine.start(this);
        if (AutoEngine.running) collapse();
        refresh();
    }

    private void doPrev() {
        int n = QueueStore.count(this);
        if (n == 0) return;
        int idx = QueueStore.index(this);
        if (idx > 0) QueueStore.setIndex(this, idx - 1);
        refresh();
    }

    private void doReset() {
        if (QueueStore.count(this) == 0) return;
        QueueStore.reset(this);
        refresh();
        toast("进度已重置为第 1 条");
    }
}