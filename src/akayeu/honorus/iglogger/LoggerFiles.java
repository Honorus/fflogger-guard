package akayeu.honorus.iglogger;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

final class LoggerFiles {
    static final String[] NAMES = {"FFLogger.sql", "FFLogger.sql-wal", "FFLogger.sql-shm"};
    private static final String REQUEST = ".fflogger-guard-clear";
    private static final long MAX_AGE = 10000;

    private LoggerFiles() {}

    private static StructStat entry(File file, boolean directory) throws IOException {
        try {
            StructStat stat = Os.lstat(file.getPath());
            boolean valid = directory ? OsConstants.S_ISDIR(stat.st_mode)
                    : OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1;
            if (!valid || stat.st_uid != Process.myUid()) {
                throw new IOException();
            }
            return stat;
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) {
                return null;
            }
            throw new IOException(e);
        }
    }

    private static File directory(Context context) throws IOException {
        File parent = new File(context.getDataDir(), "app_analytics");
        File folder = new File(parent, "fflogger");
        return entry(parent, true) != null && entry(folder, true) != null ? folder : null;
    }

    static long[] sizes(Context context) throws IOException {
        long[] result = new long[NAMES.length];
        File folder = directory(context);
        if (folder != null) {
            for (int i = 0; i < result.length; i++) {
                StructStat value = entry(new File(folder, NAMES[i]), false);
                result[i] = value == null ? 0L : value.st_size;
            }
        }
        return result;
    }

    static void request(Context context, long token) throws IOException {
        File cache = context.getCacheDir();
        if (entry(cache, true) == null || directory(context) == null || token == 0) {
            throw new IOException();
        }
        Path request = new File(cache, REQUEST).toPath();
        try (DataOutputStream data = new DataOutputStream(Files.newOutputStream(
                request, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
            data.writeLong(SystemClock.elapsedRealtime());
            data.writeLong(System.currentTimeMillis());
            data.writeLong(token);
        }
    }

    static void cancel(Context context) {
        try {
            File cache = context.getCacheDir();
            if (entry(cache, true) != null) {
                Files.deleteIfExists(new File(cache, REQUEST).toPath());
            }
        } catch (IOException | RuntimeException ignored) {
        }
    }

    static long consume(Context context) {
        try {
            File cache = new File(context.getDataDir(), "cache");
            File file = new File(cache, REQUEST);
            if (entry(cache, true) == null || entry(file, false) == null) {
                return 0;
            }
            long token;
            try (DataInputStream input = new DataInputStream(Files.newInputStream(
                    file.toPath(), LinkOption.NOFOLLOW_LINKS))) {
                Files.delete(file.toPath());
                long age = SystemClock.elapsedRealtime() - input.readLong();
                long wallAge = System.currentTimeMillis() - input.readLong();
                token = input.readLong();
                if (age < 0 || age > MAX_AGE || wallAge < 0 || wallAge > MAX_AGE || token == 0) {
                    return 0;
                }
            }
            File folder = directory(context);
            if (folder != null && alone(context)) {
                clear(context, folder);
                for (long size : sizes(context)) {
                    if (size != 0) {
                        return 0;
                    }
                }
                return token;
            }
        } catch (IOException | RuntimeException | LinkageError ignored) {
            return 0;
        }
        return 0;
    }

    private static boolean alone(Context context) {
        ActivityManager am = context.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
        if (processes == null) {
            return false;
        }
        boolean found = false;
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (process.uid == Process.myUid()) {
                if (process.pid != Process.myPid()) {
                    return false;
                }
                found = true;
            }
        }
        return found;
    }

    private static void clear(Context context, File folder) throws IOException {
        File[] descriptors = new File("/proc/self/fd").listFiles();
        if (descriptors == null) {
            throw new IOException();
        }
        String prefix = folder.getCanonicalPath() + "/";
        for (File descriptor : descriptors) {
            try {
                if (Os.readlink(descriptor.getPath()).startsWith(prefix)) {
                    throw new IOException();
                }
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.ENOENT) {
                    throw new IOException(e);
                }
            }
        }
        if (entry(new File(folder, "FFLogger.sql-journal"), false) != null) {
            throw new IOException();
        }
        List<FileChannel> channels = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        List<StructStat> identities = new ArrayList<>();
        try {
            for (String name : NAMES) {
                File file = new File(folder, name);
                StructStat stat = entry(file, false);
                if (stat == null) {
                    continue;
                }
                FileChannel channel = FileChannel.open(file.toPath(), StandardOpenOption.READ,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                channels.add(channel);
                if (channel.tryLock() == null) {
                    throw new IOException();
                }
                files.add(file.toPath());
                identities.add(stat);
            }
            for (int i = 0; i < files.size(); i++) {
                StructStat before = identities.get(i);
                StructStat now = entry(files.get(i).toFile(), false);
                if (now == null || before.st_ino != now.st_ino || before.st_dev != now.st_dev) {
                    throw new IOException();
                }
            }
            if (!alone(context)) {
                throw new IOException();
            }
            moveAndDelete(folder.toPath(), files);
        } finally {
            for (FileChannel channel : channels) {
                try {
                    channel.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void moveAndDelete(Path folder, List<Path> files) throws IOException {
        if (files.isEmpty()) {
            return;
        }
        Path temp = Files.createTempDirectory(folder, ".clear-");
        int moved = 0;
        try {
            for (Path file : files) {
                Files.move(file, temp.resolve(file.getFileName()), StandardCopyOption.ATOMIC_MOVE);
                moved++;
            }
        } catch (IOException | RuntimeException e) {
            while (moved > 0) {
                Path file = files.get(--moved);
                Files.move(temp.resolve(file.getFileName()), file);
            }
            Files.delete(temp);
            throw e;
        }
        for (Path file : files) {
            Files.delete(temp.resolve(file.getFileName()));
        }
        Files.delete(temp);
    }
}
