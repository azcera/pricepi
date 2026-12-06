package ru.pricepi.staff;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class OrderScreens {
    private static final DateTimeFormatter CALENDAR_MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", Ui.RU);
    private final MainActivity app;
    private final Ui ui;
    private LocalDate firstVisibleDay = BookingRules.today();
    private int firstDayOffset;
    private LocalDate calendarStart;
    private int calendarTrailer;
    private CalendarTimeline timeline;
    private CalendarTimeline.Scroller calendarScroll;
    private TextView selectionHint;
    private TextView cancelSelection;
    private String search = "";
    private int filterTrailer;
    private String filterPayment = "";
    private LocalDate filterStart;
    private LocalDate filterEnd;
    private LinearLayout orderList;

    OrderScreens(MainActivity app) { this.app = app; ui = app.ui; }

    void calendar() {
        app.homeHeader("Календарь", "Занятость прицепов по дням", null, null);
        ((View) app.page.getParent()).setNestedScrollingEnabled(true);
        ui.action(app.page, "Полный календарь", false, () -> new MonthCalendar(app, this).open());
        ui.space(app.page, 10);
        List<JSONObject> visible = app.fleet.stream().filter(t -> t.optBoolean("active")).collect(java.util.stream.Collectors.toList());
        if (calendarStart != null && (visible.stream().noneMatch(t -> t.optInt("id") == calendarTrailer)
                || bookedOn(calendarTrailer, calendarStart) != null)) clearCalendarSelection();
        timeline = null;
        LinearLayout controls = ui.card(app.page);
        LinearLayout legend = ui.row();
        controls.addView(legend);
        addLegend(legend, "Оплачено", ui.green);
        addLegend(legend, "Не оплачено", ui.red);
        selectionHint = ui.label(controls, calendarHint());
        selectionHint.setLines(2);
        selectionHint.setEllipsize(TextUtils.TruncateAt.END);
        selectionHint.setGravity(Gravity.CENTER_VERTICAL);
        cancelSelection = ui.chip("Отменить выбор", false, () -> {
            calendarStart = null;
            calendarTrailer = 0;
            updateCalendarSelection();
        });
        cancelSelection.setContentDescription("Отменить выбор дат");
        app.overlayAboveMenu(cancelSelection);
        if (visible.isEmpty()) {
            ui.label(app.page, app.loaded ? "В обращении пока нет прицепов." : "Загружаем парк…");
        }
        scrollCalendar(visible);
        updateCalendarSelection();
    }

    private void scrollCalendar(List<JSONObject> trailers) {
        TextView monthHeading = ui.title(app.page, calendarMonth(YearMonth.from(firstVisibleDay)), 17);
        LinearLayout table = ui.row();
        table.setGravity(Gravity.TOP);
        var tableSize = new LinearLayout.LayoutParams(-1, -2);
        tableSize.setMarginEnd(-ui.dp(8));
        app.page.addView(table, tableSize);
        LinearLayout names = ui.column();
        table.addView(names, new LinearLayout.LayoutParams(ui.dp(76), -2));
        TextView title = ui.text("Прицеп", 12, ui.muted, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        int headerHeight = ui.dp(44);
        names.addView(title, new LinearLayout.LayoutParams(-1, headerHeight));
        List<CalendarTimeline.Row> rows = new ArrayList<>();
        String group = "";
        int height = headerHeight;
        for (JSONObject trailer : trailers) {
            String owner = text(trailer, "owner_id");
            if (app.api.isSuperAdmin() && !owner.equals(group)) {
                TextView label = ui.text(text(trailer, "owner_label"), 11, ui.muted, true);
                label.setMaxLines(2);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setGravity(Gravity.CENTER_VERTICAL);
                int groupHeight = ui.dp(40);
                names.addView(label, new LinearLayout.LayoutParams(-1, groupHeight));
                rows.add(new CalendarTimeline.Row(null, height, groupHeight));
                height += groupHeight;
                group = owner;
            }
            String number = text(trailer, "number");
            TextView name = ui.text(number, 12, ui.ink, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(0, 0, ui.dp(4), 0);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setContentDescription("Прицеп № " + number);
            int rowHeight = ui.dp(44);
            names.addView(name, new LinearLayout.LayoutParams(-1, rowHeight));
            rows.add(new CalendarTimeline.Row(trailer, height, rowHeight));
            height += rowHeight;
        }

        LocalDate today = BookingRules.today();
        LocalDate earliest = today.minusYears(1);
        for (JSONObject order : app.orders) {
            LocalDate start = occupiedStart(order);
            if (start.isBefore(earliest)) earliest = start;
        }
        LocalDate origin = earliest;
        int dayCount = (int) ChronoUnit.DAYS.between(origin, today.plusDays(730)) + 1;
        int dayWidth = ui.dp(52);
        int initialDay = (int) ChronoUnit.DAYS.between(origin, firstVisibleDay);

        CalendarTimeline.Scroller scroll = new CalendarTimeline.Scroller(app);
        calendarScroll = scroll;
        table.addView(scroll, new LinearLayout.LayoutParams(0, -2, 1));
        CalendarTimeline newTimeline = new CalendarTimeline(app, origin, dayCount, dayWidth, headerHeight, height,
            rows, this::selectCalendarDate, order -> open(text(order, "id")));
        timeline = newTimeline;
        scroll.addView(newTimeline);

        Runnable viewportChanged = () -> {
            int position = Math.max(0, scroll.getScrollX());
            LocalDate day = origin.plusDays(position / dayWidth);
            YearMonth month = YearMonth.from(day);
            if (!month.equals(YearMonth.from(firstVisibleDay))) monthHeading.setText(calendarMonth(month));
            firstVisibleDay = day;
            firstDayOffset = position % dayWidth;
            newTimeline.setViewport(position, scroll.getWidth());
        };
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                 int oldLeft, int oldTop, int oldRight, int oldBottom) {
                scroll.removeOnLayoutChangeListener(this);
                scroll.scrollTo(Math.max(0, initialDay) * dayWidth + firstDayOffset, 0);
                viewportChanged.run();
                scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
                    if (scroll.isAttachedToWindow() && x != oldX) viewportChanged.run();
                });
            }
        });
    }

    void refreshCalendar() {
        if (calendarScroll == null || !calendarScroll.deferRefresh(app::renderTab)) app.renderTab();
    }

    private String calendarMonth(YearMonth month) {
        String title = month.format(CALENDAR_MONTH);
        return title.substring(0, 1).toUpperCase(Ui.RU) + title.substring(1);
    }

    private void updateCalendarSelection() {
        selectionHint.setText(calendarHint());
        cancelSelection.setVisibility(calendarStart == null ? View.GONE : View.VISIBLE);
        if (timeline != null) timeline.setSelection(calendarTrailer, calendarStart);
    }

    private String calendarHint() {
        return calendarStart == null ? "Выберите первый свободный день"
            : "Начало: " + ui.day(calendarStart) + "\nВыберите последний день";
    }

    private void selectCalendarDate(JSONObject trailer, LocalDate day) {
        int id = trailer.optInt("id");
        if (calendarStart != null && calendarTrailer != id) return;
        if (calendarStart == null) {
            calendarStart = day;
            calendarTrailer = id;
            updateCalendarSelection();
            return;
        }
        LocalDate start = day.isBefore(calendarStart) ? day : calendarStart;
        LocalDate end = day.isBefore(calendarStart) ? calendarStart : day;
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (bookedOn(id, date) != null) {
                app.brief("В выбранном диапазоне есть занятые дни.");
                return;
            }
        }
        clearCalendarSelection();
        form(new JSONObject(), trailer, start, end);
    }

    void clearCalendarSelection() {
        calendarStart = null;
        calendarTrailer = 0;
        timeline = null;
        calendarScroll = null;
        selectionHint = null;
        cancelSelection = null;
    }

    private void addLegend(LinearLayout legend, String label, int color) {
        LinearLayout pill = ui.row();
        pill.setGravity(Gravity.CENTER);
        pill.setBackground(ui.shape(ui.page, 0, 9));
        pill.setPadding(ui.dp(5), ui.dp(6), ui.dp(5), ui.dp(6));
        var layout = ui.weight();
        layout.setMargins(ui.dp(3), 0, ui.dp(3), 0);
        legend.addView(pill, layout);
        View marker = new View(app);
        marker.setBackground(ui.shape(color, 0, 4));
        var dot = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dot.setMarginEnd(ui.dp(6));
        pill.addView(marker, dot);
        pill.addView(ui.text(label, 14, color, true));
    }

    private JSONObject bookedOn(int trailerId, LocalDate day) {
        for (JSONObject order : app.orders) {
            if (order.optInt("trailer_id") != trailerId) continue;
            if (!occupies(order)) continue;
            if (!day.isBefore(occupiedStart(order)) && !day.isAfter(occupiedEnd(order))) return order;
        }
        return null;
    }

    static boolean occupies(JSONObject order) {
        String status = text(order, "status");
        return status.equals("confirmed") || status.equals("issued") || status.equals("completed");
    }

    static LocalDate occupiedStart(JSONObject order) {
        return BookingRules.occupiedFrom(date(order, "start_date"), text(order, "issued_at"));
    }

    static LocalDate occupiedEnd(JSONObject order) {
        LocalDate end = date(order, "end_date");
        String state = text(order, "status");
        if (state.equals("issued") && end.isBefore(BookingRules.today())) return BookingRules.today();
        if (state.equals("completed") && !text(order, "return_date").isEmpty())
            return date(order, "return_date").minusDays(1);
        return end;
    }

    void orders() {
        app.homeHeader("Заказы", "Заявки и брони", "Создать заказ", () -> chooseTrailer(this::newRange));
        var switcher = ui.row();
        app.page.addView(switcher);
        String[] groups = {"pending", "current", "past"};
        String[] labels = {"Ожидающие", "Текущие", "Прошедшие"};
        for (int i = 0; i < labels.length; i++) {
            String group = groups[i];
            TextView control = ui.chip(labels[i], group.equals(app.orderGroup), () -> {
                app.orderGroup = group;
                app.renderTab();
            });
            var params = new LinearLayout.LayoutParams(0, ui.dp(68), 1);
            params.setMargins(0, 0, ui.dp(4), 0);
            switcher.addView(control, params);
        }
        ui.space(app.page, 10);
        LinearLayout filters = ui.card(app.page);
        LinearLayout searchRow = ui.row();
        filters.addView(searchRow);
        EditText query = ui.field(searchRow, "", search, InputType.TYPE_CLASS_TEXT, 80);
        query.setLayoutParams(ui.weight());
        query.setHint("Имя, телефон или № прицепа");
        boolean active = filterTrailer != 0 || !filterPayment.isEmpty() || filterStart != null;
        var filterButton = ui.iconButton(R.drawable.ic_filter, active ? "Фильтры включены" : "Фильтры",
            22, active, this::filters);
        var filterPosition = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        filterPosition.setMarginStart(ui.dp(8));
        searchRow.addView(filterButton, filterPosition);
        orderList = ui.column();
        app.page.addView(orderList);
        refreshOrderList();
        watch(query, () -> {
            search = query.getText().toString();
            refreshOrderList();
        });
    }

    void refreshOrderList() {
        if (orderList != null && orderList.getParent() == app.page) renderOrders(orderList);
    }

    private void renderOrders(LinearLayout list) {
        list.removeAllViews();
        String needle = search.toLowerCase(Ui.RU).trim();
        String digits = needle.replaceAll("[^0-9]", "");
        LocalDate today = BookingRules.today();
        List<JSONObject> visible = new ArrayList<>();
        for (JSONObject order : app.orders) {
            if (!BookingRules.group(text(order, "status"), date(order, "end_date"), today).equals(app.orderGroup)) continue;
            if (filterTrailer != 0 && order.optInt("trailer_id") != filterTrailer) continue;
            if (filterPayment.equals("paid") && !paid(order) || filterPayment.equals("unpaid") && paid(order)) continue;
            if (filterStart != null && (date(order, "end_date").isBefore(filterStart)
                || date(order, "start_date").isAfter(filterEnd))) continue;
            String haystack = (customer(order) + " " + text(order, "phone") + " " + text(order, "number") + " " + text(order, "note")).toLowerCase(Ui.RU);
            if (!needle.isEmpty() && !haystack.contains(needle) &&
                !(digits.length() >= 3 && needle.matches("[+0-9 ()-]+") && text(order, "phone").contains(digits))) continue;
            visible.add(order);
        }
        visible.sort(Comparator.comparing((JSONObject order) -> text(order, "created_at")).reversed());
        if (visible.isEmpty()) ui.label(list, app.loaded ? "Подходящих заказов нет." : "Загружаем заказы…");
        for (JSONObject order : visible) {
            LinearLayout card = ui.card(list, text(order, "status").equals("pending") ? ui.line : paid(order) ? ui.green : ui.red);
            card.setOnClickListener(v -> open(text(order, "id")));
            ui.title(card, customer(order), 18);
            ui.label(card, "№ " + text(order, "number") + "  ·  " + orderPeriod(order));
            ui.label(card, status(order) + "  ·  " + ui.money(order.optLong("total")));
            if (order.optBoolean("conflict")) ui.label(card, "Проверьте доступность прицепа");
        }
    }

    private void filters() {
        app.screen("Фильтры", app::renderTab, null);
        LinearLayout card = ui.card(app.page);
        ui.label(card, "Прицеп");
        ui.action(card, filterTrailer == 0 ? "Все прицепы" : text(app.trailer(filterTrailer), "number"), false,
            () -> pick(app.fleet, true, chosen -> {
                filterTrailer = chosen.optInt("id");
                filters();
            }));
        ui.label(card, "Оплата");
        ui.action(card, switch (filterPayment) { case "paid" -> "Оплачено"; case "unpaid" -> "Не оплачено"; default -> "Любая"; }, false, () ->
            new AlertDialog.Builder(app).setTitle("Оплата").setItems(new String[]{"Любая", "Оплачено", "Не оплачено"}, (d, i) -> {
                filterPayment = new String[]{"", "paid", "unpaid"}[i];
                filters();
            }).show());
        ui.label(card, "Даты аренды");
        ui.action(card, filterStart == null ? "Любой период" : ui.period(filterStart, filterEnd), false,
            () -> RangePicker.open(app, filterStart, filterEnd, (start, end) -> {
                filterStart = start;
                filterEnd = end;
                filters();
            }));
        ui.action(card, "Показать заказы", true, app::renderTab);
        ui.action(card, "Сбросить", false, () -> {
            filterTrailer = 0;
            filterPayment = "";
            filterStart = null;
            filterEnd = null;
            app.renderTab();
        });
    }

    private void chooseTrailer(java.util.function.Consumer<JSONObject> action) {
        List<JSONObject> active = app.fleet.stream().filter(t -> t.optBoolean("active")).collect(java.util.stream.Collectors.toList());
        if (active.isEmpty()) { app.brief("Нет прицепов в обращении."); return; }
        pick(active, false, action);
    }

    private void pick(List<JSONObject> source, boolean all, java.util.function.Consumer<JSONObject> action) {
        List<JSONObject> items = new ArrayList<>(source);
        if (all) items.add(0, json("number", "Все прицепы"));
        String[] labels = items.stream().map(t -> text(t, "number")).toArray(String[]::new);
        new AlertDialog.Builder(app).setTitle("Прицеп").setItems(labels, (d, i) -> action.accept(items.get(i))).show();
    }

    private void newRange(JSONObject trailer) {
        RangePicker.open(app, null, null, (start, end) -> form(new JSONObject(), trailer, start, end));
    }

    void createFromDay(LocalDate day, Runnable back) {
        List<JSONObject> available = app.fleet.stream().filter(t -> t.optBoolean("active")
            && bookedOn(t.optInt("id"), day) == null).collect(java.util.stream.Collectors.toList());
        if (available.isEmpty()) { app.brief("На эту дату нет свободных прицепов."); return; }
        pick(available, false, trailer -> form(new JSONObject(), trailer, day, day, back));
    }

    void open(String id) { open(id, false); }

    void open(String id, boolean update) {
        open(id, update, app::renderTab);
    }

    void openFromCalendar(String id, Runnable back) {
        open(id, false, back);
    }

    private void open(String id, boolean update, Runnable back) {
        app.run(() -> {
            JSONObject data = (JSONObject) app.api.staff("/staff/order?id=" + id, null, null);
            if (update) app.orders = app.fetchOrders();
            return data;
        }, data -> {
            if (update) app.updateOrdersBadge();
            JSONObject order = data.optJSONObject("order");
            if (order == null) { app.showError("Сервер не вернул данные брони."); return; }
            if (text(order, "status").equals("pending")) {
                JSONObject item = data.optJSONObject("trailer");
                form(order, item == null ? app.trailer(order.optInt("trailer_id")) : item,
                    date(order, "start_date"), date(order, "end_date"), back);
            } else details(data, order, back);
        });
    }

    private void details(JSONObject data, JSONObject order, Runnable back) {
        String id = text(order, "id");
        boolean confirmed = text(order, "status").equals("confirmed");
        app.screen("Карточка брони", back, confirmed
            ? () -> form(order, app.trailer(order.optInt("trailer_id")), date(order, "start_date"), date(order, "end_date")) : null);
        JSONObject trailer = data.optJSONObject("trailer");
        LinearLayout summary = ui.card(app.page, paid(order) ? ui.green : ui.red);
        ui.title(summary, customer(order), 25);
        ui.label(summary, "Прицеп № " + text(trailer, "number"));
        ui.label(summary, orderPeriod(order));
        ui.title(summary, ui.money(order.optLong("total")), 24);
        ui.label(summary, ui.money(order.optLong("rate")) + " / сутки  ·  " + status(order));
        if (!text(order, "note").isEmpty()) ui.label(summary, text(order, "note"));
        app.media.preview(summary, text(trailer, "photo_url"));

        LinearLayout contacts = ui.card(app.page);
        TextView phone = ui.action(contacts, text(order, "phone"), false, () -> app.media.copyPhone(text(order, "phone")));
        phone.setTextSize(22);
        phone.setMinHeight(ui.dp(56));
        phone.setContentDescription("Скопировать номер " + text(order, "phone"));
        ui.action(contacts, "Позвонить", true, () -> app.media.dial(text(order, "phone")));
        LinearLayout messengers = ui.row();
        contacts.addView(messengers);
        for (BookingMedia.Messenger messenger : BookingMedia.Messenger.values()) {
            TextView button = ui.chip(messenger.label, false,
                () -> app.media.menu(messenger, order, () -> details(data, order, back)));
            var params = ui.weight();
            params.setMargins(0, ui.dp(8), ui.dp(3), 0);
            messengers.addView(button, params);
        }

        LinearLayout actions = ui.card(app.page);
        CheckBox payment = new CheckBox(app);
        payment.setText("Оплата произведена");
        payment.setTextColor(ui.ink);
        payment.setButtonTintList(ColorStateList.valueOf(ui.green));
        payment.setChecked(paid(order));
        payment.setEnabled(confirmed);
        actions.addView(payment);
        payment.setOnClickListener(v -> {
            payment.setChecked(paid(order));
            if (!app.busy) command(order, paid(order) ? "unpay" : "pay");
        });
        if (confirmed && paid(order)) ui.action(actions, "Выдать прицеп", false, () -> command(order, "issue"));
        if (text(order, "status").equals("issued"))
            ui.action(actions, "Отметить возврат", true, () -> command(order, "complete"));
        if (confirmed) ui.action(actions, "Отменить бронь", false,
            () -> app.confirm("Отменить эту бронь?", "Отменить бронь", () -> command(order, "cancel")));
        app.page.setTag(id);
    }

    private void command(JSONObject order, String action) {
        JSONObject body = json("action", action, "id", text(order, "id"), "version", order.optInt("version"));
        submit(body, UUID.randomUUID().toString());
    }

    private void submit(JSONObject body, String operationId) {
        app.run(() -> (JSONObject) app.api.staff("/staff/orders", body, operationId),
            saved -> { app.brief("Сохранено"); open(text(saved, "id"), true); });
    }

    private void form(JSONObject order, JSONObject item, LocalDate initialStart, LocalDate initialEnd) {
        String id = text(order, "id");
        form(order, item, initialStart, initialEnd,
            id.isEmpty() || text(order, "status").equals("pending") ? app::renderTab : () -> open(id));
    }

    private void form(JSONObject order, JSONObject item, LocalDate initialStart, LocalDate initialEnd, Runnable back) {
        boolean create = !order.has("id");
        boolean pending = text(order, "status").equals("pending");
        String title = create ? "Новая бронь" : pending ? "Подтверждение заявки" : "Редактирование брони";
        app.screen(title, back, null);
        app.editing = true;
        LinearLayout card = ui.card(app.page);
        final JSONObject[] trailer = { item };
        final LocalDate[] days = { initialStart, initialEnd };
        String originalRate = BookingRules.rublesInput((create ? item : order).optInt("rate"));
        final Runnable[] update = { () -> {} };
        final TextView[] trailerButton = new TextView[1];
        trailerButton[0] = ui.action(card, "Прицеп № " + text(item, "number"), false,
            () -> chooseTrailer(next -> {
                trailer[0] = next;
                trailerButton[0].setText(app.getString(R.string.trailer_number, text(next, "number")));
                update[0].run();
            }));
        final TextView[] dates = new TextView[1];
        ui.label(card, "Даты аренды");
        dates[0] = ui.action(card, ui.period(days[0], days[1]), false,
            () -> RangePicker.open(app, days[0], days[1], (start, end) -> {
                days[0] = start;
                days[1] = end;
                dates[0].setText(ui.period(start, end));
                update[0].run();
            }));
        if (pending) {
            ui.label(card, "Запрос клиента · " + ui.period(date(order, "requested_start"), date(order, "requested_end")));
            if (order.optBoolean("conflict")) ui.label(card, "Запрошенные даты пересекаются с другой бронью.");
        }
        ui.space(card, 10);
        String oldPhone = text(order, "phone");
        EditText phone = LoginFields.phone(ui, card, "Телефон клиента", oldPhone);
        EditText first = ui.nameField(card, "Имя", text(order, "first_name"));
        EditText last = ui.nameField(card, "Фамилия", text(order, "last_name"));
        EditText rate = ui.field(card, "Цена за сутки, ₽", originalRate, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 12);
        EditText note = ui.field(card, "Дополнительная информация", text(order, "note"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 4000);
        TextView total = ui.title(card, "", 24);
        int[] previousTrailer = { item.optInt("id") };
        update[0] = () -> {
            int id = trailer[0].optInt("id");
            if (id != previousTrailer[0]) {
                previousTrailer[0] = id;
                rate.setText(BookingRules.rublesInput(trailer[0].optInt("rate")));
            }
            long amount = BookingRules.total(days[0], days[1], BookingRules.kopecks(rate.getText().toString()));
            total.setText(app.getString(R.string.booking_total, ui.money(amount)));
        };
        watch(rate, update[0]);
        update[0].run();
        String[] lastBody = { "" };
        String[] operationId = { "" };
        ui.action(card, create ? "Создать бронь" : pending ? "Подтвердить бронь" : "Сохранить", true, () -> {
            if (app.busy) return;
            int tariff = BookingRules.kopecks(rate.getText().toString());
            String number = LoginFields.phoneValue(phone, oldPhone);
            if ((!LoginFields.isRussianPhone(number) && (number.isEmpty() || !number.equals(oldPhone))) ||
                first.getText().toString().trim().isEmpty() || last.getText().toString().trim().isEmpty() ||
                tariff == 0) {
                app.showError("Проверьте телефон, имя, фамилию и цену за сутки.");
                return;
            }
            JSONObject body = json("action", create ? "create" : pending ? "confirm" : "edit",
                "trailer_id", trailer[0].optInt("id"), "start", days[0].toString(), "end", days[1].toString(),
                "phone", number, "first_name", first.getText().toString().trim(),
                "last_name", last.getText().toString().trim(), "rate", tariff, "note", note.getText().toString().trim());
            if (!create) {
                try { body.put("id", text(order, "id")).put("version", order.optInt("version")); }
                catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
            }
            if (!lastBody[0].equals(body.toString())) {
                lastBody[0] = body.toString();
                operationId[0] = UUID.randomUUID().toString();
            }
            app.hideKeyboard(card);
            submit(body, operationId[0]);
        });
        if (pending) ui.action(card, "Отклонить заявку", false,
            () -> app.confirm("Отклонить эту заявку?", "Отклонить", () -> command(order, "reject")));
    }

    static void watch(EditText input, Runnable changed) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { changed.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private String orderPeriod(JSONObject order) { return ui.period(date(order, "start_date"), date(order, "end_date")); }
    static String customer(JSONObject order) { return text(order, "first_name") + " " + text(order, "last_name"); }
    static LocalDate date(JSONObject item, String key) { return LocalDate.parse(text(item, key)); }
    static boolean paid(JSONObject order) { return !text(order, "paid_at").isEmpty() && text(order, "refunded_at").isEmpty(); }

    void clearPrivateData() {
        clearCalendarSelection();
        orderList = null;
        search = "";
        filterTrailer = 0;
        filterPayment = "";
        filterStart = null;
        filterEnd = null;
        app.orderGroup = "pending";
    }

    static String status(JSONObject order) {
        return switch (text(order, "status")) {
            case "pending" -> "Ожидает подтверждения";
            case "issued" -> "Выдан";
            case "completed" -> "Возвращён";
            case "rejected" -> "Отклонена";
            case "canceled" -> "Отменена";
            default -> paid(order) ? "Оплачено" : "Не оплачено";
        };
    }
}
