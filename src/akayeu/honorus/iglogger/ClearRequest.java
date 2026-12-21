package akayeu.honorus.iglogger;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicReference;

public final class ClearRequest extends ContentProvider {
    private static final Uri URI = Uri.parse("content://akayeu.honorus.iglogger.maintenance/fflogger");
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final AtomicReference<Grant> pending = new AtomicReference<>();

    private static final class Grant {
        final String name;
        final int uid;
        final long token;
        final long created = SystemClock.elapsedRealtime();

        Grant(Target target, long token) {
            this.name = target.name;
            this.uid = target.uid;
            this.token = token;
        }
    }

    static void arm(Context context, Target target, long token) {
        Grant grant = new Grant(target, token);
        if (token == 0 || !pending.compareAndSet(null, grant)) {
            throw new IllegalStateException();
        }
        try {
            context.grantUriPermission(target.name, URI, READ);
        } catch (RuntimeException e) {
            pending.compareAndSet(grant, null);
            throw e;
        }
    }

    static void cancel(Context context, Target target, long token) {
        if (token == 0) {
            return;
        }
        Grant grant = pending.get();
        if (grant != null && grant.token == token && grant.uid == target.uid) {
            pending.compareAndSet(grant, null);
        }
        try {
            context.revokeUriPermission(target.name, URI, READ);
        } catch (SecurityException ignored) {
        }
    }

    static long take(Context context) {
        if (context.checkUriPermission(URI, Process.myPid(), Process.myUid(), READ)
                != PackageManager.PERMISSION_GRANTED) {
            return 0;
        }
        try (Cursor result = context.getContentResolver().query(URI, null, null, null, null)) {
            return result != null && result.moveToFirst() ? result.getLong(0) : 0;
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        Grant grant = pending.get();
        if (!URI.equals(uri) || grant == null || grant.uid != Binder.getCallingUid()
                || !grant.name.equals(getCallingPackage())
                || SystemClock.elapsedRealtime() - grant.created > 10000
                || !pending.compareAndSet(grant, null)) {
            return null;
        }
        MatrixCursor result = new MatrixCursor(new String[]{"request"}, 1);
        result.addRow(new Object[]{grant.token});
        return result;
    }

    @Override
    public String getType(Uri uri) {
        return URI.equals(uri) ? "vnd.android.cursor.item/vnd.iglogger.request" : null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
