package ru.pricepi.staff;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

final class PickupMap {
    private static final Point TVER = new Point(56.859, 35.918);

    record Point(double latitude, double longitude) {
        boolean valid() { return Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180; }
    }

    @SuppressLint("SetJavaScriptEnabled") // Runs only the bundled picker against an allowlisted tile host.
    static void open(MainActivity app, Point previous, Consumer<Point> chosen) {
        Point initial = previous != null && previous.valid() ? previous : TVER;
        String html;
        try {
            html = new String(StaffApi.read(app.getAssets().open("pickup-map.html"), 40_000), StandardCharsets.UTF_8)
                .replace("__LAT__", Double.toString(initial.latitude()))
                .replace("__LON__", Double.toString(initial.longitude()))
                .replace("__ZOOM__", previous == null ? "13" : "16");
        } catch (java.io.IOException unavailable) {
            app.brief("Не удалось открыть карту.");
            return;
        }
        WebView map = new WebView(app);
        var settings = map.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setUserAgentString("PricepiStaff/" + BuildConfig.VERSION_NAME
            + " (https://pricepi-web-cle7qssj.website.yandexcloud.net/)");
        map.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!"https://appassets.androidplatform.net/tver-map.json".equals(request.getUrl().toString())) return null;
                try {
                    return new WebResourceResponse("application/json", "utf-8", app.getAssets().open("tver-map.json"));
                } catch (java.io.IOException unavailable) {
                    return new WebResourceResponse("application/json", "utf-8", null);
                }
            }
        });

        var layout = app.ui.column();
        var hint = app.ui.label(layout, "Коснитесь места на карте или передвиньте карту под метку.");
        hint.setPadding(app.ui.dp(16), 0, app.ui.dp(16), 0);
        layout.addView(map, new android.widget.LinearLayout.LayoutParams(-1,
            Math.min(app.ui.dp(430), app.getResources().getDisplayMetrics().heightPixels / 2)));
        AlertDialog dialog = new AlertDialog.Builder(app).setTitle("Точка выдачи")
            .setView(layout).setNegativeButton("Отменить", null).setPositiveButton("Выбрать точку", null).create();
        dialog.setOnDismissListener(d -> {
            layout.removeView(map);
            map.destroy();
        });
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setOnClickListener(v -> {
            save.setEnabled(false);
            map.evaluateJavascript("selectedPoint()", result -> {
                if (!dialog.isShowing()) return;
                try {
                    JSONArray coordinates = new JSONArray(result);
                    Point point = new Point(coordinates.getDouble(0), coordinates.getDouble(1));
                    if (point.valid()) {
                        chosen.accept(point);
                        dialog.dismiss();
                        return;
                    }
                } catch (JSONException unavailable) {
                    // The page may still be loading.
                }
                save.setEnabled(true);
                app.brief("Для этой области карта ещё не загрузилась.");
            });
        });
        map.loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "UTF-8", null);
    }
}
