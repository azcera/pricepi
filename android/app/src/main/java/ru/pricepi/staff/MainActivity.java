package ru.pricepi.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    interface Job<T> { T run() throws Exception; }

    StaffApi api;
    Ui ui;
    OrderScreens bookings;
    FleetScreens fleetScreens;
    RevenueScreen analytics;
    BookingMedia media;
    BookingPush.Client push;
    List<JSONObject> orders = new ArrayList<>();
    List<JSONObject> fleet = new ArrayList<>();
    String selected = "Календарь";
    String orderGroup = "pending";
    LinearLayout root;
    LinearLayout page;
    LinearLayout footer;
    private FrameLayout content;
    private SwipeRefreshLayout pullRefresh;
    private TextView ordersNav;
    private TextView ordersBadge;
    TextView errorText;
    ProgressBar progress;
    boolean busy;
    boolean detail;
    boolean editing;
    boolean loaded;
    private Runnable back;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler timer = new Handler(Looper.getMainLooper());
    private String incomingOrder = "";
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!busy) {
                if (!api.hasSession() && (detail || footer.getChildCount() > 0)) clearPrivateData();
                else if (api.hasSession() && !detail) refresh(false);
            }
            timer.postDelayed(this, 30_000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        api = StaffApi.shared(this);
        ui = new Ui(this, (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES);
        media = new BookingMedia(this);
        push = new BookingPush.Client(this);
        bookings = new OrderScreens(this);
        fleetScreens = new FleetScreens(this);
        analytics = new RevenueScreen(this);
        rememberIntent(getIntent());
        if (api.hasSession()) {
            renderTab();
            refresh(true);
        } else {
            media.clearPrivateData();
            login();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        timer.postDelayed(tick, 30_000);
        if (api.hasSession()) push.prepare();
        else if (!busy && (detail || footer.getChildCount() > 0)) clearPrivateData();
    }

    @Override protected void onStop() {
        timer.removeCallbacks(tick);
        super.onStop();
    }

    @Override protected void onDestroy() {
        timer.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        media.close();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        rememberIntent(intent);
        openIncoming();
    }

    private void rememberIntent(Intent intent) {
        String id = intent.getStringExtra("order_id");
        if (id != null && id.matches("[0-9a-fA-F-]{36}")) incomingOrder = id;
    }

    private void openIncoming() {
        if (!incomingOrder.isEmpty() && api.hasSession() && !busy) {
            String id = incomingOrder;
            incomingOrder = "";
            Runnable action = () -> {
                orderGroup = "pending";
                selectTab("Заказы");
                bookings.open(id);
            };
            if (editing) confirm("Открыть заявку и закрыть текущую форму?", "Открыть заявку", action);
            else action.run();
        }
    }

    void selectTab(String tab) {
        if (busy) return;
        if (!tab.equals("Календарь")) bookings.clearCalendarSelection();
        selected = tab;
        renderTab();
        if (tab.equals("Профиль")) run(api::refreshRole, changed -> {
            if (changed) renderTab();
        }, false);
    }

    void renderTab() {
        screen("", null, null);
        switch (selected) {
            case "Календарь" -> bookings.calendar();
            case "Заказы" -> bookings.orders();
            case "Прицепы" -> fleetScreens.fleet();
            case "Аналитика" -> analytics.show();
            case "Профиль" -> fleetScreens.profile();
        }
    }

    void refresh(boolean visible) {
        run(() -> {
            List<JSONObject> nextOrders = fetchOrders();
            List<JSONObject> nextFleet = StaffApi.items((JSONArray) api.staff("/staff/fleet", null, null));
            return java.util.Arrays.asList(nextOrders, nextFleet);
        }, data -> {
            boolean ordersChanged = !loaded || !orders.toString().equals(data.get(0).toString());
            boolean fleetChanged = !loaded || !fleet.toString().equals(data.get(1).toString());
            orders = data.get(0);
            fleet = data.get(1);
            loaded = true;
            updateOrdersBadge();
            if (!detail) {
                if (visible || selected.equals("Прицепы") && fleetChanged) renderTab();
                else if (selected.equals("Календарь") && (ordersChanged || fleetChanged)) bookings.refreshCalendar();
                else if (selected.equals("Заказы") && ordersChanged) bookings.refreshOrderList();
            }
            openIncoming();
        }, visible);
    }

    List<JSONObject> fetchOrders() throws Exception {
        synchronized (api) {
            List<JSONObject> result = StaffApi.items((JSONArray) api.staff("/staff/orders", null, null));
            BookingPush.syncOrders(this, result, "");
            return result;
        }
    }

    void login() {
        screen("", null, null);
        footer.setVisibility(View.GONE);
        int padding = ui.dp(16);
        page.setPadding(padding, padding, padding, padding);
        page.setGravity(Gravity.CENTER);
        LinearLayout card = ui.card(page);
        card.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.brand_icon);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoLayout = new LinearLayout.LayoutParams(ui.dp(72), ui.dp(72));
        logoLayout.gravity = Gravity.CENTER_HORIZONTAL;
        logoLayout.bottomMargin = ui.dp(12);
        card.addView(logo, logoLayout);
        ui.title(card, "Вход", 24).setGravity(Gravity.CENTER_HORIZONTAL);
        EditText phone = LoginFields.phone(ui, card, "Телефон", "");
        EditText password = LoginFields.password(ui, card);
        ui.action(card, "Войти", true, () -> {
            String number = LoginFields.phoneValue(phone, "");
            if (!LoginFields.isRussianPhone(number)) {
                showError("Введите российский номер телефона.");
                return;
            }
            if (password.length() == 0) {
                showError("Введите пароль.");
                return;
            }
            String secret = password.getText().toString();
            hideKeyboard(password);
            run(() -> { api.login(number, secret); return true; }, ignored -> {
                selected = "Календарь";
                renderTab();
                refresh(true);
                push.prepare();
            });
        });
    }

    void screen(String title, Runnable previous, Runnable onEdit) {
        detail = previous != null;
        editing = false;
        back = previous;
        root = ui.column();
        root.setBackgroundColor(ui.page);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var padding = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                | WindowInsetsCompat.Type.ime());
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        setContentView(root);
        ViewCompat.requestApplyInsets(root);
        var controller = WindowCompat.getInsetsController(getWindow(), root);
        controller.setAppearanceLightStatusBars(!ui.dark);
        controller.setAppearanceLightNavigationBars(!ui.dark);
        if (!title.isEmpty()) {
            LinearLayout header = ui.row();
            header.setPadding(ui.dp(8), 0, ui.dp(8), 0);
            header.setBackgroundColor(ui.surface);
            root.addView(header);
            if (previous != null) {
                header.addView(ui.toolbarIcon(R.drawable.ic_back, "Назад", previous),
                    new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
            }
            TextView heading = ui.text(title, 21, ui.ink, true);
            heading.setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12));
            header.addView(heading, ui.weight());
            if (onEdit != null) header.addView(ui.toolbarIcon(R.drawable.ic_edit, "Редактировать", onEdit),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        }
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(4)));
        errorText = ui.text("", 14, ui.red, true);
        errorText.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        errorText.setVisibility(View.GONE);
        root.addView(errorText);
        var scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        pullRefresh = new SwipeRefreshLayout(this);
        pullRefresh.setColorSchemeColors(ui.green);
        pullRefresh.setProgressBackgroundColorSchemeColor(ui.surface);
        pullRefresh.setEnabled(false);
        pullRefresh.addView(scroll);
        content.addView(pullRefresh, new FrameLayout.LayoutParams(-1, -1));
        page = ui.column();
        page.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(20));
        page.setFocusableInTouchMode(true);
        scroll.addView(page);
        footer = ui.row();
        ordersNav = null;
        ordersBadge = null;
        footer.setBackgroundColor(ui.surface);
        root.addView(footer);
        if (!detail && api.hasSession()) {
            String[] tabs = {"Календарь", "Заказы", "Прицепы", "Аналитика", "Профиль"};
            int[] icons = {R.drawable.ic_calendar, R.drawable.ic_orders, R.drawable.ic_fleet,
                R.drawable.ic_analytics, R.drawable.ic_profile};
            for (int i = 0; i < tabs.length; i++) {
                String tab = tabs[i];
                TextView nav = ui.nav(icons[i], tab, selected.equals(tab));
                if (tab.equals("Заказы")) {
                    FrameLayout slot = new FrameLayout(this);
                    footer.addView(slot, ui.weight());
                    slot.addView(nav, new FrameLayout.LayoutParams(-1, -2));
                    ordersNav = nav;
                    ordersBadge = ui.text("", 11, ui.white, true);
                    ordersBadge.setGravity(Gravity.CENTER);
                    ordersBadge.setMinWidth(ui.dp(18));
                    ordersBadge.setMinHeight(ui.dp(18));
                    ordersBadge.setPadding(ui.dp(4), 0, ui.dp(4), 0);
                    ordersBadge.setBackground(ui.shape(0xFFB3261E, 0, 10));
                    ordersBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    var badgePosition = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                    badgePosition.topMargin = ui.dp(3);
                    ordersBadge.setTranslationX(ui.dp(15));
                    slot.addView(ordersBadge, badgePosition);
                    updateOrdersBadge();
                } else footer.addView(nav, ui.weight());
                nav.setOnClickListener(v -> selectTab(tab));
            }
        } else footer.setVisibility(View.GONE);
    }

    void updateOrdersBadge() {
        if (ordersBadge == null) return;
        int count = BookingPush.pendingCount(orders);
        ordersBadge.setText(String.format(Ui.RU, "%d", count));
        ordersBadge.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        ordersNav.setContentDescription(count == 0 ? "Заказы" : "Заказы, ожидающих заявок: " + count);
    }

    void homeHeader(String title, String subtitle, String action, Runnable onAction) {
        ui.hero(page, title, subtitle);
        pullRefresh.setEnabled(true);
        pullRefresh.setOnRefreshListener(() -> {
            if (busy) pullRefresh.setRefreshing(false);
            else refresh(true);
        });
        if (action != null) addButton(action, onAction);
    }

    void addButton(String action, Runnable onAction) {
        var create = ui.iconButton(R.drawable.ic_add, action, 22, true, () -> {
            if (!busy) onAction.run();
        });
        create.setElevation(ui.dp(3));
        var position = new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48),
            android.view.Gravity.BOTTOM | android.view.Gravity.END);
        position.setMarginEnd(ui.dp(16));
        position.bottomMargin = ui.dp(16);
        content.addView(create, position);
        page.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(80));
    }

    void overlayAboveMenu(View action) {
        action.setElevation(ui.dp(6));
        var position = new FrameLayout.LayoutParams(-2, -2,
            android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        position.bottomMargin = ui.dp(16);
        content.addView(action, position);
        page.setPadding(page.getPaddingLeft(), page.getPaddingTop(), page.getPaddingRight(), ui.dp(68));
    }

    void showError(String message) {
        errorText.setText(message);
        errorText.setVisibility(View.VISIBLE);
    }

    <T> void run(Job<T> work, Consumer<T> done) { run(work, done, true); }

    <T> void run(Job<T> work, Consumer<T> done, boolean visible) {
        if (busy) return;
        busy = true;
        if (visible) {
            if (!pullRefresh.isRefreshing()) progress.setVisibility(View.VISIBLE);
            errorText.setVisibility(View.GONE);
        }
        worker.execute(() -> {
            try {
                T result = work.run();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    progress.setVisibility(View.GONE);
                    pullRefresh.setRefreshing(false);
                    done.accept(result);
                    openIncoming();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    progress.setVisibility(View.GONE);
                    pullRefresh.setRefreshing(false);
                    boolean rejectedLogin = !api.hasSession() && !detail && footer.getChildCount() == 0
                        && failure instanceof StaffApi.Error error && error.status == 401;
                    if (!api.hasSession() && failure instanceof StaffApi.Error e && e.status == 401 && !rejectedLogin) {
                        clearPrivateData();
                    }
                    if (visible) showError(rejectedLogin ? "Неверный телефон или пароль." : errorMessage(failure));
                    openIncoming();
                });
            }
        });
    }

    void logout() {
        confirm("Выйти из аккаунта?", "Выйти", () -> run(() -> {
            try { api.logout(push.token()); } catch (Exception ignored) {}
            return true;
        }, ignored -> {
            clearPrivateData();
        }));
    }

    private void clearPrivateData() {
        orders = new ArrayList<>();
        fleet = new ArrayList<>();
        loaded = false;
        push.signedOut();
        fleetScreens.clearPrivateData();
        media.clearPrivateData();
        analytics.clear();
        bookings.clearPrivateData();
        login();
    }

    JSONObject trailer(int id) {
        for (JSONObject item : fleet) if (item.optInt("id") == id) return item;
        return new JSONObject();
    }

    void confirm(String message, String label, Runnable action) {
        new AlertDialog.Builder(this).setMessage(message).setNegativeButton("Отмена", null)
            .setPositiveButton(label, (d, w) -> action.run()).show();
    }

    void hideKeyboard(View input) {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    void brief(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    static String errorMessage(Exception failure) {
        String code = failure.getMessage() == null ? "" : failure.getMessage();
        return switch (code) {
            case "invalid_input", "invalid_json" -> "Проверьте заполнение полей.";
            case "invalid_credentials", "invalid_grant" -> "Неверный телефон или пароль.";
            case "invalid_session" -> "Срок входа истёк. Войдите снова.";
            case "staff_access_revoked" -> "Служебный доступ отозван.";
            case "forbidden" -> "У вашей роли нет доступа к этой операции.";
            case "own_account" -> "Свою роль нельзя изменить. Свою учётную запись нельзя удалить.";
            case "duplicate" -> "Учётная запись с таким телефоном уже существует.";
            case "not_found" -> "Запись не найдена. Обновите список.";
            case "rate_limited" -> "Слишком много попыток. Попробуйте позже.";
            case "dates_busy", "orders_no_overlap" -> "Прицеп уже занят в выбранные даты.";
            case "invalid_dates" -> "Сервер отклонил даты. Проверьте период бронирования.";
            case "invalid_rate" -> "Проверьте цену за сутки.";
            case "stale_order" -> "Бронь изменилась. Откройте её заново.";
            case "paid_amount_locked" -> "Снимите отметку оплаты перед изменением суммы.";
            case "inactive_trailer" -> "Прицеп сейчас не в обращении.";
            case "photo_required" -> "Добавьте основное фото перед публикацией.";
            case "trailer_has_history" -> "У прицепа есть история. Его можно убрать из обращения.";
            case "trailer_still_issued" -> "Сначала отметьте возврат предыдущего прицепа.";
            case "invalid_state" -> "Статус изменился. Откройте бронь заново.";
            case "missing_server" -> "Укажите адрес API при сборке приложения.";
            case "file_too_large" -> "Фотография слишком большая.";
            case "invalid_image" -> "Не удалось открыть выбранное изображение.";
            case "update_check_failed" -> "GitHub недоступен или версия опубликована неверно.";
            case "update_asset_missing" -> "В релизе отсутствует APK с контрольной суммой.";
            case "update_download_failed" -> "Не удалось скачать обновление с GitHub.";
            case "update_digest_failed" -> "Скачанный APK повреждён. Повторите проверку обновлений.";
            default -> failure instanceof StaffApi.Error error && error.status == 401
                ? "Неверный телефон или пароль." : "Не удалось выполнить запрос. Повторите попытку.";
        };
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (back != null) back.run();
        else if (api.hasSession() && !selected.equals("Календарь")) selectTab("Календарь");
        else super.onBackPressed();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == AppUpdates.ALLOW_INSTALL) fleetScreens.resumeUpdate();
        if (requestCode == BookingMedia.CHOOSE_IMAGE) media.picked(resultCode == RESULT_OK && data != null ? data.getData() : null);
        if (requestCode == BookingMedia.CHOOSE_ATTACHMENTS) media.pickedAttachments(resultCode == RESULT_OK ? data : null);
    }
}
