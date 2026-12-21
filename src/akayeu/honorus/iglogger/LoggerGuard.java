package akayeu.honorus.iglogger;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.error.XposedFrameworkError;

public final class LoggerGuard extends XposedModule {
    private volatile boolean active;
    private boolean attempted;

    @Override
    public synchronized void onPackageReady(PackageReadyParam param) {
        ApplicationInfo info = param.getApplicationInfo();
        if (attempted || !param.isFirstPackage() || info.uid != Process.myUid()
                || (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                || !isMainProcess(param.getPackageName(), info.processName, Application.getProcessName())) {
            return;
        }
        attempted = true;
        List<HookHandle> installed = new ArrayList<>();
        try {
            FalcoApi<Method> api = FalcoApi.resolve(param.getClassLoader());
            if (api.targets().isEmpty()) {
                return;
            }
            int flags = preferences();
            if ((flags & Rules.EVENTS) != 0) {
                for (Method target : api.targets()) {
                    installed.add(hook(target).setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> active ? null : chain.proceed()));
                }
            }
            if ((flags & Rules.RETRIES) != 0 && api.networkTarget() != null) {
                try {
                    installed.add(hook(api.networkTarget()).setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(this::reportOffline));
                } catch (RuntimeException | LinkageError | XposedFrameworkError e) {
                    warn(e);
                }
            }
            active = true;
            installControl(info.packageName, flags);
        } catch (ClassNotFoundException ignored) {
            return;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | XposedFrameworkError e) {
            warn(e);
        } finally {
            if (!active) {
                for (HookHandle handle : installed) {
                    try {
                        handle.unhook();
                    } catch (RuntimeException | LinkageError | XposedFrameworkError e) {
                        warn(e);
                    }
                }
            }
        }
    }

    private int preferences() {
        try {
            return Rules.read(getRemotePreferences(Rules.GROUP));
        } catch (RuntimeException | LinkageError | XposedFrameworkError e) {
            warn(e);
            return Rules.DEFAULT;
        }
    }

    private void installControl(String name, int flags) throws NoSuchMethodException {
        AtomicBoolean first = new AtomicBoolean(true);
        Method create = Instrumentation.class.getMethod("newApplication",
                ClassLoader.class, String.class, Context.class);
        hook(create).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Context context = (Context) chain.getArg(2);
            if (!name.equals(context.getPackageName()) || !first.compareAndSet(true, false)) {
                return chain.proceed();
            }
            long cleared = LoggerFiles.consume(context);
            Application app = (Application) chain.proceed();
            if (app != null && name.equals(app.getPackageName())) {
                try {
                    new TargetControl(flags, cleared).register(app);
                } catch (RuntimeException | LinkageError e) {
                    warn(e);
                }
            }
            return app;
        });
    }

    static boolean isMainProcess(String packageName, String declaredProcess, String processName) {
        String main = declaredProcess == null || declaredProcess.isEmpty() ? packageName : declaredProcess;
        return main.equals(processName);
    }

    private Object reportOffline(Chain chain) throws Throwable {
        if (active && Boolean.TRUE.equals(chain.getArg(0))) {
            return chain.proceed(new Object[]{Boolean.FALSE});
        }
        return chain.proceed();
    }

    private void warn(Throwable failure) {
        try {
            log(Log.WARN, "IGLoggerGuard", failure.getClass().getSimpleName());
        } catch (RuntimeException | LinkageError | XposedFrameworkError ignored) {
        }
    }
}
