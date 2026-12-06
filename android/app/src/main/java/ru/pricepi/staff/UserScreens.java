package ru.pricepi.staff;

import android.app.AlertDialog;
import android.text.InputType;
import android.widget.EditText;
import android.widget.TextView;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class UserScreens {
    private static final String PATH = "/staff/users";
    private static final String[] ROLES = {"manager", "admin", "super_admin"};
    private static final String[] LABELS = {"Менеджер", "Администратор", "Супер-админ"};
    private final MainActivity app;
    private final Ui ui;
    private List<JSONObject> accounts = List.of();

    UserScreens(MainActivity app) { this.app = app; ui = app.ui; }

    void open() {
        app.run(() -> StaffApi.items((JSONArray) app.api.staff(PATH, null, null)), result -> {
            accounts = result;
            list();
        });
    }

    private void list() {
        app.screen("Пользователи", app::renderTab, null);
        ui.action(app.page, "Добавить пользователя", true, () -> edit(new JSONObject()));
        if (!accounts.isEmpty()) ui.space(app.page, 10);
        for (JSONObject account : accounts) {
            var card = ui.card(app.page);
            String phone = text(account, "phone");
            String name = text(account, "name");
            ui.title(card, accountTitle(account), 19);
            if (!name.isEmpty() && !phone.isEmpty()) ui.label(card, phone);
            ui.label(card, LABELS[roleIndex(text(account, "role"))] + (account.optBoolean("self") ? " · Вы" : ""));
            if ("manager".equals(text(account, "role"))) ui.label(card, adminTitle(text(account, "admin_id")));
            ui.action(card, "Редактировать", false, () -> edit(account));
        }
    }

    private void edit(JSONObject account) {
        boolean existing = account.has("id");
        boolean self = account.optBoolean("self");
        String oldPhone = text(account, "phone");
        String oldName = text(account, "name");
        String oldRole = text(account, "role");
        app.screen(existing ? "Редактирование пользователя" : "Новый пользователь", this::list, null);
        app.editing = true;
        var card = ui.card(app.page);
        EditText name = ui.nameField(card, "Имя (необязательно)", oldName);
        EditText phone = LoginFields.phone(ui, card, "Телефон", oldPhone);
        EditText password = ui.field(card, existing ? "Новый пароль (необязательно)" : "Пароль (от 8 символов)",
            "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 256);
        password.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO);
        int[] role = {roleIndex(oldRole)};
        String oldAdmin = text(account, "admin_id");
        String[] admin = {oldAdmin};
        List<JSONObject> supervisors = accounts.stream()
            .filter(candidate -> !text(candidate, "id").equals(text(account, "id")) && roleIndex(text(candidate, "role")) > 0)
            .collect(java.util.stream.Collectors.toList());
        TextView[] adminButton = new TextView[1];
        if (self) ui.label(card, LABELS[role[0]]);
        else {
            TextView[] roleButton = new TextView[1];
            roleButton[0] = ui.action(card, LABELS[role[0]], false, () ->
                new AlertDialog.Builder(app).setTitle("Роль").setSingleChoiceItems(LABELS, role[0], (dialog, index) -> {
                    role[0] = index;
                    roleButton[0].setText(LABELS[index]);
                    adminButton[0].setVisibility(index == 0 ? View.VISIBLE : View.GONE);
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show());
            adminButton[0] = ui.action(card, adminTitle(admin[0]), false, () -> {
                String[] choices = supervisors.stream().map(UserScreens::accountLabel).toArray(String[]::new);
                new AlertDialog.Builder(app).setTitle("Администратор менеджера").setItems(choices, (d, index) -> {
                    admin[0] = text(supervisors.get(index), "id");
                    adminButton[0].setText(adminTitle(admin[0]));
                }).setNegativeButton("Отмена", null).show();
            });
            adminButton[0].setVisibility(role[0] == 0 ? View.VISIBLE : View.GONE);
        }
        ui.action(card, existing ? "Сохранить" : "Создать пользователя", true, () -> {
            String nextName = name.getText().toString().trim();
            String number = LoginFields.phoneValue(phone, oldPhone);
            String secret = password.getText().toString();
            if ((!existing || !number.equals(oldPhone)) && !LoginFields.isRussianPhone(number)) {
                app.showError("Введите российский номер телефона.");
                return;
            }
            if ((!existing || !secret.isEmpty()) && secret.length() < 8) {
                app.showError("Пароль должен содержать минимум 8 символов.");
                return;
            }
            if (!self && role[0] == 0 && admin[0].isEmpty()) {
                app.showError("Выберите администратора для менеджера.");
                return;
            }
            JSONObject body = json("action", existing ? "edit" : "create");
            try {
                if (existing) body.put("id", text(account, "id"));
                if (!nextName.equals(oldName)) body.put("name", nextName);
                if (!existing || !number.equals(oldPhone)) body.put("phone", number);
                if (!secret.isEmpty()) body.put("password", secret);
                if (!self && !ROLES[role[0]].equals(oldRole)) body.put("role", ROLES[role[0]]);
                if (!self && role[0] == 0 && !admin[0].equals(oldAdmin)) body.put("admin_id", admin[0]);
            } catch (JSONException error) {
                throw new IllegalStateException(error);
            }
            app.hideKeyboard(password);
            save(body, existing ? "Изменения сохранены" : "Пользователь создан");
        });
        if (existing && !self) {
            ui.action(card, "Удалить пользователя", false, () ->
                app.confirm("Удалить пользователя и закрыть ему доступ?", "Удалить",
                    () -> save(json("action", "delete", "id", text(account, "id")), "Пользователь удалён")));
        }
    }

    private String adminTitle(String id) {
        return accounts.stream().filter(account -> id.equals(text(account, "id")))
            .map(account -> "Администратор · " + accountLabel(account)).findFirst().orElse("Выбрать администратора");
    }

    private static String accountTitle(JSONObject account) {
        String name = text(account, "name");
        String phone = text(account, "phone");
        if (!name.isEmpty()) return name;
        return phone.isEmpty() ? "Сотрудник" : phone;
    }

    private static String accountLabel(JSONObject account) {
        String name = text(account, "name");
        String phone = text(account, "phone");
        return name.isEmpty() || phone.isEmpty() ? accountTitle(account) : name + " · " + phone;
    }

    private void save(JSONObject body, String message) {
        app.run(() -> app.api.staff(PATH, body, null), ignored -> {
            app.brief(message);
            app.screen("Пользователи", app::renderTab, null);
            ui.action(app.page, "Обновить список", false, this::open);
            open();
        });
    }

    private static int roleIndex(String role) {
        return switch (role) {
            case "admin" -> 1;
            case "super_admin" -> 2;
            default -> 0;
        };
    }
}
