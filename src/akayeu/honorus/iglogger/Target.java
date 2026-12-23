package akayeu.honorus.iglogger;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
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
    private final String sizesKey;
    private IBinder.DeathRecipient death;
    IBinder instance;
    int flags;
    long measuredAt;
    long modifiedAt;
    private long[] sizes;
    private boolean sizesConfirmed;
    private boolean recognized;

    private Target(String name, String label, int uid, long installed) {
        this.name = name;
        this.label = label;
        this.uid = uid;
        sizesKey = "sizes/" + uid + "/" + name + "/" + installed + "/";
    }

    @SuppressWarnings("deprecation")
    static Target lookup(Context context, String name) {
        PackageManager pm = context.getPackageManager();
        if (name == null || name.equals(context.getPackageName())) {
            return null;
        }
        try {
            PackageInfo pkg = pm.getPackageInfo(name, 0);
            ApplicationInfo info = pkg.applicationInfo;
            if (info == null || !info.enabled || !name.equals(info.packageName) || info.uid == Process.myUid()
                    || (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                return null;
            }
            String label = pm.getApplicationLabel(info).toString().replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
            return new Target(name, label.isEmpty() ? name : label, info.uid, pkg.firstInstallTime);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    boolean sameInstallation(Target other) {
        return sizesKey.equals(other.sizesKey);
    }

    private String appliedKey() {
        return "applied/" + uid + "/" + name;
    }

    void restore(SharedPreferences cache, int fallback) {
        String key = appliedKey();
        recognized = cache.contains(key);
        flags = cache.getInt(key, fallback);
        long[] saved = new long[LoggerFiles.NAMES.length];
        for (int i = 0; i < saved.length; i++) {
            saved[i] = cache.getLong(sizesKey + i, -1);
        }
        sizes = valid(saved) ? saved : null;
        measuredAt = sizes == null ? 0 : cache.getLong(sizesKey + "measuredAt", 0);
        invalidateSizes();
    }

    void remember(SharedPreferences cache) {
        if (canControl() && cache.getInt(appliedKey(), -1) != flags) {
            cache.edit().putInt(appliedKey(), flags).apply();
        }
        if (sizesConfirmed) {
            saveSizes(cache);
        }
    }

    void rememberClear(SharedPreferences cache) {
        if (!sizesConfirmed) {
            sizes = new long[LoggerFiles.NAMES.length];
            modifiedAt = 0;
            measuredAt = System.currentTimeMillis();
            saveSizes(cache);
        }
        rememberTime(cache);
    }

    void rememberTime(SharedPreferences cache) {
        String key = sizesKey + "measuredAt";
        if (measuredAt > 0 && cache.getLong(key, 0) != measuredAt) {
            cache.edit().putLong(key, measuredAt).apply();
        }
    }

    private void saveSizes(SharedPreferences cache) {
        SharedPreferences.Editor edit = null;
        for (int i = 0; i < sizes.length; i++) {
            String key = sizesKey + i;
            if (cache.getLong(key, -1) != sizes[i]) {
                if (edit == null) {
                    edit = cache.edit();
                }
                edit.putLong(key, sizes[i]);
            }
        }
        if (edit != null) {
            edit.putLong(sizesKey + "measuredAt", measuredAt).apply();
        }
    }

    boolean canControl() {
        return Rules.INSTAGRAM.equals(name) || recognized;
    }

    boolean ready() {
        return instance != null && instance.isBinderAlive();
    }

    boolean hasSizes() {
        return sizesConfirmed && ready();
    }

    boolean canClear() {
        return canControl() && hasSizes() && LoggerFiles.hasData(sizes);
    }

    void invalidateSizes() {
        sizesConfirmed = false;
    }

    long size(int index) {
        return sizes == null ? -1 : sizes[index];
    }

    long total() {
        return sizes == null ? -1 : sizes[0] + sizes[1] + sizes[2];
    }

    void disconnect() {
        if (instance != null && death != null) {
            instance.unlinkToDeath(death, 0);
        }
        instance = null;
        death = null;
        invalidateSizes();
    }

    boolean update(Bundle data, Runnable changed) {
        invalidateSizes();
        IBinder binder = data == null ? null : data.getBinder("instance");
        int applied = data == null ? -1 : data.getInt("rules", -1);
        if (binder == null || !binder.isBinderAlive() || (applied & ~Rules.DEFAULT) != 0) {
            return false;
        }
        if (instance != binder) {
            Handler main = new Handler(Looper.getMainLooper());
            IBinder.DeathRecipient listener = () -> main.post(() -> {
                if (instance == binder) {
                    instance = null;
                    death = null;
                    invalidateSizes();
                    changed.run();
                }
            });
            try {
                binder.linkToDeath(listener, 0);
            } catch (RemoteException e) {
                return false;
            }
            disconnect();
            instance = binder;
            death = listener;
        }
        recognized = true;
        flags = applied;
        long[] values = data.getLongArray("sizes");
        if (!data.getBoolean("error") && valid(values)) {
            sizes = values;
            modifiedAt = data.getLong("modifiedAt", 0);
            measuredAt = System.currentTimeMillis();
            sizesConfirmed = true;
        }
        return true;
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

    void query(Context context, int timeout, Consumer<Bundle> callback) {
        send(context, new Bundle(), timeout, callback);
    }

    void stop(Context context, IBinder expected, boolean clear, Consumer<Bundle> callback) {
        Bundle data = new Bundle();
        data.putBinder(clear ? TargetControl.STOP_IF_NONEMPTY : "instance", expected);
        send(context, data, 3500, callback);
    }

    private void send(Context context, Bundle data, int timeout, Consumer<Bundle> callback) {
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
        data.putParcelable("reply", new Messenger(request.handler));
        data.putLong("timestamp", SystemClock.elapsedRealtime());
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
