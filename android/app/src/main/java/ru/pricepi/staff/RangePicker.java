package ru.pricepi.staff;

import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

final class RangePicker {
    interface Selection { void accept(LocalDate start, LocalDate end); }
    private final MainActivity app;
    private final Ui ui;
    private final LinearLayout body;
    private LocalDate start;
    private LocalDate end;
    private YearMonth month;
    private AlertDialog dialog;
    private boolean singleDay;

    static void open(MainActivity app, LocalDate start, LocalDate end, Selection selection) {
        new RangePicker(app, start, end).show(selection);
    }

    static void jump(MainActivity app, LocalDate day, java.util.function.Consumer<LocalDate> selection) {
        RangePicker picker = new RangePicker(app, day, day);
        picker.singleDay = true;
        picker.show((start, end) -> selection.accept(start));
    }

    private RangePicker(MainActivity app, LocalDate start, LocalDate end) {
        this.app = app;
        this.ui = app.ui;
        this.start = start;
        this.end = end;
        month = YearMonth.from(start == null ? BookingRules.today() : start);
        body = ui.column();
        body.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(4));
        body.setBackgroundColor(ui.surface);
    }

    private void show(Selection selection) {
        dialog = new AlertDialog.Builder(app).setView(body)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Выбрать", (d, w) -> selection.accept(start, end == null ? start : end)).create();
        dialog.show();
        render();
    }

    private void render() {
        body.removeAllViews();
        ui.title(body, singleDay ? "Перейти к дате" : "Даты аренды", 22);
        ui.label(body, singleDay ? ui.date(start) : start == null ? "Выберите первый день" : end == null
            ? "Выберите последний день или оставьте один день" : ui.period(start, end));
        LinearLayout navigation = ui.row();
        body.addView(navigation);
        navigation.addView(ui.iconButton(R.drawable.ic_previous, "Предыдущий месяц", 24, false, () -> {
            month = month.minusMonths(1);
            render();
        }), new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        TextView heading = ui.text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Ui.RU)), 16, ui.ink, true);
        heading.setGravity(Gravity.CENTER);
        navigation.addView(heading, ui.weight());
        navigation.addView(ui.iconButton(R.drawable.ic_next, "Следующий месяц", 24, false, () -> {
            month = month.plusMonths(1);
            render();
        }), new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        LinearLayout week = ui.row();
        body.addView(week);
        for (String label : new String[]{"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"}) week.addView(cell(label, ui.muted), ui.weight());
        LocalDate first = month.atDay(1);
        LocalDate day = first.minusDays(first.getDayOfWeek().getValue() - 1);
        for (int row = 0; row < 6; row++) {
            LinearLayout dates = ui.row();
            body.addView(dates);
            for (int col = 0; col < 7; col++, day = day.plusDays(1)) {
                LocalDate chosen = day;
                boolean current = YearMonth.from(day).equals(month);
                boolean marked = start != null && !day.isBefore(start) && !day.isAfter(end == null ? start : end);
                TextView view = cell(current ? String.valueOf(day.getDayOfMonth()) : "", marked ? ui.green : ui.ink);
                dates.addView(view, ui.weight());
                if (current) {
                    view.setContentDescription(ui.date(day));
                    view.setSelected(marked);
                    view.setBackground(ui.press(marked ? ui.tint : ui.surface, day.equals(BookingRules.today()) ? ui.green : 0, 9));
                    view.setOnClickListener(v -> {
                        if (singleDay) { start = chosen; end = chosen; }
                        else if (start == null || end != null || chosen.isBefore(start)) {
                            start = chosen;
                            end = null;
                        } else end = chosen;
                        render();
                    });
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(start != null);
    }

    private TextView cell(String text, int color) {
        TextView view = ui.text(text, 14, color, false);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(ui.dp(42));
        return view;
    }
}
