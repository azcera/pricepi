package ru.pricepi.staff;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class FleetScreens {
    private static final int WORDS = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int PARAGRAPH = WORDS | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
    private static final int NUMBER = InputType.TYPE_CLASS_NUMBER;
    private static final int COORDINATE = NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;
    private final MainActivity app;
    private final Ui ui;
    private final AppUpdates updates;
    private String template;

    FleetScreens(MainActivity app) { this.app = app; ui = app.ui; updates = new AppUpdates(app); }

    void fleet() {
        boolean admin = app.api.isAdmin();
        app.homeHeader("Прицепы", "Каталог и условия аренды", admin ? "Добавить прицеп" : null, () -> edit(new JSONObject()));
        if (app.fleet.isEmpty()) ui.label(app.page, app.loaded ? "В парке пока нет прицепов." : "Загружаем парк…");
        for (JSONObject trailer : app.fleet) {
            var card = ui.card(app.page);
            gallery(card, trailer);
            ui.title(card, "Прицеп № " + text(trailer, "number"), 20);
            boolean active = trailer.optBoolean("active");
            String rate = ui.money(trailer.optLong("rate")) + " / сутки";
            ui.label(card, active && admin ? rate : rate + "  ·  " + (active ? "В обращении"
                : admin && text(trailer, "activated_at").isEmpty() ? "Черновик" : "В архиве"));
            if (admin) {
                ui.label(card, text(trailer, "address"));
                circulation(card, trailer, active);
                ui.action(card, "Редактировать", false, () -> edit(trailer));
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility") // The previous and next buttons also provide accessible navigation.
    private void gallery(LinearLayout card, JSONObject trailer) {
        String main = text(trailer, "photo_url");
        JSONArray extra = trailer.optJSONArray("extra_photos");
        int extras = extra == null ? 0 : extra.length();
        if (extras == 0) {
            app.media.preview(card, main);
            return;
        }

        int firstExtra = main.isEmpty() ? 0 : 1;
        int total = firstExtra + extras;
        LinearLayout panel = ui.column();
        panel.setMinimumHeight(ui.dp(150));
        card.addView(panel);
        LinearLayout navigation = ui.row();
        navigation.setGravity(Gravity.CENTER);
        card.addView(navigation);
        TextView count = ui.text("", 14, ui.muted, false);
        count.setGravity(Gravity.CENTER);
        navigation.addView(count, ui.weight());
        TextView previous = ui.chip("‹", false, () -> {});
        previous.setContentDescription("Предыдущее фото");
        navigation.addView(previous, 0);
        TextView next = ui.chip("›", false, () -> {});
        next.setContentDescription("Следующее фото");
        navigation.addView(next);

        int[] index = {0};
        Runnable show = () -> {
            panel.removeAllViews();
            int photo = index[0] - firstExtra;
            app.media.preview(panel, () -> {
                if (photo < 0) return main;
                Object result = app.api.staff("/staff/fleet?id=" + trailer.optInt("id") + "&photo=" + photo, null, null);
                return text((JSONObject) result, "photo_url");
            }, true);
            count.setText(app.getString(R.string.trailer_photo_position, index[0] + 1, total));
            previous.setEnabled(index[0] > 0);
            next.setEnabled(index[0] < total - 1);
            previous.setAlpha(previous.isEnabled() ? 1f : .45f);
            next.setAlpha(next.isEnabled() ? 1f : .45f);
        };
        previous.setOnClickListener(v -> { index[0]--; show.run(); });
        next.setOnClickListener(v -> { index[0]++; show.run(); });
        if (total == 1) navigation.setVisibility(View.GONE);
        float[] start = {0f};
        panel.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) start[0] = event.getX();
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float distance = event.getX() - start[0];
                if (distance > ui.dp(32) && previous.isEnabled()) previous.performClick();
                else if (distance < -ui.dp(32) && next.isEnabled()) next.performClick();
                else view.performClick();
            }
            return true;
        });
        show.run();
    }

    private void circulation(LinearLayout card, JSONObject trailer, boolean active) {
        Switch status = new Switch(app);
        status.setText("В обращении");
        status.setTextColor(ui.ink);
        status.setMinHeight(ui.dp(48));
        status.setChecked(active);
        card.addView(status, new LinearLayout.LayoutParams(-1, -2));
        status.setOnCheckedChangeListener((view, checked) -> {
            if (checked == active) return;
            status.setChecked(active);
            if (app.busy) return;
            app.confirm(active ? "Убрать прицеп из обращения?" : "Опубликовать прицеп на сайте?",
                active ? "Убрать" : "Опубликовать", () -> mutate(
                    json("action", active ? "archive" : "activate", "id", trailer.optInt("id")), () -> {
                        if (!card.isAttachedToWindow()) return;
                        int position = ((ScrollView) app.page.getParent()).getScrollY();
                        app.renderTab();
                        ScrollView scroll = (ScrollView) app.page.getParent();
                        scroll.post(() -> scroll.scrollTo(0, position));
                    }));
        });
    }

    private void edit(JSONObject trailer) {
        boolean existing = trailer.has("id");
        app.screen(existing ? "Редактирование прицепа" : "Новый прицеп", app::renderTab, null);
        LinearLayout listing = ui.card(app.page);
        ui.title(listing, "Данные для сайта", 20);
        EditText number = input(listing, "Номер прицепа", trailer, "number", WORDS, 32);
        EditText address = input(listing, "Адрес выдачи", trailer, "address", WORDS, 500);
        EditText rate = ui.field(listing, "Цена за сутки, ₽",
            existing ? BookingRules.rublesInput(trailer.optInt("rate")) : "",
            NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 12);
        EditText latitude = input(listing, "Широта точки на карте", trailer, "latitude", COORDINATE, 16);
        EditText longitude = input(listing, "Долгота точки на карте", trailer, "longitude", COORDINATE, 16);
        EditText length = input(listing, "Длина, см", trailer, "length_cm", NUMBER, 4);
        EditText width = input(listing, "Ширина, см", trailer, "width_cm", NUMBER, 3);
        EditText height = input(listing, "Высота, см (необязательно)", trailer, "height_cm", NUMBER, 3);
        EditText capacity = input(listing, "Грузоподъёмность, кг", trailer, "capacity_kg", NUMBER, 5);
        String[] suspension = { text(trailer, "suspension").equals("torsion") ? "torsion" : "spring" };
        TextView[] suspensionButton = new TextView[1];
        suspensionButton[0] = ui.action(listing, suspensionLabel(suspension[0]), false, () ->
            new AlertDialog.Builder(app).setTitle("Подвеска").setItems(new String[]{"Рессорная", "Торсионная"}, (d, i) -> {
                suspension[0] = i == 0 ? "spring" : "torsion";
                suspensionButton[0].setText(suspensionLabel(suspension[0]));
            }).show());

        LinearLayout media = ui.card(app.page);
        ui.title(media, "Основное фото", 19);
        app.media.preview(media, text(trailer, "photo_url"));
        String[] main = { text(trailer, "main_photo") };
        TextView mainState = ui.label(media, main[0].isEmpty() ? "Фото нужно для публикации на сайте." : "Фото добавлено");
        ui.action(media, "Выбрать основное фото", false, () -> app.media.select(false, key -> {
            main[0] = key;
            mainState.setText("Новое фото готово к сохранению");
        }));
        LinearLayout after = ui.card(app.page);
        ui.title(after, "После бронирования", 19);
        EditText instructions = input(after, "Информация для клиента (необязательно)", trailer, "instructions", PARAGRAPH, 4000);
        ui.label(after, "Дополнительные фотографии");
        List<String> photos = new ArrayList<>();
        JSONArray original = trailer.optJSONArray("extra_photos");
        if (original != null) for (int i = 0; i < original.length(); i++) photos.add(original.optString(i));
        LinearLayout photoList = ui.column();
        after.addView(photoList);
        Runnable draw = () -> drawPhotos(photoList, photos);
        draw.run();
        ui.action(after, "Добавить дополнительное фото", false, () -> {
            if (photos.size() >= 8) { app.brief("Можно добавить до восьми фото."); return; }
            app.media.select(true, key -> { photos.add(key); draw.run(); });
        });
        ui.action(app.page, existing ? "Сохранить прицеп" : "Создать черновик", true, () -> {
            try {
                String plate = value(number), location = value(address);
                int tariff = BookingRules.kopecks(value(rate));
                if (plate.isEmpty() || location.isEmpty() || tariff == 0) throw new IllegalArgumentException();
                Integer optionalHeight = value(height).isEmpty() ? null : valid(height, 1, 600);
                JSONObject body = json("action", existing ? "edit" : "create", "id", trailer.optInt("id"),
                    "number", plate, "address", location, "rate", tariff,
                    "latitude", coordinate(latitude, 90), "longitude", coordinate(longitude, 180),
                    "length_cm", valid(length, 1, 3000), "width_cm", valid(width, 1, 500), "height_cm", optionalHeight,
                    "capacity_kg", valid(capacity, 1, 10000), "suspension", suspension[0],
                    "main_photo", main[0].isEmpty() ? null : main[0], "extra_photos", new JSONArray(photos),
                    "instructions", value(instructions));
                mutate(body, app::renderTab);
            } catch (IllegalArgumentException invalid) {
                app.showError("Проверьте номер, адрес, координаты, размеры, грузоподъёмность и тариф.");
            }
        });
        if (existing && !trailer.optBoolean("active") && text(trailer, "activated_at").isEmpty() &&
            app.orders.stream().noneMatch(o -> o.optInt("trailer_id") == trailer.optInt("id") ||
                o.optInt("requested_trailer_id") == trailer.optInt("id"))) {
            ui.action(app.page, "Удалить прицеп", false, () -> app.confirm("Удалить этот прицеп?", "Удалить",
                () -> mutate(json("action", "delete", "id", trailer.optInt("id")), app::renderTab)));
        }
    }

    private void drawPhotos(LinearLayout list, List<String> photos) {
        list.removeAllViews();
        for (int i = 0; i < photos.size(); i++) {
            int index = i;
            LinearLayout row = ui.row();
            list.addView(row);
            row.addView(ui.text("Фото " + (i + 1), 14, ui.ink, false), ui.weight());
            ui.chipInto(row, "Убрать", false, () -> {
                photos.remove(index);
                drawPhotos(list, photos);
            });
        }
    }

    private void mutate(JSONObject body, Runnable done) {
        app.run(() -> {
            app.api.staff("/staff/fleet", body, null);
            return StaffApi.items((JSONArray) app.api.staff("/staff/fleet", null, null));
        }, fleet -> {
            app.fleet = fleet;
            app.brief("Сохранено");
            done.run();
        });
    }

    void profile() {
        ui.hero(app.page, "Профиль", app.api.isSuperAdmin() ? "Супер-админ" :
            app.api.isAdmin() ? "Администратор" : "Менеджер");
        LinearLayout account = ui.card(app.page);
        if (app.api.isSuperAdmin()) ui.action(account, "Пользователи", true, () -> new UserScreens(app).open());
        ui.action(account, "Выйти", false, () -> app.logout());
        LinearLayout version = ui.card(app.page);
        ui.label(version, "Версия " + BuildConfig.VERSION_NAME);
        ui.action(version, "Проверить обновления", false, updates::check);
        LinearLayout notification = ui.card(app.page);
        ui.title(notification, "Уведомления", 20);
        ui.label(notification, "Включение Push-уведомлений о новых заказах");
        ui.action(notification, "Настройки уведомлений", false, () -> app.push.settings());
        if (!app.api.isAdmin()) return;
        LinearLayout settings = ui.card(app.page);
        ui.title(settings, "Шаблон сообщения клиенту", 19);
        if (template == null) {
            ui.action(settings, "Загрузить шаблон", true, () ->
                app.run(() -> (JSONObject) app.api.staff("/staff/settings", null, null),
                    data -> {
                        if (data.isNull("booking_message_template")) {
                            String greeting = text(data, "message").trim();
                            template = (greeting.isEmpty() ? "" : greeting + "\n") + BookingMedia.DEFAULT_TEMPLATE;
                        } else template = text(data, "booking_message_template");
                        app.renderTab();
                    }));
            return;
        }
        ui.label(settings, "Подстановки: {number} — номер прицепа, {dates} — даты аренды, {total} — стоимость, " +
            "{address} — адрес, {instructions} — инструкции. Любую подстановку можно удалить или переместить.");
        EditText common = ui.field(settings, "Текст сообщения", template, PARAGRAPH, 5000);
        ui.action(settings, "Сохранить шаблон", true, () -> {
            String message = common.getText().toString();
            app.run(() -> app.api.staff("/staff/settings", json("booking_message_template", message), null), saved -> {
                template = message;
                app.brief("Шаблон сохранён");
            });
        });
    }

    void clearPrivateData() { template = null; }

    void resumeUpdate() { updates.resume(); }

    private EditText input(LinearLayout parent, String title, JSONObject source, String key, int type, int limit) {
        return ui.field(parent, title, text(source, key), type, limit);
    }

    private static String value(EditText input) { return input.getText().toString().trim(); }

    private static int valid(EditText input, int min, int max) {
        int value = Integer.parseInt(value(input));
        if (value < min || value > max) throw new IllegalArgumentException();
        return value;
    }

    private static double coordinate(EditText input, int max) {
        double value = Double.parseDouble(value(input).replace(',', '.'));
        if (!Double.isFinite(value) || Math.abs(value) > max) throw new IllegalArgumentException();
        return value;
    }

    private static String suspensionLabel(String value) {
        return value.equals("torsion") ? "Подвеска · Торсионная" : "Подвеска · Рессорная";
    }
}
