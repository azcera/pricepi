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
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static ru.pricepi.staff.StaffApi.json;
import static ru.pricepi.staff.StaffApi.text;

final class BookingMedia {
    static final int CHOOSE_IMAGE = 106;
    static final int CHOOSE_ATTACHMENTS = 107;
    static final String DEFAULT_TEMPLATE = "Прицеп № {number}\nДаты аренды: {dates}\nСтоимость: {total}\n{address}\n{instructions}";
    private static final Pattern TEMPLATE_FIELD = Pattern.compile("\\{(number|dates|total|address|instructions)\\}");
    private static final int IMAGE_LIMIT = 1_800_000;
    private final MainActivity app;
    private final PhotoCache cache;
    private final ExecutorService pictures = Executors.newFixedThreadPool(2);
    private Consumer<Upload> uploadCompleted;
    private Consumer<List<Uri>> attachmentsCompleted;
    private boolean uploadPrivate;
    private String uploadOwner;

    record Upload(String key, Uri uri) {}
    record Photo(String key, MainActivity.Job<String> address, Uri uri) {
        static Photo remote(String key, MainActivity.Job<String> address) { return new Photo(key, address, null); }
        static Photo local(Uri uri) { return new Photo(null, null, uri); }
    }

    enum Messenger {
        MAX("MAX", "ru.oneme.app"),
        WHATSAPP("WhatsApp", "com.whatsapp", "com.whatsapp.w4b"),
        TELEGRAM("Telegram", "org.telegram.messenger", "org.telegram.messenger.web");

        final String label;
        final String[] packages;
        Messenger(String label, String... packages) { this.label = label; this.packages = packages; }
    }

    BookingMedia(MainActivity app) { this.app = app; cache = new PhotoCache(app.getCacheDir()); }
    void close() { pictures.shutdownNow(); }

    void clearPrivateData() {
        uploadCompleted = null;
        attachmentsCompleted = null;
        cache.clearPrivate();
        File[] files = new File(app.getCacheDir(), "booking-photos").listFiles();
        if (files != null) for (File file : files) file.delete();
    }

    void select(boolean privateImage, String owner, Consumer<Upload> selected) {
        if (app.busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        uploadCompleted = selected;
        uploadPrivate = privateImage;
        uploadOwner = owner;
        try { app.startActivityForResult(intent, CHOOSE_IMAGE); }
        catch (ActivityNotFoundException unavailable) { app.brief("Выбор файлов недоступен."); }
    }

    void picked(Uri image) {
        Consumer<Upload> completed = uploadCompleted;
        uploadCompleted = null;
        if (completed == null || image == null) return;
        boolean privateImage = uploadPrivate;
        String owner = uploadOwner;
        app.run(() -> {
            byte[] original = StaffApi.read(app.getContentResolver().openInputStream(image), 32_000_000);
            byte[] bytes = jpeg(original);
            JSONObject request = json("format", "jpeg", "data", Base64.encodeToString(bytes, Base64.NO_WRAP),
                "private", privateImage, "owner_id", owner.isEmpty() ? null : owner);
            return new Upload(text((JSONObject) app.api.staff("/staff/photos", request, null), "key"), image);
        }, completed);
    }

    private void chooseAttachments(Consumer<List<Uri>> selected) {
        if (app.busy) return;
        attachmentsCompleted = selected;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { app.startActivityForResult(intent, CHOOSE_ATTACHMENTS); }
        catch (ActivityNotFoundException unavailable) {
            attachmentsCompleted = null;
            app.brief("Выбор файлов недоступен.");
        }
    }

    void pickedAttachments(Intent data) {
        Consumer<List<Uri>> selected = attachmentsCompleted;
        attachmentsCompleted = null;
        if (selected == null || data == null) return;
        List<Uri> images = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) {
            Uri image = clip.getItemAt(i).getUri();
            if (image != null) images.add(image);
        }
        else if (data.getData() != null) images.add(data.getData());
        selected.accept(images);
    }

    void preview(LinearLayout card, String address) {
        if (address.isEmpty()) return;
        preview(card, Photo.remote(address, () -> address), false);
    }

    void preview(LinearLayout card, Photo photo, boolean showError) {
        preview(card, photo, showError, 150, ImageView.ScaleType.CENTER_CROP, "Фото прицепа");
    }

