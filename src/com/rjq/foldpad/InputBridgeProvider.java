package com.rjq.foldpad;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** The ADB shell can publish a Binder endpoint here. It cannot retrieve one. */
public final class InputBridgeProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != InputBridge.SHELL_UID) {
            throw new SecurityException("FoldPad input setup requires ADB shell");
        }
        Bundle result = new Bundle();
        switch (method) {
            case "status":
                result.putBoolean("ready", InputBridge.ready());
                return result;
            case "register":
                boolean accepted = extras != null && extras.getInt("protocol") == InputBridge.PROTOCOL
                        && extras.getInt("appUid") == Process.myUid()
                        && InputBridge.register(extras.getBinder("input"));
                result.putBoolean("ready", accepted);
                if (accepted) result.putBinder("lifetime", InputBridge.APP_LIFETIME);
                return result;
            default:
                throw new UnsupportedOperationException(method);
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                                  String order) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
