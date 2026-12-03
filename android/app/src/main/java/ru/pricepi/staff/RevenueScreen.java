package ru.pricepi.staff;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class RevenueScreen {
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", Ui.RU);
    private static final DateTimeFormatter SHORT_MONTH = DateTimeFormatter.ofPattern("MMM yy", Ui.RU);
    private final MainActivity app;
    private final Ui ui;
    private LocalDate from = BookingRules.today().withDayOfMonth(1).minusMonths(5);
    private LocalDate to = BookingRules.today();
    private int trailerId;
    private boolean requested;
    private boolean countMode;
    private String selectedMonth = "";
    private JSONObject report;
    private final NumberFormat whole = NumberFormat.getIntegerInstance(Ui.RU);

    RevenueScreen(MainActivity app) { this.app = app; this.ui = app.ui; }

    void show() {
        ui.hero(app.page, "Аналитика", "Оплаты, заказы и занятость парка");
        if (!app.api.isAdmin()) { ui.label(app.page, "Отчёты доступны администратору."); return; }

        LinearLayout filters = ui.card(app.page);
        LinearLayout presets = ui.row();
        presets.setGravity(Gravity.TOP | Gravity.START);
        filters.addView(presets);
        LocalDate today = BookingRules.today();
        preset(presets, "Месяц", today.withDayOfMonth(1), today);
        preset(presets, "6 месяцев", today.withDayOfMonth(1).minusMonths(5), today);
        preset(presets, "Год", today.withDayOfMonth(1).minusMonths(11), today);
        ui.action(filters, ui.period(from, to), false,
            () -> RangePicker.open(app, from, to, this::period));
        ui.action(filters, trailerId == 0 ? "Все прицепы" : text(app.trailer(trailerId), "number"), false, this::pickTrailer);
        ui.action(filters, "Обновить отчёт", false, this::load);

        if (report != null) {
            summary();
            if (report.has("months")) {
                monthly();
                paymentDetails();
                operations();
            }
            byTrailer();
        }
        if (!requested) app.page.post(() -> {
            if (app.selected.equals("Аналитика") && !app.detail && !requested && !app.busy) load();
        });
    }

    private void preset(LinearLayout filters, String title, LocalDate start, LocalDate end) {
        TextView chip = ui.chip(title, start.equals(from) && end.equals(to), () -> period(start, end));
        var layout = ui.weight();
        layout.setMarginEnd(ui.dp(4));
        filters.addView(chip, layout);
    }

    private void period(LocalDate start, LocalDate end) {
        if (app.busy) return;
        from = start;
        to = end;
        reload();
    }

    private void pickTrailer() {
        List<JSONObject> trailers = new ArrayList<>(app.fleet);
        trailers.add(0, json("number", "Все прицепы"));
        String[] names = trailers.stream().map(t -> text(t, "number")).toArray(String[]::new);
        new AlertDialog.Builder(app).setTitle("Прицеп").setItems(names, (dialog, index) -> {
            if (app.busy) return;
            trailerId = trailers.get(index).optInt("id");
            reload();
        }).show();
    }

    private void reload() {
        requested = true;
        report = null;
        selectedMonth = "";
        app.renderTab();
        load();
    }

    private void load() {
        if (app.busy) return;
        requested = true;
        String path = "/staff/revenue?start=" + from + "&end=" + to + (trailerId == 0 ? "" : "&trailer_id=" + trailerId);
        app.run(() -> (JSONObject) app.api.staff(path, null, null), data -> {
            report = data;
            app.renderTab();
        });
    }

    private void summary() {
        LinearLayout key = ui.card(app.page);
        ui.label(key, "Оплаченная выручка");
        ui.title(key, ui.money(report.optLong("total")), 32);
        ui.label(key, "По дате оплаты, за вычетом полностью возвращённых броней");
        if (!report.has("months")) ui.label(key, "Расширенные графики доступны после обновления сервера.");
    }

    private void paymentDetails() {
        long paid = report.optLong("paid_count");
        metricRow("Оплачено броней", whole.format(paid), "Средний чек",
            paid == 0 ? "—" : ui.money(Math.round((double) report.optLong("total") / paid)));
        metricRow("К оплате", ui.money(report.optLong("outstanding")), "Возвращено", ui.money(report.optLong("refunded")));
        ui.label(app.page, "К оплате — по дате начала аренды. Возвраты — по дате возврата (" +
            whole.format(report.optLong("refund_count")) + ").");
    }

    private void metricRow(String firstLabel, String firstValue, String secondLabel, String secondValue) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.TOP);
        app.page.addView(row);
        metric(row, firstLabel, firstValue);
        metric(row, secondLabel, secondValue);
    }

    private void metric(LinearLayout row, String label, String value) {
        LinearLayout container = ui.column();
        var params = ui.weight();
        params.setMarginEnd(ui.dp(4));
        row.addView(container, params);
        LinearLayout card = ui.card(container);
        ui.label(card, label);
        ui.title(card, value, 19);
    }

    private void monthly() {
        List<JSONObject> months = StaffApi.items(report.optJSONArray("months"));
        LinearLayout card = ui.card(app.page);
        drawMonths(card, months);
    }

    private void drawMonths(LinearLayout card, List<JSONObject> months) {
        card.removeAllViews();
        ui.title(card, "Динамика по месяцам", 21);
        if (months.isEmpty()) { ui.label(card, "За этот период данных нет."); return; }
        LinearLayout toggle = ui.row();
        toggle.setGravity(Gravity.TOP);
        card.addView(toggle);
        ui.chipInto(toggle, "Выручка", !countMode, () -> { countMode = false; drawMonths(card, months); });
        ui.chipInto(toggle, "Оплаты", countMode, () -> { countMode = true; drawMonths(card, months); });

        HorizontalScrollView scroll = new HorizontalScrollView(app);
        scroll.setFillViewport(true);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout columns = ui.row();
        columns.setGravity(Gravity.BOTTOM);
        scroll.addView(columns);
        card.addView(scroll);
        TextView detail = ui.label(card, "");
        JSONObject selected = months.stream().filter(m -> text(m, "month").equals(selectedMonth))
            .findFirst().orElse(months.get(months.size() - 1));
        detail.setText(monthDetails(selected));
        String valueKey = countMode ? "paid_count" : "amount";
        long maximum = months.stream().mapToLong(m -> m.optLong(valueKey)).max().orElse(0);
        ArrayList<View> bars = new ArrayList<>();
        int highlighted = 0;
        for (int i = 0; i < months.size(); i++) {
            JSONObject month = months.get(i);
            String key = text(month, "month");
            String shortLabel = LocalDate.parse(key).format(SHORT_MONTH);
            long value = month.optLong(valueKey);
            LinearLayout column = ui.column();
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            columns.addView(column, new LinearLayout.LayoutParams(ui.dp(months.size() <= 6 ? 48 : 56), -2, 1));
            column.setContentDescription(monthDetails(month));
            TextView amount = ui.text(countMode ? whole.format(value) : compactMoney(value), 11, ui.muted, true);
            amount.setGravity(Gravity.CENTER);
            column.addView(amount);

            View bar = new View(app);
            FrameLayout plot = new FrameLayout(app);
            column.addView(plot, new LinearLayout.LayoutParams(-1, ui.dp(97)));
            int height = value == 0 || maximum == 0 ? 2 : Math.max(4, (int) Math.round(88.0 * value / maximum));
            FrameLayout.LayoutParams barLayout = new FrameLayout.LayoutParams(ui.dp(18), ui.dp(height), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            plot.addView(bar, barLayout);
            boolean active = month == selected;
            if (active) {
                highlighted = i;
            }
            paintBar(bar, active, value == 0);
            bars.add(bar);
            TextView caption = ui.text(shortLabel, 11, ui.muted, false);
            caption.setGravity(Gravity.CENTER);
            caption.setPadding(0, ui.dp(6), 0, ui.dp(5));
            column.addView(caption);
            column.setOnClickListener(v -> {
                selectedMonth = key;
                detail.setText(monthDetails(month));
                for (int index = 0; index < months.size(); index++) {
                    View item = bars.get(index);
                    paintBar(item, item == bar, months.get(index).optLong(valueKey) == 0);
                }
            });
        }
        int scrollTo = highlighted;
        scroll.post(() -> {
            scroll.scrollTo(columns.getChildAt(scrollTo).getLeft() - ui.dp(56), 0);
        });
    }

    private void paintBar(View bar, boolean active, boolean empty) {
        bar.setBackground(ui.shape(active ? ui.green : empty ? ui.line : Ui.color(ui.dark ? "#398557" : "#62AE82"), 0, 6));
    }

    private String monthDetails(JSONObject month) {
        return LocalDate.parse(text(month, "month")).format(MONTH)
            + " · " + ui.money(month.optLong("amount")) + " · Оплат: " + whole.format(month.optLong("paid_count"));
    }

    private String compactMoney(long kopecks) {
        double rubles = kopecks / 100.0;
        if (rubles < 1000) return whole.format(rubles);
        double divisor = rubles >= 1_000_000 ? 1_000_000 : 1000;
        NumberFormat format = NumberFormat.getNumberInstance(Ui.RU);
        format.setMaximumFractionDigits(1);
        return format.format(rubles / divisor) + (divisor == 1000 ? " тыс." : " млн");
    }

    private void operations() {
        LinearLayout jobs = ui.card(app.page);
        ui.title(jobs, "Заказы", 21);
        ui.label(jobs, "Из заказов, созданных за выбранный период");
        statistic(jobs, "Всего создано", report.optLong("new_count"));
        statistic(jobs, "Ожидают подтверждения", report.optLong("pending_count"));
        statistic(jobs, "Завершено", report.optLong("completed_count"));
        statistic(jobs, "Отменено и отклонено", report.optLong("closed_count"));
        LinearLayout occupancy = ui.card(app.page);
        ui.title(occupancy, "Занятость парка", 21);
        statistic(occupancy, "Занятые дни по всем прицепам", report.optLong("busy_days"));
        statistic(occupancy, "Подтверждённые брони к оплате", report.optLong("unpaid_count"));
    }

    private void statistic(LinearLayout card, String label, long value) {
        LinearLayout row = ui.row();
        card.addView(row);
        TextView title = ui.text(label, 14, ui.muted, false);
        title.setPadding(0, ui.dp(7), ui.dp(8), ui.dp(7));
        row.addView(title, ui.weight());
        row.addView(ui.text(whole.format(value), 16, ui.ink, true));
    }

    private void byTrailer() {
        List<JSONObject> trailers = StaffApi.items(report.optJSONArray("trailers"));
        if (trailers.isEmpty()) return;
        trailers.sort(Comparator.comparingLong((JSONObject trailer) -> trailer.optLong("amount")).reversed());
        long maximum = trailers.get(0).optLong("amount");
        LinearLayout card = ui.card(app.page);
        ui.title(card, "Выручка по прицепам", 21);
        for (JSONObject trailer : trailers) {
            LinearLayout line = ui.row();
            card.addView(line);
            String number = text(trailer, "number");
            long amount = trailer.optLong("amount");
            line.addView(ui.text("№ " + number, 15, ui.ink, true), ui.weight());
            line.addView(ui.text(ui.money(amount), 15, ui.ink, true));
            LinearLayout track = ui.row();
            track.setBackground(ui.shape(ui.tint, 0, 6));
            var trackLayout = new LinearLayout.LayoutParams(-1, ui.dp(6));
            trackLayout.topMargin = ui.dp(6);
            trackLayout.bottomMargin = ui.dp(4);
            card.addView(track, trackLayout);
            if (amount > 0 && maximum > 0) {
                float fraction = (float) ((double) amount / maximum);
                View bar = new View(app);
                track.setWeightSum(1);
                track.addView(bar, new LinearLayout.LayoutParams(0, -1, fraction));
                bar.setBackground(ui.shape(ui.green, 0, 6));
            }
            if (trailer.has("busy_days")) ui.label(card, "Оплат: " + whole.format(trailer.optLong("paid_count"))
                + " · Занятых дней: " + whole.format(trailer.optLong("busy_days")));
            else ui.space(card, 8);
        }
    }

    void clear() {
        report = null;
        requested = false;
        selectedMonth = "";
        trailerId = 0;
        countMode = false;
    }
}
