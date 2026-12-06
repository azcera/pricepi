package ru.pricepi.staff;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class Ui {
    static final Locale RU = Locale.forLanguageTag("ru-RU");
    final MainActivity app;
    final boolean dark;
    final int page, surface, ink, muted, line, green, red, tint, white = Color.WHITE;
    private final DateTimeFormatter shortDate = DateTimeFormatter.ofPattern("d MMM", RU);
    private final DateTimeFormatter fullDate = DateTimeFormatter.ofPattern("d MMM yyyy", RU);
    private final NumberFormat rubles = NumberFormat.getNumberInstance(RU);

    Ui(MainActivity app, boolean dark) {
        this.app = app;
        this.dark = dark;
        page = color(dark ? "#11161E" : "#F4F7F5");
        surface = color(dark ? "#19212C" : "#FFFFFF");
        ink = color(dark ? "#FFFFFF" : "#16221C");
        muted = color(dark ? "#ABB6C5" : "#4E6056");
        line = color(dark ? "#394653" : "#DBE5DF");
        green = color(dark ? "#5FE899" : "#087942");
        red = color(dark ? "#FFB4A8" : "#8E352A");
        tint = color(dark ? "#253A32" : "#E5F1E9");
    }

    static int color(String color) { return Color.parseColor(color); }
    int dp(float units) { return Math.round(app.getResources().getDisplayMetrics().density * units); }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    LinearLayout column() { return layout(LinearLayout.VERTICAL); }
    LinearLayout row() { return layout(LinearLayout.HORIZONTAL); }

    private LinearLayout layout(int direction) {
        LinearLayout result = new LinearLayout(app);
        result.setOrientation(direction);
        if (direction == LinearLayout.HORIZONTAL) result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }

    GradientDrawable shape(int fill, int border, int radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(fill);
        result.setCornerRadius(dp(radius));
        if (border != 0) result.setStroke(dp(1), border);
        return result;
    }

    RippleDrawable press(int fill, int border, int radius) {
        return press(fill, border, radius, 1);
    }

    RippleDrawable press(int fill, int border, int radius, int stroke) {
        GradientDrawable background = shape(fill, border, radius);
        if (border != 0 && stroke != 1) background.setStroke(dp(stroke), border);
        return new RippleDrawable(ColorStateList.valueOf(0x20778877), background, null);
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(app);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    TextView title(LinearLayout parent, String value, int size) {
        TextView view = text(value, size, ink, true);
        view.setPadding(0, dp(6), 0, dp(8));
        parent.addView(view);
        return view;
    }

    TextView label(LinearLayout parent, String value) {
        TextView view = text(value, 14, muted, false);
        view.setPadding(0, dp(3), 0, dp(5));
        parent.addView(view);
        return view;
    }

    LinearLayout card(LinearLayout parent) { return card(parent, line); }

    LinearLayout card(LinearLayout parent, int border) {
        LinearLayout result = column();
        result.setBackground(shape(surface, border, 18));
        result.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        parent.addView(result, params);
        return result;
    }

    LinearLayout hero(LinearLayout parent, String heading, String subtitle) {
        LinearLayout banner = card(parent, 0);
        var tone = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{color("#0B6138"), color("#084529")});
        tone.setCornerRadius(dp(18));
        banner.setBackground(tone);
        banner.setPadding(dp(18), dp(17), dp(18), dp(17));
        banner.addView(text(heading, 26, white, true));
        if (!subtitle.isEmpty()) {
            TextView sub = text(subtitle, 14, color("#D9F4E3"), false);
            sub.setPadding(0, dp(4), 0, 0);
            banner.addView(sub);
        }
        return banner;
    }

    TextView chip(String value, boolean selected, Runnable click) {
        return button(value, selected ? tint : surface, selected ? green : ink,
            selected ? green : line, 12, 14, click);
    }

    void chipInto(LinearLayout parent, String value, boolean selected, Runnable click) {
        TextView view = chip(value, selected, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(0, 0, dp(7), dp(8));
        parent.addView(view, params);
    }

    TextView action(LinearLayout parent, String value, boolean primary, Runnable click) {
        TextView view = button(value, primary ? green : surface, primary ? (dark ? color("#102219") : white) : ink,
            primary ? 0 : line, 13, 15, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(view, params);
        return view;
    }

    private TextView button(String value, int fill, int foreground, int border, int radius, int size, Runnable click) {
        TextView view = text(value, size, foreground, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(11), dp(9), dp(11), dp(9));
        view.setMinHeight(dp(44));
        view.setBackground(press(fill, border, radius));
        if (click != null) view.setOnClickListener(v -> click.run());
        return view;
    }

    ImageButton iconButton(int resource, String label, int size, boolean primary, Runnable click) {
        ImageButton view = new ImageButton(app);
        int color = primary ? (dark ? color("#102219") : white) : ink;
        view.setImageDrawable(icon(resource, color, size));
        view.setBackground(primary ? new InsetDrawable(press(green, 0, 14), dp(3)) : press(surface, line, 12));
        int padding = dp((48 - size) / 2);
        view.setPadding(padding, padding, padding, padding);
        view.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(label);
        view.setOnClickListener(v -> click.run());
        return view;
    }

    ImageButton toolbarIcon(int resource, String label, Runnable click) {
        ImageButton view = iconButton(resource, label, 20, false, click);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x20778877), null, shape(white, 0, 24)));
        return view;
    }

    private android.graphics.drawable.Drawable icon(int resource, int color, int size) {
        var icon = app.getDrawable(resource).mutate();
        icon.setTint(color);
        icon.setBounds(0, 0, dp(size), dp(size));
        return icon;
    }

    TextView nav(int resource, String value, boolean selected) {
        int color = selected ? green : muted;
        TextView view = text(value, 11, color, true);
        view.setCompoundDrawables(null, icon(resource, color, 28), null, null);
        view.setCompoundDrawablePadding(dp(4));
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, dp(9), 0, dp(7));
        view.setMinHeight(dp(66));
        view.setBackground(press(selected ? tint : surface, 0, 12));
        view.setContentDescription(value);
        view.setSelected(selected);
        return view;
    }

    EditText field(LinearLayout parent, String caption, String value, int inputType, int limit) {
        if (!caption.isEmpty()) label(parent, caption);
        EditText input = new EditText(app);
        input.setInputType(inputType);
        input.setSingleLine((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setTextSize(16);
        input.setPadding(dp(12), dp(9), dp(12), dp(9));
        input.setMinimumHeight(dp(46));
        input.setBackground(shape(page, line, 12));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setText(value);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        parent.addView(input, params);
        return input;
    }

    EditText nameField(LinearLayout parent, String caption, String value) {
        EditText field = field(parent, caption, capitalizeName(value),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 80);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                String original = value.toString();
                String capitalized = capitalizeName(original);
                if (!capitalized.equals(original)) {
                    int start = field.getSelectionStart(), end = field.getSelectionEnd();
                    int index = nameStart(original);
                    int next = index + Character.charCount(original.codePointAt(index));
                    value.replace(index, next, capitalized, index, next);
                    if (start >= 0 && end >= 0) field.setSelection(start, end);
                }
            }
        });
        return field;
    }

    private static String capitalizeName(String value) {
        int index = nameStart(value);
        if (index == value.length()) return value;
        int first = value.codePointAt(index);
        int upper = Character.toUpperCase(first);
        if (upper == first) return value;
        return value.substring(0, index) + new String(Character.toChars(upper))
            + value.substring(index + Character.charCount(first));
    }

    private static int nameStart(String value) {
        int index = 0;
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) index++;
        return index;
    }

    void space(LinearLayout parent, int height) {
        parent.addView(new View(app), new LinearLayout.LayoutParams(1, dp(height)));
    }

    String money(long value) { return rubles.format(java.math.BigDecimal.valueOf(value, 2)) + " ₽"; }
    String date(LocalDate date) { return fullDate.format(date); }
    String day(LocalDate date) { return shortDate.format(date); }

    String period(LocalDate start, LocalDate end) {
        return start.equals(end) ? date(start) : day(start) + " — " + date(end);
    }
}
