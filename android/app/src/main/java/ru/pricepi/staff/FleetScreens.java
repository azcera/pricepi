package ru.pricepi.staff;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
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

    @SuppressLint("ClickableViewAccessibility") // Each photo is also reachable via its indicator.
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
        int[] index = {0};
        View[] dots = new View[total];
        Runnable show = () -> {
            panel.removeAllViews();
            int photo = index[0] - firstExtra;
            if (photo < 0) app.media.preview(panel, main);
            else app.media.preview(panel, extraPhoto(trailer, extra.optString(photo), photo), true);
            for (int i = 0; i < total; i++) {
                dots[i].setBackground(ui.shape(i == index[0] ? ui.green : ui.muted, 0, 4));
                navigation.getChildAt(i).setSelected(i == index[0]);
            }
        };
        for (int i = 0; i < total; i++) {
            int position = i;
            FrameLayout target = new FrameLayout(app);
            target.setFocusable(true);
            target.setContentDescription(app.getString(R.string.trailer_photo_position, i + 1, total));
            target.setOnClickListener(v -> { index[0] = position; show.run(); });
            navigation.addView(target, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(44)));
            dots[i] = new View(app);
            target.addView(dots[i], new FrameLayout.LayoutParams(ui.dp(8), ui.dp(8), Gravity.CENTER));
        }
        if (total == 1) navigation.setVisibility(View.GONE);
        float[] start = {0f, 0f};
        panel.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start[0] = event.getX();
                start[1] = event.getY();
            }
            float distance = event.getX() - start[0];
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(distance) > ui.dp(12)
                && Math.abs(distance) > Math.abs(event.getY() - start[1])) {
                view.getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                if (distance > ui.dp(32) && index[0] > 0) navigation.getChildAt(index[0] - 1).performClick();
                else if (distance < -ui.dp(32) && index[0] < total - 1) navigation.getChildAt(index[0] + 1).performClick();
            }
            return true;
        });
        show.run();
    }

    private BookingMedia.Photo extraPhoto(JSONObject trailer, String key, int position) {
        return BookingMedia.Photo.remote("private:" + key, () -> {
            Object result = app.api.staff("/staff/fleet?id=" + trailer.optInt("id") + "&photo=" + position, null, null);
            String url = text((JSONObject) result, "photo_url");
            if (!key.equals(Uri.parse(url).getLastPathSegment())) throw new java.io.IOException("invalid_image");
            return url;
        });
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
        PickupMap.Point[] locationPoint = { existing
            ? new PickupMap.Point(trailer.optDouble("latitude"), trailer.optDouble("longitude")) : null };
        TextView[] mapButton = new TextView[1];
        mapButton[0] = ui.action(listing, existing ? "Изменить точку на карте" : "Выбрать точку на карте", false,
            () -> PickupMap.open(app, locationPoint[0], point -> {
                locationPoint[0] = point;
                mapButton[0].setText("Точка выбрана · изменить");
            }));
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
        LinearLayout mainPreview = ui.column();
        media.addView(mainPreview);
        app.media.preview(mainPreview, text(trailer, "photo_url"));
        String[] main = { text(trailer, "main_photo") };
        TextView mainState = ui.label(media, main[0].isEmpty() ? "Фото нужно для публикации на сайте." : "Фото добавлено");
        ui.action(media, "Выбрать основное фото", false, () -> app.media.select(false, uploaded -> {
            main[0] = uploaded.key();
            mainPreview.removeAllViews();
            app.media.preview(mainPreview, BookingMedia.Photo.local(uploaded.uri()), true);
            mainState.setText("Новое фото готово к сохранению");
        }));
        LinearLayout after = ui.card(app.page);
        ui.title(after, "После бронирования", 19);
        EditText instructions = input(after, "Информация для клиента (необязательно)", trailer, "instructions", PARAGRAPH, 4000);
        ui.label(after, "Дополнительные фотографии");
        List<EditablePhoto> photos = new ArrayList<>();
        JSONArray original = trailer.optJSONArray("extra_photos");
        if (original != null) for (int i = 0; i < original.length(); i++) {
            String key = original.optString(i);
            photos.add(new EditablePhoto(key, extraPhoto(trailer, key, i)));
        }
        LinearLayout photoList = ui.column();
        after.addView(photoList);
        Runnable draw = () -> drawPhotos(photoList, photos);
        draw.run();
        ui.action(after, "Добавить дополнительное фото", false, () -> {
            if (photos.size() >= 8) { app.brief("Можно добавить до восьми фото."); return; }
            app.media.select(true, uploaded -> {
                photos.add(new EditablePhoto(uploaded.key(), BookingMedia.Photo.local(uploaded.uri())));
                draw.run();
            });
        });
        ui.action(app.page, existing ? "Сохранить прицеп" : "Создать черновик", true, () -> {
            PickupMap.Point point = locationPoint[0];
            if (point == null || !point.valid()) {
                app.showError("Выберите точку выдачи на карте.");
                return;
            }
            try {
                String plate = value(number), location = value(address);
                int tariff = BookingRules.kopecks(value(rate));
                if (plate.isEmpty() || location.isEmpty() || tariff == 0) throw new IllegalArgumentException();
                Integer optionalHeight = value(height).isEmpty() ? null : valid(height, 1, 600);
                JSONObject body = json("action", existing ? "edit" : "create", "id", trailer.optInt("id"),
                    "number", plate, "address", location, "rate", tariff,
                    "latitude", point.latitude(), "longitude", point.longitude(),
                    "length_cm", valid(length, 1, 3000), "width_cm", valid(width, 1, 500), "height_cm", optionalHeight,
                    "capacity_kg", valid(capacity, 1, 10000), "suspension", suspension[0],
                    "main_photo", main[0].isEmpty() ? null : main[0],
                    "extra_photos", new JSONArray(photos.stream().map(EditablePhoto::key).collect(java.util.stream.Collectors.toList())),
                    "instructions", value(instructions));
                mutate(body, app::renderTab);
            } catch (IllegalArgumentException invalid) {
                app.showError("Проверьте номер, адрес, размеры, грузоподъёмность и тариф.");
            }
        });
        if (existing && !trailer.optBoolean("active") && text(trailer, "activated_at").isEmpty() &&
            app.orders.stream().noneMatch(o -> o.optInt("trailer_id") == trailer.optInt("id") ||
                o.optInt("requested_trailer_id") == trailer.optInt("id"))) {
            ui.action(app.page, "Удалить прицеп", false, () -> app.confirm("Удалить этот прицеп?", "Удалить",
                () -> mutate(json("action", "delete", "id", trailer.optInt("id")), app::renderTab)));
        }
    }

    private record EditablePhoto(String key, BookingMedia.Photo photo) {}

    private void drawPhotos(LinearLayout list, List<EditablePhoto> photos) {
        list.removeAllViews();
        for (int i = 0; i < photos.size(); i++) {
            int index = i;
            LinearLayout row = ui.column();
            list.addView(row);
            app.media.preview(row, photos.get(i).photo(), true);
            ui.action(row, "Убрать фото " + (i + 1), false, () -> {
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

    private static String suspensionLabel(String value) {
        return value.equals("torsion") ? "Подвеска · Торсионная" : "Подвеска · Рессорная";
    }
}
