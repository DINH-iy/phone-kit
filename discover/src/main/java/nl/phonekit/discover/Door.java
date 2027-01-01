package nl.phonekit.discover;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

/**
 * Asks the Google app for Discover and passes on everything the home screen says to it: Google only listens to the app
 * that asked. Its answers go to the home screen directly.
 */
public class Door extends Service {
    /** With this the home screen says who it is. All other numbers are for the Google app. */
    private static final int HELLO = 1000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private IBinder home;
    private volatile IBinder google;
    private boolean asked;

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) { google = b; tell(); }
        @Override public void onServiceDisconnected(ComponentName name) { google = null; tell(); }
        @Override public void onNullBinding(ComponentName name) { google = null; tell(); }
        @Override public void onBindingDied(ComponentName name) { google = null; tell(); close(); ask(); }
    };

    private final Binder door = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code >= FIRST_CALL_TRANSACTION && code < HELLO) return pass(code, data);
            if (code != HELLO) return super.onTransact(code, data, reply, flags);
            IBinder who = data.readStrongBinder();
            main.post(() -> { home = who; if (google != null) tell(); });
            return true;
        }
    };

    private boolean pass(int code, Parcel data) {
        IBinder to = google;
        if (to == null) return true;
        Parcel p = Parcel.obtain();
        try {
            p.appendFrom(data, 0, data.dataSize());
            to.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            google = null;
        } finally {
            p.recycle();
        }
        return true;
    }

    /** Says if Discover is there. */
    private void tell() {
        if (home == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInt(google == null ? 0 : 1);
            home.transact(1, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            home = null;
        } finally {
            p.recycle();
        }
    }

    private void ask() {
        Intent i = new Intent("com.android.launcher3.WINDOW_OVERLAY").setPackage("com.google.android.googlequicksearchbox")
                .setData(Uri.parse("app://" + getPackageName() + ":" + Process.myUid() + "?v=7&cv=9"));
        try {
            asked = true;
            bindService(i, link, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            tell();
        }
    }

    private void close() {
        if (asked) unbindService(link);
        asked = false;
    }

    @Override public IBinder onBind(Intent intent) {
        if (!asked) ask();
        return door;
    }

    @Override public void onDestroy() {
        close();
        super.onDestroy();
    }
}
