package com.eza.spicyex.settings.panel;

import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.eza.spicyex.ui.GlossyToggle;
import com.eza.spicyex.Settings;
import com.eza.spicyex.settings.SettingsStore;
import com.eza.spicyex.settings.SettingsWriter;
import com.eza.spicyex.settings.registry.ControlSpec;
import com.eza.spicyex.ui.SettingsUiStrings;
import com.eza.spicyex.ui.ActionIconDrawable;
import com.eza.spicyex.ui.ActionIconDrawable.Kind;

import java.util.List;

/**
 * Builds every ordinary settings row and patches one in place on rebind.
 *
 * <p>One renderer per registry row kind, so adding a setting of an existing kind needs no new
 * branch anywhere. Composite rows (source ordering, credentials, diagnostics) are built by their
 * own owners and never arrive here.
 *
 * <p>The factory owns no panel state. Values come from the store, labels from the host's
 * locale, and every user edit is handed back through {@link Host} so the panel keeps the single
 * decision about what to rebuild.
 */
public final class SettingRowFactory {
    /** What rows need from the panel: values, locale, and the callbacks that own rebuilds. */
    public interface Host {
        SettingsStore store();

        SettingsWriter writer();

        SettingsUiStrings strings();

        PanelStyle style();

        /** A value for this setting changed; the panel decides whether to rebuild a section. */
        void onSettingChanged(Settings.Setting<?> setting);

        /** Opens the option dialog for a selector row. */
        void openSelector(Settings.StringSetting setting, List<String> values, TextView valueView);

        String labelFor(Settings.StringSetting setting, String value);

        boolean unavailable(Settings.Setting<?> setting);

        String unavailableSummary(Settings.Setting<?> setting);

        String cacheSizeSummary();

        String stepperSummary(Settings.IntegerSetting setting);
    }

    private final Host host;
    /** Each stepper row's pending value, so rebinds and detach act on the live draft. */
    private final java.util.Map<View, Stepper> steppers = new java.util.WeakHashMap<>();

    public SettingRowFactory(Host host) {
        this.host = host;
    }

    // --- Row construction ---