    private void preview(LinearLayout card, Photo photo, boolean showError, int height, ImageView.ScaleType scale, String description) {
        ImageView image = new ImageView(app);
        image.setVisibility(View.GONE);
        image.setScaleType(scale);
        image.setBackground(app.ui.shape(app.ui.tint, 0, 12));
        image.setClipToOutline(true);
        image.setContentDescription(description);
        card.addView(image, new LinearLayout.LayoutParams(-1, app.ui.dp(height)));
        pictures.execute(() -> {
            try {
                byte[] bytes = bytes(photo);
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

    private byte[] bytes(Photo photo) throws Exception {
        if (photo.uri() != null) return StaffApi.read(app.getContentResolver().openInputStream(photo.uri()), 32_000_000);
        return cache.read(photo.key(), () -> download(photo.address().run()));
    }

    void dial(String phone) {
        if (!launch(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))) app.brief("Приложение телефона недоступно.");
    }

    void menu(Messenger messenger, JSONObject order, Runnable back) {
        new AlertDialog.Builder(app).setTitle(messenger.label)
            .setItems(new String[]{"Открыть переписку", "Отправить данные о брони"}, (d, choice) -> {
                String phone = text(order, "phone");
                if (choice == 0) {
                    openChat(messenger, phone, "");
                    return;
                }
                copyPhone(phone);
                if (messenger == Messenger.MAX) app.run(() -> freshOrder(order), fresh -> composeMax(fresh, back));
                else share(messenger, order);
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

    private JSONObject freshOrder(JSONObject order) throws Exception {
        return (JSONObject) app.api.staff("/staff/order?id=" + text(order, "id"), null, null);
    }

    private List<Photo> photos(JSONObject data, JSONObject trailer, MainActivity.Job<JSONObject> refresh) {
        List<Photo> photos = new ArrayList<>();
        String main = text(trailer, "photo_url");
        if (!main.isEmpty()) photos.add(Photo.remote(main, () -> main));
        JSONArray extra = data.optJSONArray("photos");
        JSONArray keys = trailer.optJSONArray("extra_photos");
        if (extra != null) for (int i = 0; i < extra.length(); i++) {
            String address = extra.optString(i, "");
            if (address.isEmpty()) continue;
            String key = keys == null ? "" : keys.optString(i, "");
            String cacheKey = "private:" + (key.isEmpty() ? Uri.parse(address).getPath() : key);
            photos.add(Photo.remote(cacheKey, () -> {
                if (refresh == null || key.isEmpty()) return address;
                JSONObject fresh = refresh.run();
                JSONArray freshKeys = fresh.getJSONObject("trailer").getJSONArray("extra_photos");
                for (int j = 0; j < freshKeys.length(); j++) {
                    if (key.equals(freshKeys.optString(j))) return fresh.getJSONArray("photos").getString(j);
                }
                throw new IOException("invalid_image");
            }));
        }
        return photos;
    }

    private String bookingMessage(JSONObject data, JSONObject order, JSONObject trailer) {
        String dates = app.ui.period(OrderScreens.date(order, "start_date"), OrderScreens.date(order, "end_date"));
        String total = app.ui.money(order.optLong("total"));
        if (!data.isNull("booking_message_template")) {
            String template = text(data, "booking_message_template");
            Matcher fields = TEMPLATE_FIELD.matcher(template);
            StringBuffer message = new StringBuffer();
            while (fields.find()) {
                String value = switch (fields.group(1)) {
                    case "dates" -> dates;
                    case "total" -> total;
                    default -> text(trailer, fields.group(1));
                };
                fields.appendReplacement(message, Matcher.quoteReplacement(value));
            }
            StringBuilder result = new StringBuilder(fields.appendTail(message));
            if (!template.contains("{address}")) addLine(result, text(trailer, "address"));
            if (!template.contains("{instructions}")) addLine(result, text(trailer, "instructions"));
            return result.toString();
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

    private record PreparedOrder(JSONObject data, ArrayList<Uri> streams) {}

    private void share(Messenger messenger, JSONObject order) {
        app.run(() -> {
            JSONObject fresh = freshOrder(order);
            return new PreparedOrder(fresh, stage(photos(fresh, fresh.getJSONObject("trailer"), null)));
        }, prepared -> {
            JSONObject fresh = prepared.data();
            JSONObject customer = fresh.optJSONObject("order");
            if (customer == null) return;
            String phone = text(customer, "phone");
            if (!phone.equals(text(order, "phone"))) copyPhone(phone);
            shareIntent(messenger, phone, bookingMessage(fresh, customer, fresh.optJSONObject("trailer")), prepared.streams());
        });
    }

    private void composeMax(JSONObject data, Runnable back) {
        JSONObject order = data.optJSONObject("order");
        JSONObject trailer = data.optJSONObject("trailer");
        if (order == null || trailer == null) return;
        List<Photo> selected = new ArrayList<>(photos(data, trailer, null));
        app.screen("Сообщение в MAX", back, null);
        app.editing = true;
        LinearLayout card = app.ui.card(app.page);
        app.ui.title(card, "Получатель · " + text(order, "phone"), 18);
        HorizontalScrollView strip = new HorizontalScrollView(app);
        LinearLayout attachments = app.ui.row();
        attachments.setGravity(Gravity.TOP);
        strip.addView(attachments);
        card.addView(strip);
        drawAttachments(attachments, selected);
        app.ui.action(card, "Добавить фото", false, () -> chooseAttachments(images -> {
            if (!attachments.isAttachedToWindow()) return;
            for (Uri image : images) {
                Photo photo = Photo.local(image);
                if (!selected.contains(photo)) selected.add(photo);
            }
            drawAttachments(attachments, selected);
        }));
        EditText message = app.ui.field(card, "Текст сообщения", bookingMessage(data, order, trailer),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            Integer.MAX_VALUE);
        message.setMinLines(4);
        app.ui.action(card, "Отправить", true, () -> {
            String draft = message.getText().toString();
            List<Photo> snapshot = new ArrayList<>(selected);
            if (snapshot.isEmpty() && draft.trim().isEmpty()) {
                app.showError("Добавьте текст или фото.");
                return;
            }
            app.hideKeyboard(message);
            app.run(() -> {
                JSONObject[] refreshed = new JSONObject[1];
                List<Photo> current = photos(data, trailer, () -> {
                    if (refreshed[0] == null) refreshed[0] = freshOrder(order);
                    return refreshed[0];
                });
                snapshot.replaceAll(photo -> photo.key() == null ? photo : current.stream()
                    .filter(candidate -> photo.key().equals(candidate.key())).findFirst().orElse(photo));
                return stage(snapshot);
            }, streams -> shareMax(draft, streams));
        });
        app.ui.action(card, "Отменить", false, () -> { if (!app.busy) back.run(); });
    }

    private void drawAttachments(LinearLayout attachments, List<Photo> selected) {
        attachments.removeAllViews();
        for (int i = 0; i < selected.size(); i++) {
            Photo photo = selected.get(i);
            LinearLayout tile = app.ui.column();
            var size = new LinearLayout.LayoutParams(app.ui.dp(124), -2);
            size.setMarginEnd(app.ui.dp(6));
            attachments.addView(tile, size);
            preview(tile, photo, true, 92, ImageView.ScaleType.FIT_CENTER, "Вложение " + (i + 1));
            app.ui.action(tile, "Убрать " + (i + 1), false, () -> {
                if (app.busy) return;
                selected.remove(photo);
                drawAttachments(attachments, selected);
            });
        }
    }

    private ArrayList<Uri> stage(List<Photo> photos) throws Exception {
        ArrayList<Uri> streams = new ArrayList<>();
        if (photos.isEmpty()) return streams;
        File directory = new File(app.getCacheDir(), "booking-photos");
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("file_not_available");
        File[] old = directory.listFiles();
        if (old != null) for (File file : old) {
            if (file.lastModified() < System.currentTimeMillis() - 3_600_000) file.delete();
        }
        List<File> staged = new ArrayList<>();
        try {
            for (Photo photo : photos) {
                byte[] bytes = jpeg(bytes(photo));
                File file = File.createTempFile("trailer-", ".jpg", directory);
                staged.add(file);
                try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(bytes); }
                streams.add(FileProvider.getUriForFile(app, app.getPackageName() + ".photos", file));
            }
        } catch (Exception failure) {
            for (File file : staged) file.delete();
            throw failure;
        }
        return streams;
    }

    private void shareIntent(Messenger messenger, String phone, String text, ArrayList<Uri> streams) {
        if (streams.isEmpty()) { openChat(messenger, phone, text); return; }
        Intent share = imageShare(text, streams);
        for (String packageName : messenger.packages) {
            if (launch(new Intent(share).setPackage(packageName))) {
                app.brief("Выберите получателя в " + messenger.label + ".");
                return;
            }
        }
        new AlertDialog.Builder(app).setMessage(messenger.label + " не принимает эти вложения.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Открыть чат с текстом", (d, w) -> openChat(messenger, phone, text)).show();
    }

    private void shareMax(String text, ArrayList<Uri> streams) {
        Intent share = streams.isEmpty()
            ? new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            : imageShare(text, streams);
        if (!launch(share.setPackage(Messenger.MAX.packages[0]))) {
            app.showError("MAX не установлен или не принимает выбранные вложения.");
        }
    }

    private Intent imageShare(String text, ArrayList<Uri> streams) {
        Intent share = new Intent(streams.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
            .setType("image/jpeg").putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (streams.size() == 1) share.putExtra(Intent.EXTRA_STREAM, streams.get(0));
        else share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams);
        ClipData clip = ClipData.newUri(app.getContentResolver(), "Фотографии прицепа", streams.get(0));
        for (int i = 1; i < streams.size(); i++) clip.addItem(new ClipData.Item(streams.get(i)));
        share.setClipData(clip);
        return share;
    }

    void copyPhone(String phone) {
        copy("Телефон клиента", phone);
        app.brief("Номер скопирован");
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
