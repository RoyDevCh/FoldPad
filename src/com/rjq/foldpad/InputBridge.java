package com.rjq.foldpad;

import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.concurrent.CopyOnWriteArraySet;

/** Process-local registry for the input endpoint delivered by the ADB shell. */
final class InputBridge {
    static final String AUTHORITY = "com.rjq.foldpad.input";
    static final String DESCRIPTOR = "com.rjq.foldpad.MouseInput";
    static final int SHELL_UID = 2000;
    static final int PROTOCOL = 1;
    static final int SEND_MOUSE = IBinder.FIRST_CALL_TRANSACTION;
    static final int RELEASE_MOUSE = SEND_MOUSE + 1;
    static final IBinder APP_LIFETIME = new Binder();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Runnable> LISTENERS = new CopyOnWriteArraySet<>();
    private static volatile IBinder endpoint;

    static IBinder get() { return endpoint; }

    static boolean ready() {
        IBinder current = endpoint;
        return current != null && current.isBinderAlive();
    }

    static synchronized boolean register(IBinder candidate) {
        if (candidate == null) return false;
        if (ready()) return endpoint.equals(candidate);
        try {
            candidate.linkToDeath(() -> remove(candidate), 0);
            endpoint = candidate;
            notifyListeners();
            return true;
        } catch (RemoteException dead) {
            return false;
        }
    }

    static synchronized void remove(IBinder candidate) {
        if (endpoint == candidate) {
            endpoint = null;
            notifyListeners();
        }
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Runnable listener : LISTENERS) listener.run();
        });
    }

    static void addListener(Runnable listener) { LISTENERS.add(listener); }
    static void removeListener(Runnable listener) { LISTENERS.remove(listener); }

    private InputBridge() { }
}