    public void switchRow(LinearLayout content, final Settings.BooleanSetting setting) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        row.setTag(PanelTags.row(setting));
        boolean unavailable = host.unavailable(setting);
        style.titleColumn(row, host.strings().setting(setting),
                switchSummary(setting, unavailable));
        style.applyRowLead(row, setting.key);
        GlossyToggle toggle = new GlossyToggle(style.context());
        toggle.setAccent(PanelStyle.COL_ACCENT);
        toggle.syncChecked(!unavailable && host.store().get(setting));
        toggle.setEnabled(!unavailable);
        row.setAlpha(unavailable ? 0.48f : 1f);
        toggle.setOnChangeListener(() -> {
            if (!toggle.isEnabled()) return;
            host.writer().put(setting, toggle.isChecked());
            host.onSettingChanged(setting);
        });
        row.setOnClickListener(v -> {
            if (!row.isEnabled() || !toggle.isEnabled()) return;
            toggle.setChecked(!toggle.isChecked(), true);
        });
        row.setEnabled(!unavailable);
        row.addView(toggle);
    }

    private String switchSummary(Settings.Setting<?> setting, boolean unavailable) {
        if (unavailable) return host.unavailableSummary(setting);
        return setting == Settings.AUTO_ENABLED
                ? host.strings().get("settings_auto_root_requirement",
                        "Requires root and LSPosed/Vector. Scope Spotify and Android Auto.")
                : null;
    }

    public void selectorRow(LinearLayout content, final Settings.StringSetting setting) {
        if (setting == Settings.CACHE_SIZE) {
            selectorRow(content, setting, Settings.CACHE_SIZE.allowedValues, host.cacheSizeSummary());
            return;
        }
        selectorRow(content, setting, setting.allowedValues, null);
    }

    public void selectorRow(LinearLayout content, final Settings.StringSetting setting,
                            final List<String> values, String summaryOverride) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        row.setTag(PanelTags.row(setting));
        boolean unavailable = host.unavailable(setting);
        String summary = summaryOverride != null ? summaryOverride
                : host.labelFor(setting, host.store().get(setting));
        TextView value = style.titleColumn(row, host.strings().setting(setting),
                unavailable ? host.unavailableSummary(setting) : summary);
        style.applyRowLead(row, setting.key);
        if (!unavailable) value.setTextColor(PanelStyle.COL_ACCENT);
        if (setting == Settings.PIP_SHAPE) addShapePreview(row, setting, value);
        row.addView(style.trailingChevron(), style.trailingParams());
        row.setOnClickListener(v -> {
            if (!row.isEnabled()) return;
            host.openSelector(setting, values, value);
        });
        row.setEnabled(!unavailable);
    }

    /** The chosen window shape, drawn: follows the value as it changes (the summary is rewritten
     *  in place when an option is picked, so that is what it listens to). */
    private void addShapePreview(LinearLayout row, Settings.StringSetting setting, TextView value) {
        PanelStyle style = host.style();
        android.widget.ImageView shape = new android.widget.ImageView(style.context());
        shape.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Runnable update = () -> {
            int[] ratio = Settings.pipShapeRatio(host.store().get(setting));
            shape.setImageDrawable(new com.eza.spicyex.ui.AspectRectDrawable(
                    ratio[0] / (float) ratio[1], PanelStyle.COL_ACCENT, style.density()));
        };
        update.run();
        value.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { update.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(style.dp(30), style.dp(30));
        lp.rightMargin = style.dp(4);
        row.addView(shape, lp);
    }

    public void stepperRow(LinearLayout content, final Settings.IntegerSetting setting) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        row.setTag(PanelTags.row(setting));
        style.titleColumn(row, host.strings().setting(setting), host.stepperSummary(setting));

        LinearLayout controls = new LinearLayout(style.context());
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(android.view.Gravity.CENTER_VERTICAL);

        View minus = stepButton(false, setting);
        TextView value = style.text(
                SettingLabels.formatStepper(setting, host.store().get(setting)),
                15, PanelStyle.COL_ACCENT, true);
        value.setTag(PanelTags.ROW_VALUE);
        value.setGravity(android.view.Gravity.CENTER);
        View plus = stepButton(true, setting);

        controls.addView(minus, new LinearLayout.LayoutParams(style.dp(36), style.dp(36)));
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(style.dp(74), style.dp(36));
        valueLp.leftMargin = style.dp(4);
        valueLp.rightMargin = style.dp(4);
        controls.addView(value, valueLp);
        controls.addView(plus, new LinearLayout.LayoutParams(style.dp(36), style.dp(36)));
        row.addView(controls);

        Stepper stepper = new Stepper(setting, () -> host.store().get(setting),
                next -> host.writer().put(setting, next), value::setText, new Stepper.Clock() {
                    @Override public void post(Runnable action, long delayMs) {
                        value.postDelayed(action, delayMs);
                    }

                    @Override public void cancel(Runnable action) {
                        value.removeCallbacks(action);
                    }
                });
        steppers.put(row, stepper);
        // Closing the panel inside the debounce window must still save the last tick.
        value.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }

            @Override public void onViewDetachedFromWindow(View v) {
                stepper.flush();
            }
        });
        attachStepperTouch(minus, stepper, -setting.stepValue);
        attachStepperTouch(plus, stepper, setting.stepValue);
    }

    public void textFieldRow(LinearLayout content, final Settings.StringSetting setting) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        row.setTag(PanelTags.row(setting));
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(android.view.Gravity.START);
        row.addView(style.text(host.strings().setting(setting), 14, PanelStyle.COL_SUMMARY, false));
        EditText field = new EditText(style.context());
        field.setText(host.store().get(setting));
        if (setting == Settings.SPICY_ORG_CLIENT_KEY) {
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        field.setTextColor(PanelStyle.COL_TITLE);
        field.setTextSize(15);
        field.setSingleLine(true);
        field.setBackgroundTintList(android.content.res.ColorStateList.valueOf(PanelStyle.COL_SECTION));
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                host.writer().put(setting, s.toString());
            }
        });
        row.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    public void actionRow(LinearLayout content, Kind lead, String label, View.OnClickListener listener) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        if (lead != null) row.addView(style.kindView(lead, PanelStyle.COL_ACCENT, 19), style.leadParams());
        row.addView(style.text(label, 16, PanelStyle.COL_ACCENT, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(listener);
    }

    public void infoRow(LinearLayout content, String label, String value) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        row.addView(style.text(label, 14, PanelStyle.COL_SUMMARY, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = style.text(value == null ? "" : value, 14, PanelStyle.COL_TITLE, false);
        val.setGravity(android.view.Gravity.RIGHT | android.view.Gravity.CENTER_VERTICAL);
        row.addView(val, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** AI-provided row: label + accent value, optional icon actions and a chevron. */
    public void aiFieldRow(LinearLayout content, String label, String value, boolean selector,
                           String rowKey, View.OnClickListener listener,
                           AiSettingsRows.IconAction... actions) {
        PanelStyle style = host.style();
        LinearLayout row = style.newRow(content);
        if (rowKey != null) row.setTag(PanelTags.row(rowKey));
        TextView summary = style.titleColumn(row, label, value);
        summary.setTextColor(PanelStyle.COL_ACCENT);
        if (actions != null) {
            for (AiSettingsRows.IconAction action : actions) {
                if (action == null) continue;
                row.addView(style.iconButton(action));
            }
        }
        if (selector) row.addView(style.trailingChevron(), style.trailingParams());
        row.setOnClickListener(listener);
    }

    // --- In-place patching ---

    /** Patches a reused ordinary row: value, availability copy, and interactive state. */
    public void patchRow(View row, ControlSpec entry) {
        Settings.Setting<?> setting = entry.setting;
        boolean unavailable = host.unavailable(setting);
        ControlSpec.Kind kind = entry.kind;
        if (kind == ControlSpec.Kind.TEXT_FIELD && setting instanceof Settings.StringSetting) {
            EditText field = findEditText(row);
            if (field != null && !field.isFocused()) {
                String current = host.store().get((Settings.StringSetting) setting);
                if (!current.equals(field.getText().toString())) field.setText(current);
            }
        } else if (setting instanceof Settings.BooleanSetting
                && kind == ControlSpec.Kind.TOGGLE) {
            TextView sub = row.findViewWithTag(PanelTags.ROW_SUMMARY);
            if (sub instanceof TextView) {
                String text = switchSummary(setting, unavailable);
                sub.setText(text == null ? "" : text);
                sub.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
            }
            GlossyToggle toggle = findToggle(row);
            if (toggle != null) {
                toggle.syncChecked(!unavailable && host.store().get((Settings.BooleanSetting) setting));
                toggle.setEnabled(!unavailable);
            }
            row.setEnabled(!unavailable);
            row.setAlpha(unavailable ? 0.48f : 1f);
        } else if (setting instanceof Settings.StringSetting) {
            TextView sub = row.findViewWithTag(PanelTags.ROW_SUMMARY);
            if (sub instanceof TextView) {
                Settings.StringSetting string = (Settings.StringSetting) setting;
                String summary = setting == Settings.CACHE_SIZE
                        ? host.cacheSizeSummary() : host.labelFor(string, host.store().get(string));
                sub.setText(unavailable ? host.unavailableSummary(setting) : summary);
                sub.setTextColor(unavailable ? PanelStyle.COL_SUMMARY : PanelStyle.COL_ACCENT);
            }
            row.setEnabled(!unavailable);
        } else if (setting instanceof Settings.IntegerSetting) {
            Stepper stepper = steppers.get(row);
            if (stepper != null) {
                stepper.sync();
            } else {
                TextView value = row.findViewWithTag(PanelTags.ROW_VALUE);
                if (value instanceof TextView) {
                    value.setText(SettingLabels.formatStepper(
                            (Settings.IntegerSetting) setting,
                            host.store().get((Settings.IntegerSetting) setting)));
                }
            }
        }
    }

    // --- Lookup helpers ---

    public static GlossyToggle findToggle(View row) {
        if (!(row instanceof android.view.ViewGroup)) return null;
        android.view.ViewGroup group = (android.view.ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i) instanceof GlossyToggle) return (GlossyToggle) group.getChildAt(i);
        }
        return null;
    }

    public static EditText findEditText(View row) {
        if (!(row instanceof android.view.ViewGroup)) return null;
        android.view.ViewGroup group = (android.view.ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i) instanceof EditText) return (EditText) group.getChildAt(i);
        }
        return null;
    }

    // --- Stepper mechanics ---

    /** Pill button holding a lucide minus/plus; touch logic is view-agnostic. */
    private View stepButton(boolean plus, Settings.IntegerSetting setting) {
        PanelStyle style = host.style();
        android.widget.ImageButton glyph = new android.widget.ImageButton(style.context());
        glyph.setImageDrawable(new ActionIconDrawable(plus ? Kind.PLUS : Kind.MINUS,
                PanelStyle.COL_TITLE, style.density()));
        int pad = style.dp(8);
        glyph.setPadding(pad, pad, pad, pad);
        String description = host.strings().format(
                plus ? "settings_stepper_increase" : "settings_stepper_decrease",
                plus ? "Increase %1$s" : "Decrease %1$s", host.strings().setting(setting));
        glyph.setContentDescription(description);
        glyph.setTooltipText(description);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0x22FFFFFF);
        bg.setCornerRadius(style.dp(18));
        bg.setStroke(style.dp(1), PanelStyle.COL_CARD_BORDER);
        glyph.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, null));
        return glyph;
    }

    /**
     * A stepper's draft value. Ticks update the label at once and commit ~250ms after the last
     * one, so expensive consumers do not lag the press-and-hold ramp. Pure: the clock, label,
     * and store arrive as functions, so the draft rules are testable without views.
     */
    static final class Stepper {
        static final long COMMIT_DELAY_MS = 250L;

        /** Schedules the debounced commit; the row binds it to its value view. */
        interface Clock {
            void post(Runnable action, long delayMs);

            void cancel(Runnable action);
        }

        private final Settings.IntegerSetting setting;
        private final java.util.function.IntSupplier stored;
        private final java.util.function.IntConsumer save;
        private final java.util.function.Consumer<String> show;
        private final Clock clock;
        private final Runnable commit = this::commit;
        private int pending;
        private boolean queued;

        Stepper(Settings.IntegerSetting setting, java.util.function.IntSupplier stored,
                java.util.function.IntConsumer save, java.util.function.Consumer<String> show,
                Clock clock) {
            this.setting = setting;
            this.stored = stored;
            this.save = save;
            this.show = show;
            this.clock = clock;
            this.pending = stored.getAsInt();
        }

        void adjust(int delta) {
            pending = Math.max(setting.minValue, Math.min(setting.maxValue, pending + delta));
            show.accept(SettingLabels.formatStepper(setting, pending));
            clock.cancel(commit);
            queued = true;
            clock.post(commit, COMMIT_DELAY_MS);
        }

        /** Writes a queued tick now instead of after the debounce. */
        void flush() {
            if (!queued) return;
            clock.cancel(commit);
            commit();
        }

        /** Re-reads the stored value after another path (a reset, a rebind) changed it. */
        void sync() {
            flush();
            pending = stored.getAsInt();
            show.accept(SettingLabels.formatStepper(setting, pending));
        }

        private void commit() {
            queued = false;
            save.accept(pending);
        }
    }

    private void attachStepperTouch(View button, final Stepper stepper, final int delta) {
        final int[] repeatCount = new int[]{0};
        final Runnable[] repeat = new Runnable[1];
        repeat[0] = () -> {
            stepper.adjust(delta);
            repeatCount[0]++;
            long delayMs = Math.max(45L, 130L - repeatCount[0] * 8L);
            button.postDelayed(repeat[0], delayMs);
        };
        button.setOnClickListener(v -> stepper.adjust(delta));
        button.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    // Without this the surrounding ScrollView intercepts on the slightest finger
                    // drift and cancels the hold, so press-and-hold repeat never ramps.
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    repeatCount[0] = 0;
                    stepper.adjust(delta);
                    v.removeCallbacks(repeat[0]);
                    v.postDelayed(repeat[0], 360L);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    v.sendAccessibilityEvent(
                            android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
                    // fall through
                case android.view.MotionEvent.ACTION_CANCEL:
                case android.view.MotionEvent.ACTION_OUTSIDE:
                    v.setPressed(false);
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    v.removeCallbacks(repeat[0]);
                    return true;
                default:
                    return true;
            }
        });
    }
}
