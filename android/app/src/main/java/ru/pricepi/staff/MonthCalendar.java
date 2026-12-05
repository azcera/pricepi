package ru.pricepi.staff;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static ru.pricepi.staff.StaffApi.text;

final class MonthCalendar {
    private static final String[] DAYS = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
    private static final String[] COLORS = {"Шалфейный", "Серо-синий", "Песочный", "Лиловый",
        "Бирюзовый", "Терракотовый", "Оливковый", "Пыльно-розовый"};
    private static final int[] PALETTE = {0xFF748E7B, 0xFF7487A1, 0xFFA18D6E, 0xFF8C7B9C,
        0xFF5B8C8C, 0xFFA67466, 0xFF888A59, 0xFFA47788};
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", Ui.RU);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM", Ui.RU);
    private final MainActivity app;
    private final OrderScreens bookings;
    private final Ui ui;
    private final SharedPreferences colors;
    private final Map<Integer, Integer> defaultColors = new HashMap<>();
    private final Map<LocalDate, List<JSONObject>> entries = new HashMap<>();
    private final Map<LocalDate, LinearLayout> cells = new HashMap<>();
    private YearMonth month = YearMonth.from(BookingRules.today());
    private LocalDate selected;
    private LinearLayout panel;
    private boolean expanded;

    MonthCalendar(MainActivity app, OrderScreens bookings) {
        this.app = app;
        this.bookings = bookings;
        ui = app.ui;
        colors = app.getSharedPreferences("calendar-colors", MainActivity.MODE_PRIVATE);
    }

    void open() {
        app.screen("Полный календарь", app::renderTab, null);
        defaultColors.clear();
        List<JSONObject> trailers = new ArrayList<>(app.fleet);
        trailers.sort(Comparator.comparingInt(t -> t.optInt("id")));
        for (int i = 0; i < trailers.size(); i++) {
            int color = i < PALETTE.length ? PALETTE[i]
                : Color.HSVToColor(new float[]{(i * 137.5f) % 360, .31f, .59f});
            defaultColors.put(trailers.get(i).optInt("id"), color);
        }
        drawMonth();
    }

    private void drawMonth() {
        app.page.removeAllViews();
        cells.clear();
        LinearLayout header = ui.row();
        app.page.addView(header);
        header.addView(ui.iconButton(R.drawable.ic_previous, "Предыдущий месяц", 22, false, () -> move(-1)),
            new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        String caption = month.atDay(1).format(MONTH);
        TextView heading = ui.text(caption.substring(0, 1).toUpperCase(Ui.RU) + caption.substring(1), 19, ui.ink, true);
        heading.setGravity(Gravity.CENTER);
        header.addView(heading, ui.weight());
        header.addView(ui.iconButton(R.drawable.ic_next, "Следующий месяц", 22, false, () -> move(1)),
            new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        ui.action(app.page, "Цвета прицепов", false, this::editColors);
        LinearLayout days = ui.row();
        app.page.addView(days);
        for (String label : DAYS) {
            TextView day = ui.text(label, 13, ui.muted, true);
            day.setGravity(Gravity.CENTER);
            days.addView(day, ui.weight());
        }

        LocalDate first = month.atDay(1);
        LocalDate start = first.minusDays(first.getDayOfWeek().getValue() - 1L);
        int weeks = (first.getDayOfWeek().getValue() - 1 + month.lengthOfMonth() + 6) / 7;
        indexOrders(start, start.plusDays(weeks * 7L - 1));
        LocalDate today = BookingRules.today();
        for (int week = 0; week < weeks; week++) {
            LinearLayout row = ui.row();
            app.page.addView(row);
            for (int offset = 0; offset < 7; offset++) {
                LocalDate date = start.plusDays(week * 7L + offset);
                LinearLayout cell = ui.column();
                cell.setPadding(ui.dp(2), ui.dp(3), ui.dp(2), ui.dp(3));
                var size = new LinearLayout.LayoutParams(0, ui.dp(77), 1);
                size.setMargins(ui.dp(1), ui.dp(2), ui.dp(1), 0);
                row.addView(cell, size);
                cells.put(date, cell);
                mark(date, cell);
                List<JSONObject> orders = entries.getOrDefault(date, Collections.emptyList());
                boolean current = date.equals(today);
                TextView number = ui.text(Integer.toString(date.getDayOfMonth()), 13,
                    current ? ui.green : month.equals(YearMonth.from(date)) ? ui.ink : ui.muted, current);
                number.setGravity(Gravity.CENTER);
                cell.addView(number, new LinearLayout.LayoutParams(-1, ui.dp(18)));
                for (int i = 0; i < Math.min(orders.size(), 3); i++) {
                    if (i == 2 && orders.size() > 3) {
                        TextView more = ui.text("+" + (orders.size() - 2), 10, ui.muted, true);
                        more.setGravity(Gravity.CENTER);
                        cell.addView(more);
                    } else addMarker(cell, orders.get(i));
                }
                cell.setContentDescription(date.format(DAY) + " · записей: " + orders.size());
                cell.setFocusable(true);
                cell.setOnClickListener(v -> select(date));
            }
        }
        panel = ui.column();
        panel.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(4));
        panel.setBackground(ui.shape(ui.surface, ui.line, 16));
        app.root.addView(panel, app.root.indexOfChild(app.footer), new LinearLayout.LayoutParams(-1, -2));
        drawPanel();
    }

    private void indexOrders(LocalDate start, LocalDate end) {
        entries.clear();
        for (JSONObject order : app.orders) {
            String state = text(order, "status");
            if (!state.equals("pending") && !state.equals("confirmed") && !state.equals("issued") && !state.equals("completed")) continue;
            LocalDate from = OrderScreens.occupiedStart(order);
            LocalDate to = OrderScreens.occupiedEnd(order);
            if (to.isBefore(from)) to = from;
            LocalDate first = from.isBefore(start) ? start : from;
            LocalDate last = to.isAfter(end) ? end : to;
            for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
                entries.computeIfAbsent(date, ignored -> new ArrayList<>()).add(order);
            }
        }
        for (List<JSONObject> orders : entries.values()) orders.sort(Comparator.comparing(o -> text(o, "number")));
    }

    private void addMarker(LinearLayout cell, JSONObject order) {
        int color = color(order.optInt("trailer_id"));
        boolean pending = text(order, "status").equals("pending");
        TextView marker = ui.text(text(order, "number"), 9, pending ? ui.ink : Color.WHITE, true);
        marker.setSingleLine();
        marker.setGravity(Gravity.CENTER);
        marker.setEllipsize(TextUtils.TruncateAt.END);
        marker.setBackground(ui.shape(pending ? ui.surface : labelColor(color), pending ? color : 0, 3));
        var layout = new LinearLayout.LayoutParams(-1, ui.dp(17));
        layout.topMargin = ui.dp(1);
        cell.addView(marker, layout);
    }

    private void move(int offset) {
        month = month.plusMonths(offset);
        selected = null;
        expanded = false;
        open();
    }

    private void select(LocalDate day) {
        if (!month.equals(YearMonth.from(day))) {
            month = YearMonth.from(day);
            selected = day;
            expanded = false;
            open();
            return;
        }
        LocalDate previous = selected;
        selected = day;
        if (previous != null && cells.containsKey(previous)) mark(previous, cells.get(previous));
        mark(day, cells.get(day));
        drawPanel();
    }

    private void mark(LocalDate day, LinearLayout cell) {
        boolean active = day.equals(selected);
        cell.setSelected(active);
        cell.setBackground(ui.press(active ? ui.tint : ui.surface, active ? ui.green : ui.line, 7));
    }

    private void drawPanel() {
        panel.removeAllViews();
        panel.setVisibility(selected == null ? View.GONE : View.VISIBLE);
        if (selected == null) return;
        LocalDate day = selected;
        TextView create = ui.action(panel, "Создать бронь · " + day.format(DAY), true,
            () -> bookings.createFromDay(day, this::open));
        if (day.isBefore(BookingRules.today())) {
            create.setEnabled(false);
            create.setAlpha(.55f);
        }
        ui.action(panel, expanded ? "Свернуть ▾" : "Развернуть ▴", false, () -> {
            expanded = !expanded;
            drawPanel();
        });
        List<JSONObject> orders = entries.getOrDefault(day, Collections.emptyList());
        if (orders.isEmpty()) {
            ui.label(panel, "На эту дату записей нет.");
            return;
        }
        ScrollView scroll = new ScrollView(app);
        LinearLayout list = ui.column();
        scroll.addView(list);
        int height = Math.min(ui.dp(expanded ? Math.min(orders.size(), 6) * 54 : 56),
            app.getResources().getDisplayMetrics().heightPixels / 3);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, height));
        for (JSONObject order : orders) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(52));
            list.addView(row);
            View dot = new View(app);
            dot.setBackground(ui.shape(color(order.optInt("trailer_id")), 0, 5));
            var dotSize = new LinearLayout.LayoutParams(ui.dp(10), ui.dp(10));
            dotSize.setMarginEnd(ui.dp(8));
            row.addView(dot, dotSize);
            row.addView(ui.text("Прицеп № " + text(order, "number") + " · " + OrderScreens.status(order), 14, ui.ink, true), ui.weight());
            row.setFocusable(true);
            row.setBackground(ui.press(ui.surface, 0, 7));
            row.setOnClickListener(v -> bookings.openFromCalendar(text(order, "id"), this::open));
        }
    }

    private int color(int trailer) {
        return colors.getInt(Integer.toString(trailer), defaultColors.getOrDefault(trailer, PALETTE[0]));
    }

    private void editColors() {
        if (app.fleet.isEmpty()) { app.brief("В парке пока нет прицепов."); return; }
        String[] labels = app.fleet.stream().map(t -> "Прицеп № " + text(t, "number")).toArray(String[]::new);
        new AlertDialog.Builder(app).setTitle("Цвета прицепов").setItems(labels, (dialog, position) -> {
            JSONObject trailer = app.fleet.get(position);
            String key = Integer.toString(trailer.optInt("id"));
            String[] choices = java.util.Arrays.copyOf(COLORS, COLORS.length + 1);
            choices[COLORS.length] = "Цвет по умолчанию";
            new AlertDialog.Builder(app).setTitle(labels[position]).setItems(choices, (picker, index) -> {
                SharedPreferences.Editor edit = colors.edit();
                if (index == COLORS.length) edit.remove(key);
                else edit.putInt(key, PALETTE[index]);
                edit.apply();
                open();
            }).setNegativeButton("Отменить", null).show();
        }).setNegativeButton("Закрыть", null).show();
    }

    private static int labelColor(int color) {
        return Color.rgb(Color.red(color) * 3 / 4, Color.green(color) * 3 / 4, Color.blue(color) * 3 / 4);
    }
}
