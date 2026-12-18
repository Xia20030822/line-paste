package com.linepaste.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * Auto mode: for each queued line → put it on the clipboard → tap the calibrated input box →
 * paste (accessibility ACTION_PASTE; fallback: long-press + click the visible "粘贴" item) →
 * tap the calibrated send button → wait the configured send interval → next line.
 */
final class AutoEngine {
    static boolean running = false;
    static Runnable listener;        // set by FloatingService to refresh its panel
    static String lastMessage = "";  // for UI status

    static final String K_INTERVAL = "auto_interval";
    static final String K_INPUT_WAIT = "auto_input_wait";
    static final String K_X = "auto_x";
    static final String K_Y = "auto_y";
    static final String K_SEND_X = "auto_send_x";
    static final String K_SEND_Y = "auto_send_y";

    static final int DEFAULT_INTERVAL = 3000;
    static final int DEFAULT_INPUT_WAIT = 800;
    static final int MIN_INTERVAL = 1000;
    static final int MAX_INTERVAL = 600000;
    static final int PASTE_TO_SEND_MS = 350;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Context app;

    private AutoEngine() {}

    static boolean hasPoints(Context c) {
        return QueueStore.getInt(c, K_X, -1) >= 0 && QueueStore.getInt(c, K_Y, -1) >= 0
                && QueueStore.getInt(c, K_SEND_X, -1) >= 0 && QueueStore.getInt(c, K_SEND_Y, -1) >= 0;
    }

    static int interval(Context c) {
        int v = QueueStore.getInt(c, K_INTERVAL, DEFAULT_INTERVAL);
        if (v < MIN_INTERVAL) v = MIN_INTERVAL;
        if (v > MAX_INTERVAL) v = MAX_INTERVAL;
        return v;
    }

    static int inputWait(Context c) {
        int v = QueueStore.getInt(c, K_INPUT_WAIT, DEFAULT_INPUT_WAIT);
        if (v < 200) v = 200;
        if (v > 10000) v = 10000;
        return v;
    }

    private static void toast(String msg) {
        if (app != null) Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
    }

    private static void notifyListener() {
        Runnable l = listener;
        if (l != null) l.run();
    }

    static void start(Context c) {
        app = c.getApplicationContext();
        if (running) return;
        if (!AutoClickService.isReady()) {
            lastMessage = "未开启无障碍服务「鹊可の自动发送助手」";
            toast("请先在 App 的「4 自动发送」里点「去开启无障碍」");
            notifyListener();
            return;
        }
        if (!hasPoints(app)) {
            lastMessage = "尚未校准坐标";
            toast("请先在 App 里点「坐标校准」，把准星拖到输入框和发送按钮上");
            notifyListener();
            return;
        }
        String[] lines = QueueStore.lines(app);
        if (lines.length == 0) {
            lastMessage = "还没有文本";
            toast("请先导入并保存文本");
            notifyListener();
            return;
        }
        if (QueueStore.index(app) >= lines.length) QueueStore.reset(app);
        running = true;
        lastMessage = "自动发送中…";
        notifyListener();
        handler.removeCallbacks(step);
        handler.removeCallbacks(afterInputTap);
        handler.removeCallbacks(clickPasteMenu);
        handler.removeCallbacks(afterPaste);
        handler.postDelayed(step, 250);
    }

    static void stop(String msg) {
        boolean was = running;
        running = false;
        handler.removeCallbacks(step);
        handler.removeCallbacks(afterInputTap);
        handler.removeCallbacks(clickPasteMenu);
        handler.removeCallbacks(afterPaste);
        if (msg != null) {
            lastMessage = msg;
            toast(msg);
        }
        if (was) notifyListener();
    }

    private static final Runnable step = new Runnable() {
        public void run() {
            if (!running) return;
            if (!AutoClickService.isReady()) {
                stop("无障碍服务已断开，自动发送已停止");
                return;
            }
            Context c = app;
            String[] lines = QueueStore.lines(c);
            int idx = QueueStore.index(c);
            if (idx >= lines.length) {
                stop("全部 " + lines.length + " 条已自动发送完成");
                return;
            }
            String line = lines[idx];
            try {
                ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) {
                    stop("系统剪贴板不可用");
                    return;
                }
                cm.setPrimaryClip(ClipData.newPlainText("梗力收购", line));
            } catch (Exception e) {
                stop("写入剪贴板失败");
                return;
            }
            int x = QueueStore.getInt(c, K_X, -1);
            int y = QueueStore.getInt(c, K_Y, -1);
            lastMessage = "第 " + (idx + 1) + " 条：点输入框";
            notifyListener();
            AutoClickService svc = AutoClickService.get();
            if (svc == null || !svc.tap(x, y)) {
                stop("手势点击失败，请重试");
                return;
            }
            handler.postDelayed(afterInputTap, inputWait(c));
        }
    };

    private static final Runnable afterInputTap = new Runnable() {
        public void run() {
            if (!running) return;
            AutoClickService svc = AutoClickService.get();
            if (svc == null) {
                stop("无障碍服务已断开，自动发送已停止");
                return;
            }
            if (svc.pasteFocused()) {
                handler.postDelayed(afterPaste, PASTE_TO_SEND_MS);
                return;
            }
            // Fallback: long-press the input box, then click the visible "粘贴" menu item.
            int x = QueueStore.getInt(app, K_X, -1);
            int y = QueueStore.getInt(app, K_Y, -1);
            svc.longPress(x, y, 650);
            handler.postDelayed(clickPasteMenu, 500);
        }
    };

    private static final Runnable clickPasteMenu = new Runnable() {
        public void run() {
            if (!running) return;
            AutoClickService svc = AutoClickService.get();
            if (svc == null) {
                stop("无障碍服务已断开，自动发送已停止");
                return;
            }
            if (svc.clickText("粘贴")) {
                handler.postDelayed(afterPaste, 400);
            } else {
                stop("没找到「粘贴」按钮：请确认游戏输入框能正常弹出并能粘贴，再调大「输入框弹出等待」后重试");
            }
        }
    };

    private static final Runnable afterPaste = new Runnable() {
        public void run() {
            if (!running) return;
            AutoClickService svc = AutoClickService.get();
            if (svc == null) {
                stop("无障碍服务已断开，自动发送已停止");
                return;
            }
            int sx = QueueStore.getInt(app, K_SEND_X, -1);
            int sy = QueueStore.getInt(app, K_SEND_Y, -1);
            svc.tap(sx, sy);
            QueueStore.advance(app);
            int idx = QueueStore.index(app);
            String[] lines = QueueStore.lines(app);
            lastMessage = "已发送 " + idx + " / " + lines.length + " 条";
            notifyListener();
            int wait = interval(app) - inputWait(app) - PASTE_TO_SEND_MS;
            if (wait < 300) wait = 300;
            handler.postDelayed(step, wait);
        }
    };
}