package ru.pricepi.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class StaffApi {
    static final class Error extends IOException {
        final int status;
        Error(int status, String code) { super(code); this.status = status; }
    }

    private static final String KEY = "pricepi-session";
    private static StaffApi shared;
    private final SharedPreferences store;
    private volatile JSONObject session;
    private String phone = "";

    static synchronized StaffApi shared(Context context) {
        if (shared == null) shared = new StaffApi(context.getApplicationContext());
        return shared;
    }

    private StaffApi(Context context) {
        store = context.getSharedPreferences("staff", Context.MODE_PRIVATE);
        String saved = store.getString("session", "");
        if (saved.isEmpty()) return;
        try {
            String[] parts = saved.split(":", 2);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            JSONObject envelope = new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8));
            session = envelope.getJSONObject("session");
            phone = envelope.getString("phone");
        } catch (Exception ignored) {
            clear();
        }
    }

    boolean hasSession() { return session != null; }
    String phone() { return phone; }
    boolean isAdmin() { return "admin".equals(role()) || isSuperAdmin(); }
    boolean isSuperAdmin() { return "super_admin".equals(role()); }
    private String role() {
        JSONObject current = session;
        return current == null ? "" : current.optString("role");
    }

    synchronized boolean refreshRole() throws Exception {
        String previous = role();
        JSONObject profile = (JSONObject) staff("/staff/profile", null, null);
        String current = profile.getString("role");
        if (!current.equals(role())) {
            JSONObject updated = new JSONObject(session.toString());
            updated.put("role", current);
            save(updated, phone);
        }
        return !current.equals(previous);
    }

    synchronized void login(String number, String password) throws Exception {
        String digits = number.replaceAll("[^0-9]", "");
        if (!number.startsWith("+") && digits.length() == 11 && digits.startsWith("8")) digits = "7" + digits.substring(1);
        if (!number.startsWith("+") && digits.length() == 10) digits = "7" + digits;
        String normalized = "+" + digits;
        JSONObject next = (JSONObject) request("/auth/login", json("phone", normalized, "password", password), null, null);
        save(next, normalized);
    }

    synchronized void logout(String token) throws Exception {
        try {
            if (session != null) {
                if (!token.isEmpty()) try {
                    staff("/staff/devices", json("token", token, "action", "remove"), null);
                } catch (Exception ignored) {}
                staff("/staff/logout", json(), null);
            }
        } finally {
            clear();
        }
    }

    synchronized Object staff(String path, JSONObject body, String operationId) throws Exception {
        if (session == null) throw new Error(401, "invalid_session");
        try {
            return request(path, body, session.getString("access_token"), operationId);
        } catch (Error error) {
            if (error.status != 401) throw error;
            if ("staff_access_revoked".equals(error.getMessage())) {
                clear();
                throw error;
            }
            JSONObject renewed;
            try {
                renewed = (JSONObject) request("/auth/refresh",
                    json("refresh_token", session.getString("refresh_token")), null, null);
            } catch (Error expired) {
                if (expired.status == 400 || expired.status == 401 || expired.status == 403) {
                    clear();
                    throw new Error(401, "staff_access_revoked".equals(expired.getMessage()) ?
                        "staff_access_revoked" : "invalid_session");
                }
                throw expired;
            }
            save(renewed, phone);
            return request(path, body, session.getString("access_token"), operationId);
        }
    }

    private static Object request(String path, JSONObject json, String bearer, String operationId) throws Exception {
        if (BuildConfig.API_URL.isEmpty()) throw new IOException("missing_server");
        HttpURLConnection connection = connect(BuildConfig.API_URL.replaceAll("/$", "") + path);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (operationId != null) connection.setRequestProperty("Idempotency-Key", operationId);
            if (json != null) {
                byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setDoOutput(true);
                try (var output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status == 204) return new JSONObject();
            if (status < 200 || status >= 300) {
                String code = "";
                try {
                    code = new JSONObject(new String(read(connection.getErrorStream(), 32768), StandardCharsets.UTF_8)).optString("error");
                } catch (Exception ignored) {}
                throw new Error(status, code);
            }
            return new JSONTokener(new String(read(connection.getInputStream(), 12_000_000), StandardCharsets.UTF_8)).nextValue();
        } finally {
            connection.disconnect();
        }
    }

    static HttpURLConnection connect(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        return connection;
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) return new byte[0];
        try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (output.size() + count > limit) throw new IOException("file_too_large");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    static JSONObject json(Object... fields) {
        JSONObject item = new JSONObject();
        try {
            for (int i = 0; i < fields.length; i += 2) {
                item.put((String) fields[i], fields[i + 1] == null ? JSONObject.NULL : fields[i + 1]);
            }
        } catch (JSONException error) {
            throw new IllegalArgumentException(error);
        }
        return item;
    }

    static List<JSONObject> items(JSONArray array) {
        List<JSONObject> result = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) result.add(item);
        }
        return result;
    }

    static String text(JSONObject item, String key) {
        return item.isNull(key) ? "" : item.optString(key);
    }

    private void save(JSONObject next, String number) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret());
        byte[] ciphertext = cipher.doFinal(json("session", next, "phone", number).toString().getBytes(StandardCharsets.UTF_8));
        store.edit().putString("session", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)).apply();
        session = next;
        phone = number;
    }

    private void clear() {
        store.edit().remove("session").apply();
        session = null;
        phone = "";
    }

    private static SecretKey secret() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.getKey(KEY, null) instanceof SecretKey existing) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
