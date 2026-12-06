package ru.pricepi.staff;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;

import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

public final class BookingPush extends FirebaseMessagingService {
    private static final String CHANNEL = "site-orders";
    private static final String PREFS = "booking-push";
    private static final int REGISTER_DEVICE = 1700;
    private static final int ORDERS_NOTICE = 1701;
    private static final String NOTICE_ORDER = "ru.pricepi.staff.notice_order";

    @Override public void onNewToken(String token) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("token", token).apply();
        scheduleRegistration(this);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        StaffApi api = StaffApi.shared(this);
        if (!api.hasSession() ||
            getSharedPreferences(PREFS, MODE_PRIVATE).getString("registered", "").isEmpty()) return;
        String id = message.getData().get("order_id");
        if (id == null || !id.matches("[0-9a-fA-F-]{36}")) return;
        if (!canNotify(this)) return;
        synchronized (api) {
            try {
                var orders = StaffApi.items((JSONArray) api.staff("/staff/orders", null, null));
                syncOrders(this, orders, id);
            } catch (Exception failure) {
                NotificationManager manager = channel(this);
                if (!api.hasSession()) {
                    manager.cancelAll();
                    return;
                }
                int lastCount = 1;
                for (var active : manager.getActiveNotifications()) {
                    if (active.getId() == ORDERS_NOTICE) lastCount = active.getNotification().number;
                }
                showOrders(this, manager, lastCount, id, true);
            }
        }
    }

    static int pendingCount(List<JSONObject> orders) {
        return (int) orders.stream().filter(BookingPush::isPending).count();
    }

    private static boolean isPending(JSONObject order) {
        return "pending".equals(order.optString("status"));
    }

    private static boolean canNotify(Context context) {
        return Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED;
    }

    static void syncOrders(Context context, List<JSONObject> orders, String incomingId) {
        if (!BuildConfig.PUSH_CONFIGURED || !canNotify(context)) return;
        List<JSONObject> eligible = orders.stream().filter(order -> order.optBoolean("notify", true))
            .collect(java.util.stream.Collectors.toList());
        NotificationManager manager = channel(context);
        int count = pendingCount(eligible);
        String firstId = "";
        boolean alert = false;
        for (JSONObject order : eligible) {
            if (!isPending(order)) continue;
            String id = order.optString("id");
            if (firstId.isEmpty()) firstId = id;
            if (id.equals(incomingId)) alert = true;
        }
        var activeNotices = manager.getActiveNotifications();
        for (var active : activeNotices) {
            // Replace old per-order notifications after upgrading.
            if (CHANNEL.equals(active.getNotification().getChannelId()) && active.getTag() != null) {
                manager.cancel(active.getTag(), active.getId());
            }
        }
        if (count == 0) {
            manager.cancel(ORDERS_NOTICE);
            return;
        }
        if (!alert) {
            for (var active : activeNotices) {
                if (active.getId() != ORDERS_NOTICE || active.getNotification().number != count) continue;
                String shownId = active.getNotification().extras.getString(NOTICE_ORDER, "");
                if (eligible.stream().anyMatch(order -> isPending(order) && shownId.equals(order.optString("id")))) return;
            }
        }
        showOrders(context, manager, count, alert ? incomingId : firstId, alert);
    }

    private static void showOrders(Context context, NotificationManager manager, int count, String id, boolean alert) {
        Intent open = new Intent(context, MainActivity.class).putExtra("order_id", id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent click = PendingIntent.getActivity(context, ORDERS_NOTICE, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        var extras = new android.os.Bundle();
        extras.putString(NOTICE_ORDER, id);
        var notice = new NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.trailer_status)
            .setContentTitle(alert ? "Новая заявка" : "Ожидающие заявки")
            .setContentText("Ожидают подтверждения: " + count)
            .setContentIntent(click).setNumber(count).setSilent(!alert).setExtras(extras)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build();
        manager.notify(ORDERS_NOTICE, notice);
    }

    private static NotificationManager channel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Новые заявки на аренду",
            NotificationManager.IMPORTANCE_HIGH));
        return manager;
    }

    private static void scheduleRegistration(Context context) {
        JobInfo job = new JobInfo.Builder(REGISTER_DEVICE, new ComponentName(context, Registration.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build();
        context.getSystemService(JobScheduler.class).schedule(job);
    }

    public static final class Registration extends JobService {
        private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private volatile JobParameters active;

        @Override public boolean onStartJob(JobParameters parameters) {
            active = parameters;
            worker.execute(() -> {
                boolean retry = register();
                getMainExecutorCompat().post(() -> {
                    if (active == parameters) {
                        active = null;
                        jobFinished(parameters, retry);
                    }
                });
            });
            return true;
        }

        @Override public boolean onStopJob(JobParameters parameters) {
            if (active == parameters) active = null;
            return true;
        }

        @Override public void onDestroy() {
            active = null;
            worker.shutdownNow();
            super.onDestroy();
        }

        private boolean register() {
            StaffApi api = StaffApi.shared(this);
            synchronized (api) {
                if (!api.hasSession()) return false;
                var prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
                String token = prefs.getString("token", "");
                String previous = prefs.getString("registered", "");
                if (token.isEmpty()) return false;
                try {
                    api.staff("/staff/devices", StaffApi.json("token", token, "action", "register",
                        "previous_token", previous.isEmpty() ? null : previous), null);
                    prefs.edit().putString("registered", token).putLong("lastRegister", System.currentTimeMillis()).apply();
                    return false;
                } catch (StaffApi.Error error) {
                    if (!api.hasSession()) prefs.edit().remove("registered").remove("lastRegister").apply();
                    return error.status == 429 || error.status >= 500;
                } catch (Exception failure) {
                    return true;
                }
            }
        }

        private android.os.Handler getMainExecutorCompat() {
            return new android.os.Handler(getMainLooper());
        }
    }

    static final class Client {
        private final MainActivity app;
        private final android.content.SharedPreferences prefs;

        Client(MainActivity app) {
            this.app = app;
            prefs = app.getSharedPreferences(PREFS, MODE_PRIVATE);
        }

        boolean configured() {
            return BuildConfig.PUSH_CONFIGURED;
        }

        void prepare() {
            if (!configured()) return;
            channel(app);
            if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("permissionRequested", false) &&
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                prefs.edit().putBoolean("permissionRequested", true).apply();
                app.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 105);
            }
            FirebaseMessaging.getInstance().getToken().addOnSuccessListener(app, value -> {
                if (!app.api.hasSession()) return;
                prefs.edit().putString("token", value).apply();
                if (!value.equals(prefs.getString("registered", "")) ||
                    System.currentTimeMillis() - prefs.getLong("lastRegister", 0) > 86_400_000L) scheduleRegistration(app);
            });
        }

        String token() { return prefs.getString("registered", prefs.getString("token", "")); }

        void signedOut() {
            app.getSystemService(JobScheduler.class).cancel(REGISTER_DEVICE);
            prefs.edit().remove("registered").remove("lastRegister").apply();
            app.getSystemService(NotificationManager.class).cancelAll();
        }

        void settings() {
            app.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.getPackageName()));
        }
    }
}
