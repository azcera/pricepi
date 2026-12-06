package ru.pricepi.staff;

import android.location.Geocoder;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class PointScreens {
    private static final String PATH = "/staff/points";
    private static final int WORDS = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private final MainActivity app;
    private final Ui ui;

    PointScreens(MainActivity app) { this.app = app; ui = app.ui; }

    void fetch(Consumer<List<JSONObject>> done) {
        app.run(this::load, done);
    }

    private List<JSONObject> load() throws Exception {
        return StaffApi.items((JSONArray) app.api.staff(PATH, null, null));
    }

    void open() { fetch(this::list); }

    private void list(List<JSONObject> points) {
        app.screen("Точки", app::renderTab, null);
        if (app.api.isAdmin()) app.addButton("Добавить точку", () -> edit(new JSONObject(), () -> list(points)));
        if (points.isEmpty()) ui.label(app.page, "Точек выдачи пока нет.");
        String group = "";
        for (JSONObject point : points) {
            String owner = text(point, "owner_id");
            if (app.api.isSuperAdmin() && !owner.equals(group)) {
                ui.title(app.page, text(point, "owner_label"), 17);
                group = owner;
            }
            LinearLayout card = ui.card(app.page);
            ui.title(card, text(point, "address"), 19);
            String details = text(point, "instructions");
            if (!details.isEmpty()) ui.label(card, details);
            if (app.api.isAdmin()) ui.action(card, "Редактировать", false, () -> edit(point, () -> list(points)));
        }
    }

    private void edit(JSONObject saved, Runnable back) {
        boolean existing = saved.has("id");
        int id = saved.optInt("id");
        app.screen(existing ? "Редактирование точки" : "Новая точка", back, null);
        app.editing = true;
        LinearLayout form = ui.card(app.page);
        PickupMap.Point[] location = {existing ? new PickupMap.Point(saved.optDouble("latitude"), saved.optDouble("longitude")) : null};
        EditText address = ui.field(form, "Адрес выдачи", text(saved, "address"), WORDS, 500);
        TextView coordinates = ui.text(coordinates(location[0]), 14, ui.muted, false);
        ui.action(form, existing ? "Изменить точку на карте" : "Выбрать точку на карте", false, () -> {
            if (app.busy) return;
            PickupMap.open(app, location[0], point -> {
                location[0] = point;
                coordinates.setText(coordinates(point));
                String previous = address.getText().toString();
                app.run(() -> findAddress(point), result -> {
                    if (!address.isAttachedToWindow() || !point.equals(location[0]) ||
                        !address.getText().toString().equals(previous)) return;
                    if (result.isEmpty()) app.brief("Адрес не найден. Введите его вручную.");
                    else address.setText(result);
                });
            });
        });
        form.addView(coordinates);
        EditText instructions = ui.field(form, "Информация для клиента", text(saved, "instructions"),
            WORDS | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 4000);
        LinearLayout media = ui.card(app.page);
        ui.title(media, "Фото точки", 19);
        LinearLayout preview = ui.column();
        media.addView(preview);
        String[] photo = {text(saved, "photo")};
        if (!photo[0].isEmpty()) {
            String key = photo[0];
            app.media.preview(preview, BookingMedia.Photo.remote("private:" + key, () -> {
                JSONObject data = (JSONObject) app.api.staff(PATH + "?id=" + id, null, null);
                String url = text(data, "photo_url");
                if (!key.equals(Uri.parse(url).getLastPathSegment())) throw new IOException("invalid_image");
                return url;
            }), true);
        }
        ui.action(media, "Выбрать фото", false, () -> app.media.select(true, text(saved, "owner_id"), uploaded -> {
            photo[0] = uploaded.key();
            preview.removeAllViews();
            app.media.preview(preview, BookingMedia.Photo.local(uploaded.uri()), true);
        }));
        ui.action(media, "Убрать фото", false, () -> {
            photo[0] = "";
            preview.removeAllViews();
        });
        ui.action(app.page, "Сохранить точку", true, () -> {
            PickupMap.Point point = location[0];
            String label = address.getText().toString().trim();
            if (point == null || !point.valid() || label.isEmpty()) {
                app.showError("Выберите точку на карте и укажите адрес.");
                return;
            }
            JSONObject body = json("id", existing ? id : null, "address", label,
                "latitude", point.latitude(), "longitude", point.longitude(),
                "instructions", instructions.getText().toString().trim(), "photo", photo[0].isEmpty() ? null : photo[0]);
            app.run(() -> {
                app.api.staff(PATH, body, null);
                return load();
            }, points -> {
                app.brief("Точка сохранена");
                list(points);
                app.refresh(false);
            });
        });
    }

    private static String coordinates(PickupMap.Point point) {
        return point == null ? "" : String.format(java.util.Locale.ROOT, "%.5f, %.5f", point.latitude(), point.longitude());
    }

    @SuppressWarnings("deprecation") // The lookup already runs on the worker and supports Android 26+.
    private String findAddress(PickupMap.Point point) {
        if (!Geocoder.isPresent()) return "";
        try {
            var matches = new Geocoder(app, Ui.RU).getFromLocation(point.latitude(), point.longitude(), 1);
            if (matches != null && !matches.isEmpty()) {
                String line = matches.get(0).getAddressLine(0);
                if (line != null && line.length() <= 500) return line;
            }
        } catch (IOException unavailable) {
            return "";
        }
        return "";
    }
}
