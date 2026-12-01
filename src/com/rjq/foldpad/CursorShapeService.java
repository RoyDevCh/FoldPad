package com.rjq.foldpad;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * Optional: resolves what is under the cursor so PadService can change the
 * cursor shape (I-beam over editable fields, hand over clickable things).
 * Only reads node bounds and boolean flags; never reads text content.
 */
public class CursorShapeService extends AccessibilityService {
    public static final int SHAPE_ARROW = 0;
    public static final int SHAPE_IBEAM = 1;
    public static final int SHAPE_HAND = 2;

    private static volatile CursorShapeService instance;
    private static volatile boolean keyboardVisible;

    @Override public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        updateKeyboardVisibility();
    }

    @Override public void onDestroy() {
        instance = null;
        if (keyboardVisible) {
            keyboardVisible = false;
            PadService.onKeyboardVisibilityChanged();
        }
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            updateKeyboardVisibility();
        }
    }

    @Override public void onInterrupt() { }

    public static boolean isReady() {
        return instance != null;
    }

    public static boolean isKeyboardVisible() {
        return keyboardVisible;
    }

    private void updateKeyboardVisibility() {
        boolean visible = false;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo window : windows) {
                    if (window == null) continue;
                    visible |= window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD;
                    window.recycle();
                }
            }
        } catch (RuntimeException ignored) {
            return;
        }
        if (keyboardVisible == visible) return;
        keyboardVisible = visible;
        PadService.onKeyboardVisibilityChanged();
    }

    public static int shapeAt(int x, int y) {
        CursorShapeService s = instance;
        if (s == null) return SHAPE_ARROW;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return SHAPE_ARROW;
            int[] out = new int[]{SHAPE_ARROW};
            walk(root, x, y, 0, out);
            return out[0];
        } catch (Throwable t) {
            return SHAPE_ARROW;
        }
    }

    private static void walk(AccessibilityNodeInfo node, int x, int y, int depth, int[] out) {
        if (node == null || depth > 25) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (!r.contains(x, y)) return;
        if (node.isEditable()) {
            out[0] = SHAPE_IBEAM;
        } else if (node.isClickable() && out[0] != SHAPE_IBEAM) {
            out[0] = SHAPE_HAND;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) walk(c, x, y, depth + 1, out);
        }
    }
}
