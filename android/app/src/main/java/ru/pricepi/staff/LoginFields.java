package ru.pricepi.staff;

import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;

final class LoginFields {
    static EditText phone(Ui ui, LinearLayout card, String caption, String number) {
        TextView label = ui.label(card, caption);
        if (!number.isEmpty() && !isRussianPhone(number)) ui.label(card, "Текущий номер: " + number);
        LinearLayout row = ui.row();
        row.setBackground(ui.shape(ui.page, ui.line, 12));
        row.setPadding(ui.dp(12), 0, 0, 0);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = ui.dp(8);
        card.addView(row, rowParams);
        row.addView(ui.text("+7", 16, ui.ink, false));

        EditText field = ui.field(row, "", "", InputType.TYPE_CLASS_PHONE, 32);
        field.setLayoutParams(ui.weight());
        field.setBackground(null);
        field.setPadding(ui.dp(6), ui.dp(9), ui.dp(12), ui.dp(9));
        field.setHint("(___) ___-__-__");
        field.setId(View.generateViewId());
        label.setLabelFor(field.getId());
        field.addTextChangedListener(new TextWatcher() {
            private boolean formatting;

            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}

            @Override public void afterTextChanged(Editable value) {
                if (formatting) return;
                String raw = value.toString().trim();
                String digits = digits(raw);
                int caret = Math.max(0, Math.min(value.length(), field.getSelectionStart()));
                int digitsBeforeCaret = digits(value.subSequence(0, caret)).length();
                boolean domesticPrefix = digits.length() == 11 && !raw.startsWith("(")
                    && (digits.startsWith("7") || digits.startsWith("8"));
                if (raw.startsWith("+") || domesticPrefix) {
                    if (digits.startsWith("7") || !raw.startsWith("+") && digits.startsWith("8")) {
                        digits = digits.substring(1);
                        digitsBeforeCaret--;
                    } else {
                        digits = "";
                    }
                }
                String formatted = format(digits);
                if (formatted.contentEquals(value)) return;

                formatting = true;
                value.replace(0, value.length(), formatted);
                int position = 0;
                while (position < value.length() && digitsBeforeCaret > 0) {
                    if (isDigit(value.charAt(position++))) digitsBeforeCaret--;
                }
                field.setSelection(position);
                formatting = false;
            }
        });
        if (isRussianPhone(number)) field.setText(format(number.substring(2)));
        return field;
    }

    static String phoneValue(EditText field, String previous) {
        String entered = digits(field.getText());
        return entered.isEmpty() && !isRussianPhone(previous) ? previous : "+7" + entered;
    }

    static boolean isRussianPhone(String value) { return value.matches("\\+7[3489][0-9]{9}"); }

    static EditText password(Ui ui, LinearLayout card) {
        TextView label = ui.label(card, "Пароль");
        LinearLayout row = ui.row();
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = ui.dp(8);
        card.addView(row, rowParams);

        EditText field = ui.field(row, "", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 256);
        field.setLayoutParams(ui.weight());
        field.setId(View.generateViewId());
        label.setLabelFor(field.getId());
        field.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        PasswordTransformationMethod stars = new StarPassword();
        field.setTransformationMethod(stars);

        ImageButton toggle = ui.iconButton(R.drawable.ic_visibility, "Показать пароль", 24, false, () -> {});
        toggle.setImageTintList(ColorStateList.valueOf(ui.ink));
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        toggleParams.setMarginStart(ui.dp(6));
        row.addView(toggle, toggleParams);
        toggle.setOnClickListener(view -> {
            boolean show = field.getTransformationMethod() == stars;
            int start = field.getSelectionStart();
            int end = field.getSelectionEnd();
            field.setTransformationMethod(show ? null : stars);
            if (start >= 0 && end >= 0) field.setSelection(start, end);
            toggle.setImageResource(show ? R.drawable.ic_visibility_off : R.drawable.ic_visibility);
            toggle.setContentDescription(show ? "Скрыть пароль" : "Показать пароль");
        });
        return field;
    }

    static String digits(CharSequence value) {
        return value.toString().replaceAll("[^0-9]", "");
    }

    private static boolean isDigit(char character) {
        return character >= '0' && character <= '9';
    }

    private static String format(String digits) {
        if (digits.isEmpty()) return "";
        StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < Math.min(digits.length(), 10); i++) {
            if (i == 3) text.append(") ");
            if (i == 6 || i == 8) text.append('-');
            text.append(digits.charAt(i));
        }
        return text.toString();
    }

    private static final class StarPassword extends PasswordTransformationMethod {
        @Override public CharSequence getTransformation(CharSequence source, View view) {
            return new CharSequence() {
                @Override public int length() { return source.length(); }
                @Override public char charAt(int index) {
                    if (index < 0 || index >= length()) throw new IndexOutOfBoundsException();
                    return '*';
                }
                @Override public CharSequence subSequence(int start, int end) {
                    if (start < 0 || end < start || end > length()) throw new IndexOutOfBoundsException();
                    char[] characters = new char[end - start];
                    Arrays.fill(characters, '*');
                    return new String(characters);
                }
                @Override public String toString() { return subSequence(0, length()).toString(); }
            };
        }
    }
}
