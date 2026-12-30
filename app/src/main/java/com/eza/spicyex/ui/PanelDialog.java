package com.eza.spicyex.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A dialog that looks like the settings panel it was opened from.
 *
 * <p>Android's default dialog is a light-themed box with its own typography, and it lands on top of
 * a dark panel looking like a different application. Everything here exists to avoid that: the same
 * card colour, corner radius, accent, and button shapes the panel uses.
 *
 * <p>Built in code rather than XML because this UI is injected into Spotify's process, where our
 * layout resources are not reliably resolvable from the host's context.
 */
public final class PanelDialog {

    public static final int COL_CARD = 0xFA1C1C22;
    public static final int COL_CARD_BORDER = 0x30FFFFFF;
    public static final int COL_TITLE = 0xFFFFFFFF;
    public static final int COL_SUMMARY = 0xA6FFFFFF;
    public static final int COL_ACCENT = 0xFF1ED760;
    public static final int COL_FIELD = 0x0DFFFFFF;

    private final Context context;
    private final Dialog dialog;
    private final LinearLayout body;
    private final LinearLayout header;
    private final ScrollView scroll;
    private final PanelSurface surface;
    private ImageButton closeButton;
    private boolean fillHeight;

    public PanelDialog(Context context, String title) {
        this.context = context;
        this.dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(16));
        root.setBackground(rounded(COL_CARD, COL_CARD_BORDER, 26));

        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = text(title, 22f, COL_TITLE);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(heading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header, matchWrap(12));

        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, matchWrap(0));

        this.root = root;
        this.surface = new PanelSurface(context, dialog, root, 0.62f);
        surface.onAvailableSizeChanged(this::applyCardSize);
        dialog.setContentView(surface);
        PanelSurface.configureWindow(dialog.getWindow());
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                    && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                dismiss();
                return true;
            }
            return false;
        });
    }

    private final LinearLayout root;

    /** Adds a view to the dialog body. */
    public PanelDialog add(View view) {
        body.addView(view, matchWrap(8));
        return this;
    }

    /** Disclosure copy for consent and other irreversible choices. */
    public PanelDialog paragraph(String value) {
        TextView view = text(value, 14f, COL_SUMMARY);
        view.setLineSpacing(dp(3), 1f);
        add(view);
        return this;
    }

    /** Selectable monospace payload block for request/output monitoring. */
    public TextView readOnlyBlock(String value) {
        TextView view = text(value == null ? "" : value, 12f, COL_TITLE);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setHorizontallyScrolling(false);
        view.setPadding(dp(12), dp(12), dp(12), dp(12));
        view.setBackground(rounded(COL_FIELD, COL_CARD_BORDER, 14));
        add(view);
        return view;
    }

    /**
     * A titled block that opens on tap and starts folded.
     *
     * <p>For content that is worth keeping but is not what the panel is for — long, and interesting
     * only when something looks wrong. Folded, it costs one row; the panel still leads with its
     * answer and its actions instead of opening on a wall of monospace.
     *
     * @return the body view, so a caller that refreshes live text can set it without re-adding
     */
    public TextView collapsible(String title, String value) {
        final TextView content = text(value == null ? "" : value, 12f, COL_TITLE);
        content.setTypeface(Typeface.MONOSPACE);
        content.setTextIsSelectable(true);
        content.setHorizontallyScrolling(false);
        content.setPadding(dp(12), dp(12), dp(12), dp(12));
        content.setBackground(rounded(COL_FIELD, COL_CARD_BORDER, 14));
        content.setVisibility(View.GONE);

        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(10), dp(11));
        row.setBackground(ripple(rounded(COL_FIELD, COL_CARD_BORDER, 14)));

        TextView heading = text(title, 14f, COL_TITLE);
        row.addView(heading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ImageView chevron = new ImageView(context);
        chevron.setPadding(dp(7), dp(7), dp(7), dp(7));
        chevron.setImageDrawable(disclosure(false));
        row.addView(chevron, new LinearLayout.LayoutParams(dp(32), dp(36)));

        row.setOnClickListener(v -> {
            boolean expanded = content.getVisibility() != View.VISIBLE;
            content.setVisibility(expanded ? View.VISIBLE : View.GONE);
            chevron.setImageDrawable(disclosure(expanded));
            applyCardSize();
        });

        add(row);
        body.addView(content, matchWrap(8));
        return content;
    }

    private Drawable disclosure(boolean expanded) {
        return new ActionIconDrawable(
                expanded ? ActionIconDrawable.Kind.CHEVRON_DOWN
                        : ActionIconDrawable.Kind.CHEVRON_RIGHT,
                COL_SUMMARY, context.getResources().getDisplayMetrics().density);
    }

    /** Optional top-right close affordance, matching the injected settings panel header. */
    public PanelDialog closeIcon(String contentDescription) {
        if (closeButton != null) return this;
        closeButton = iconButton(ActionIconDrawable.Kind.CLOSE, contentDescription, this::dismiss);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(36), dp(36));
        params.leftMargin = dp(4);
        header.addView(closeButton, params);
        return this;
    }

    /** Prevent screenshots/recording while this transient dialog contains a credential. */
    public PanelDialog secure() {
        Window window = dialog.getWindow();
        if (window != null) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        return this;
    }

    /** Visible credential text with no accessibility, autofill, selection, or clipboard surface. */
    public TextView secretValue(String value) {
        TextView view = text(value, 15f, COL_TITLE);
        view.setTypeface(Typeface.MONOSPACE);
        view.setPadding(dp(14), dp(14), dp(14), dp(14));
        view.setBackground(rounded(COL_FIELD, COL_CARD_BORDER, 14));
        view.setTextIsSelectable(false);
        view.setLongClickable(false);
        view.setFilterTouchesWhenObscured(true);
        view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        add(view);
        return view;
    }

    /** Compact dropdown row. The caller owns fetching choices and opening the picker. */
    public TextView selector(String label, String value, String contentDescription,
                             final Runnable onPick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(10), dp(11));
        row.setBackground(ripple(rounded(COL_FIELD, COL_CARD_BORDER, 14)));
        row.setContentDescription(contentDescription);
        row.setOnClickListener(v -> { if (onPick != null) onPick.run(); });

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 12f, COL_SUMMARY);
        TextView selected = text(value, 16f, COL_ACCENT);
        selected.setPadding(0, dp(2), 0, 0);
        selected.setTag(row);
        labels.addView(title);
        labels.addView(selected);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView arrow = new ImageView(context);
        arrow.setPadding(dp(7), dp(7), dp(7), dp(7));
        arrow.setImageDrawable(new ActionIconDrawable(ActionIconDrawable.Kind.CHEVRON_DOWN,
                COL_SUMMARY, context.getResources().getDisplayMetrics().density));
        row.addView(arrow, new LinearLayout.LayoutParams(dp(32), dp(36)));
        add(row);
        return selected;
    }

    /** Full selector row used as the anchor for a same-width dropdown. */
    public View selectorAnchor(TextView selected) {
        Object tagged = selected == null ? null : selected.getTag();
        return tagged instanceof View ? (View) tagged : selected;
    }

    /** Compact action inside a selector row, before its dropdown chevron. */
    public View selectorAction(TextView selected, ActionIconDrawable.Kind icon,
                               String contentDescription, final Runnable action) {
        View anchor = selectorAnchor(selected);
        if (!(anchor instanceof LinearLayout)) return anchor;
        LinearLayout row = (LinearLayout) anchor;
        ImageButton button = iconButton(icon, contentDescription, action);
        button.setBackground(ripple(rounded(0x00000000, 0x00000000, 18)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(36), dp(36));
        params.leftMargin = dp(4);
        int chevronIndex = Math.max(0, row.getChildCount() - 1);
        row.addView(button, chevronIndex, params);
        return button;
    }

    /** A text field styled like the panel's own inputs. */
    public EditText field(boolean secret, String initial) {
        EditText field = styledField(secret, initial);
        add(field);
        return field;
    }

    /**
     * A search field pinned between the header and the scrolling body, so it stays in reach while
     * a long list scrolls under it.
     */
    public EditText pinnedSearch(String hint) {
        EditText field = styledField(false, "");
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(field, root.indexOfChild(scroll), matchWrap(10));
        return field;
    }

    /**
     * Keeps the card at its full height, so a list that filters or loads in place does not resize
     * the card under the user's finger.
     */
    public PanelDialog fillHeight() {
        fillHeight = true;
        return this;
    }

    /**
     * A choice with an optional detail line and a check when selected. Tapping it dismisses the
     * dialog first and then runs {@code onPick}.
     */
    public View choiceRow(String title, String detail, boolean selected, final Runnable onPick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(14), dp(8), dp(10), dp(8));
        row.setBackground(ripple(rounded(selected ? COL_FIELD : 0x00000000,
                selected ? COL_CARD_BORDER : 0x00000000, 14)));
        row.setSelected(selected);
        row.setFocusable(true);

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(title, 15f, selected ? COL_ACCENT : COL_TITLE);
        name.setTag("title");
        labels.addView(name);
        TextView sub = text(detail, 12f, COL_SUMMARY);
        sub.setTag("detail");
        sub.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
        labels.addView(sub);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (selected) {
            ImageView check = new ImageView(context);
            check.setImageDrawable(new ActionIconDrawable(ActionIconDrawable.Kind.CHECK,
                    COL_ACCENT, density()));
            check.setPadding(dp(5), dp(5), dp(5), dp(5));
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(check, new LinearLayout.LayoutParams(dp(30), dp(30)));
        }
        row.setOnClickListener(v -> dismissThen(onPick));
        body.addView(row, matchWrap(2));
        return row;
    }

    /** Sets a {@link #choiceRow}'s lines in place. A null title is kept; an empty detail hides. */
    public static void setChoiceLines(View row, String title, String detail) {
        if (row == null) return;
        View name = row.findViewWithTag("title");
        if (title != null && name instanceof TextView) ((TextView) name).setText(title);
        View sub = row.findViewWithTag("detail");
        if (!(sub instanceof TextView)) return;
        ((TextView) sub).setText(detail == null ? "" : detail);
        sub.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private EditText styledField(boolean secret, String initial) {
        EditText field = new EditText(context);
        field.setSingleLine(true);
        field.setText(initial == null ? "" : initial);
        field.setTextColor(COL_TITLE);
        field.setHintTextColor(COL_SUMMARY);
        field.setTextSize(15f);
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(rounded(COL_FIELD, COL_CARD_BORDER, 14));
        if (secret) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            // Autofill would offer to remember it somewhere we do not control.
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        } else {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        }
        return field;
    }

    /** Multiline steering field used by the AI request composer. */
    public EditText multilineField(String initial) {
        EditText field = new EditText(context);
        field.setMinLines(4);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setText(initial == null ? "" : initial);
        field.setTextColor(COL_TITLE);
        field.setHintTextColor(COL_SUMMARY);
        field.setTextSize(15f);
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(rounded(COL_FIELD, COL_CARD_BORDER, 14));
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        add(field);
        return field;
    }

    public static final class SwitchChoice {
        private final LinearLayout row;
        private final GlossyToggle toggle;
        private final String label;
        private final java.util.function.Predicate<Boolean> allowChange;
        private final java.util.function.Consumer<Boolean> onChange;
        private boolean checked;

        SwitchChoice(LinearLayout row, GlossyToggle toggle, String label,
                boolean checked, java.util.function.Predicate<Boolean> allowChange,
                java.util.function.Consumer<Boolean> onChange) {
            this.row = row;
            this.toggle = toggle;
            this.label = label == null ? "" : label;
            this.allowChange = allowChange;
            this.onChange = onChange;
            row.setContentDescription(this.label);
            row.setFocusable(true);
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.Switch");
                    info.setCheckable(true);
                    info.setChecked(SwitchChoice.this.checked);
                    info.setContentDescription(SwitchChoice.this.label);
                }
            });
            setChecked(checked, false);
        }

        public boolean isChecked() {
            return checked;
        }

        public View view() {
            return row;
        }

        /** Dims and locks the row, like an unavailable {@link OptionRow}. */
        public void setEnabled(boolean enabled) {
            row.setEnabled(enabled);
            row.setAlpha(enabled ? 1f : 0.48f);
        }

        private void toggle() {
            boolean next = !checked;
            if (allowChange != null && !allowChange.test(next)) return;
            setChecked(next, true);
            if (onChange != null) onChange.accept(next);
        }

        private void setChecked(boolean value, boolean animate) {
            checked = value;
            toggle.setChecked(value, animate);
            row.setSelected(value);
        }
    }

    /**
     * Host-styled switch row. The whole row is the target and reports the switch role, while the
     * drawn toggle stays a non-focusable state indicator.
     */
    public SwitchChoice switchChoice(String label, boolean checked, String tag,
            java.util.function.Predicate<Boolean> allowChange,
            java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(ripple(rounded(COL_FIELD, COL_CARD_BORDER, 14)));
        if (tag != null) row.setTag(tag);

        TextView text = text(label, 15f, COL_TITLE);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        GlossyToggle toggle = new GlossyToggle(context);
        toggle.setAccent(COL_ACCENT);
        toggle.setClickable(false);
        toggle.setFocusable(false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(dp(50), dp(30));
        toggleParams.leftMargin = dp(12);
        row.addView(toggle, toggleParams);

        SwitchChoice choice = new SwitchChoice(row, toggle, label, checked,
                allowChange, onChange);
        row.setOnClickListener(v -> choice.toggle());
        add(row);
        return choice;
    }

    /** A tappable row, used where a dialog is a list of choices. */
    public TextView option(String label, boolean selected, final Runnable onPick) {
        TextView view = text(label, 16f, selected ? COL_ACCENT : COL_TITLE);
        view.setPadding(dp(14), dp(14), dp(14), dp(14));
        view.setBackground(ripple(rounded(0x00000000, 0x00000000, 14)));
        view.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismissThen(onPick);
            }
        });
        add(view);
        return view;
    }

    /** One option in a list or confirming selector. */
    public static final class Option {
        public final String value;
        public final String label;
        /** Appended to the label: usage figures, unavailability reasons. */
        public String suffix = "";
        /** Trailing glyph preview for symbol-valued options. */
        public String preview = "";
        /** Leading icon replacing the radio dot and text label (liked-songs style). */
        public ActionIconDrawable.Kind icon;
        /** Dimmed and not tappable, with the reason carried in {@link #suffix}. */
        public boolean unavailable;
        /** Visually separates an option from the preceding choices. */
        public boolean separatorBefore;

        private Option(String value, String label) {
            this.value = value == null ? "" : value;
            this.label = label == null ? "" : label;
        }

        public static Option of(String value, String label) {
            return new Option(value, label);
        }
    }

    public final class OptionRow {
        final LinearLayout row;
        final ImageView dot;
        final TextView label;
        final ImageView icon;
        final Option option;

        OptionRow(LinearLayout row, ImageView dot, TextView label, ImageView icon, Option option) {
            this.row = row;
            this.dot = dot;
            this.label = label;
            this.icon = icon;
            this.option = option;
        }

        public void update(String text, boolean selected, boolean enabled) {
            label.setText(text);
            row.setEnabled(enabled);
            row.setAlpha(enabled ? 1f : 0.48f);
            paintOptionHighlight(this, selected);
        }
    }

    /** Small header affordance, e.g. the cache-size help action. */
    public PanelDialog headerAction(ActionIconDrawable.Kind icon, String contentDescription,
                                    final Runnable action) {
        ImageButton button = iconButton(icon, contentDescription, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(38));
        params.leftMargin = dp(4);
        header.addView(button, params);
        return this;
    }

    /**
     * Immediate list selector: tapping a row runs {@code onPick} at once, then animates out
     * and dismisses. The returned runnable runs after dismissal (rebuilds, refreshes); null
     * means tapping the already-applied value, which dismisses as a no-op.
     */
    public PanelDialog listOptions(java.util.List<Option> options, String selectedValue,
                                   final java.util.function.Function<String, Runnable> onPick) {
        if (options == null) return this;
        for (final Option option : options) {
            final boolean selected = option.value.equals(selectedValue);
            add(optionRowView(option, selected, option.unavailable ? null : () -> {
                Runnable after = onPick == null ? null : onPick.apply(option.value);
                dismissThen(after);
            }));
        }
        return this;
    }

    /**
     * Confirming selector: tapping a row only moves the pending highlight. Save commits the
     * pending value; Cancel, back, and outside-tap discard it. Nothing ever writes on dismiss.
     *
     * <p>Save stays disabled until the pending highlight actually differs from the stored
     * value. Without this, an exploratory tap (pending armed, invisible) followed by
     * Save-as-close silently commits a change the user never meant to make — the
     * "I opened the language picker and the UI switched language on its own" defect.
     */
    public PanelDialog confirmingOptions(java.util.List<Option> options, String initialValue,
                                         final java.util.function.Consumer<String> onSave,
                                         String saveLabel, String cancelLabel) {
        if (options == null) return this;
        ConfirmingSelection selection = new ConfirmingSelection(initialValue);
        TextView save = button(saveLabel, true, () -> {
            if (onSave != null) onSave.accept(selection.pending());
        });
        addChoices(options, selection, () -> applySaveArmed(save, selection.isDirty()));
        applySaveArmed(save, false);
        root.addView(save, matchWrap(8));
        secondary(cancelLabel, null);
        return this;
    }

    /** A vertical group of dialog choices with an independent pending selection. */
    public void choiceGroup(java.util.List<Option> options, String initialValue,
                            java.util.function.Consumer<String> onChange) {
        ConfirmingSelection selection = new ConfirmingSelection(initialValue);
        addChoices(options, selection, () -> onChange.accept(selection.pending()));
    }

    private void addChoices(java.util.List<Option> options, ConfirmingSelection selection,
                            Runnable onChange) {
        java.util.List<OptionRow> rows = new java.util.ArrayList<>();
        for (Option option : options) {
            if (option.separatorBefore) divider();
            OptionRow row = optionRow(option);
            rows.add(row);
            paintOptionHighlight(row, selection.isHighlighted(option.value));
            if (!option.unavailable) {
                row.row.setOnClickListener(v -> {
                    selection.select(option.value);
                    for (OptionRow other : rows) {
                        paintOptionHighlight(other, selection.isHighlighted(other.option.value));
                    }
                    onChange.run();
                });
            }
            add(row.row);
        }
    }

    /** One row in a list whose selected value or label can change while the dialog is open. */
    public OptionRow choiceRow(String label, Runnable onTap) {
        OptionRow row = optionRow(Option.of("", label));
        row.row.setOnClickListener(v -> onTap.run());
        add(row.row);
        return row;
    }

    public static void applySaveArmed(TextView save, boolean dirty) {
        save.setEnabled(dirty);
        save.setAlpha(dirty ? 1f : 0.45f);
    }

    /**
     * Pending-selection state for one confirming dialog. A tiny named object instead of
     * parallel holder arrays: it is mutated, never reassigned, so every listener closes
     * over plain finals. The dirty rule is pure and unit-covered.
     */
    static final class ConfirmingSelection {
        private final String initial;
        private String pending;

        ConfirmingSelection(String initial) {
            this.initial = initial;
            this.pending = initial;
        }

        void select(String value) {
            pending = value;
        }

        String pending() {
            return pending;
        }

        boolean isHighlighted(String optionValue) {
            return optionValue != null && optionValue.equals(pending);
        }

        boolean isDirty() {
            return pending != null && !pending.equals(initial);
        }
    }

    /** Static label/value pair for info dialogs (cache details, diagnostics). */
    public PanelDialog infoRow(String label, String value) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));
        TextView title = text(label == null ? "" : label, 14f, COL_SUMMARY);
        row.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView detail = text(value == null ? "" : value, 14f, COL_TITLE);
        detail.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        row.addView(detail, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        add(row);
        return this;
    }

    public void divider() {
        View divider = new View(context);
        divider.setMinimumHeight(dp(1));
        divider.setBackgroundColor(COL_CARD_BORDER);
        add(divider);
    }

    public TextView sectionHeading(String label) {
        TextView heading = text(label, 13, COL_SUMMARY);
        heading.setPadding(dp(4), dp(6), dp(4), 0);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        add(heading);
        return heading;
    }

    /** The confirming action. Accent-filled, like the panel's primary buttons. */
    public PanelDialog primary(String label, final Runnable action) {
        primaryButton(label, action);
        return this;
    }

    /** The confirming action, returned so a caller can drive the very same button. */
    public TextView primaryButton(String label, final Runnable action) {
        TextView button = button(label, true, action);
        root.addView(button, matchWrap(8));
        return button;
    }

    /** The dismissing action. */
    public PanelDialog secondary(String label, final Runnable action) {
        secondaryButton(label, action);
        return this;
    }

    /** The dismissing action, returned so a caller can drive the very same button. */
    public TextView secondaryButton(String label, final Runnable action) {
        TextView button = button(label, false, action);
        root.addView(button, matchWrap(0));
        return button;
    }

    /** Two side-by-side secondary actions, returned in left-to-right order. */
    public TextView[] secondaryPair(String leftLabel, final Runnable leftAction,
                                    String rightLabel, final Runnable rightAction) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView left = button(leftLabel, false, leftAction);
        TextView right = button(rightLabel, false, rightAction);
        row.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View spacer = new View(context);
        row.addView(spacer, new LinearLayout.LayoutParams(dp(8), 1));
        row.addView(right, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row, matchWrap(0));
        return new TextView[]{left, right};
    }

    public void show() {
        dialog.show();
        PanelSurface.configureWindow(dialog.getWindow());
        applyCardSize();
        surface.enter(0.62f);
    }

    /**
     * Fits the card to its content: wrap while it fits, scroll once it does not.
     *
     * <p>Re-run whenever the body's height changes rather than only at {@link #show()}, because a
     * dialog that wrapped when it opened has no scroll weight, and a section unfolded afterwards
     * would push its own end off the bottom of a window sized for the folded card.
     */
    private void applyCardSize() {
        int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.92f);
        int maxHeight = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.90f);
        if (surface.availableWidth() > 0) width = Math.min(width, surface.availableWidth());
        if (surface.availableHeight() > 0) maxHeight = Math.min(maxHeight, surface.availableHeight());
        LinearLayout.LayoutParams scrollParams = (LinearLayout.LayoutParams) scroll.getLayoutParams();
        scrollParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        scrollParams.weight = 0f;
        scroll.setLayoutParams(scrollParams);

        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        boolean constrained = fillHeight || root.getMeasuredHeight() > maxHeight;
        scrollParams.height = constrained ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        scrollParams.weight = constrained ? 1f : 0f;
        scroll.setLayoutParams(scrollParams);

        int cardHeight = constrained ? maxHeight : ViewGroup.LayoutParams.WRAP_CONTENT;
        FrameLayout.LayoutParams cardParams = (FrameLayout.LayoutParams) root.getLayoutParams();
        if (cardParams == null) {
            cardParams = new FrameLayout.LayoutParams(width, cardHeight, Gravity.CENTER);
        } else {
            cardParams.width = width;
            cardParams.height = cardHeight;
            cardParams.gravity = Gravity.CENTER;
        }
        root.setLayoutParams(cardParams);
    }

    /**
     * Re-fits a showing card whose body changed height in place. A surface that patches its own
     * rows (instead of closing and reopening) needs this, or a taller row would grow past a window
     * sized for the shorter one.
     */
    public void refit() {
        if (!isShowing()) return;
        applyCardSize();
    }

    public boolean isShowing() {
        return dialog.isShowing() && !surface.isExiting();
    }

    public PanelDialog onDismiss(final Runnable callback) {
        dialog.setOnDismissListener(ignored -> {
            if (callback != null) callback.run();
        });
        return this;
    }

    /** The single option-row vocabulary: radio dot, label + suffix, optional icon/preview. */
    private LinearLayout optionRowView(Option option, boolean highlighted, Runnable onTap) {
        OptionRow built = optionRow(option);
        paintOptionHighlight(built, highlighted);
        if (onTap != null) built.row.setOnClickListener(v -> onTap.run());
        return built.row;
    }

    private OptionRow optionRow(Option option) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(22), dp(8), dp(22), dp(8));
        row.setBackground(ripple(rounded(0x00000000, 0x00000000, 14)));
        row.setFocusable(true);

        ImageView dot = new ImageView(context);
        dot.setPadding(dp(4), dp(4), dp(4), dp(4));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        dotParams.rightMargin = dp(12);
        row.addView(dot, dotParams);

        ImageView icon = null;
        TextView label;
        if (option.icon != null) {
            icon = new ImageView(context);
            icon.setImageDrawable(new ActionIconDrawable(option.icon, COL_TITLE, density()));
            icon.setPadding(dp(6), dp(6), dp(6), dp(6));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
            row.setContentDescription(option.label + option.suffix);
            label = null;
        } else {
            label = text(option.label + option.suffix, 16f, COL_TITLE);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        if (!option.preview.isEmpty()) {
            TextView preview = text(option.preview, 18f, COL_TITLE);
            preview.setPadding(dp(12), 0, 0, 0);
            row.addView(preview);
        }
        row.setEnabled(!option.unavailable);
        row.setAlpha(option.unavailable ? 0.48f : 1f);
        return new OptionRow(row, dot, label, icon, option);
    }

    private void paintOptionHighlight(OptionRow built, boolean highlighted) {
        built.dot.setImageDrawable(new ActionIconDrawable(ActionIconDrawable.Kind.CIRCLE,
                highlighted ? COL_ACCENT : COL_SUMMARY, density(), highlighted));
        if (built.label != null) {
            built.label.setTextColor(highlighted ? COL_ACCENT : COL_TITLE);
        }
        if (built.icon != null) {
            built.icon.setImageDrawable(new ActionIconDrawable(built.option.icon,
                    highlighted ? COL_ACCENT : COL_TITLE, density()));
        }
        built.row.setSelected(highlighted);
    }

    private float density() {
        return context.getResources().getDisplayMetrics().density;
    }

    /** Animated dismissal; ordering-sensitive callers pass work via {@link #onDismiss}. */
    public void dismiss() {
        dismissThen(null);
    }

    /** Dismisses completely before running a replacement-dialog or rebuild action. */
    public void dismissThen(Runnable action) {
        surface.exit(action);
    }

    private TextView button(String label, boolean accent, final Runnable action) {
        TextView view = text(label, 16f, accent ? 0xFF101014 : COL_TITLE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(16), dp(13), dp(16), dp(13));
        view.setBackground(ripple(rounded(accent ? COL_ACCENT : COL_FIELD,
                accent ? COL_ACCENT : COL_CARD_BORDER, 22)));
        view.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismissThen(action);
            }
        });
        return view;
    }

    private ImageButton iconButton(ActionIconDrawable.Kind icon, String contentDescription,
                                   final Runnable action) {
        ImageButton view = new ImageButton(context);
        view.setPadding(dp(9), dp(9), dp(9), dp(9));
        view.setImageDrawable(new ActionIconDrawable(icon, COL_TITLE,
                context.getResources().getDisplayMetrics().density));
        view.setContentDescription(contentDescription);
        view.setTooltipText(contentDescription);
        view.setBackground(ripple(rounded(COL_FIELD, COL_CARD_BORDER, 18)));
        view.setOnClickListener(v -> { if (action != null) action.run(); });
        return view;
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value == null ? "" : value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable rounded(int fill, int border, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(Math.max(1, dp(1) / 2), border);
        return drawable;
    }

    private static RippleDrawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), content, null);
    }

    private LinearLayout.LayoutParams matchWrap(int bottomMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(bottomMarginDp);
        return params;
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
