package com.linepaste.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int INK = 0xFF1B2A3A;
    private static final int TEAL = 0xFF00746F;
    private static final int MUTED = 0xFF6B7280;
    private static final int BORDER = 0xFFC8D2DC;
    private static final int BG = 0xFFF4F7FA;
    private static final int SOFT = 0xFFEEF8F7;

    private EditText source;
    private TextView countView;
    private TextView progressView;
    private TextView currentView;
    private Button saveBtn;
    private Button resetBtn;
    private Button clearBtn;
    private Button copyBtn;
    private Button nextBtn;
    private TextView floatStatus;
    private Button floatOnBtn;
    private Button floatOffBtn;
    private TextView accStatus;
    private TextView coordStatus;
    private EditText intervalEdit;
    private EditText inputWaitEdit;
    private Button openAccBtn;
    private Button calibrateBtn;
    private Button startAutoBtn;
    private Button stopAutoBtn;
    private boolean loading;
    private static final int REQ_NOTIF = 7;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        loading = true;
        source.setText(QueueStore.getSource(this));
        loading = false;
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) startFloatService();
    }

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

    private TextView section(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setTextColor(INK);
        v.setPadding(0, dp(14), 0, dp(6));
        return v;
    }

    private Button button(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, primary ? 15 : 14);
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setTypeface(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL);
        b.setBackground(box(primary ? TEAL : Color.WHITE, primary ? TEAL : BORDER, 10));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(6), dp(3), 0);
        return lp;
    }

    private LinearLayout.LayoutParams block() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        return lp;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("鹊可の梗力收购工具");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(INK);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("安卓版 v1.2 · 一次导入多行文本：专用键盘逐条写入 / 悬浮窗逐条复制 / 无障碍自动发送（可设发送间隔）。");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setTextColor(MUTED);
        sub.setPadding(0, dp(2), 0, dp(4));
        root.addView(sub);

        root.addView(section("1  粘贴原始文本（每行一条，自动跳过空行）"));

        source = new EditText(this);
        source.setGravity(Gravity.TOP | Gravity.START);
        source.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        source.setHorizontallyScrolling(false);
        source.setVerticalScrollBarEnabled(true);
        source.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        source.setTextColor(INK);
        source.setHint("在这里粘贴多行文本，例如每行一个价格或一句话…");
        source.setHintTextColor(0xFF9AA5B1);
        source.setBackground(box(Color.WHITE, BORDER, 10));
        source.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(source, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
        source.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (!loading) refresh();
            }
        });

        countView = new TextView(this);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        countView.setTextColor(MUTED);
        countView.setPadding(dp(2), dp(6), 0, 0);
        root.addView(countView);

        LinearLayout row1 = row();
        saveBtn = button("保存并启用", true);
        resetBtn = button("重置进度", false);
        clearBtn = button("清空", false);
        row1.addView(saveBtn, weight());
        row1.addView(resetBtn, weight());
        row1.addView(clearBtn, weight());
        root.addView(row1, block());

        root.addView(section("2  使用进度"));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(SOFT, 0, 12));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));

        progressView = new TextView(this);
        progressView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        progressView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        progressView.setTextColor(TEAL);
        card.addView(progressView);

        currentView = new TextView(this);
        currentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        currentView.setTextColor(INK);
        currentView.setPadding(0, dp(8), 0, dp(2));
        currentView.setMaxLines(4);
        currentView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(currentView);

        LinearLayout row2 = row();
        copyBtn = button("复制当前条到剪贴板", false);
        nextBtn = button("已粘贴，下一条 →", false);
        row2.addView(copyBtn, weight());
        row2.addView(nextBtn, weight());
        card.addView(row2);
        root.addView(card, block());

        root.addView(section("3  悬浮窗（可选）"));
        floatStatus = new TextView(this);
        floatStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        floatStatus.setTextColor(MUTED);
        floatStatus.setPadding(dp(2), 0, 0, 0);
        root.addView(floatStatus);
        LinearLayout rowFloat = row();
        floatOnBtn = button("开启悬浮窗", true);
        floatOffBtn = button("关闭悬浮窗", false);
        rowFloat.addView(floatOnBtn, weight());
        rowFloat.addView(floatOffBtn, weight());
        root.addView(rowFloat, block());

        LinearLayout row3 = row();
        Button openIme = button("去启用输入法", true);
        Button pickIme = button("切换输入法", false);
        row3.addView(openIme, weight());
        row3.addView(pickIme, weight());
        root.addView(row3, block());

        root.addView(section("4  自动发送（无障碍，可选）"));
        accStatus = new TextView(this);
        accStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        accStatus.setTextColor(MUTED);
        accStatus.setPadding(dp(2), 0, dp(2), 0);
        root.addView(accStatus);
        coordStatus = new TextView(this);
        coordStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        coordStatus.setTextColor(MUTED);
        coordStatus.setPadding(dp(2), dp(4), dp(2), 0);
        root.addView(coordStatus);
        LinearLayout rowAcc = row();
        openAccBtn = button("去开启无障碍", true);
        calibrateBtn = button("坐标校准（拖准星）", false);
        rowAcc.addView(openAccBtn, weight());
        rowAcc.addView(calibrateBtn, weight());
        root.addView(rowAcc, block());

        LinearLayout rowNum = row();
        rowNum.setGravity(Gravity.CENTER_VERTICAL);
        TextView l1 = new TextView(this);
        l1.setText("发送间隔(ms)");
        l1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        l1.setTextColor(INK);
        rowNum.addView(l1);
        intervalEdit = numEdit(String.valueOf(AutoEngine.interval(this)));
        rowNum.addView(intervalEdit);
        TextView l2 = new TextView(this);
        l2.setText("输入框弹出等待(ms)");
        l2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        l2.setTextColor(INK);
        rowNum.addView(l2);
        inputWaitEdit = numEdit(String.valueOf(AutoEngine.inputWait(this)));
        rowNum.addView(inputWaitEdit);
        root.addView(rowNum, block());

        LinearLayout rowAuto = row();
        startAutoBtn = button("▶ 开始自动发送", true);
        stopAutoBtn = button("■ 停止自动发送", false);
        rowAuto.addView(startAutoBtn, weight());
        rowAuto.addView(stopAutoBtn, weight());
        root.addView(rowAuto, block());

        TextView autoHint = new TextView(this);
        autoHint.setText("自动流程：把本条写入剪贴板 → 点按「输入框」→ 粘贴 → 点按「发送按钮」→ 等待「发送间隔」→ 下一条。\n"
                + "• 发送间隔＝两次发送之间的总时间，调大就会更慢，用来避开游戏冷却（最小 1000ms）。\n"
                + "• 输入框弹出等待＝点输入框后给键盘/输入框出现留的时间，游戏卡就调大。\n"
                + "• 发言检测：点输入框后如果键盘没弹出（非发言环节 / 别人的回合），会自动等待，约每 3 秒再点一次输入框试探；轮到你发言或进入自由发言能输入时，自动接着发当前这一条，不会跳过。\n"
                + "• 开始前若系统键盘已经开着，会自动先按一次「返回」把键盘收起，再开始，避免开头几条贴不上。\n"
                + "• 坐标要先「坐标校准」：把准星拖到游戏输入框上点「设为输入框」，再拖到发送按钮上点「设为发送按钮」，点「完成」。\n"
                + "• 自动发送开始后，用悬浮窗小球上的「■ 停止」或 App 里的「停止自动发送」随时停下。");
        autoHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        autoHint.setTextColor(MUTED);
        autoHint.setLineSpacing(dp(3), 1f);
        autoHint.setPadding(0, dp(4), 0, 0);
        root.addView(autoHint);

        root.addView(section("5  使用步骤"));
        TextView steps = new TextView(this);
        steps.setText("① 在上方粘贴文本，点「保存并启用」。\n"
                + "② 点「去启用输入法」，在系统设置里打开「鹊可の梗力收购键盘」并设为当前输入法。\n"
                + "③ 打开《星布谷地》并点游戏里的输入框，弹出键盘后切换到「鹊可の梗力收购键盘」（键盘上的「其他键盘」按钮）。\n"
                + "④ 键盘上会显示「第 1 / N 条」和当前文本，点大按钮「输入这一条 → 下一条」，这一条就写进输入框，同时自动准备下一条。\n"
                + "⑤ 在游戏里点发送 / 确认后，再次点大按钮输入下一条。\n"
                + "⑥ 可选·悬浮窗：点「开启悬浮窗」并按提示授权后，游戏画面上会出现可拖动的「粘 x/N」小球。点小球展开面板 → 点「复制下一条」→ 到游戏输入框长按 → 粘贴。不弹界面、不打断游戏。\n"
                + "⑦ 可选·自动发送：开启无障碍「鹊可の自动发送助手」→「坐标校准」设好输入框和发送按钮 → 填好「发送间隔」→ 点「开始自动发送」（或在悬浮窗面板里点「▶ 自动发送」）。");
        steps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        steps.setTextColor(INK);
        steps.setLineSpacing(dp(4), 1f);
        root.addView(steps);

        root.addView(section("说明与限制"));
        TextView notes = new TextView(this);
        notes.setText("• 不联网、不申请网络权限；文本、进度、坐标和间隔只保存在本机。\n"
                + "• 手动模式（键盘 / 悬浮窗）不会自动发送、不会点游戏按钮；只有你主动开启「自动发送」时才会按校准坐标点「输入框 → 粘贴 → 发送」。\n"
                + "• 安卓系统不允许普通应用监听别的应用里的 Ctrl+V，所以键盘方式改成「专用输入法」：把每一条直接写进当前输入框。\n"
                + "• v1.2 修复：悬浮窗「复制下一条」只写剪贴板，不再弹出任何界面（安卓只限制「读」剪贴板，后台「写」是允许的）。\n"
                + "• v1.3 新增：自动发送时检测「能否发言」——点输入框后若键盘没出现（非发言环节）就原地等待并定时重试，直到轮到自己发言或自由发言才继续发送当前条；开始前若键盘已开着会先按「返回」收起。\n"
                + "• 自动发送依赖无障碍服务的手势点击；不同游戏对「粘贴」的响应不同：会先尝试对聚焦输入框执行系统粘贴动作，不行再长按输入框找「粘贴」菜单。若游戏既不吃系统粘贴也没有「粘贴」菜单，自动发送会停下并提示。\n"
                + "• 「能否发言」是靠检测键盘/可编辑输入框是否出现来判断的（经验判断），若游戏用其他方式提示发言状态，可能仍需要手动停止。60 秒结束的瞬间如果正在发送某一条，那一条仍可能没发出去。\n"
                + "• 仍需在《星布谷地》安卓端实测；自动发送的坐标、等待时间可能要在真机上多调几次。");
        notes.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        notes.setTextColor(MUTED);
        notes.setLineSpacing(dp(3), 1f);
        root.addView(notes);

        saveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doSave(); }
        });
        resetBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doReset(); }
        });
        clearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doClear(); }
        });
        copyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doCopy(); }
        });
        nextBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doNext(); }
        });
        openIme.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openImeSettings(); }
        });
        pickIme.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showImePicker(); }
        });
        floatOnBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doShowFloat(); }
        });
        floatOffBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doHideFloat(); }
        });
        openAccBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doOpenAccessibility(); }
        });
        calibrateBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doCalibrate(); }
        });
        startAutoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveAutoSettings(); doStartAuto(); }
        });
        stopAutoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doStopAuto(); }
        });

        return scroll;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void doSave() {
        String text = source.getText().toString();
        int n = QueueStore.split(text).length;
        if (n == 0) {
            toast("请先输入至少一条非空文本");
            return;
        }
        QueueStore.saveSource(this, text);
        refresh();
        toast("已保存 " + n + " 条，进度重置为第 1 条");
    }

    private void doReset() {
        if (QueueStore.count(this) == 0) {
            toast("还没有保存的文本");
            return;
        }
        QueueStore.reset(this);
        refresh();
        toast("进度已重置为第 1 条");
    }

    private void doClear() {
        loading = true;
        source.setText("");
        loading = false;
        QueueStore.saveSource(this, "");
        refresh();
        toast("已清空文本和进度");
    }

    private void doCopy() {
        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        if (lines.length == 0) {
            toast("还没有保存的文本，请先点「保存并启用」");
            return;
        }
        if (idx >= lines.length) {
            toast("全部条目已触发完毕，可点「重置进度」重新开始");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            toast("系统剪贴板不可用");
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText("梗力收购", lines[idx]));
        toast("已复制第 " + (idx + 1) + " 条，请到游戏输入框长按粘贴");
    }

    private void doNext() {
        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        if (lines.length == 0) {
            toast("还没有保存的文本，请先点「保存并启用」");
            return;
        }
        if (idx >= lines.length) {
            toast("全部条目已触发完毕，可点「重置进度」重新开始");
            return;
        }
        QueueStore.advance(this);
        refresh();
    }

    private void openImeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (Exception e) {
            toast("请手动打开：系统设置 → 输入法 → 启用「鹊可の梗力收购键盘」");
        }
    }

    private void showImePicker() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showInputMethodPicker();
                return;
            }
        } catch (Exception ignored) {
        }
        toast("请在键盘上点「其他键盘」切换");
    }

    private void doShowFloat() {
        if (!Settings.canDrawOverlays(this)) {
            toast("请先允许「显示在其他应用上层」，返回后再点「开启悬浮窗」");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                } catch (Exception ignored) {
                    toast("请手动打开：系统设置 → 应用 → 特殊应用权限 → 显示在其他应用上层");
                }
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            return;
        }
        startFloatService();
    }

    private void startFloatService() {
        try {
            Intent i = new Intent(this, FloatingService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            toast("悬浮窗已开启，可拖动到任意位置");
        } catch (Exception e) {
            toast("悬浮窗启动失败：" + e.getMessage());
        }
    }

    private void doHideFloat() {
        try {
            stopService(new Intent(this, FloatingService.class));
            toast("悬浮窗已关闭");
        } catch (Exception ignored) {
        }
        floatStatus.postDelayed(new Runnable() {
            public void run() { refreshFloatStatus(); }
        }, 300);
    }

    private void refreshFloatStatus() {
        if (floatStatus == null) return;
        boolean can = Settings.canDrawOverlays(this);
        if (FloatingService.isRunning) {
            floatStatus.setText("状态：运行中 · 拖动小球移动位置，点小球展开面板");
        } else if (!can) {
            floatStatus.setText("状态：未开启 · 尚未授予「显示在其他应用上层」权限");
        } else {
            floatStatus.setText("状态：未开启 · 已授权，可点「开启悬浮窗」");
        }
    }

    private EditText numEdit(String value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(value);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setTextColor(INK);
        e.setBackground(box(Color.WHITE, BORDER, 8));
        e.setPadding(dp(8), dp(4), dp(8), dp(4));
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), dp(2), dp(10), 0);
        e.setLayoutParams(lp);
        return e;
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private void saveAutoSettings() {
        int iv = parseInt(intervalEdit.getText().toString(), AutoEngine.DEFAULT_INTERVAL);
        if (iv < AutoEngine.MIN_INTERVAL) iv = AutoEngine.MIN_INTERVAL;
        if (iv > AutoEngine.MAX_INTERVAL) iv = AutoEngine.MAX_INTERVAL;
        int iw = parseInt(inputWaitEdit.getText().toString(), AutoEngine.DEFAULT_INPUT_WAIT);
        if (iw < 200) iw = 200;
        if (iw > 10000) iw = 10000;
        QueueStore.setInt(this, AutoEngine.K_INTERVAL, iv);
        QueueStore.setInt(this, AutoEngine.K_INPUT_WAIT, iw);
        intervalEdit.setText(String.valueOf(iv));
        inputWaitEdit.setText(String.valueOf(iw));
    }

    private void doOpenAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            toast("请在无障碍列表里找到「鹊可の自动发送助手」并开启");
        } catch (Exception e) {
            toast("请手动打开：系统设置 → 无障碍 → 鹊可の自动发送助手");
        }
    }

    private void doCalibrate() {
        if (!Settings.canDrawOverlays(this)) {
            toast("请先允许「显示在其他应用上层」，返回后再点「坐标校准」");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        if (CalibrateService.isRunning) {
            toast("校准浮层已经在屏幕上");
            return;
        }
        try {
            startService(new Intent(this, CalibrateService.class));
            toast("切到游戏：把准星拖到输入框点「设为输入框」，拖到发送按钮点「设为发送按钮」，再点「完成」");
        } catch (Exception e) {
            toast("校准浮层启动失败：" + e.getMessage());
        }
    }

    private void doStartAuto() {
        if (!AutoClickService.isReady()) {
            toast("请先点「去开启无障碍」，打开「鹊可の自动发送助手」");
            return;
        }
        if (!AutoEngine.hasPoints(this)) {
            toast("请先点「坐标校准」设置输入框和发送按钮位置");
            return;
        }
        if (QueueStore.count(this) == 0) {
            toast("请先导入并保存文本");
            return;
        }
        if (!FloatingService.isRunning && Settings.canDrawOverlays(this)) {
            try {
                Intent i = new Intent(this, FloatingService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            } catch (Exception ignored) {
            }
        }
        AutoEngine.start(this);
        Toast.makeText(this, AutoEngine.running ? "自动发送已开始；切到游戏界面即可" : AutoEngine.lastMessage,
                Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void doStopAuto() {
        AutoEngine.stop("已停止自动发送");
        refresh();
    }

    private void refreshAutoStatus() {
        if (accStatus == null) return;
        accStatus.setText("无障碍服务："
                + (AutoClickService.isReady() ? "已开启" : "未开启（点「去开启无障碍」打开「鹊可の自动发送助手」）"));
        if (coordStatus != null) {
            int ix = QueueStore.getInt(this, AutoEngine.K_X, -1);
            int iy = QueueStore.getInt(this, AutoEngine.K_Y, -1);
            int sx = QueueStore.getInt(this, AutoEngine.K_SEND_X, -1);
            int sy = QueueStore.getInt(this, AutoEngine.K_SEND_Y, -1);
            String in = ix < 0 ? "未校准" : "(" + ix + ", " + iy + ")";
            String sd = sx < 0 ? "未校准" : "(" + sx + ", " + sy + ")";
            String auto = AutoEngine.running ? "  ·  自动发送中：" + AutoEngine.lastMessage
                    : (AutoEngine.lastMessage.length() > 0 ? "  ·  " + AutoEngine.lastMessage : "");
            coordStatus.setText("坐标：输入框 " + in + " · 发送按钮 " + sd
                    + " · 间隔 " + AutoEngine.interval(this) + "ms" + auto);
        }
    }

    private void refresh() {
        refreshFloatStatus();
        refreshAutoStatus();
        int typed = loading ? 0 : QueueStore.split(source.getText().toString()).length;
        countView.setText("共 " + typed + " 条有效文本（未保存的修改不会生效）");

        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        int n = lines.length;
        if (n == 0) {
            progressView.setText("尚未保存文本");
            currentView.setText("保存后，当前要输入的条目会显示在这里。");
            copyBtn.setEnabled(false);
            nextBtn.setEnabled(false);
        } else if (idx >= n) {
            progressView.setText("已完成 · 全部 " + n + " 条已触发");
            currentView.setText("全部完成；点「重置进度」可从头开始。");
            copyBtn.setEnabled(false);
            nextBtn.setEnabled(false);
        } else {
            progressView.setText("当前第 " + (idx + 1) + " / " + n + " 条 · 已触发 " + idx + " 条");
            currentView.setText(lines[idx]);
            copyBtn.setEnabled(true);
            nextBtn.setEnabled(true);
        }
    }
}