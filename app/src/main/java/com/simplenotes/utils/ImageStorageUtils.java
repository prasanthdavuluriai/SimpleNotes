package com.simplenotes.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Manages app-private photo storage, downscaling, EXIF rotation handling,
 * and editor drawable loading for inline note photos.
 */
public final class ImageStorageUtils {

    private static final String TAG = "ImageStorageUtils";
    public static final String NOTE_IMAGES_DIR = "note_images";
    public static final char OBJECT_REPLACEMENT_CHAR = '\uFFFC';

    private static final int MAX_STORED_DIMENSION_PX = 1280;
    private static final int MAX_EDITOR_WIDTH_PX = 1080;
    private static final int JPEG_QUALITY = 85;
    private static final long MAX_SOURCE_BYTES = 50L * 1024 * 1024;
    private static final long STALE_TEMP_AGE_MS = 60L * 60L * 1000L;

    private static final int CACHE_SIZE_BYTES = (int) Math.min(
            Runtime.getRuntime().maxMemory() / 8L,
            16L * 1024L * 1024L);

    private static final LruCache<String, Bitmap> BITMAP_CACHE = new LruCache<String, Bitmap>(
            Math.max(CACHE_SIZE_BYTES, 4 * 1024 * 1024)) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };

    private ImageStorageUtils() {
    }

    private static String cacheKey(String relativePath, int maxWidthPx) {
        return relativePath + "@" + maxWidthPx;
    }

    private static void evictFromCache(String relativePath) {
        if (relativePath == null) {
            return;
        }
        String prefix = relativePath + "@";
        for (String key : BITMAP_CACHE.snapshot().keySet()) {
            if (key.startsWith(prefix)) {
                BITMAP_CACHE.remove(key);
            }
        }
    }

    /**
     * Deletes abandoned tmp_*.jpg camera/gallery staging files older than 1 hour.
     * Safe to call on a background executor.
     */
    public static void cleanupStaleTempFiles(Context context) {
        if (context == null) {
            return;
        }
        File dir = new File(context.getFilesDir(), NOTE_IMAGES_DIR);
        if (!dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (File file : files) {
            if (file.isFile() && file.getName().startsWith("tmp_")
                    && (now - file.lastModified()) > STALE_TEMP_AGE_MS) {
                file.delete();
            }
        }
    }

    public static File getImagesDir(Context context) {
        File dir = new File(context.getFilesDir(), NOTE_IMAGES_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * Creates a temp file inside files/note_images/ for FileProvider camera capture.
     */
    public static File createTempCameraFile(Context context) throws IOException {
        File dir = getImagesDir(context);
        return new File(dir, "tmp_" + UUID.randomUUID().toString() + ".jpg");
    }

    /**
     * Returns the relative path (e.g. "note_images/xyz.jpg") for a file in note_images/.
     */
    public static String toRelativePath(File file) {
        return NOTE_IMAGES_DIR + "/" + file.getName();
    }

    /**
     * Resolves a stored relative path safely inside app-private note_images/.
     * Returns null if the path escapes the note_images directory.
     */
    public static File resolveSafeFile(Context context, String relativePath) {
        if (context == null || relativePath == null || relativePath.trim().isEmpty()) {
            return null;
        }
        try {
            File baseDir = getImagesDir(context).getCanonicalFile();
            File target = new File(context.getFilesDir(), relativePath).getCanonicalFile();
            String basePath = baseDir.getPath();
            String targetPath = target.getPath();
            if (!targetPath.startsWith(basePath + File.separator)) {
                Log.w(TAG, "Rejected image path outside note_images: " + relativePath);
                return null;
            }
            return target;
        } catch (IOException e) {
            Log.w(TAG, "Failed to resolve image path: " + relativePath, e);
            return null;
        }
    }

    /**
     * Copies an image from a content Uri (e.g. Gallery), fixes EXIF orientation,
     * downscales to MAX_STORED_DIMENSION_PX, saves as JPEG in note_images/, and
     * returns the stored relative path.
     */
    public static String processAndSaveUri(Context context, Uri sourceUri) throws IOException {
        if (sourceUri == null) {
            throw new IOException("Image URI is null");
        }

        File tempCopy = createTempCameraFile(context);
        try (InputStream in = context.getContentResolver().openInputStream(sourceUri);
             FileOutputStream out = new FileOutputStream(tempCopy)) {
            if (in == null) {
                throw new IOException("Unable to open selected image");
            }
            byte[] buffer = new byte[8192];
            long totalBytes = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                totalBytes += read;
                if (totalBytes > MAX_SOURCE_BYTES) {
                    throw new IOException("Selected image is too large (max 50 MB)");
                }
                out.write(buffer, 0, read);
            }
        } catch (IOException | SecurityException e) {
            tempCopy.delete();
            throw new IOException("Could not read selected image", e);
        }

        try {
            return processAndSaveFile(context, tempCopy);
        } finally {
            if (tempCopy.exists()) {
                tempCopy.delete();
            }
        }
    }

    /**
     * Decodes a source image file with downsampling, applies EXIF rotation,
     * saves a compressed JPEG to note_images/, and returns the relative path.
     */
    public static String processAndSaveFile(Context context, File sourceFile) throws IOException {
        if (sourceFile == null || !sourceFile.exists()) {
            throw new IOException("Source image file missing");
        }
        if (sourceFile.length() > MAX_SOURCE_BYTES) {
            throw new IOException("Image file exceeds maximum supported size (50 MB)");
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(sourceFile.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Invalid image file");
        }

        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight,
                MAX_STORED_DIMENSION_PX, MAX_STORED_DIMENSION_PX);
        decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;

        Bitmap bitmap;
        try {
            bitmap = BitmapFactory.decodeFile(sourceFile.getAbsolutePath(), decodeOpts);
        } catch (OutOfMemoryError oom) {
            Log.e(TAG, "OOM while decoding image", oom);
            throw new IOException("Not enough memory to process this photo", oom);
        }
        if (bitmap == null) {
            throw new IOException("Failed to decode image");
        }

        try {
            bitmap = applyExifRotation(bitmap, sourceFile.getAbsolutePath());
            bitmap = scaleDownIfNeeded(bitmap, MAX_STORED_DIMENSION_PX);

            File destFile = new File(getImagesDir(context), UUID.randomUUID().toString() + ".jpg");
            try (FileOutputStream out = new FileOutputStream(destFile)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
            }
            return toRelativePath(destFile);
        } catch (OutOfMemoryError oom) {
            Log.e(TAG, "OOM while resizing/rotating image", oom);
            throw new IOException("Not enough memory to process this photo", oom);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    /**
     * Returns a cached editor drawable without touching disk, or null if not cached yet.
     * Safe to call on the main thread.
     */
    public static Drawable getCachedDrawableForEditor(Context context, String relativePath, int maxWidthPx) {
        if (context == null || relativePath == null) {
            return null;
        }
        int safeMaxWidth = Math.min(MAX_EDITOR_WIDTH_PX, Math.max(200, maxWidthPx));
        Bitmap cached = BITMAP_CACHE.get(cacheKey(relativePath, safeMaxWidth));
        if (cached == null || cached.isRecycled()) {
            return null;
        }
        return wrapScaledBitmap(context, cached, safeMaxWidth);
    }

    /**
     * Loads a scaled BitmapDrawable suitable for inline display inside RichEditText.
     * Checks the in-memory LruCache first; call on a background executor for uncached images.
     * Falls back to a clean placeholder drawable if the underlying file is missing or OOM occurs.
     */
    public static Drawable loadDrawableForEditor(Context context, String relativePath, int maxWidthPx) {
        int safeMaxWidth = Math.min(MAX_EDITOR_WIDTH_PX, Math.max(200, maxWidthPx));
        String key = cacheKey(relativePath, safeMaxWidth);
        Bitmap cached = BITMAP_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return wrapScaledBitmap(context, cached, safeMaxWidth);
        }

        File file = resolveSafeFile(context, relativePath);
        if (file == null || !file.exists()) {
            return createPlaceholderDrawable(Math.min(safeMaxWidth, 420), 220, "Image unavailable");
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return createPlaceholderDrawable(Math.min(safeMaxWidth, 420), 220, "Image unavailable");
        }

        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight,
                safeMaxWidth, safeMaxWidth);
        decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;

        Bitmap bitmap;
        try {
            bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), decodeOpts);
        } catch (OutOfMemoryError oom) {
            Log.e(TAG, "OOM loading editor image: " + relativePath, oom);
            return createPlaceholderDrawable(Math.min(safeMaxWidth, 420), 220, "Memory low");
        }
        if (bitmap == null) {
            return createPlaceholderDrawable(Math.min(safeMaxWidth, 420), 220, "Image unavailable");
        }

        BITMAP_CACHE.put(key, bitmap);
        return wrapScaledBitmap(context, bitmap, safeMaxWidth);
    }

    public static Drawable createLoadingPlaceholderDrawable(int maxWidthPx) {
        int width = Math.min(Math.max(200, maxWidthPx), 420);
        return createPlaceholderDrawable(width, 200, "Loading photo...");
    }

    private static Drawable wrapScaledBitmap(Context context, Bitmap bitmap, int safeMaxWidth) {
        float aspect = (float) bitmap.getHeight() / Math.max(1f, (float) bitmap.getWidth());
        int targetWidth;
        if (bitmap.getWidth() >= safeMaxWidth) {
            targetWidth = safeMaxWidth;
        } else {
            // Keep smaller photos reasonable without overly blowing up tiny images
            targetWidth = Math.min(safeMaxWidth, Math.max(bitmap.getWidth(), safeMaxWidth / 2));
        }
        int targetHeight = Math.max(1, Math.round(targetWidth * aspect));

        BitmapDrawable drawable = new BitmapDrawable(context.getResources(), bitmap);
        drawable.setBounds(0, 0, targetWidth, targetHeight);
        return drawable;
    }

    /**
     * Loads a Bitmap suitable for preview dialogs. Call on a background executor.
     */
    public static Bitmap loadPreviewBitmap(Context context, String relativePath, int maxDimPx) {
        File file = resolveSafeFile(context, relativePath);
        if (file == null || !file.exists()) {
            return null;
        }
        int safeMaxDim = Math.min(Math.max(300, maxDimPx), MAX_STORED_DIMENSION_PX);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, safeMaxDim, safeMaxDim);
        decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath(), decodeOpts);
        } catch (OutOfMemoryError oom) {
            Log.e(TAG, "OOM loading preview bitmap: " + relativePath, oom);
            return null;
        }
    }

    /**
     * Extracts all relative image paths referenced in a serialized note JSON string.
     */
    public static List<String> extractImagePathsFromJson(String content) {
        List<String> paths = new ArrayList<>();
        if (!RichTextUtils.isJson(content)) {
            return paths;
        }
        try {
            JSONObject json = new JSONObject(content);
            JSONArray spans = json.optJSONArray("spans");
            if (spans == null) {
                return paths;
            }
            for (int i = 0; i < spans.length(); i++) {
                JSONObject span = spans.getJSONObject(i);
                if ("image".equals(span.optString("type"))) {
                    String path = span.optString("value", "");
                    if (!path.isEmpty()) {
                        paths.add(path);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to extract image paths from note JSON", e);
        }
        return paths;
    }

    public static void deleteImageFile(Context context, String relativePath) {
        evictFromCache(relativePath);
        File file = resolveSafeFile(context, relativePath);
        if (file != null && file.exists()) {
            if (!file.delete()) {
                Log.w(TAG, "Could not delete image file: " + relativePath);
            }
        }
    }

    public static void deleteImages(Context context, List<String> relativePaths) {
        if (relativePaths == null) {
            return;
        }
        for (String path : relativePaths) {
            deleteImageFile(context, path);
        }
    }

    public static int calculateInSampleSize(int width, int height, int reqWidth, int reqHeight) {
        int inSampleSize = 1;
        if (height > reqHeight || width > reqWidth) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }

    private static Bitmap applyExifRotation(Bitmap bitmap, String filePath) {
        try {
            ExifInterface exif = new ExifInterface(filePath);
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int degrees = 0;
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    degrees = 90;
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    degrees = 180;
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    degrees = 270;
                    break;
                default:
                    return bitmap;
            }
            Matrix matrix = new Matrix();
            matrix.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) {
                bitmap.recycle();
            }
            return rotated;
        } catch (IOException e) {
            Log.w(TAG, "Could not read EXIF orientation", e);
            return bitmap;
        }
    }

    private static Bitmap scaleDownIfNeeded(Bitmap bitmap, int maxDimension) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int max = Math.max(width, height);
        if (max <= maxDimension) {
            return bitmap;
        }
        float scale = (float) maxDimension / (float) max;
        int newW = Math.max(1, Math.round(width * scale));
        int newH = Math.max(1, Math.round(height * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true);
        if (scaled != bitmap) {
            bitmap.recycle();
        }
        return scaled;
    }

    private static Drawable createPlaceholderDrawable(int width, int height, String label) {
        try {
            Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(Color.parseColor("#2A3B4C"));
            canvas.drawRoundRect(new RectF(0, 0, width, height), 16f, 16f, bg);

            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setColor(Color.parseColor("#D4AF37"));
            text.setTextSize(28f);
            text.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(label, width / 2f, height / 2f + 10f, text);

            BitmapDrawable drawable = new BitmapDrawable(null, bmp);
            drawable.setBounds(0, 0, width, height);
            return drawable;
        } catch (OutOfMemoryError oom) {
            ColorDrawable fallback = new ColorDrawable(Color.parseColor("#2A3B4C"));
            fallback.setBounds(0, 0, width, height);
            return fallback;
        }
    }
}
