package com.simplenotes.utils;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;

import com.simplenotes.NoteImageSpan;
import com.simplenotes.RoundedHighlighterSpan;

import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33)
public class RichTextUtilsTest {

    @Test
    public void testRoundTrip_Bold() {
        SpannableString input = new SpannableString("Hello World");
        input.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json);

        assertEquals("Hello World", output.toString());
        StyleSpan[] spans = output.getSpans(0, output.length(), StyleSpan.class);
        assertEquals(1, spans.length);
        assertEquals(Typeface.BOLD, spans[0].getStyle());
        assertEquals(0, output.getSpanStart(spans[0]));
        assertEquals(5, output.getSpanEnd(spans[0]));
    }

    @Test
    public void testRoundTrip_Color() {
        SpannableString input = new SpannableString("Red Text");
        input.setSpan(new ForegroundColorSpan(0xFFFF0000), 0, 3, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json);

        assertEquals("Red Text", output.toString());
        ForegroundColorSpan[] spans = output.getSpans(0, output.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals(0xFFFF0000, spans[0].getForegroundColor());
    }

    @Test
    public void testRoundTrip_Complex() {
        SpannableString input = new SpannableString("Bold and Italic");
        input.setSpan(new StyleSpan(Typeface.BOLD), 0, 4, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        input.setSpan(new StyleSpan(Typeface.ITALIC), 9, 15, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json);

        assertEquals("Bold and Italic", output.toString());

        StyleSpan[] spans = output.getSpans(0, output.length(), StyleSpan.class);
        assertEquals(2, spans.length); // Bold + Italic
    }

    @Test
    public void testRoundTrip_UnderlineAndHighlight() {
        SpannableString input = new SpannableString("Underline and Highlight");
        input.setSpan(new UnderlineSpan(), 0, 9, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        input.setSpan(new RoundedHighlighterSpan(0xFF00FF00, 12f), 14, 23, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json);

        assertEquals("Underline and Highlight", output.toString());

        UnderlineSpan[] underlines = output.getSpans(0, output.length(), UnderlineSpan.class);
        assertEquals(1, underlines.length);
        assertEquals(0, output.getSpanStart(underlines[0]));
        assertEquals(9, output.getSpanEnd(underlines[0]));

        RoundedHighlighterSpan[] highlights = output.getSpans(0, output.length(), RoundedHighlighterSpan.class);
        assertEquals(1, highlights.length);
        assertEquals(0xFF00FF00, highlights[0].getBackgroundColor());
        assertEquals(14, output.getSpanStart(highlights[0]));
        assertEquals(23, output.getSpanEnd(highlights[0]));
    }

    @Test
    public void testRoundTrip_BoldItalicSplitsIntoBothStyles() {
        SpannableString input = new SpannableString("Both");
        input.setSpan(new StyleSpan(Typeface.BOLD_ITALIC), 0, 4, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json);

        StyleSpan[] spans = output.getSpans(0, output.length(), StyleSpan.class);
        assertEquals(2, spans.length);
        boolean hasBold = false;
        boolean hasItalic = false;
        for (StyleSpan span : spans) {
            if (span.getStyle() == Typeface.BOLD) hasBold = true;
            if (span.getStyle() == Typeface.ITALIC) hasItalic = true;
        }
        assertTrue(hasBold && hasItalic);
    }

    @Test
    public void testIsJson_EdgeCases() {
        assertTrue(RichTextUtils.isJson("{\"text\":\"hi\",\"spans\":[]}"));
        assertTrue(RichTextUtils.isJson("  { \"text\": \"hi\" }  "));
        assertFalse(RichTextUtils.isJson(null));
        assertFalse(RichTextUtils.isJson(""));
        assertFalse(RichTextUtils.isJson("plain text"));
        assertFalse(RichTextUtils.isJson("<p>html</p>"));
    }

    @Test
    public void testFromJson_NullAndInvalidAndClampedBounds() {
        assertEquals("", RichTextUtils.fromJson(null).toString());
        assertEquals("not json", RichTextUtils.fromJson("not json").toString());

        String outOfBoundsJson = "{\"text\":\"abc\",\"spans\":[{\"type\":\"bold\",\"start\":-2,\"end\":99},{\"type\":\"italic\",\"start\":2,\"end\":2}]}";
        Spannable output = RichTextUtils.fromJson(outOfBoundsJson);
        assertEquals("abc", output.toString());
        StyleSpan[] spans = output.getSpans(0, output.length(), StyleSpan.class);
        assertEquals(1, spans.length);
        assertEquals(0, output.getSpanStart(spans[0]));
        assertEquals(3, output.getSpanEnd(spans[0]));
    }

    @Test
    public void testRoundTrip_InlineImageSpanAndPathExtraction() {
        String path = "note_images/sample-photo.jpg";
        SpannableString input = new SpannableString("Before\n" + ImageStorageUtils.OBJECT_REPLACEMENT_CHAR + "\nAfter");
        ColorDrawable drawable = new ColorDrawable(Color.TRANSPARENT);
        drawable.setBounds(0, 0, 10, 10);
        input.setSpan(new NoteImageSpan(drawable, path), 7, 8, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        String json = RichTextUtils.toJson(input);
        Spannable output = RichTextUtils.fromJson(json, null);

        NoteImageSpan[] imageSpans = output.getSpans(0, output.length(), NoteImageSpan.class);
        assertEquals(1, imageSpans.length);
        assertEquals(path, imageSpans[0].getRelativePath());
        assertEquals(7, output.getSpanStart(imageSpans[0]));
        assertEquals(8, output.getSpanEnd(imageSpans[0]));

        List<String> extracted = ImageStorageUtils.extractImagePathsFromJson(json);
        assertEquals(1, extracted.size());
        assertEquals(path, extracted.get(0));
    }

    @Test
    public void testCalculateInSampleSize() {
        assertEquals(1, ImageStorageUtils.calculateInSampleSize(800, 600, 1280, 1280));
        assertEquals(2, ImageStorageUtils.calculateInSampleSize(4000, 3000, 1280, 1280));
        assertEquals(4, ImageStorageUtils.calculateInSampleSize(8000, 6000, 1000, 1000));
    }
}
