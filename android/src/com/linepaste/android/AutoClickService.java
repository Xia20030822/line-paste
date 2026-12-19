package com.linepaste.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.List;

/**
 * Accessibility service that only performs taps at coordinates the user calibrated
 * (plus paste / clicking a visible "粘贴" menu item). No screen content is stored or sent.
 */
public class AutoClickService extends AccessibilityService {
    private static AutoClickService instance;

    static boolean isReady() {
        return instance != null;
    }

    static AutoClickService get() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Not used: the service only dispatches gestures and the paste action.
    }

    @Override
    public void onInterrupt() {
        instance = null;
    }

    boolean tap(float x, float y) {
        return gesture(x, y, 60);
    }

    boolean longPress(float x, float y, long durationMs) {
        return gesture(x, y, durationMs);
    }

    private boolean gesture(float x, float y, long durationMs) {
        try {
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, Math.max(1, durationMs));
            GestureDescription.Builder builder = new GestureDescription.Builder();
            builder.addStroke(stroke);
            return dispatchGesture(builder.build(), null, null);
        } catch (Exception e) {
            return false;
        }
    }

    /** Whether the soft keyboard / IME window is currently on screen. */
    boolean isImeShowing() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && imm.isAcceptingText()) return true;
        } catch (Exception ignored) {
        }
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    if (w != null && w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Whether some window currently has a focused editable field that accepts pasting. */
    boolean hasEditableFocus() {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    if (w == null) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    AccessibilityNodeInfo f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (f == null) continue;
                    if (f.isEditable()) return true;
                    if ((f.getActions() & AccessibilityNodeInfo.ACTION_PASTE) != 0) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * True when the game currently lets us type (input box clickable / keyboard shown / editable
     * field focused). In "非发言环节" the game ignores taps on the input box, so both are false.
     */
    boolean canInput() {
        return isImeShowing() || hasEditableFocus();
    }

    /** Press BACK to dismiss an already-open soft keyboard. */
    boolean hideIme() {
        try {
            return performGlobalAction(GLOBAL_ACTION_BACK);
        } catch (Exception e) {
            return false;
        }
    }

    /** Try the accessibility "paste" action on the currently focused editable field. */
    boolean pasteFocused() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focus == null) return false;
            int actions = focus.getActions();
            if ((actions & AccessibilityNodeInfo.ACTION_PASTE) == 0) return false;
            return focus.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Exception e) {
            return false;
        }
    }

    /** Find a visible node whose text / description contains the given word and click it. */
    boolean clickText(String text) {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return false;
            for (AccessibilityWindowInfo w : windows) {
                if (w == null) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                if (clickInTree(r, text, 0)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean clickInTree(AccessibilityNodeInfo node, String text, int depth) {
        if (node == null || depth > 40) return false;
        try {
            CharSequence t = node.getText();
            CharSequence d = node.getContentDescription();
            boolean match = (t != null && t.toString().contains(text))
                    || (d != null && d.toString().contains(text));
            if (match) {
                AccessibilityNodeInfo cur = node;
                for (int i = 0; i < 5 && cur != null; i++) {
                    if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                    cur = cur.getParent();
                }
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                if (clickInTree(node.getChild(i), text, depth + 1)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}