package akayeu.honorus.iglogger;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.function.Consumer;

final class Target {
    final String name;
    final String label;
    final int uid;
    private IBinder.DeathRecipient death;
    IBinder instance;
    int flags;
    long[] sizes;

    private Target(String name, String label, int uid) {
        this.name = name;
        this.label = label;
        this.uid = uid;
    }

    @SuppressWarnings("deprecation")
    static Target lookup(Context context, String name) {
        PackageManager pm = context.getPackageManager();
        if (name == null || name.equals(context.getPackageName())) {
            return null;
        }
        try {
            ApplicationInfo info = pm.getApplicationInfo(name, 0);
            if (!info.enabled || !name.equals(info.packageName) || info.uid == Process.myUid()
                    || (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                return null;
            }
            String label = pm.getApplicationLabel(info).toString().replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
            return new Target(name, label.isEmpty() ? name : label, info.uid);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    boolean ready() {
        return instance != null && instance.isBinderAlive();
    }

    long total() {
        return sizes == null ? 0 : sizes[0] + sizes[1] + sizes[2];
    }

    void disconnect() {
        if (instance != null && death != null) {
            instance.unlinkToDeath(death, 0);
        }
        instance = null;
        death = null;
        sizes = null;
    }

    void update(Bundle data, Runnable changed) {
        disconnect();
        IBinder binder = data == null ? null : data.getBinder("instance");
        if (binder == null) {
            return;
        }
        Handler main = new Handler(Looper.getMainLooper());
        death = () -> main.post(() -> {
            if (instance == binder) {
                instance = null;
                death = null;
                sizes = null;
                changed.run();
            }
        });
        try {
            binder.linkToDeath(death, 0);
        } catch (RemoteException e) {
            death = null;
            return;
        }
        instance = binder;
        flags = data.getInt("rules");
        long[] values = data.getLongArray("sizes");
        sizes = valid(values) ? values : null;
    }

    private static boolean valid(long[] values) {
        if (values == null || values.length != LoggerFiles.NAMES.length) {
            return false;
        }
        for (long size : values) {
            if (size < 0 || size > Long.MAX_VALUE / values.length) {
                return false;
            }
        }
        return true;
    }

    void query(Context context, IBinder stop, long clear, int timeout, Consumer<Bundle> callback) {
        final class Request implements Runnable {
            boolean done;
            final Handler handler = new Handler(Looper.getMainLooper(), message -> {
                if (message.sendingUid == uid) {
                    complete(message.getData());
                }
                return true;
            });

            void complete(Bundle result) {
                if (!done) {
                    done = true;
                    handler.removeCallbacks(this);
                    callback.accept(result);
                }
            }

            @Override
            public void run() {
                complete(null);
            }
        }
        Request request = new Request();
        Bundle data = new Bundle();
        data.putParcelable("reply", new Messenger(request.handler));
        data.putLong("timestamp", SystemClock.elapsedRealtime());
        if (stop != null) {
            data.putBinder("instance", stop);
            data.putLong("clear", clear);
        }
        Intent intent = new Intent(TargetControl.ACTION).setPackage(name)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtras(data);
        request.handler.postDelayed(request, timeout);
        try {
            context.sendBroadcast(intent);
        } catch (RuntimeException e) {
            request.complete(null);
        }
    }
}
