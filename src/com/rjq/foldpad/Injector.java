package com.rjq.foldpad;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

/** Sends mouse events off the UI thread in press/move/release order. */
final class Injector {
    private final HandlerThread thread = new HandlerThread("FoldPad-input");
    private final Handler worker;
    private volatile long accepted, rejected;

    Injector() {
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void inject(int action, float x, float y) {
        IBinder endpoint = InputBridge.get();
        if (endpoint == null) return;
        long eventTime = SystemClock.uptimeMillis();
        worker.post(() -> {
            if (endpoint != InputBridge.get()) return;
            if (send(endpoint, InputBridge.SEND_MOUSE, action, x, y, eventTime)) accepted++;
            else rejected++;
        });
    }

    private boolean send(IBinder endpoint, int code, int action, float x, float y, long time) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(InputBridge.DESCRIPTOR);
            if (code == InputBridge.SEND_MOUSE) {
                data.writeInt(action);
                data.writeFloat(x);
                data.writeFloat(y);
                data.writeLong(time);
            }
            if (!endpoint.transact(code, data, reply, 0)) return false;
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException | SecurityException error) {
            Log.w("FoldPad", "Input helper disconnected", error);
            InputBridge.remove(endpoint);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    String statistics() {
        return "accepted=" + accepted + " rejected=" + rejected;
    }

    void close() {
        IBinder endpoint = InputBridge.get();
        worker.post(() -> {
            if (endpoint != null && endpoint == InputBridge.get()) {
                send(endpoint, InputBridge.RELEASE_MOUSE, 0, 0, 0, 0);
            }
            thread.quitSafely();
        });
    }
}
