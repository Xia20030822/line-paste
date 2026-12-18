package com.linepaste.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Dedicated keyboard: shows the current line and writes it into the focused input
 * field each time the big button is tapped, then advances the queue.
 */
public class PasteKeyboardService extends InputMethodService {
    private static final int INK = 0xFF1B2A3A;
    private static final int TEAL = 0xFF00746F;
    private static final int MUTED = 0xFF6B7280;
    private static final int BORDER = 0xFFC8D2DC;
    private static final int BG = 0xFFF4F7FA;
    private static final int SOFT = 0xFFEEF8F7;

    private LinearLayout root;
    private TextView counterView;
    private TextView currentView;
    private Button typeBtn;
    private Button againBtn;
    private Button prevBtn;
    private Button copyBtn;
    private Button switchBtn;
    private Button backspaceBtn;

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

    private Button makeButton(String text, boolean primary, boolean bold, float heightDp, float textSp) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        b.setBackground(box(primary ? TEAL : Color.WHITE, primary ? TEAL : BORDER, 10));
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setMinimumHeight(dp(heightDp));
        b.setMinHeight(dp(heightDp));
        return b;
    }

    @Override
    public View onCreateInputView() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(10), dp(8), dp(10), dp(10));
        root.setClickable(true);

        counterView = new TextView(this);
        counterView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        counterView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        counterView.setTextColor(TEAL);
        root.addView(counterView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        currentView = new TextView(this);
        currentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        currentView.setTextColor(INK);
        currentView.setBackground(box(SOFT, 0, 10));
        currentView.setPadding(dp(12), dp(8), dp(12), dp(8));
        currentView.setMaxLines(3);
        currentView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams curLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        curLp.setMargins(0, dp(6), 0, dp(8));
        root.addView(currentView, curLp);

        typeBtn = makeButton("输入这一条 → 下一条", true, true, 58, 18);
        root.addView(typeBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        againBtn = makeButton("重输本条", false, false, 48, 15);
        prevBtn = makeButton("上一条", false, false, 48, 15);
        copyBtn = makeButton("复制到剪贴板", false, false, 48, 15);
        row2.addView(againBtn, weightLp(10));
        row2.addView(prevBtn, weightLp(6));
        row2.addView(copyBtn, weightLp(10));
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.setMargins(0, dp(8), 0, 0);
        root.addView(row2, row2Lp);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        backspaceBtn = makeButton("⌫ 退格", false, false, 46, 15);
        switchBtn = makeButton("其他键盘 / 切换输入法", false, false, 46, 14);
        row3.addView(backspaceBtn, weightLp(6));
        row3.addView(switchBtn, weightLp(10));
        LinearLayout.LayoutParams row3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row3Lp.setMargins(0, dp(6), 0, 0);
        root.addView(row3, row3Lp);

        typeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doType(); }
        });
        againBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doAgain(); }
        });
        prevBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doPrev(); }
        });
        copyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doCopy(); }
        });
        backspaceBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doBackspace(); }
        });
        switchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doSwitch(); }
        });

        refresh();
        return root;
    }

    private LinearLayout.LayoutParams weightLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        refresh();
    }

    // Keep our own compact panel instead of the system's fullscreen "extract" editor.
    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void refresh() {
        if (root == null) return;
        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        int n = lines.length;
        if (n == 0) {
            counterView.setText("还没有文本");
            currentView.setText("请先打开「鹊可の梗力收购工具」App，粘贴文本并点「保存并启用」。");
            typeBtn.setText("请先导入文本");
            typeBtn.setEnabled(false);
            againBtn.setEnabled(false);
            prevBtn.setEnabled(false);
            copyBtn.setEnabled(false);
            return;
        }
        if (idx >= n) {
            counterView.setText("全部 " + n + " 条已完成");
            currentView.setText("最后一条：" + lines[n - 1]);
            typeBtn.setText("重新开始（回到第 1 条）");
            typeBtn.setEnabled(true);
            againBtn.setEnabled(true);
            prevBtn.setEnabled(true);
            copyBtn.setEnabled(true);
            return;
        }
        counterView.setText("第 " + (idx + 1) + " / " + n + " 条" + (idx > 0 ? " · 已触发 " + idx + " 条" : ""));
        currentView.setText(lines[idx]);
        typeBtn.setText("输入这一条 → 下一条");
        typeBtn.setEnabled(true);
        againBtn.setEnabled(true);
        prevBtn.setEnabled(idx > 0);
        copyBtn.setEnabled(true);
    }

    /** Primary action: write the current line into the input field (replacing old content), then advance. */
    private void doType() {
        String[] lines = QueueStore.lines(this);
        int idx = QueueStore.index(this);
        int n = lines.length;
        if (n == 0) {
            toast("请先在「鹊可の梗力收购工具」App 中导入文本");
            return;
        }
        if (idx >= n) {
            QueueStore.reset(this);
            refresh();
            toast("已回到第 1 条");
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            toast("当前没有可输入的输入框");
            return;
        }
        replaceField(ic, lines[idx]);
        QueueStore.advance(this);
        refresh();
    }

    /** Write the displayed line again without advancing. */
    private void doAgain() {
        String[] lines = QueueStore.lines(this);
        int n = lines.length;
        if (n == 0) {
            toast("请先在「鹊可の梗力收购工具」App 中导入文本");
            return;
        }
        int idx = QueueStore.index(this);
        int target = idx >= n ? n - 1 : idx;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            toast("当前没有可输入的输入框");
            return;
        }
        replaceField(ic, lines[target]);
    }

    /** Move the pointer back one item without typing. */
    private void doPrev() {
        int n = QueueStore.count(this);
        if (n == 0) return;
        int idx = QueueStore.index(this);
        if (idx > 0) QueueStore.setIndex(this, idx - 1);
        refresh();
    }

    /** Copy the displayed line to the clipboard (the active keyboard may always use the clipboard). */
    private void doCopy() {
        String[] lines = QueueStore.lines(this);
        int n = lines.length;
        if (n == 0) {
            toast("请先在「鹊可の梗力收购工具」App 中导入文本");
            return;
        }
        int idx = QueueStore.index(this);
        int target = idx >= n ? n - 1 : idx;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            toast("系统剪贴板不可用");
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText("梗力收购", lines[target]));
        toast("已复制第 " + (target + 1) + " 条，请在输入框长按 → 粘贴");
    }

    private void doBackspace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
    }

    private void doSwitch() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Exception e) {
            toast("请在系统输入法栏切换键盘");
        }
    }

    /**
     * Replaces whatever is currently in the editor with the given text when the editor
     * supports reading/deleting around the cursor; otherwise simply inserts the text.
     * Never touches anything outside the focused input field.
     */
    private void replaceField(InputConnection ic, String text) {
        try {
            CharSequence before = ic.getTextBeforeCursor(4096, 0);
            CharSequence after = ic.getTextAfterCursor(4096, 0);
            int b = before == null ? 0 : before.length();
            int a = after == null ? 0 : after.length();
            if (b > 0 || a > 0) {
                ic.beginBatchEdit();
                if (b > 0) ic.deleteSurroundingText(b, 0);
                if (a > 0) ic.deleteSurroundingText(0, a);
                ic.endBatchEdit();
            }
        } catch (Exception ignored) {
        }
        ic.commitText(text, 1);
    }
}