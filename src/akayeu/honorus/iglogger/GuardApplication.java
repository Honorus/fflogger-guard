package akayeu.honorus.iglogger;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public final class GuardApplication extends Application implements XposedServiceHelper.OnServiceListener {
    private static final int POLL_MS = 3000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::pollSizes;
    private final Set<Target> probing = new HashSet<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private XposedService service;
    private int generation;
    private boolean saving;
    private SharedPreferences cached;
    private SettingsActivity screen;
    private Action action;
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
                targets.forEach(Target::disconnect);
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
            stopPolling();
            targets.forEach(Target::invalidateSizes);
        }
    }

    private void stopPolling() {
        generation++;
        main.removeCallbacks(poll);
        probing.clear();
        targets.forEach(target -> target.rememberTime(cached));
    }

    private void render() {
        if (screen != null) {
            screen.render();
        }
    }

    boolean enabled() {
        return active && !saving && action == null;
    }

    private void refresh() {
        stopPolling();
        int current = generation;
        if (action != null || saving || screen == null) {
            render();
            return;
        }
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
                if (generation != current || service != bound || screen == null || action != null) {
                    return;
                }
                flags = loaded;
                active = available;
                replaceTargets(selected);
                targets.forEach(Target::invalidateSizes);
                render();
                pollSizes();
            });
        });
    }

    private void replaceTargets(List<Target> selected) {
        for (int i = 0; i < selected.size(); i++) {
            Target next = selected.get(i);
            next.restore(cached, flags);
            if (!active) {
                continue;
            }
            for (Target old : targets) {
                if (old.sameInstallation(next) && old.label.equals(next.label)) {
                    selected.set(i, old);
                    break;
                }
            }
        }
        for (Target old : targets) {
            if (!selected.contains(old)) {
                old.disconnect();
            }
        }
        targets.clear();
        targets.addAll(selected);
    }

    private boolean observe(Target target, Bundle data) {
        boolean connected = target.update(data, () -> {
            target.rememberTime(cached);
            if (targets.contains(target) && screen != null && screen.shows(target)) {
                render();
            }
        });
        if (connected) {
            target.remember(cached);
        }
        if (!target.hasSizes()) {
            target.rememberTime(cached);
        }
        return connected;
    }

    void pollSizes() {
        main.removeCallbacks(poll);
        if (screen == null || !active || action != null || targets.isEmpty()) {
            return;
        }
        for (Target target : targets) {
            if (screen.shows(target) && probing.add(target)) {
                probe(target, generation);
            }
        }
        main.postDelayed(poll, POLL_MS);
    }

    private void probe(Target target, int current) {
        target.query(this, 1700, data -> {
            if (current != generation) {
                return;
            }
            probing.remove(target);
            if (screen == null || !targets.contains(target) || !screen.shows(target)) {
                return;
            }
            int previousFlags = target.flags;
            boolean controllable = target.canControl();
            boolean clearable = target.canClear();
            observe(target, data);
            if (previousFlags != target.flags || controllable != target.canControl()
                    || clearable != target.canClear()) {
                render();
            } else {
                screen.updateSizes(target);
            }
        });
    }

    void toggle(int bit) {
        if (!enabled()) {
            return;
        }
        XposedService bound = service;
        int current = generation;
        int next = flags ^ bit;
        for (Target target : targets) {
            target.remember(cached);
        }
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
                if (service != bound || current != generation) {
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
        if (!enabled() || screen == null || !targets.contains(target)
                || !(clear ? target.canClear() : target.canControl())) {
            return;
        }
        stopPolling();
        action = new Action(target, clear);
        render();
        action.begin();
    }

    private final class Action {
        private final Target target;
        private final XposedService bound = service;
        private final boolean clear;
        private Intent launch;
        private IBinder previous;
        private long token;
        private long requested;
        private long deadline;

        Action(Target target, boolean clear) {
            this.target = target;
            this.clear = clear;
        }

        void begin() {
            worker.execute(() -> {
                Intent intent = checkedLauncher();
                long code = clear ? new SecureRandom().nextLong() : 0;
                main.post(() -> {
                    if (!focused() || intent == null || (clear && code == 0)) {
                        finish(false);
                        return;
                    }
                    launch = intent;
                    token = code;
                    requested = SystemClock.elapsedRealtime();
                    if (clear || target.ready()) {
                        restart();
                    } else {
                        target.query(GuardApplication.this, 1100, data -> {
                            observe(target, data);
                            restart();
                        });
                    }
                });
            });
        }

        private Intent checkedLauncher() {
            try {
                Target current = Target.lookup(GuardApplication.this, target.name);
                if (current == null || !target.sameInstallation(current) || !bound.getScope().contains(target.name)) {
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

        private boolean focused() {
            return screen != null && screen.hasWindowFocus() && active && service == bound;
        }

        private void restart() {
            if (!focused() || (clear && !target.canClear())) {
                finish(false);
                return;
            }
            deadline = SystemClock.elapsedRealtime() + 10000;
            if (!clear && !target.ready()) {
                relaunch();
                return;
            }
            previous = target.instance;
            target.stop(GuardApplication.this, previous, clear, data -> {
                boolean matched = data != null && data.getBinder("instance") == previous;
                if (clear && matched && !data.getBoolean("stopping") && observe(target, data)
                        && target.hasSizes() && target.total() == 0) {
                    action = null;
                    render();
                    pollSizes();
                    return;
                }
                if ((clear || previous.isBinderAlive()) && (!matched || !data.getBoolean("stopping"))) {
                    target.invalidateSizes();
                    finish(false);
                    return;
                }
                relaunch();
            });
        }

        private void relaunch() {
            if (!focused() || SystemClock.elapsedRealtime() >= deadline) {
                finish(false);
                return;
            }
            if (previous != null && previous.isBinderAlive()) {
                main.postDelayed(this::relaunch, 75);
                return;
            }
            if (previous == null) {
                startTarget();
            } else {
                android.view.Choreographer.getInstance().postFrameCallback(frame -> startTarget());
            }
        }

        private void startTarget() {
            if (!focused() || SystemClock.elapsedRealtime() >= deadline) {
                finish(false);
                return;
            }
            try {
                if (clear) {
                    ClearRequest.arm(GuardApplication.this, target, token);
                }
                screen.startActivity(launch);
                main.postDelayed(this::check, 350);
            } catch (RuntimeException e) {
                finish(false);
            }
        }

        private void check() {
            target.query(GuardApplication.this, 850, data -> {
                if (data != null && data.getBinder("instance") != previous && observe(target, data)) {
                    boolean started = previous != null || data.getLong("started", -1) >= requested;
                    finish(started && (!clear || data.getLong("cleared") == token));
                } else if (SystemClock.elapsedRealtime() < deadline && service == bound) {
                    main.postDelayed(this::check, 180);
                } else {
                    finish(false);
                }
            });
        }

        private void finish(boolean ok) {
            ClearRequest.cancel(GuardApplication.this, target, token);
            action = null;
            if (ok && clear) {
                target.rememberClear(cached);
            }
            String success = clear ? getString(R.string.cleared) : getString(R.string.restarted, target.label);
            toast(ok ? success : getString(R.string.error));
            if (ok && service == bound && target.ready()) {
                render();
                pollSizes();
            } else {
                refresh();
            }
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
