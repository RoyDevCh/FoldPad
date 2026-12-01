package com.rjq.foldpad;

import android.content.AttributionSource;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.File;
import java.lang.reflect.Method;

/** ADB entry point. Handles a single mouse gesture stream from the installed FoldPad UID. */
public final class InputHelper extends Binder {
    private final int appUid;
    private final Object manager;
    private final Method inject;
    private long downTime;
    private float lastX, lastY;
    private boolean injectErrorLogged;

    private InputHelper(int appUid) throws ReflectiveOperationException {
        this.appUid = appUid;
        Class<?> type = Class.forName(Build.VERSION.SDK_INT >= 34
                ? "android.hardware.input.InputManagerGlobal" : "android.hardware.input.InputManager");
        manager = type.getMethod("getInstance").invoke(null);
        inject = type.getMethod("injectInputEvent", InputEvent.class, int.class);
    }

    public static void main(String[] args) throws Exception {
        if (Process.myUid() != InputBridge.SHELL_UID || args.length != 3) {
            throw new SecurityException("Start the FoldPad input helper through ADB");
        }
        int user = Integer.parseInt(args[0]);
        int uid = Integer.parseInt(args[1]);
        File apk = new File(args[2]);
        Looper.prepare();
        Handler handler = new Handler(Looper.myLooper());
        InputHelper helper = new InputHelper(uid);
        if (!apk.isFile() || !helper.connectToApp(user, apk, handler)) return;
        Log.i("FoldPadHelper", "Ready");
        Looper.loop();
    }

    private boolean connectToApp(int user, File apk, Handler handler) throws Exception {
        Bundle registration = new Bundle();
        registration.putBinder("input", this);
        registration.putInt("appUid", appUid);
        registration.putInt("protocol", InputBridge.PROTOCOL);
        Bundle result = callProvider(user, registration);
        IBinder lifetime = result == null ? null : result.getBinder("lifetime");
        if (lifetime == null) return false;
        lifetime.linkToDeath(() -> {
            releaseMouse();
            handler.postDelayed(() -> reconnect(user, apk, handler, 8), 700);
        }, 0);
        return true;
    }

    private void reconnect(int user, File apk, Handler handler, int attempts) {
        if (apk.isFile()) {
            try {
                if (connectToApp(user, apk, handler)) return;
            } catch (Exception unavailable) {
                if (attempts > 1) {
                    handler.postDelayed(() -> reconnect(user, apk, handler, attempts - 1), 1000);
                    return;
                }
                Log.w("FoldPadHelper", "Cannot reconnect", unavailable);
            }
        }
        handler.getLooper().quit();
    }

