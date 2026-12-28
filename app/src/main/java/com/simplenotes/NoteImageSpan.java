package com.simplenotes;

import android.graphics.drawable.Drawable;
import android.text.style.ImageSpan;
import androidx.annotation.NonNull;

/**
 * ImageSpan that retains the app-private relative path (e.g. "note_images/abc.jpg")
 * so inline note photos can be persisted cleanly in JSON without base64 blobs.
 */
public class NoteImageSpan extends ImageSpan {

    private final String relativePath;

    public NoteImageSpan(@NonNull Drawable drawable, @NonNull String relativePath) {
        super(drawable, relativePath, ImageSpan.ALIGN_BOTTOM);
        this.relativePath = relativePath;
    }

    @NonNull
    public String getRelativePath() {
        return relativePath;
    }
}
