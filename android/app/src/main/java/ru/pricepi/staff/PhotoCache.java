package ru.pricepi.staff;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.concurrent.Callable;

final class PhotoCache {
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final long PRIVATE_LIFETIME = 24 * 60 * 60 * 1000L;
    private final File root;
    private static int generation;

    PhotoCache(File cacheDir) { root = new File(cacheDir, "trailer-images"); }

    byte[] read(String key, Callable<byte[]> fetch) throws Exception {
        boolean privateImage = key.startsWith("private:");
        File folder = new File(root, privateImage ? "private" : "public");
        String name = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        File image = new File(folder, name);
        int active;
        synchronized (PhotoCache.class) {
            active = generation;
            if (image.isFile() && (!privateImage || System.currentTimeMillis() - image.lastModified() < PRIVATE_LIFETIME)) {
                try {
                    byte[] bytes = Files.readAllBytes(image.toPath());
                    if (!privateImage) image.setLastModified(System.currentTimeMillis());
                    return bytes;
                } catch (IOException unreadable) {
                    image.delete();
                }
            }
        }
        byte[] bytes = fetch.call();
        synchronized (PhotoCache.class) {
            if (privateImage && active != generation) throw new IOException("invalid_image");
            if (folder.isDirectory() || folder.mkdirs()) {
                try {
                    File temporary = File.createTempFile("image-", ".tmp", folder);
                    try {
                        Files.write(temporary.toPath(), bytes);
                        Files.move(temporary.toPath(), image.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    } finally { temporary.delete(); }
                    prune(folder, privateImage);
                } catch (IOException unavailable) {
                    // The image can still be displayed when the disk cache is unavailable.
                }
            }
        }
        return bytes;
    }

    void clearPrivate() {
        synchronized (PhotoCache.class) {
            generation++;
            File[] images = new File(root, "private").listFiles();
            if (images != null) for (File image : images) image.delete();
        }
    }

    private static void prune(File folder, boolean privateImage) {
        File[] images = folder.listFiles();
        if (images == null) return;
        Arrays.sort(images, Comparator.comparingLong(File::lastModified).reversed());
        long total = 0;
        long expiry = System.currentTimeMillis() - PRIVATE_LIFETIME;
        for (File image : images) {
            total += image.length();
            if (total > MAX_BYTES || privateImage && image.lastModified() < expiry) image.delete();
        }
    }
}
