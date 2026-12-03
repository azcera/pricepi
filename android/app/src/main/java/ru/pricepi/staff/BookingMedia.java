package ru.pricepi.staff;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.util.Base64;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class BookingMedia {
    static final int CHOOSE_IMAGE = 106;
    static final String DEFAULT_TEMPLATE = "Прицеп № {number}\nДаты аренды: {dates}\nСтоимость: {total}\n{address}\n{instructions}";
    private static final Pattern TEMPLATE_FIELD = Pattern.compile("\\{(number|dates|total|address|instructions)\\}");
    private static final int IMAGE_LIMIT = 1_800_000;
    private final MainActivity app;
    private final ExecutorService pictures = Executors.newFixedThreadPool(2);
    private Consumer<String> uploadCompleted;
    private boolean uploadPrivate;

    enum Messenger {
        MAX("MAX", "ru.oneme.app"),
        WHATSAPP("WhatsApp", "com.whatsapp", "com.whatsapp.w4b"),
        TELEGRAM("Telegram", "org.telegram.messenger", "org.telegram.messenger.web");

        final String label;
        final String[] packages;
        Messenger(String label, String... packages) { this.label = label; this.packages = packages; }
    }

    BookingMedia(MainActivity app) { this.app = app; }
    void close() { pictures.shutdownNow(); }

    void select(boolean privateImage, Consumer<String> selected) {
        if (app.busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        uploadCompleted = selected;
        uploadPrivate = privateImage;
        try { app.startActivityForResult(intent, CHOOSE_IMAGE); }
        catch (ActivityNotFoundException unavailable) { app.brief("Выбор файлов недоступен."); }
    }

    void picked(Uri image) {
        Consumer<String> completed = uploadCompleted;
        if (completed == null) return;
        uploadCompleted = null;
        boolean privateImage = uploadPrivate;
        app.run(() -> {
            byte[] original = StaffApi.read(app.getContentResolver().openInputStream(image), 32_000_000);
            byte[] bytes = jpeg(original);
            JSONObject request = json("format", "jpeg", "data", Base64.encodeToString(bytes, Base64.NO_WRAP),
                "private", privateImage);
            return text((JSONObject) app.api.staff("/staff/photos", request, null), "key");
        }, completed);
    }

    void preview(LinearLayout card, String address) {
        if (address.isEmpty()) return;
        preview(card, () -> address, false);
    }

    void preview(LinearLayout card, MainActivity.Job<String> address, boolean showError) {
        ImageView image = new ImageView(app);
        image.setVisibility(View.GONE);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(app.ui.shape(app.ui.tint, 0, 12));
        image.setClipToOutline(true);
        image.setContentDescription("Фото прицепа");
        card.addView(image, new LinearLayout.LayoutParams(-1, app.ui.dp(150)));
        pictures.execute(() -> {
            try {
                byte[] bytes = download(address.run());
                Bitmap bitmap = decode(bytes, 700);
                app.runOnUiThread(() -> {
                    if (!image.isAttachedToWindow()) return;
                    image.setImageBitmap(bitmap);
                    image.setVisibility(View.VISIBLE);
                });
            } catch (Exception failure) {
                if (showError) app.runOnUiThread(() -> {
                    if (image.isAttachedToWindow()) app.ui.label(card, "Фото не загрузилось.");
                });
            }
        });
    }

    void dial(String phone) {
        if (!launch(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))) app.brief("Приложение телефона недоступно.");
    }

    void menu(Messenger messenger, JSONObject data, JSONObject order) {
        new AlertDialog.Builder(app).setTitle(messenger.label)
            .setItems(new String[]{"Открыть переписку", "Отправить данные о брони"}, (d, choice) -> {
                if (choice == 0) openChat(messenger, text(order, "phone"), "");
                else share(messenger, data, order);
            }).show();
    }

    private void openChat(Messenger messenger, String phone, String message) {
        String digits = phone.replaceAll("[^0-9]", "");
        if (messenger == Messenger.MAX) {
            if (!message.isEmpty() && openMaxDraft(message)) return;
            Intent intent = app.getPackageManager().getLaunchIntentForPackage(messenger.packages[0]);
            if (intent == null) { app.brief("Установите MAX, чтобы открыть чат."); return; }
            copy(message.isEmpty() ? "Телефон клиента" : "Данные брони", message.isEmpty() ? phone : message);
            if (launch(intent)) app.brief(message.isEmpty() ? "Номер скопирован для поиска в MAX." : "Текст скопирован. Выберите получателя в MAX.");
            return;
        }
        Uri url = messenger == Messenger.WHATSAPP
            ? Uri.parse("https://wa.me/" + digits)
            : Uri.parse("https://t.me/+" + digits);
        if (!message.isEmpty()) url = url.buildUpon().appendQueryParameter("text", message).build();
        Intent browser = new Intent(Intent.ACTION_VIEW, url);
        for (String packageName : messenger.packages) {
            if (launch(new Intent(browser).setPackage(packageName))) return;
        }
        if (!launch(browser)) app.brief("Не удалось открыть " + messenger.label + ".");
    }

    private boolean openMaxDraft(String draft) {
        String target = Messenger.MAX.packages[0];
        Uri link = Uri.parse("https://max.ru/:share").buildUpon().appendQueryParameter("text", draft).build();
        if (launch(new Intent(Intent.ACTION_VIEW, link).setPackage(target))) return true;
        return launch(new Intent(Intent.ACTION_SEND).setPackage(target)
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, draft));
    }

    private static ArrayList<String> photoAddresses(JSONObject data, JSONObject trailer) {
        ArrayList<String> addresses = new ArrayList<>();
        String main = text(trailer, "photo_url");
        if (!main.isEmpty()) addresses.add(main);
        JSONArray extra = data.optJSONArray("photos");
        if (extra != null) for (int i = 0; i < extra.length(); i++) {
            String address = extra.optString(i, "");
            if (!address.isEmpty()) addresses.add(address);
        }
        return addresses;
    }

    private String bookingMessage(JSONObject data, JSONObject order, JSONObject trailer) {
        String dates = app.ui.period(OrderScreens.date(order, "start_date"), OrderScreens.date(order, "end_date"));
        String total = app.ui.money(order.optLong("total"));
        if (!data.isNull("booking_message_template")) {
            Matcher fields = TEMPLATE_FIELD.matcher(text(data, "booking_message_template"));
            StringBuffer message = new StringBuffer();
            while (fields.find()) {
                String value = switch (fields.group(1)) {
                    case "dates" -> dates;
                    case "total" -> total;
                    default -> text(trailer, fields.group(1));
                };
                fields.appendReplacement(message, Matcher.quoteReplacement(value));
            }
            return fields.appendTail(message).toString();
        }
        StringBuilder message = new StringBuilder();
        addLine(message, text(data, "message"));
        addLine(message, "Прицеп № " + text(trailer, "number"));
        addLine(message, "Даты аренды: " + dates);
        addLine(message, "Стоимость: " + total);
        addLine(message, text(trailer, "address"));
        addLine(message, text(trailer, "instructions"));
        return message.toString();
    }

    private record ShareDraft(String phone, String message, ArrayList<Uri> photos) {}

    private void share(Messenger messenger, JSONObject data, JSONObject order) {
        JSONObject trailer = data.optJSONObject("trailer");
        if (trailer == null) return;
        String phone = text(order, "phone");
        String draft = bookingMessage(data, order, trailer);
        if (messenger != Messenger.MAX && photoAddresses(data, trailer).isEmpty()) {
            openChat(messenger, phone, draft);
            return;
        }

        app.run(() -> {
            // Reload the booking to get the current photos and fresh signed URLs.
            JSONObject fresh = (JSONObject) app.api.staff("/staff/order?id=" + text(order, "id"), null, null);
            JSONObject freshTrailer = fresh.getJSONObject("trailer");
            ArrayList<Uri> photos = stage(photoAddresses(fresh, freshTrailer));
            if (messenger != Messenger.MAX) return new ShareDraft(phone, draft, photos);
            JSONObject freshOrder = fresh.getJSONObject("order");
            return new ShareDraft(text(freshOrder, "phone"), bookingMessage(fresh, freshOrder, freshTrailer), photos);
        }, prepared -> shareIntent(messenger, prepared.phone(), prepared.message(), prepared.photos()));
    }

    private ArrayList<Uri> stage(ArrayList<String> addresses) throws IOException {
        ArrayList<Uri> streams = new ArrayList<>();
        if (addresses.isEmpty()) return streams;
        File directory = new File(app.getCacheDir(), "booking-photos");
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("file_not_available");
        File[] old = directory.listFiles();
        if (old != null) for (File file : old) {
            if (file.lastModified() < System.currentTimeMillis() - 3_600_000) file.delete();
        }
        for (String address : addresses) {
            byte[] bytes = jpeg(download(address));
            File file = File.createTempFile("trailer-", ".jpg", directory);
            try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(bytes); }
            streams.add(FileProvider.getUriForFile(app, app.getPackageName() + ".photos", file));
        }
        return streams;
    }

    private void shareIntent(Messenger messenger, String phone, String text, ArrayList<Uri> streams) {
        if (streams.isEmpty()) { openChat(messenger, phone, text); return; }
        Intent share = new Intent(streams.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
            .setType("image/jpeg").putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (streams.size() == 1) share.putExtra(Intent.EXTRA_STREAM, streams.get(0));
        else share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams);
        ClipData clip = ClipData.newUri(app.getContentResolver(), "Фотографии прицепа", streams.get(0));
        for (int i = 1; i < streams.size(); i++) clip.addItem(new ClipData.Item(streams.get(i)));
        share.setClipData(clip);
        copy("Данные брони", text);
        for (String packageName : messenger.packages) {
            if (launch(new Intent(share).setPackage(packageName))) {
                app.brief("Выберите получателя в " + messenger.label + ". Текст также скопирован.");
                return;
            }
        }
        new AlertDialog.Builder(app).setMessage(messenger.label + " не принимает эти вложения.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Открыть чат с текстом", (d, w) -> openChat(messenger, phone, text)).show();
    }

    private void copy(String label, String value) {
        ClipData clip = ClipData.newPlainText(label, value);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        app.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }

    private boolean launch(Intent intent) {
        try { app.startActivity(intent); return true; }
        catch (ActivityNotFoundException | SecurityException unavailable) { return false; }
    }

    private static void addLine(StringBuilder output, String value) {
        if (value.trim().isEmpty()) return;
        if (output.length() > 0) output.append('\n');
        output.append(value.trim());
    }

    private static byte[] download(String address) throws IOException {
        if (!address.startsWith("https://")) throw new IOException("invalid_image");
        HttpURLConnection connection = StaffApi.connect(address);
        try {
            connection.setInstanceFollowRedirects(false);
            if (connection.getResponseCode() != 200) throw new IOException("invalid_image");
            return StaffApi.read(connection.getInputStream(), 2_500_000);
        } finally { connection.disconnect(); }
    }

    private static Bitmap decode(byte[] original, int maximum) throws IOException {
        BitmapFactory.Options info = new BitmapFactory.Options();
        info.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(original, 0, original.length, info);
        if (info.outWidth <= 0 || info.outHeight <= 0) throw new IOException("invalid_image");
        int sample = 1;
        while (Math.max(info.outWidth, info.outHeight) / sample > maximum) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeByteArray(original, 0, original.length, options);
        if (bitmap == null) throw new IOException("invalid_image");
        return bitmap;
    }

    private static byte[] jpeg(byte[] original) throws IOException {
        Bitmap source = decode(original, 1600);
        Bitmap pixels = source;
        try {
            if (source.hasAlpha()) {
                pixels = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(pixels);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(source, 0, 0, null);
            }
            var output = new ByteArrayOutputStream();
            pixels.compress(Bitmap.CompressFormat.JPEG, 88, output);
            if (output.size() > IMAGE_LIMIT) {
                output.reset();
                pixels.compress(Bitmap.CompressFormat.JPEG, 73, output);
            }
            if (output.size() > IMAGE_LIMIT) throw new IOException("file_too_large");
            return output.toByteArray();
        } finally {
            if (pixels != source) pixels.recycle();
            source.recycle();
        }
    }
}
