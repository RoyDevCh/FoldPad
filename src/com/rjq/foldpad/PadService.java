package com.rjq.foldpad;

import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Region;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Trace;
import android.provider.Settings;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Toast;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.util.Collections;

public class PadService extends Service {
    public static final String ACTION_STOP = "com.rjq.foldpad.STOP";
    public static final String ACTION_TOGGLE_SIDE = "com.rjq.foldpad.TOGGLE_SIDE";
    private static final String ACTION_TOGGLE_DOCK = "com.rjq.foldpad.TOGGLE_DOCK";
    public static volatile boolean running, visible;
    public static volatile String state = "已停止";
    private static volatile PadService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private DisplayManager displays;
    private SharedPreferences preferences;
    private PadSettings settings;
    private Injector injector;
    private CursorView cursor;
    private PadView pad;
    private EdgeHandle edgeHandle;
    private WindowManager.LayoutParams cursorLayout, padLayout, handleLayout;
    private int screenWidth, screenHeight, padSize, cursorSize;
    private float density, cx, cy, slop;
    private float shownX, shownY;
    private long lastCursorFrame;
    private float displayFrameMs;
    private boolean connected, touching, moved, dragging, framePending, edgeSwipeCandidate;
    private int dockedSide, swipeSide;
    private int activePointer = -1;
    private float downX, downY, lastX, lastY;
    private long sampleTime;
    private long taps, drags, cancellations;

