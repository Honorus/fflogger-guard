package akayeu.honorus.iglogger;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public final class GuardApplication extends Application implements XposedServiceHelper.OnServiceListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private XposedService service;
    private int generation;
    private boolean working;
    private boolean saving;
    private SharedPreferences cached;
    private SettingsActivity screen;
    final List<Target> targets = new ArrayList<>();
    int flags;
    boolean active;

    @Override
    public void onCreate() {
        super.onCreate();
        cached = getSharedPreferences(Rules.GROUP, MODE_PRIVATE);
        flags = Rules.read(cached);
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService next) {
        main.post(() -> {
            service = next;
            refresh();
        });
    }

    @Override
    public void onServiceDied(XposedService lost) {
        main.post(() -> {
            if (lost == service) {
                service = null;
                active = false;
                refresh();
            }
        });
    }

    void attach(SettingsActivity activity) {
        screen = activity;
        refresh();
    }

    void detach(SettingsActivity activity) {
        if (screen == activity) {
            screen = null;
        }
    }

    private void render() {
        if (screen != null) {
            screen.render();
        }
    }

    boolean enabled() {
        return active && !working && !saving;
    }

    private void refresh() {
        if (working || saving || screen == null) {
            render();
            return;
        }
        int current = ++generation;
        XposedService bound = service;
        worker.execute(() -> {
            int mask = Rules.read(cached);
            boolean connected = false;
            List<String> packages = Collections.singletonList(Rules.INSTAGRAM);
            if (bound != null) {
                try {
                    mask = Rules.read(bound.getRemotePreferences(Rules.GROUP));
                    packages = new ArrayList<>(bound.getScope());
                    connected = true;
                } catch (RuntimeException ignored) {
                    connected = false;
                }
            }
            List<Target> selected = new ArrayList<>();
            for (String name : packages) {
                Target target = Target.lookup(this, name);
                if (target != null) {
                    selected.add(target);
                }
            }
            selected.sort(Comparator.comparing((Target t) -> !Rules.INSTAGRAM.equals(t.name))
                    .thenComparing(t -> t.label, String.CASE_INSENSITIVE_ORDER));
            int loaded = mask;
            boolean available = connected;
            main.post(() -> {
                if (generation != current || bound != service) {
                    return;
                }
                flags = loaded;
                active = available;
                targets.forEach(Target::disconnect);
                targets.clear();
                targets.addAll(selected);
                render();
                if (active) {
                    for (Target target : selected) {
                        target.query(this, null, 0, 3000, data -> {
                            if (current == generation && service == bound && !working) {
                                target.update(data, this::render);
                                if (data != null) {
                                    render();
                                }
                            }
                        });
                    }
                }
            });
        });
    }

    void toggle(int bit) {
        if (!enabled()) {
            return;
        }
        XposedService bound = service;
        int next = flags ^ bit;
        saving = true;
        worker.execute(() -> {
            boolean result;
            try {
                result = Rules.save(bound.getRemotePreferences(Rules.GROUP), next);
                if (result) {
                    Rules.save(cached, next);
                }
            } catch (RuntimeException e) {
                result = false;
            }
            boolean ok = result;
            main.post(() -> {
                saving = false;
                if (service != bound) {
                    refresh();
                    return;
                }
                if (ok) {
                    flags = next;
                } else {
                    toast(getString(R.string.error));
                }
                render();
            });
        });
    }

    void act(Target target, boolean clear) {
        if (!enabled() || screen == null || !targets.contains(target) || !target.ready()
                || (clear && target.total() == 0)) {
            return;
        }
        working = true;
        render();
        XposedService bound = service;
        IBinder previous = target.instance;
        worker.execute(() -> {
            Intent launch = checkedLauncher(bound, target);
            long token = clear ? new SecureRandom().nextLong() : 0;
            main.post(() -> {
                if (launch == null || bound != service || !focused() || (clear && token == 0)
                        || target.instance != previous) {
                    finishAction(target, false, token);
                    return;
                }
                target.query(this, previous, token, 3500, data -> {
                    if (data == null || !data.getBoolean("stopping")
                            || data.getBinder("instance") != previous) {
                        finishAction(target, false, token);
                        return;
                    }
                    relaunch(target, launch, previous, token, SystemClock.elapsedRealtime() + 9500);
                });
            });
        });
    }

    private boolean focused() {
        return screen != null && screen.hasWindowFocus() && active;
    }

    private Intent checkedLauncher(XposedService bound, Target target) {
        try {
            Target current = Target.lookup(this, target.name);
            if (current == null || current.uid != target.uid || !bound.getScope().contains(target.name)) {
                return null;
            }
            Intent intent = getPackageManager().getLaunchIntentForPackage(target.name);
            if (intent == null || intent.getComponent() == null
                    || !target.name.equals(intent.getComponent().getPackageName())) {
                return null;
            }
            return intent;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void relaunch(Target target, Intent intent, IBinder old, long token, long deadline) {
        if (!focused() || SystemClock.elapsedRealtime() >= deadline) {
            finishAction(target, false, token);
            return;
        }
        if (old.isBinderAlive()) {
            main.postDelayed(() -> relaunch(target, intent, old, token, deadline), 75);
            return;
        }
        try {
            screen.startActivity(intent);
            main.postDelayed(() -> check(target, old, token, deadline), 400);
        } catch (RuntimeException e) {
            finishAction(target, false, token);
        }
    }

    private void check(Target target, IBinder old, long token, long deadline) {
        target.query(this, null, 0, 800, data -> {
            if (data != null && data.getBinder("instance") != null && data.getBinder("instance") != old) {
                target.update(data, this::render);
                finishAction(target, token == 0 || data.getLong("cleared") == token, token);
            } else if (SystemClock.elapsedRealtime() < deadline) {
                main.postDelayed(() -> check(target, old, token, deadline), 200);
            } else {
                finishAction(target, false, token);
            }
        });
    }

    private void finishAction(Target target, boolean ok, long token) {
        working = false;
        String success = token == 0 ? getString(R.string.restarted, target.label) : getString(R.string.cleared);
        toast(ok ? success : getString(R.string.error));
        refresh();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