    private static Bundle callProvider(int user, Bundle extras) throws Exception {
        Class<?> activityManager = Class.forName("android.app.ActivityManager");
        Object manager = activityManager.getMethod("getService").invoke(null);
        Class<?> iface = Class.forName("android.app.IActivityManager");
        String authority = InputBridge.AUTHORITY;
        IBinder token = new Binder();
        Object holder;
        if (Build.VERSION.SDK_INT >= 29) {
            holder = iface.getMethod("getContentProviderExternal", String.class, int.class,
                    IBinder.class, String.class).invoke(manager, authority, user, token, "FoldPad");
        } else {
            holder = iface.getMethod("getContentProviderExternal", String.class, int.class,
                    IBinder.class).invoke(manager, authority, user, token);
        }
        if (holder == null) throw new IllegalStateException("Cannot open FoldPad input provider");
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            Class<?> providerType = Class.forName("android.content.IContentProvider");
            if (Build.VERSION.SDK_INT >= 31) {
                AttributionSource source = new AttributionSource.Builder(Process.myUid())
                        .setPackageName("com.android.shell").build();
                return (Bundle) providerType.getMethod("call", AttributionSource.class, String.class,
                        String.class, String.class, Bundle.class)
                        .invoke(provider, source, authority, "register", null, extras);
            }
            if (Build.VERSION.SDK_INT == 30) {
                return (Bundle) providerType.getMethod("call", String.class, String.class, String.class,
                        String.class, String.class, Bundle.class)
                        .invoke(provider, "com.android.shell", null, authority, "register", null, extras);
            }
            if (Build.VERSION.SDK_INT == 29) {
                return (Bundle) providerType.getMethod("call", String.class, String.class, String.class,
                        String.class, Bundle.class)
                        .invoke(provider, "com.android.shell", authority, "register", null, extras);
            }
            return (Bundle) providerType.getMethod("call", String.class, String.class, String.class, Bundle.class)
                    .invoke(provider, "com.android.shell", "register", null, extras);
        } finally {
            if (Build.VERSION.SDK_INT >= 29) {
                iface.getMethod("removeContentProviderExternalAsUser", String.class, IBinder.class, int.class)
                        .invoke(manager, authority, token, user);
            } else {
                iface.getMethod("removeContentProviderExternal", String.class, IBinder.class)
                        .invoke(manager, authority, token);
            }
        }
    }

    @Override protected synchronized boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code != InputBridge.SEND_MOUSE && code != InputBridge.RELEASE_MOUSE) {
            return super.onTransact(code, data, reply, flags);
        }
        if (Binder.getCallingUid() != appUid) throw new SecurityException("Unauthorized FoldPad input caller");
        data.enforceInterface(InputBridge.DESCRIPTOR);
        boolean accepted;
        long identity = Binder.clearCallingIdentity();
        try {
            if (code == InputBridge.RELEASE_MOUSE) {
                releaseMouse();
                accepted = true;
            } else {
                accepted = sendMouse(data.readInt(), data.readFloat(), data.readFloat(), data.readLong());
            }
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
        reply.writeNoException();
        reply.writeInt(accepted ? 1 : 0);
        return true;
    }

    private boolean sendMouse(int action, float x, float y, long time) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || x < 0 || y < 0) return false;
        boolean start = action == MotionEvent.ACTION_DOWN;
        boolean finish = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (!start && !finish && action != MotionEvent.ACTION_MOVE) return false;
        if (!start && downTime == 0) return false;
        if (start && downTime != 0) releaseMouse();
        long now = SystemClock.uptimeMillis();
        long eventTime = Math.max(downTime, Math.min(now, Math.max(now - 1000, time)));
        boolean accepted = injectMouse(action, x, y, start ? eventTime : downTime, eventTime);
        if (accepted) {
            if (start) downTime = eventTime;
            if (finish) downTime = 0;
            lastX = x;
            lastY = y;
        }
        return accepted;
    }

    private synchronized void releaseMouse() {
        if (downTime == 0) return;
        injectMouse(MotionEvent.ACTION_CANCEL, lastX, lastY, downTime, SystemClock.uptimeMillis());
        downTime = 0;
    }

    private boolean injectMouse(int action, float x, float y, long down, long time) {
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = 0;
        properties.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
        point.x = x;
        point.y = y;
        boolean pressed = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE;
        point.pressure = pressed ? 1f : 0f;
        point.size = 1f;
        int buttons = pressed ? MotionEvent.BUTTON_PRIMARY : 0;
        MotionEvent.PointerProperties[] pointers = {properties};
        MotionEvent.PointerCoords[] positions = {point};
        MotionEvent event;
        if (Build.VERSION.SDK_INT >= 34) {
            event = MotionEvent.obtain(down, time, action, 1, pointers, positions,
                    0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0, 0, 0);
        } else {
            event = MotionEvent.obtain(down, time, action, 1, pointers, positions,
                    0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        }
        try {
            return (Boolean) inject.invoke(manager, event, 0);
        } catch (ReflectiveOperationException error) {
            if (!injectErrorLogged) {
                injectErrorLogged = true;
                Log.w("FoldPadHelper", "Mouse input failed", error);
            }
            return false;
        } finally {
            event.recycle();
        }
    }
}