    private final Runnable fadeCursor = () -> {
        if (cursor != null && !touching && cursor.getVisibility() == View.VISIBLE) {
            cursor.animate().alpha(0f).setDuration(180)
                    .withEndAction(() -> cursor.setVisibility(View.INVISIBLE)).start();
        }
    };
    private final Runnable longPress = () -> {
        if (touching && !moved && !dragging) beginDrag();
    };
    private final Runnable reload = () -> {
        if (running) updateLayout();
    };
    private final Choreographer.FrameCallback frame = time -> {
        framePending = false;
        float elapsed = lastCursorFrame == 0 ? displayFrameMs
                : clamp((time - lastCursorFrame) / 1_000_000f, 1f, 32f);
        lastCursorFrame = time;
        float blend = 1f - (float) Math.exp(-elapsed / 10f);
        shownX = approach(shownX, cx, blend);
        shownY = approach(shownY, cy, blend);
        renderCursor();
        if (dragging) injector.inject(MotionEvent.ACTION_MOVE, shownX, shownY);
        if (shownX != cx || shownY != cy) requestFrame();
        else lastCursorFrame = 0;
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferencesChanged = (p, key) -> {
        handler.removeCallbacks(reload);
        handler.post(reload);
    };
    private final Runnable inputChanged = () -> {
        if (!running || injector == null) return;
        connected = InputBridge.ready();
        updateVisibility();
    };
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id == 0) {
                handler.removeCallbacks(reload);
                handler.postDelayed(reload, 100);
            }
        }
    };
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateVisibility(); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    static void onKeyboardVisibilityChanged() {
        PadService service = instance;
        if (service != null) service.handler.post(service::updateVisibility);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        running = true;
        state = "正在连接";
        startForeground(1, notification());
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        displays = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        preferences = PadSettings.preferences(this);
        settings = new PadSettings(preferences);
        injector = new Injector();
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先允许 FoldPad 显示悬浮窗", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        readMetrics();
        shownX = cx = screenWidth * 0.45f;
        shownY = cy = screenHeight * 0.4f;
        cursor = new CursorView(this);
        cursor.setVisibility(View.INVISIBLE);
        cursorLayout = parameters(1, true);
        // Android's untrusted-touch opacity check uses the window alpha.
        cursorLayout.alpha = 0.75f;
        cursorLayout.setTitle("FoldPad cursor");
        pad = new PadView(this);
        padLayout = parameters(dp(settings.sizeDp), false);
        padLayout.setTitle("FoldPad touchpad");
        pad.setOnTouchListener((view, event) -> handleTouch(event));
        edgeHandle = new EdgeHandle(this, () -> setDockedSide(0));
        edgeHandle.setVisibility(View.GONE);
        handleLayout = parameters(dp(EdgeHandle.WIDTH_DP), false);
        handleLayout.setTitle("FoldPad edge handle");
        positionWindows();
        try {
            windows.addView(cursor, cursorLayout);
            cursor.setAlpha(0f);
            windows.addView(pad, padLayout);
            windows.addView(edgeHandle, handleLayout);
        } catch (RuntimeException error) {
            Log.e("FoldPad", "Cannot create overlays", error);
            Toast.makeText(this, "无法显示触控板，请检查悬浮窗权限", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        preferences.registerOnSharedPreferenceChangeListener(preferencesChanged);
        displays.registerDisplayListener(displayListener, handler);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenReceiver, filter);
        InputBridge.addListener(inputChanged);
        inputChanged.run();
    }

    private Notification notification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.createNotificationChannel(new NotificationChannel("foldpad", "虚拟触控板",
                NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), flags);
        PendingIntent side = PendingIntent.getService(this, 1,
                new Intent(this, PadService.class).setAction(ACTION_TOGGLE_SIDE), flags);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, PadService.class).setAction(ACTION_STOP), flags);
        PendingIntent dock = PendingIntent.getService(this, 3,
                new Intent(this, PadService.class).setAction(ACTION_TOGGLE_DOCK), flags);
        return new Notification.Builder(this, "foldpad")
                .setContentTitle("FoldPad · " + state)
                .setContentText(dockedSide == 0 ? "外圈左右滑可收边" : "从边缘细条向内滑可恢复圆盘")
                .setSmallIcon(android.R.drawable.ic_menu_edit).setContentIntent(open)
                .setOngoing(true).setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, dockedSide == 0 ? "收起" : "恢复", dock).build())
                .addAction(new Notification.Action.Builder(null, "换手", side).build())
                .addAction(new Notification.Action.Builder(null, "停止", stop).build()).build();
    }

    private WindowManager.LayoutParams parameters(int size, boolean isCursor) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (isCursor) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.LEFT;
        layout.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        if (Build.VERSION.SDK_INT >= 28) {
            layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return layout;
    }

    private void readMetrics() {
        Point size = new Point();
        windows.getDefaultDisplay().getRealSize(size);
        screenWidth = size.x;
        screenHeight = size.y;
        density = getResources().getDisplayMetrics().density;
        displayFrameMs = 1000f / Math.max(1f, windows.getDefaultDisplay().getRefreshRate());
        slop = Math.max(dp(4), ViewConfiguration.get(this).getScaledTouchSlop() * 0.65f);
    }

    private void positionWindows() {
        padSize = Math.min(dp(settings.sizeDp), Math.min(screenWidth, screenHeight) - dp(24));
        cursorSize = dp(settings.cursorDp);
        int margin = Math.min(dp(settings.marginDp), Math.max(0, (screenWidth - padSize) / 2));
        padLayout.width = padLayout.height = padSize;
        padLayout.x = settings.leftHanded ? margin : screenWidth - padSize - margin;
        padLayout.y = Math.round(clamp(screenHeight - padSize - dp(settings.bottomDp),
                dp(40), Math.max(dp(40), screenHeight - padSize - dp(28))));
        positionHandle();
        int viewport = cursorSize + 2 * dp(44);
        cursorLayout.width = cursorLayout.height = viewport;
        anchorCursor();
        cursor.position(shownX - cursorLayout.x, shownY - cursorLayout.y, cursorSize);
        pad.opacity = settings.opacity / 100f;
        pad.invalidate();
    }

    private void positionHandle() {
        handleLayout.width = dp(EdgeHandle.WIDTH_DP);
        handleLayout.height = dp(EdgeHandle.HEIGHT_DP);
        handleLayout.x = dockedSide < 0 ? 0 : screenWidth - handleLayout.width;
        int centered = padLayout.y + (padSize - handleLayout.height) / 2;
        int minTop = dp(48);
        int maxTop = Math.max(minTop, screenHeight - handleLayout.height - dp(32));
        // Keep even the handle outside the previous disk's bounds when the disk was near this edge.
        if (handleLayout.x < padLayout.x + padSize && handleLayout.x + handleLayout.width > padLayout.x) {
            int above = padLayout.y - handleLayout.height - dp(8);
            int below = padLayout.y + padSize + dp(8);
            if (above >= minTop) centered = above;
            else if (below <= maxTop) centered = below;
        }
        handleLayout.y = Math.round(clamp(centered, minTop, maxTop));
        edgeHandle.opensRight = dockedSide < 0;
        edgeHandle.invalidate();
    }

    private void setDockedSide(int side) {
        if (edgeHandle == null || !edgeHandle.isAttachedToWindow() || dockedSide == side) return;
        dockedSide = side;
        positionHandle();
        windows.updateViewLayout(edgeHandle, handleLayout);
        updateVisibility();
    }

    private void updateLayout() {
        if (pad == null || !pad.isAttachedToWindow()) return;
        PadSettings next = new PadSettings(preferences);
        int previousWidth = screenWidth, previousHeight = screenHeight;
        float previousDensity = density;
        readMetrics();
        boolean geometryChanged = previousWidth != screenWidth || previousHeight != screenHeight
                || previousDensity != density || settings.sizeDp != next.sizeDp
                || settings.bottomDp != next.bottomDp || settings.marginDp != next.marginDp
                || settings.leftHanded != next.leftHanded;
        if (geometryChanged) finishGesture(true);
        if (previousWidth != screenWidth || previousHeight != screenHeight) {
            cx = cx / Math.max(1, previousWidth) * screenWidth;
            cy = cy / Math.max(1, previousHeight) * screenHeight;
        }
        cx = clamp(cx, 0, screenWidth - 1);
        cy = clamp(cy, 0, screenHeight - 1);
        if (geometryChanged) {
            shownX = cx;
            shownY = cy;
        }
        settings = next;
        positionWindows();
        windows.updateViewLayout(pad, padLayout);
        windows.updateViewLayout(cursor, cursorLayout);
        windows.updateViewLayout(edgeHandle, handleLayout);
        pad.requestLayout();
        updateVisibility();
    }

    private void updateVisibility() {
        if (!running || pad == null) return;
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        boolean unlocked = power.isInteractive() && !keyguard.isKeyguardLocked();
        boolean expanded = Math.min(screenWidth, screenHeight) / density >= 550f;
        boolean onAllowedDisplay = !settings.unfoldedOnly || expanded;
        boolean typing = settings.hideForKeyboard && CursorShapeService.isKeyboardVisible();
        boolean overlaysAllowed = connected && unlocked && onAllowedDisplay && !typing;
        visible = overlaysAllowed && dockedSide == 0;
        if (!visible) {
            if (touching || dragging || framePending) finishGesture(true);
            handler.removeCallbacks(fadeCursor);
            cursor.animate().cancel();
            cursor.setAlpha(0f);
            cursor.setVisibility(View.INVISIBLE);
        }
        pad.setVisibility(visible ? View.VISIBLE : View.GONE);
        edgeHandle.setVisibility(overlaysAllowed && dockedSide != 0 ? View.VISIBLE : View.GONE);
        String nextState = !connected ? "等待输入助手" : !unlocked ? "等待解锁"
                : !onAllowedDisplay ? "已折叠，触控板已隐藏"
                : typing ? "输入法已打开，触控板已隐藏"
                : dockedSide < 0 ? "已收至左边" : dockedSide > 0 ? "已收至右边" : "运行中";
        if (!state.equals(nextState)) {
            state = nextState;
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, notification());
        }
    }

    private boolean handleTouch(MotionEvent event) {
        // Injected mouse input must never feed back into the touchpad gesture recognizer.
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) || !visible) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                finishGesture(true);
                touching = true;
                activePointer = event.getPointerId(0);
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                sampleTime = event.getEventTime();
                edgeSwipeCandidate = pad.isOuterRing(downX, downY);
                pad.touch(downX, downY, false);
                showCursor();
                handler.postDelayed(longPress, 380);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                finishGesture(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(activePointer);
                if (!touching || index < 0) return true;
                for (int i = 0; i < event.getHistorySize(); i++) {
                    sample(event.getHistoricalX(index, i), event.getHistoricalY(index, i),
                            event.getHistoricalEventTime(i), false);
                }
                sample(event.getX(index), event.getY(index), event.getEventTime(), false);
                return true;
            case MotionEvent.ACTION_UP:
                if (!touching) return true;
                sample(event.getX(), event.getY(), event.getEventTime(), true);
                if (swipeSide != 0) {
                    int side = swipeSide;
                    pad.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    finishGesture(false);
                    setDockedSide(side);
                    return true;
                }
                if (!dragging && !moved) click();
                finishGesture(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                finishGesture(true);
                return true;
            default:
                return true;
        }
    }

    private void sample(float x, float y, long time, boolean released) {
        pad.touch(x, y, dragging);
        float fromDownX = x - downX, fromDownY = y - downY;
        boolean pastSlop = Math.hypot(fromDownX, fromDownY) > slop;
        if (swipeSide != 0) return;
        if (edgeSwipeCandidate && pastSlop) {
            if (Math.abs(fromDownX) > Math.abs(fromDownY) * 1.3f) {
                handler.removeCallbacks(longPress);
                if (Math.abs(fromDownX) >= dp(24)) {
                    swipeSide = fromDownX < 0 ? -1 : 1;
                    return;
                }
                if (!released) return;
            }
            edgeSwipeCandidate = false;
        }
        if (!moved && pastSlop) {
            moved = true;
            handler.removeCallbacks(longPress);
            // Include the accumulated slop distance on the first moving sample.
            lastX = downX;
            lastY = downY;
        }
        float dx = x - lastX, dy = y - lastY;
        float elapsed = Math.max(4, time - sampleTime);
        if (moved && (dx != 0 || dy != 0)) {
            float speed = (float) Math.hypot(dx, dy) / density / elapsed;
            float gain = settings.sensitivity * (1f + Math.min(1.15f, speed / 0.9f));
            cx = clamp(cx + dx * gain, 0, screenWidth - 1);
            cy = clamp(cy + dy * gain, 0, screenHeight - 1);
            requestFrame();
        }
        if (moved) {
            lastX = x;
            lastY = y;
            sampleTime = time;
        }
    }

    private void beginDrag() {
        if (!touching || dragging) return;
        edgeSwipeCandidate = false;
        dragging = true;
        drags++;
        injector.inject(MotionEvent.ACTION_DOWN, cx, cy);
        pad.touch(lastX, lastY, true);
        pad.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        cursor.pressed = true;
        cursor.invalidate();
    }

    private void click() {
        taps++;
        injector.inject(MotionEvent.ACTION_DOWN, cx, cy);
        injector.inject(MotionEvent.ACTION_UP, cx, cy);
        pad.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        cursor.pulse();
    }

    private void finishGesture(boolean cancel) {
        handler.removeCallbacks(longPress);
        if (framePending) {
            Choreographer.getInstance().removeFrameCallback(frame);
            framePending = false;
            lastCursorFrame = 0;
            shownX = cx;
            shownY = cy;
            renderCursor();
        }
        if (dragging) {
            if (!cancel) injector.inject(MotionEvent.ACTION_MOVE, cx, cy);
            injector.inject(cancel ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP, cx, cy);
            if (cancel) cancellations++;
        }
        if (pad != null && touching) pad.release();
        touching = moved = dragging = false;
        edgeSwipeCandidate = false;
        swipeSide = 0;
        activePointer = -1;
        if (cursor != null) {
            cursor.pressed = false;
            cursor.invalidate();
            handler.removeCallbacks(fadeCursor);
            handler.postDelayed(fadeCursor, 2200);
        }
    }

    private void showCursor() {
        handler.removeCallbacks(fadeCursor);
        cursor.animate().cancel();
        cursor.setVisibility(View.VISIBLE);
        cursor.setAlpha(1f);
    }

    private void requestFrame() {
        if (framePending) return;
        framePending = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void renderCursor() {
        if (cursor == null || !cursor.isAttachedToWindow()) return;
        float margin = cursorSize / 2f + dp(2);
        float x = shownX - cursorLayout.x, y = shownY - cursorLayout.y;
        if (x < margin || x > cursorLayout.width - margin
                || y < margin || y > cursorLayout.height - margin) {
            anchorCursor();
            windows.updateViewLayout(cursor, cursorLayout);
        }
        Trace.beginSection("FoldPad cursor position");
        try {
            cursor.position(shownX - cursorLayout.x, shownY - cursorLayout.y, cursorSize);
        } finally {
            Trace.endSection();
        }
    }

    private void anchorCursor() {
        cursorLayout.x = Math.round(shownX - cursorLayout.width / 2f);
        cursorLayout.y = Math.round(shownY - cursorLayout.height / 2f);
    }

    private static float approach(float shown, float target, float blend) {
        float next = shown + (target - shown) * blend;
        return Math.abs(target - next) < 0.5f ? target : next;
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        updateLayout();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_SIDE.equals(action)) {
            preferences.edit().putBoolean("left", !preferences.getBoolean("left", false)).apply();
        }
        if (ACTION_TOGGLE_DOCK.equals(action)) {
            setDockedSide(dockedSide == 0 ? (settings.leftHanded ? -1 : 1) : 0);
        }
        return START_STICKY;
    }

    @Override protected void dump(FileDescriptor descriptor, PrintWriter writer, String[] args) {
        writer.println("state=" + state + " visible=" + visible + " connected=" + connected);
        writer.println("keyboardVisible=" + CursorShapeService.isKeyboardVisible()
                + " hideForKeyboard=" + settings.hideForKeyboard);
        writer.println("screen=" + screenWidth + "x" + screenHeight + " density=" + density);
        writer.println("cursor=" + cx + "," + cy + " size=" + cursorSize);
        if (padLayout != null) writer.println("pad=" + padLayout.x + "," + padLayout.y + "," + padSize);
        if (edgeHandle != null) writer.println("dockedSide=" + dockedSide + " handleVisible="
                + (edgeHandle.getVisibility() == View.VISIBLE) + " handle=" + handleLayout.x + ","
                + handleLayout.y + "," + handleLayout.width + "," + handleLayout.height);
        if (pad != null) writer.println("padKnobOffset=" + pad.knobX + "," + pad.knobY + " grabbed=" + pad.grabbed);
        writer.println("touching=" + touching + " dragging=" + dragging + " taps=" + taps
                + " drags=" + drags + " cancellations=" + cancellations);
        if (injector != null) writer.println(injector.statistics());
    }

    @Override public void onDestroy() {
        finishGesture(true);
        if (instance == this) instance = null;
        running = visible = false;
        state = "已停止";
        handler.removeCallbacksAndMessages(null);
        InputBridge.removeListener(inputChanged);
        if (preferences != null) preferences.unregisterOnSharedPreferenceChangeListener(preferencesChanged);
        if (displays != null) displays.unregisterDisplayListener(displayListener);
        try { unregisterReceiver(screenReceiver); } catch (IllegalArgumentException ignored) { }
        if (injector != null) injector.close();
        if (cursor != null && cursor.isAttachedToWindow()) windows.removeViewImmediate(cursor);
        if (pad != null && pad.isAttachedToWindow()) windows.removeViewImmediate(pad);
        if (edgeHandle != null && edgeHandle.isAttachedToWindow()) windows.removeViewImmediate(edgeHandle);
        stopForeground(true);
        super.onDestroy();
    }

    private int dp(float value) { return Math.round(value * density); }
    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class CursorView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator pulse;
        private float scale = 1;
        private float x, y;
        private int diameter;
        boolean pressed;

        CursorView(Context context) { super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

        void position(float x, float y, int diameter) {
            this.x = x;
            this.y = y;
            this.diameter = diameter;
            invalidate();
        }

        void pulse() {
            if (pulse != null) pulse.cancel();
            pulse = ValueAnimator.ofFloat(1f, 0.8f, 1f);
            pulse.setDuration(170);
            pulse.addUpdateListener(animation -> {
                scale = (float) animation.getAnimatedValue();
                invalidate();
            });
            pulse.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float stroke = getResources().getDisplayMetrics().density * 0.8f;
            float radius = Math.max(0, diameter / 2f - stroke) * scale;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pressed ? 0xE65B6067 : 0xC4787C82);
            canvas.drawCircle(x, y, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(0xF5FFFFFF);
            canvas.drawCircle(x, y, radius, paint);
        }
    }

    private static final class EdgeHandle extends View {
        static final int WIDTH_DP = 14;
        static final int HEIGHT_DP = 52;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable reveal;
        private boolean tracking;
        private float downX, downY, progress;
        boolean opensRight;

        EdgeHandle(Context context, Runnable reveal) {
            super(context);
            this.reveal = reveal;
            setContentDescription("从屏幕边缘往内滑以展开触控板");
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (Build.VERSION.SDK_INT >= 29) {
                // Reserve only the short grip region for the reveal swipe.
                setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, width, height)));
            }
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    tracking = event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
                    downX = event.getRawX();
                    downY = event.getRawY();
                    updateProgress(0);
                    return tracking;
                case MotionEvent.ACTION_MOVE:
                    if (tracking) updateProgress(swipeProgress(event));
                    return true;
                case MotionEvent.ACTION_UP:
                    boolean shouldReveal = tracking && swipeProgress(event) >= 1f;
                    tracking = false;
                    updateProgress(0);
                    if (shouldReveal) reveal.run();
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    tracking = false;
                    updateProgress(0);
                    return true;
                default:
                    return tracking;
            }
        }

        private float swipeProgress(MotionEvent event) {
            float inward = (event.getRawX() - downX) * (opensRight ? 1f : -1f);
            float vertical = Math.abs(event.getRawY() - downY);
            if (inward <= vertical * 1.4f) return 0;
            float distance = 36f * getResources().getDisplayMetrics().density;
            return Math.min(1f, inward / distance);
        }

        private void updateProgress(float amount) {
            if (progress == amount) return;
            progress = amount;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float density = getResources().getDisplayMetrics().density;
            float width = getWidth();
            float gripWidth = (6f + 3f * progress) * density;
            float radius = gripWidth * 0.65f;
            float left = opensRight ? -radius : width - gripWidth;
            float right = opensRight ? gripWidth : width + radius;
            float inset = 3f * density;
            paint.setColor(Color.argb(Math.round(158f + progress * 72f), 65, 76, 88));
            canvas.drawRoundRect(left, inset, right, getHeight() - inset, radius, radius, paint);
        }
    }

    private static final class PadView extends View {
        private static final float INNER_RADIUS = 0.73f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator returnToCenter;
        private float knobX, knobY;
        private boolean grabbed;
        float opacity;

        PadView(Context context) {
            super(context);
            setContentDescription("虚拟触控板");
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        boolean isOuterRing(float x, float y) {
            float center = getWidth() / 2f;
            return Math.hypot(x - center, y - center) >= (center - 1) * INNER_RADIUS;
        }

        void touch(float x, float y, boolean down) {
            if (returnToCenter != null) returnToCenter.cancel();
            float radius = getWidth() / 2f;
            float dx = x - radius, dy = y - radius;
            float distance = (float) Math.hypot(dx, dy);
            float fraction = distance == 0 ? 0 : Math.min(1, radius * 0.17f / distance);
            knobX = dx * fraction;
            knobY = dy * fraction;
            grabbed = down;
            invalidate();
        }

        void release() {
            grabbed = false;
            if (returnToCenter != null) returnToCenter.cancel();
            float startX = knobX, startY = knobY;
            returnToCenter = ValueAnimator.ofFloat(1f, 0f);
            returnToCenter.setDuration(135);
            returnToCenter.setInterpolator(new DecelerateInterpolator());
            returnToCenter.addUpdateListener(animation -> {
                float amount = (float) animation.getAnimatedValue();
                knobX = startX * amount;
                knobY = startY * amount;
                invalidate();
            });
            returnToCenter.start();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f, radius = center - 1;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(Math.round(255 * opacity), 97, 102, 112));
            canvas.drawCircle(center, center, radius, paint);
            paint.setColor(Color.argb(Math.round(255 * Math.min(0.85f, opacity * 1.65f)), 232, 234, 238));
            canvas.drawCircle(center + knobX, center + knobY, radius * INNER_RADIUS, paint);
            if (grabbed) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(getResources().getDisplayMetrics().density);
                paint.setColor(0xC0FFFFFF);
                canvas.drawCircle(center + knobX, center + knobY, radius * INNER_RADIUS, paint);
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            // WindowManager has no public circular touch-region API on minSdk 26.
            try {
                Class<?> listener = Class.forName("android.view.ViewTreeObserver$OnComputeInternalInsetsListener");
                Object callback = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener},
                        (proxy, method, args) -> {
                            if ("onComputeInternalInsets".equals(method.getName())) {
                                Object info = args[0];
                                info.getClass().getMethod("setTouchableInsets", int.class).invoke(info, 3);
                                Region region = (Region) info.getClass().getField("touchableRegion").get(info);
                                Path circle = new Path();
                                circle.addCircle(getWidth() / 2f, getHeight() / 2f, getWidth() / 2f, Path.Direction.CW);
                                region.setPath(circle, new Region(0, 0, getWidth(), getHeight()));
                            } else if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                            else if ("equals".equals(method.getName())) return proxy == args[0];
                            else if ("toString".equals(method.getName())) return "FoldPad touch region";
                            return null;
                        });
                getViewTreeObserver().getClass().getMethod("addOnComputeInternalInsetsListener", listener)
                        .invoke(getViewTreeObserver(), callback);
            } catch (ReflectiveOperationException error) {
                Log.w("FoldPad", "Circular touch region unavailable", error);
            }
        }
    }
}
