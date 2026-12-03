package ru.pricepi.staff;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.IntentCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

final class AppUpdates {
    static final int ALLOW_INSTALL = 107;
    private static final String REPOSITORY = "Azcera/pricepi";
    private static final String APK = "pricepi.apk";
    private static final long MAX_APK = 100L * 1024 * 1024;
    private final MainActivity app;

    AppUpdates(MainActivity app) { this.app = app; }

    void check() {
        app.run(AppUpdates::latest, release -> {
            if (release == null) {
                app.brief("Установлена последняя версия.");
            } else if (app.getPackageManager().canRequestPackageInstalls()) {
                app.run(() -> install(release), ignored -> app.brief("Обновление передано Android."));
            } else {
                app.brief("Разрешите установку обновлений для «" + app.getString(R.string.app_name) + "» и вернитесь в приложение.");
                app.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + app.getPackageName())), ALLOW_INSTALL);
            }
        });
    }

    void resume() {
        if (app.getPackageManager().canRequestPackageInstalls()) check();
    }

    private static Release latest() throws Exception {
        HttpURLConnection request = StaffApi.connect("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
        request.setRequestProperty("Accept", "application/vnd.github+json");
        request.setRequestProperty("User-Agent", "Pricepi-Android/" + BuildConfig.VERSION_NAME);
        JSONObject data;
        try {
            if (request.getResponseCode() != 200) throw new IOException("update_check_failed");
            data = new JSONObject(new String(StaffApi.read(request.getInputStream(), 256_000), StandardCharsets.UTF_8));
        } finally {
            request.disconnect();
        }
        String tag = data.optString("tag_name");
        int code = ReleaseVersion.code(tag);
        if (code <= 0) throw new IOException("update_check_failed");
        if (code <= BuildConfig.VERSION_CODE) return null;
        JSONArray assets = data.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (!APK.equals(asset.optString("name")) || !"uploaded".equals(asset.optString("state"))) continue;
            long size = asset.optLong("size");
            String digest = asset.optString("digest");
            if (size > 0 && size <= MAX_APK && digest.matches("sha256:[0-9a-f]{64}")) {
                return new Release(tag, size, digest.substring(7));
            }
        }
        throw new IOException("update_asset_missing");
    }

    private int install(Release release) throws Exception {
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        var params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.getPackageName());
        params.setSize(release.size);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            download(release, session);
            Intent result = new Intent(app, InstallResult.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent callback = PendingIntent.getBroadcast(app, id, result, flags);
            session.commit(callback.getIntentSender());
            committed = true;
            return id;
        } finally {
            if (!committed) installer.abandonSession(id);
        }
    }

    private static void download(Release release, PackageInstaller.Session session) throws Exception {
        String url = "https://github.com/" + REPOSITORY + "/releases/download/" + release.tag + "/" + APK;
        HttpURLConnection request = StaffApi.connect(url);
        try {
            if (request.getResponseCode() != 200) throw new IOException("update_download_failed");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = request.getInputStream(); var output = session.openWrite("base.apk", 0, release.size)) {
                byte[] buffer = new byte[65536];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > release.size) throw new IOException("update_digest_failed");
                    digest.update(buffer, 0, count);
                    output.write(buffer, 0, count);
                }
                StringBuilder hex = new StringBuilder(64);
                for (byte value : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
                if (total != release.size || !release.sha256.contentEquals(hex)) throw new IOException("update_digest_failed");
                session.fsync(output);
            }
        } finally {
            request.disconnect();
        }
    }

    private record Release(String tag, long size, String sha256) {}

    public static final class InstallResult extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent result) {
            int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmation = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent.class);
                if (confirmation != null) context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(context, "Android не установил обновление.", Toast.LENGTH_LONG).show();
            }
        }
    }
}
