package akayeu.honorus.iglogger;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

public final class SettingsActivity extends Activity {
    private static final String GITHUB = "https://github.com/Honorus/fflogger-guard";
    private static final int[] FILE_LABELS = {R.string.database_main, R.string.database_wal,
            R.string.database_shm};
    private final Map<Target, TextView> totals = new HashMap<>();
    private final Map<Target, TextView> timestamps = new HashMap<>();
    private final TextView[] fileSizes = new TextView[FILE_LABELS.length];
    private LinearLayout timeRow;
    private TextView timeLabel;
    private GuardApplication guard;
    private ScrollView scroll;
    private LinearLayout page;
    private String selected;
    private String version;
    private boolean compact;
    private NumberFormat numbers;
    private DateTimeFormatter shortTime;
    private DateTimeFormatter fullTime;
    private DateTimeFormatter date;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        guard = (GuardApplication) getApplication();
        if (state != null) {
            selected = state.getString("selected");
        }
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            version = "";
        }
        Configuration config = getResources().getConfiguration();
        compact = config.screenWidthDp < 355;
        Locale locale = config.getLocales().get(0);
        numbers = NumberFormat.getNumberInstance(locale);
        numbers.setMaximumFractionDigits(2);
        shortTime = DateTimeFormatter.ofPattern("HH:mm", locale);
        fullTime = DateTimeFormatter.ofPattern("HH:mm:ss", locale);
        date = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        page = column();
        scroll.addView(page, MATCH_PARENT, WRAP_CONTENT);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        guard.attach(this);
    }

    @Override
    protected void onPause() {
        guard.detach(this);
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("selected", selected);
        super.onSaveInstanceState(state);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        back();
    }

    private void back() {
        if (selected == null) {
            finish();
        } else {
            selected = null;
            render();
            guard.pollSizes();
            scroll.scrollTo(0, 0);
        }
    }

    boolean shows(Target target) {
        return selected == null || target.name.equals(selected);
    }

    void render() {
        int y = scroll.getScrollY();
        page.removeAllViews();
        totals.clear();
        timestamps.clear();
        timeRow = null;
        timeLabel = null;
        Arrays.fill(fileSizes, null);
        int gutter = dp(compact ? 18 : 24);
        page.setPadding(gutter, dp(12), gutter, dp(16));
        Target detail = null;
        for (Target target : guard.targets) {
            if (target.name.equals(selected)) {
                detail = target;
            }
        }
        if (detail == null) {
            selected = null;
            mainPage();
        } else {
            filesPage(detail);
        }
        totals.keySet().forEach(this::updateSizes);
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void mainPage() {
        LinearLayout header = row(56);
        TextView title = text(getString(R.string.app_name), compact ? 18 : 21, R.color.ink, true);
        title.setLetterSpacing(-0.025f);
        title.setAccessibilityHeading(true);
        title.setSingleLine();
        title.setHorizontallyScrolling(false);
        title.setAutoSizeTextTypeUniformWithConfiguration(14, compact ? 18 : 21, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        expand(header, title);
        int size = compact ? 12 : 14;
        header.addView(text(version, size, R.color.secondary, false));
        int tint = guard.active ? R.color.accent : R.color.secondary;
        View dot = new View(this);
        GradientDrawable circle = shape(guard.active ? tint : R.color.page, 4);
        circle.setStroke(dp(1), getColor(tint));
        dot.setBackground(circle);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(6), dp(6));
        params.setMarginStart(dp(9));
        params.setMarginEnd(dp(5));
        header.addView(dot, params);
        header.addView(text(getString(guard.active ? R.string.active : R.string.inactive), size, tint, true));
        add(header, 0);

        section(R.string.blocking, 32);
        toggle(R.string.events, R.string.events_detail, Rules.EVENTS);
        toggle(R.string.retries, R.string.retries_detail, Rules.RETRIES);
        boolean changed = false;
        if (!guard.targets.isEmpty()) {
            section(R.string.apps, 48);
        }
        for (Target target : guard.targets) {
            LinearLayout item = row(72);
            expand(item, pair(target.label, target.name, R.color.ink));
            LinearLayout summary = column();
            summary.setGravity(Gravity.END);
            TextView value = text("", compact ? 14 : 15, R.color.ink, false);
            totals.put(target, value);
            summary.addView(value, WRAP_CONTENT, WRAP_CONTENT);
            TextView time = timestamp(target);
            time.setPadding(0, dp(3), 0, 0);
            summary.addView(time, WRAP_CONTENT, WRAP_CONTENT);
            summary.setPadding(0, 0, dp(2), 0);
            item.addView(summary, WRAP_CONTENT, WRAP_CONTENT);
            item.addView(icon(R.drawable.ic_open, R.color.secondary, 20));
            clickable(item, v -> {
                selected = target.name;
                for (Target other : guard.targets) {
                    if (other != target) {
                        other.invalidateSizes();
                    }
                }
                render();
                guard.pollSizes();
                scroll.scrollTo(0, 0);
            });
            add(item, 0);
            changed |= target.canControl() && target.flags != guard.flags;
        }
        spacer();
        if (guard.active && changed) {
            TextView pending = text(getString(R.string.pending), 13, R.color.secondary, false);
            pending.setGravity(Gravity.CENTER_HORIZONTAL);
            pending.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            pending.setPadding(0, 0, 0, dp(12));
            add(pending, 0);
        }
        if (guard.targets.size() == 1) {
            restart(guard.targets.get(0));
        }
        LinearLayout github = row(48);
        github.setGravity(Gravity.CENTER);
        github.addView(text(getString(R.string.github), 14, R.color.secondary, true));
        github.addView(icon(R.drawable.ic_external, R.color.secondary, 18));
        clickable(github, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB)));
            } catch (RuntimeException e) {
                Toast.makeText(this, R.string.error, Toast.LENGTH_SHORT).show();
            }
        });
        add(github, 8);
    }

    private void filesPage(Target target) {
        boolean multiple = guard.targets.size() > 1;
        LinearLayout header = row(56);
        ImageView back = icon(R.drawable.ic_back, R.color.ink, 24);
        back.setContentDescription(getString(R.string.back));
        clickable(back, v -> back());
        LinearLayout.LayoutParams button = new LinearLayout.LayoutParams(dp(48), dp(48));
        button.setMarginStart(-dp(12));
        button.setMarginEnd(dp(8));
        header.addView(back, button);
        LinearLayout title = column();
        TextView heading = text(target.label, 21, R.color.ink, true);
        heading.setMaxLines(1);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setAccessibilityHeading(true);
        title.addView(heading);
        title.addView(text(target.name, 13, R.color.secondary, false));
        expand(header, title);
        add(header, 0);
        section(R.string.files, 32);
        for (int i = 0; i < FILE_LABELS.length; i++) {
            LinearLayout line = row(72);
            expand(line, pair(getString(FILE_LABELS[i]), LoggerFiles.NAMES[i], R.color.ink));
            TextView value = text("", 15, R.color.ink, false);
            fileSizes[i] = value;
            value.setPadding(0, 0, 0, dp(20));
            line.addView(value);
            add(line, 0);
        }
        LinearLayout total = row(44);
        expand(total, text(getString(R.string.total), 17, R.color.ink, true));
        TextView sum = text("", 17, R.color.ink, true);
        totals.put(target, sum);
        total.addView(sum);
        add(total, 8);
        timeRow = row(24);
        timeRow.setGravity(Gravity.TOP);
        timeLabel = text("", compact ? 12 : 13, R.color.secondary, false);
        timeLabel.setPaddingRelative(0, 0, dp(10), 0);
        expand(timeRow, timeLabel);
        timeRow.addView(timestamp(target));
        add(timeRow, 1);
        spacer();
        if (multiple) {
            restart(target);
        }
        action(getString(R.string.clear), R.drawable.ic_clear, true,
                guard.enabled() && target.canClear(),
                multiple ? 12 : 0, v -> guard.act(target, true));
    }

    private TextView timestamp(Target target) {
        TextView time = text("", compact ? 12 : 13, R.color.secondary, false);
        time.setGravity(Gravity.END);
        time.setFontFeatureSettings("tnum");
        timestamps.put(target, time);
        return time;
    }

    void updateSizes(Target target) {
        TextView total = totals.get(target);
        if (total == null) {
            return;
        }
        boolean live = target.hasSizes();
        int color = getColor(live ? R.color.ink : R.color.secondary);
        setLabel(total, amount(target.total(), false), color);
        updateTimestamp(timestamps.get(target), live, live ? target.modifiedAt : target.measuredAt);
        if (selected != null) {
            for (int i = 0; i < fileSizes.length; i++) {
                setLabel(fileSizes[i], amount(target.size(i), i == 2), color);
            }
        }
    }

    private void updateTimestamp(TextView view, boolean live, long millis) {
        View container = timeRow == null ? view : timeRow;
        container.setVisibility(millis > 0 ? View.VISIBLE : View.GONE);
        if (millis <= 0) {
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime when = Instant.ofEpochMilli(millis).atZone(zone);
        int color = getColor(R.color.secondary);
        if (timeRow == null) {
            int label = live ? R.string.modified_at : R.string.measured_at;
            setLabel(view, getString(label, shortTime.format(when)), color);
        } else {
            setLabel(timeLabel, getString(live ? R.string.database_modified : R.string.last_measurement), color);
            String day = when.toLocalDate().equals(LocalDate.now(zone)) ? getString(R.string.today) : date.format(when);
            setLabel(view, getString(R.string.date_time, day, fullTime.format(when)), color);
        }
    }

    private static void setLabel(TextView view, String label, int color) {
        if (!TextUtils.equals(view.getText(), label)) {
            view.setText(label);
        }
        if (view.getCurrentTextColor() != color) {
            view.setTextColor(color);
        }
    }

    private String amount(long bytes, boolean kb) {
        if (bytes < 0) {
            return getString(R.string.no_data);
        }
        double value = bytes / (kb ? 1000.0 : 1000000.0);
        String display = bytes > 0 && value < 0.01 ? "<" + numbers.format(0.01) : numbers.format(value);
        return getString(kb ? R.string.kb : R.string.mb, display);
    }

    private void restart(Target target) {
        action(getString(R.string.restart, target.label), R.drawable.ic_restart, false,
                guard.enabled() && target.canControl(), 0, v -> guard.act(target, false));
    }

    private void action(String label, int image, boolean danger, boolean enabled, int margin,
                        View.OnClickListener onClick) {
        LinearLayout button = row(52);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), dp(10), dp(8), dp(10));
        int ink = !enabled ? R.color.secondary : danger ? R.color.brick : R.color.on_soft;
        int background = !enabled ? R.color.off : danger ? R.color.wash : R.color.soft;
        button.addView(icon(image, ink, 20));
        TextView caption = text(label, compact ? 14 : 15, ink, true);
        caption.setPadding(dp(10), 0, 0, 0);
        caption.setGravity(Gravity.CENTER);
        caption.setMaxLines(2);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        button.addView(caption);
        clickable(button, onClick);
        button.setEnabled(enabled);
        button.setFilterTouchesWhenObscured(true);
        button.setBackground(ripple(shape(background, 16)));
        add(button, margin);
    }

    private void toggle(int label, int note, int bit) {
        LinearLayout item = row(72);
        expand(item, pair(getString(label), getString(note), guard.active ? R.color.ink : R.color.secondary));
        Toggle control = new Toggle();
        control.setChecked((guard.flags & bit) != 0);
        control.setEnabled(guard.enabled());
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(control, dp(46), dp(27));
        item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            @SuppressWarnings("deprecation")
            public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(control.isChecked());
            }
        });
        clickable(item, v -> guard.toggle(bit));
        item.setEnabled(guard.enabled());
        add(item, 0);
    }

    private final class Toggle extends CompoundButton {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Toggle() {
            super(SettingsActivity.this);
            setBackground(null);
            setButtonDrawable(null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight(), w = getWidth();
            int color = !isEnabled() || !isChecked() ? R.color.off : R.color.track;
            paint.setColor(getColor(color));
            canvas.drawRoundRect(0, 0, w, h, h / 2, h / 2, paint);
            if (isEnabled() && !isChecked()) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(getColor(R.color.secondary));
                canvas.drawRoundRect(1, 1, w - 1, h - 1, h / 2, h / 2, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            paint.setColor(getColor(!isEnabled() ? R.color.page : isChecked() ? R.color.thumb : R.color.secondary));
            float center = isChecked() ? w - h / 2 : h / 2;
            canvas.drawCircle(center, h / 2, h * (isChecked() ? .38f : .28f), paint);
        }
    }

    private void spacer() {
        page.addView(new View(this), new LinearLayout.LayoutParams(MATCH_PARENT, dp(16), 1));
    }

    private void section(int name, int top) {
        TextView section = text(getString(name), 14, R.color.accent, true);
        section.setPadding(0, 0, 0, dp(12));
        section.setAccessibilityHeading(true);
        add(section, top);
    }

    private LinearLayout pair(String name, String detail, int color) {
        LinearLayout group = column();
        group.setPadding(0, dp(8), dp(8), dp(8));
        group.addView(text(name, 16.5f, color, true));
        TextView note = text(detail, 13, R.color.secondary, false);
        note.setPadding(0, dp(3), 0, 0);
        group.addView(note);
        return group;
    }

    private TextView text(String value, float size, int tint, boolean medium) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setIncludeFontPadding(false);
        text.setTextColor(getColor(tint));
        if (medium) {
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return text;
    }

    private ImageView icon(int id, int color, int size) {
        ImageView image = new ImageView(this);
        image.setImageResource(id);
        image.setColorFilter(getColor(color));
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return image;
    }

    private LinearLayout row(int min) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(min));
        return row;
    }

    private LinearLayout column() {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        return group;
    }

    private void add(View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.topMargin = dp(top);
        page.addView(view, params);
    }

    private void expand(LinearLayout row, View child) {
        row.addView(child, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(getColor(color));
        result.setCornerRadius(dp(radius));
        return result;
    }

    private RippleDrawable ripple(GradientDrawable background) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.accent) & 0x00ffffff | 0x24000000),
                background, shape(R.color.page, 16));
    }

    private void clickable(View view, View.OnClickListener handler) {
        view.setBackground(ripple(null));
        view.setFocusable(true);
        view.setOnClickListener(handler);
    }

    private int dp(int amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }
}
