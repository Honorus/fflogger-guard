package akayeu.honorus.iglogger;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class TargetControl extends BroadcastReceiver {
    static final String ACTION = "akayeu.honorus.iglogger.CONTROL";
    static final String STOP_IF_NONEMPTY = "stopIfNonEmpty";
    private static final String PERMISSION = "akayeu.honorus.iglogger.permission.CONTROL";
    private final int flags;
    private final long cleared;
    private final Binder instance = new Binder();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    private final AtomicBoolean stopping = new AtomicBoolean();

    TargetControl(int flags, long cleared) {
        this.flags = flags;
        this.cleared = cleared;
    }

    void register(Application app) {
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(this, filter, PERMISSION, null, Context.RECEIVER_EXPORTED);
        } else {
            app.registerReceiver(this, filter, PERMISSION, null);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction()) || !context.getPackageName().equals(intent.getPackage())) {
            return;
        }
        Messenger reply = intent.getParcelableExtra("reply");
        if (reply == null || stopping.get()) {
            return;
        }
        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        worker.execute(() -> {
            try {
                respond(app, intent, reply);
            } finally {
                pending.finish();
            }
        });
    }

    private void respond(Context context, Intent intent, Messenger reply) {
        Bundle data = new Bundle();
        data.putBinder("instance", instance);
        data.putInt("rules", flags);
        data.putLong("started", Process.getStartElapsedRealtime());
        data.putLong("cleared", cleared);
        boolean stop = false;
        try {
            long age = SystemClock.elapsedRealtime() - intent.getLongExtra("timestamp", -1);
            if (age < 0 || age > 3000 || stopping.get()) {
                return;
            }
            Bundle extras = intent.getExtras();
            stop = extras.getBinder("instance") == instance;
            if (!stop) {
                LoggerFiles.Snapshot snapshot = LoggerFiles.snapshot(context);
                data.putLongArray("sizes", snapshot.sizes);
                data.putLong("modifiedAt", snapshot.modifiedAt);
                stop = extras.getBinder(STOP_IF_NONEMPTY) == instance && LoggerFiles.hasData(snapshot.sizes);
            }
            if (stop) {
                stopping.set(true);
                data.putBoolean("stopping", true);
            }
        } catch (IOException | RuntimeException e) {
            data.putBoolean("error", true);
        }
        Message message = Message.obtain();
        message.setData(data);
        try {
            reply.send(message);
        } catch (RemoteException e) {
            stopping.set(false);
            return;
        }
        if (stop) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> Process.killProcess(Process.myPid()), 150);
        }
    }
}
