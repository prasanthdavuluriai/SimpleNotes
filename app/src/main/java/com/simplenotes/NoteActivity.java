package com.simplenotes;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

import android.view.MenuItem;
import android.view.ViewGroup;
import android.view.View;
import android.widget.Toast;
import androidx.annotation.NonNull;
import java.util.List;
import android.text.style.StyleSpan;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ScaleXSpan;
import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import android.text.Html;
import android.text.style.UnderlineSpan;
import android.text.Spanned;
import android.widget.ImageButton;
import android.widget.HorizontalScrollView;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.MotionEvent;
import android.widget.ImageView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.FileProvider;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.simplenotes.utils.ImageStorageUtils;
import java.io.File;
import java.io.IOException;

public class NoteActivity extends AppCompatActivity {
    private TextInputEditText editTextTitle;
    private RichEditText editTextContent;

    // Version Switcher
    private android.widget.TextView textViewVersion;
    private android.widget.ImageButton buttonVersion;
    private String currentTranslation = "web"; // Default
    private java.util.Map<String, String> bibleVersions;

    // Highlighting
    private int[] highlightColors;
    private int[] textColors; // [NEW] Class field

    // Settings
    private boolean styleEnabled = false;
    private int customTextColor = 0;
    private int customMagicColor = 0;
    private boolean customBold = false;
    private boolean customItalic = false;
    private boolean customUnderline = false;

    private Note currentNote;
    private boolean isNewNote = true;

    private AppDatabase database;

    // Sticky Formatting State
    private boolean pendingBold = false;
    private boolean pendingItalic = false;
    private boolean pendingUnderline = false;
    private Integer pendingTextColor = null;
    private Integer pendingHighlightColor = null;
    private boolean isTyping = false; // Prevent recursion
    private boolean isLoading = false; // Prevent applying sticky styles during load

    // Rich Text Toolbar
    private ImageButton btnBold, btnItalic, btnUnderline, btnTextColor, btnBackendColor, btnCapturePhoto;
    private int manualOverridePosition = -1; // Track where user manually toggled styles

    // Photo Capture / Gallery State
    private ActivityResultLauncher<Uri> takePictureLauncher;
    private ActivityResultLauncher<String> pickImageLauncher;
    private String pendingCameraRelativePath;
    private boolean needsRestoreOnResume = false;
    private float photoTouchDownX = 0f;
    private float photoTouchDownY = 0f;

    // Refer To State
    private String pendingReferToReference;
    private int pendingReferToEnd;

    // Text Watcher State
    private int lastChangeStart = 0;
    private int lastChangeCount = 0;

    // Debounced styling — prevents running heavy regex on every single keystroke
    private final android.os.Handler stylingHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable stylingRunnable = this::applyStyling;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_note);

        database = AppDatabase.getDatabase(this);

        initPhotoLaunchers();
        initViews();
        initializeHighlightColors(); // Initialize colors
        loadSettings();

        if (savedInstanceState != null) {
            pendingCameraRelativePath = savedInstanceState.getString("pending_camera_path");
        }

        if (savedInstanceState != null && savedInstanceState.containsKey("current_note")) {
            currentNote = (Note) savedInstanceState.getSerializable("current_note");
            isNewNote = false; // Restored state means it's not a fresh "new" note
            needsRestoreOnResume = true;
        } else {
            checkIntentData();
        }

        // Purge any abandoned temp camera/gallery staging files older than 1 hour
        final android.content.Context appContext = getApplicationContext();
        AppExecutors.getInstance().diskIO().execute(() ->
                ImageStorageUtils.cleanupStaleTempFiles(appContext));

        initializeBibleVersions();
        setupVersionSwitcher();
        setupMagicFetch();
    }

    private void initViews() {
        editTextTitle = findViewById(R.id.editTextTitle);
        editTextContent = findViewById(R.id.editTextContent);

        // Dynamic Hint Logic: Hide explanation when user clicks to type
        editTextContent.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                editTextContent.setHint("");
            } else {
                if (editTextContent.getText().length() == 0) {
                    editTextContent.setHint(R.string.magic_fetch_guide);
                }
            }
        });

        // Initialize hint state
        if (editTextContent.getText().length() == 0) {
            editTextContent.setHint(R.string.magic_fetch_guide);
        }

        textViewVersion = findViewById(R.id.textViewVersion);
        buttonVersion = findViewById(R.id.buttonVersion);

        // Rich Text Toolbar
        btnBold = findViewById(R.id.btnBold);
        btnItalic = findViewById(R.id.btnItalic);
        btnUnderline = findViewById(R.id.btnUnderline);
        btnTextColor = findViewById(R.id.btnTextColor);
        btnBackendColor = findViewById(R.id.btnBackendColor);
        btnCapturePhoto = findViewById(R.id.btnCapturePhoto);

        setupFormattingButtons();
        setupStickyFormatting();
        setupSelectionListener();
        setupInlineImageClickListener();
        btnCapturePhoto.setOnClickListener(v -> showPhotoSourceSheet());

        // Setup Refer To Listener
        editTextContent.setOnReferToListener((text, start, end) -> {
            pendingReferToReference = text;
            pendingReferToEnd = end;

            // Open Version Sheet for Selection
            BibleVersionSheet sheet = new BibleVersionSheet();
            sheet.setListener(version -> {
                // Determine if this is a standard switch or a Refer To action
                if (pendingReferToReference != null) {
                    fetchAndInsertReferTo(pendingReferToReference, version.getId(), pendingReferToEnd);
                    pendingReferToReference = null; // Reset
                    Toast.makeText(NoteActivity.this, "referring to " + version.getName(), Toast.LENGTH_SHORT).show();
                } else {
                    // Standard version switch logic
                    currentTranslation = version.getId();
                    textViewVersion.setText("Bible Version: " + version.getName());

                    // Save preference
                    getSharedPreferences("bible_prefs", MODE_PRIVATE)
                            .edit()
                            .putString("selected_version", currentTranslation)
                            .apply();

                    Toast.makeText(NoteActivity.this, "Set to: " + version.getName(), Toast.LENGTH_SHORT).show();
                }
            });
            sheet.show(getSupportFragmentManager(), "BibleVersionSheet");
        });
    }

    private void setupSelectionListener() {
        editTextContent.setOnSelectionChangedListener((start, end) -> {
            if (start == end) { // Cursor move (no selection)
                checkStylesAtCursor(start);
            } else {
                // If text is selected, maybe update UI to show common style?
                // For now, let's just focus on cursor for sticky behavior
                // Or maybe check start position?
                checkStylesAtCursor(start);
            }
        });
    }

    private void checkStylesAtCursor(int position) {
        android.text.Editable editable = editTextContent.getText();
        if (editable == null || position < 0 || isTyping || isLoading)
            return;

        if (position == manualOverridePosition) {
            return;
        } else {
            manualOverridePosition = -1;
        }
    }

    private void setupStickyFormatting() {
        editTextContent.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (isTyping || isLoading)
                    return;
                lastChangeStart = start;
                lastChangeCount = count;
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                if (isTyping || isLoading)
                    return;

                // Apply styles for insertions
                if (lastChangeCount > 0) {
                    applyPendingStyles(lastChangeStart, lastChangeCount);
                    lastChangeCount = 0; // Reset
                }

                // Debounce re-styling: wait 300ms after typing stops before running regex
                stylingHandler.removeCallbacks(stylingRunnable);
                stylingHandler.postDelayed(stylingRunnable, 300);
            }
        });
    }

    private void applyPendingStyles(int start, int count) {
        isTyping = true;
        try {
            android.text.Editable editable = editTextContent.getText();
            int end = start + count;

            // 1. Highlight is special (Needs markers for persistence)
            if (pendingHighlightColor != null) {
                // We must wrap the new text with markers: \u200C{idx} TEXT \u200D
                // This requires modifying text, which triggers onTextChanged again (recursion
                // guarded by isTyping)
                String newText = editable.subSequence(start, end).toString();
                String wrapped = "\u200C{" + pendingHighlightColor + "}" + newText + "\u200D";
                editable.replace(start, end, wrapped);

                // Update count to reflect the new length of the inserted text + markers
                count = wrapped.length();
            }

            // 2. Standard Styles (Apply to the range)
            // Note: If we inserted highlights, the range 'start' to 'end' is now
            // markers+text
            // But usually we want bold inside the text.
            // Simplified: Just apply to the whole inserted block (including markers is
            // fine, they are hidden)
            // Or better: Re-calculate the range of the *visible* content if highlight
            // changed it.

            // Actually, if we use applyStyling() for highlights, it hides markers.
            // Let's rely on applyStyling() for highlights and standard spans for others.

            if (pendingHighlightColor != null) {
                applyStyling(); // This parses markers and applies ResolvedHighlighterSpan
                // The markers are now hidden. We need to find where our text went?
                // Complicated.
                // Alternative: Don't use markers for sticky char-by-char. Use markers only for
                // block selection?
                // But user wants persistence.

                // Let's stick to: Apply Pending Highlight = Insert Markers.
                // Reset flag? No, sticky implies it stays.
            }

            // Re-get (in case replaced)
            editable = editTextContent.getText();
            // If we replaced text, 'end' is stale. But for Bold/Italic, we just span the
            // range.
            // If Highlight was applied, the text length changed.
            // However, typical sticky bold is applied to the typed character.

            if (pendingBold)
                editable.setSpan(new StyleSpan(Typeface.BOLD), start, start + count, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else
                removeStyle(editable, start, start + count, Typeface.BOLD);

            if (pendingItalic)
                editable.setSpan(new StyleSpan(Typeface.ITALIC), start, start + count,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else
                removeStyle(editable, start, start + count, Typeface.ITALIC);

            if (pendingUnderline)
                editable.setSpan(new UnderlineSpan(), start, start + count, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else
                removeUnderline(editable, start, start + count);

            if (pendingTextColor != null)
                editable.setSpan(new ForegroundColorSpan(pendingTextColor), start, start + count,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else
                removeTextColor(editable, start, start + count);

        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            isTyping = false;
        }
    }

    private void removeStyle(android.text.Editable editable, int start, int end, int style) {
        StyleSpan[] spans = editable.getSpans(start, end, StyleSpan.class);
        for (StyleSpan span : spans) {
            if (span.getStyle() == style) {
                int spanStart = editable.getSpanStart(span);
                int spanEnd = editable.getSpanEnd(span);
                editable.removeSpan(span);

                if (spanStart < start) {
                    editable.setSpan(new StyleSpan(style), spanStart, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                if (spanEnd > end) {
                    editable.setSpan(new StyleSpan(style), end, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
    }

    private void removeUnderline(android.text.Editable editable, int start, int end) {
        UnderlineSpan[] spans = editable.getSpans(start, end, UnderlineSpan.class);
        for (UnderlineSpan span : spans) {
            int spanStart = editable.getSpanStart(span);
            int spanEnd = editable.getSpanEnd(span);
            editable.removeSpan(span);

            if (spanStart < start) {
                editable.setSpan(new UnderlineSpan(), spanStart, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (spanEnd > end) {
                editable.setSpan(new UnderlineSpan(), end, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private void removeTextColor(android.text.Editable editable, int start, int end) {
        ForegroundColorSpan[] spans = editable.getSpans(start, end, ForegroundColorSpan.class);
        for (ForegroundColorSpan span : spans) {
            int spanStart = editable.getSpanStart(span);
            int spanEnd = editable.getSpanEnd(span);
            int color = span.getForegroundColor();
            editable.removeSpan(span);

            if (spanStart < start) {
                editable.setSpan(new ForegroundColorSpan(color), spanStart, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (spanEnd > end) {
                editable.setSpan(new ForegroundColorSpan(color), end, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private void updateToolbarUI() {
        // Visual feedback (Primitive: Alpha or Tint)
        // Active = ColorAccent or Darker
        int activeColor = ContextCompat.getColor(this, R.color.bible_gold);
        int inactiveColor = ContextCompat.getColor(this, R.color.bible_cream);

        btnBold.setColorFilter(pendingBold ? activeColor : inactiveColor);
        btnItalic.setColorFilter(pendingItalic ? activeColor : inactiveColor);
        btnUnderline.setColorFilter(pendingUnderline ? activeColor : inactiveColor);

        if (pendingTextColor != null)
            btnTextColor.setColorFilter(pendingTextColor);
        else
            btnTextColor.setColorFilter(inactiveColor);

        if (pendingHighlightColor != null)
            btnBackendColor.setColorFilter(highlightColors[pendingHighlightColor]);
        else
            btnBackendColor.setColorFilter(inactiveColor);
    }

    private void checkIntentData() {
        Intent intent = getIntent();

        if (intent != null) {
            isNewNote = intent.getBooleanExtra("isNewNote", true);

            if (!isNewNote) {
                currentNote = (Note) intent.getSerializableExtra("note");
                if (currentNote != null) {
                    editTextTitle.setText(currentNote.getTitle());
                    // Load Rich Text from HTML
                    String content = currentNote.getContent();
                    if (content != null) {
                        isLoading = true; // [FIX] Disable sticky logic during load
                        try {
                            if (com.simplenotes.utils.RichTextUtils.isJson(content)) {
                                CharSequence clean = com.simplenotes.utils.RichTextUtils.fromJson(content, this);
                                // [FIX] Re-inject markers for editing compatibility
                                if (clean instanceof android.text.Spannable) {
                                    editTextContent.setText(reinjectMarkers((android.text.Spannable) clean));
                                } else {
                                    editTextContent.setText(clean);
                                }
                            } else if (content.contains("<") && content.contains(">")) {
                                CharSequence styled = Html.fromHtml(content, Html.FROM_HTML_MODE_LEGACY);
                                editTextContent.setText(trimSpannable(styled));
                            } else {
                                editTextContent.setText(content);
                            }
                        } finally {
                            isLoading = false;
                        }
                    }
                    applyVerseStyling();
                    refreshInlineImagesAsync();
                    setTitle(R.string.edit_note);
                }
            } else {
                setTitle(R.string.new_note);
                currentNote = new Note();
                // Immediate save for new notes
                AppExecutors.getInstance().diskIO().execute(() -> {
                    database.noteDao().insert(currentNote);
                });
            }
        }
    }

    // [FIX] Helper to trim whitespace from Spanned text without losing spans
    private CharSequence trimSpannable(CharSequence s) {
        if (s == null || s.length() == 0)
            return s;
        int start = 0;
        int end = s.length();
        while (start < end && Character.isWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.subSequence(start, end);
    }

    private void initializeBibleVersions() {
        bibleVersions = new java.util.LinkedHashMap<>();
        bibleVersions.put("Cherokee New Testament", "cherokee");
        bibleVersions.put("Chinese Union Version", "cuv");
        bibleVersions.put("Czech Bible kralick", "bkr"); // Note: encoding might need care, using simple chars if needed
                                                         // or unicode
        bibleVersions.put("American Standard (1901)", "asv");
        bibleVersions.put("Bible in Basic English", "bbe");
        bibleVersions.put("Darby Bible", "darby");
        bibleVersions.put("Douay-Rheims 1899", "dra");

        bibleVersions.put("King James Version", "kjv");
        bibleVersions.put("New International Version", "niv");
        bibleVersions.put("New Living Translation", "nlt");
        bibleVersions.put("World English Bible", "web");
        bibleVersions.put("Young's Literal (NT)", "ylt");
        bibleVersions.put("Open English (Commonwealth)", "oeb-cw");
        bibleVersions.put("Open English (US)", "oeb-us");
        bibleVersions.put("World English (British)", "webbe");
        bibleVersions.put("Latin Vulgate", "clementine");
        bibleVersions.put("Portuguese Almeida", "almeida");
        bibleVersions.put("Romanian Corrected", "rccv");
        bibleVersions.put("Standard Telugu Bible (Old Version)", "tel");
    }

    private void setupVersionSwitcher() {
        buttonVersion.setOnClickListener(v -> {
            // Ensure pending refer is cleared when simply clicking the switcher
            pendingReferToReference = null;

            BibleVersionSheet sheet = new BibleVersionSheet();
            sheet.setListener(version -> {
                currentTranslation = version.getId();
                textViewVersion.setText("Bible Version: " + version.getName());

                // Save preference
                getSharedPreferences("bible_prefs", MODE_PRIVATE)
                        .edit()
                        .putString("selected_version", currentTranslation)
                        .apply();

                Toast.makeText(this, "Set to: " + version.getName(), Toast.LENGTH_SHORT).show();
            });
            sheet.show(getSupportFragmentManager(), "BibleVersionSheet");
        });

        // Restore default text or fetch current from DB preference if we had one
        // Load saved preference
        currentTranslation = getSharedPreferences("bible_prefs", MODE_PRIVATE)
                .getString("selected_version", "web"); // Default to web

        // Find name for the ID
        String versionName = "World English Bible"; // Default name
        for (java.util.Map.Entry<String, String> entry : bibleVersions.entrySet()) {
            if (entry.getValue().equals(currentTranslation)) {
                versionName = entry.getKey();
                break;
            }
        }
        textViewVersion.setText("Bible Version: " + versionName);
    }

    private void setupMagicFetch() {
        // Setup Autocomplete
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this,
                R.layout.item_autocomplete, BibleData.BOOKS);
        editTextContent.setAdapter(adapter);
        editTextContent.setTokenizer(new BibleTokenizer());

        editTextContent.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                if (isLoading || isTyping)
                    return; // [FIX] Don't trigger magic fetch during load or internal updates
                if (s.length() > 0) {
                    int cursorPos = editTextContent.getSelectionStart();
                    if (cursorPos > 0) {
                        char lastChar = s.charAt(cursorPos - 1);
                        if (Character.isWhitespace(lastChar)) {
                            // Check text only up to the cursor
                            checkForBibleReference(s.subSequence(0, cursorPos).toString(), cursorPos);
                        }
                    }
                }

                // Dynamic Dropdown Positioning
                // Only adjust if the user types '@' (start of trigger) or tokens
                android.text.Layout layout = editTextContent.getLayout();
                if (layout != null) {
                    int pos = editTextContent.getSelectionStart();
                    // [FIX] Prevent crash if layout is stale (recursive updates)
                    if (pos >= 0 && pos <= layout.getText().length()) {
                        int line = layout.getLineForOffset(pos);
                        int bottom = layout.getLineBottom(line);

                        // The default behavior anchors to the bottom of the View.
                        // We need a negative offset to bring it up to the cursor line.
                        int height = editTextContent.getHeight();
                        int scrollY = editTextContent.getScrollY();

                        // Offset = (Cursor Line Bottom - Scroll Position) - View Height
                        // Effectively moves the anchor point from bottom of view to the cursor line
                        int offset = (bottom - scrollY) - height;

                        editTextContent.setDropDownVerticalOffset(offset);
                    }
                }
            }
        });
    }

    private static class BibleTokenizer
            implements androidx.appcompat.widget.AppCompatMultiAutoCompleteTextView.Tokenizer {
        @Override
        public int findTokenStart(CharSequence text, int cursor) {
            int i = cursor;
            while (i > 0 && text.charAt(i - 1) != '@') {
                i--;
            }
            if (i > 0 && text.charAt(i - 1) == '@') {
                return i;
            }
            return cursor; // No @ found, default behavior (won't trigger)
        }

        @Override
        public int findTokenEnd(CharSequence text, int cursor) {
            int i = cursor;
            int len = text.length();
            while (i < len) {
                if (text.charAt(i) == ' ' || text.charAt(i) == '\n') {
                    return i;
                } else {
                    i++;
                }
            }
            return len;
        }

        @Override
        public CharSequence terminateToken(CharSequence text) {
            int i = text.length();
            while (i > 0 && text.charAt(i - 1) == ' ') {
                i--;
            }
            if (i > 0 && Character.isLetterOrDigit(text.charAt(i - 1))) {
                return text + " ";
            } else {
                if (text instanceof android.text.Spanned) {
                    SpannableStringBuilder sp = new SpannableStringBuilder(text);
                    sp.append(" ");
                    return sp;
                } else {
                    return text + " ";
                }
            }
        }
    }

    private void checkForBibleReference(String text, int cursorPos) {
        try {
            // Robust Magic Verse Detection that ignores invisible formatting markers
            // (\u200C, \u200D, {\d+})

            // 1. Limit scope to reasonable window (e.g. last 100 chars) to assume trigger
            // isn't longer
            // This avoids processing the entire note for every keystroke.
            int windowSize = 100;
            int startOffset = Math.max(0, text.length() - windowSize);
            String sub = text.substring(startOffset);

            // 2. Build Clean Text and Map
            // cleanSb holds the text as it appears visually (without markers)
            // map holds the ORIGINAL raw index for each character in cleanSb
            StringBuilder cleanSb = new StringBuilder();
            java.util.List<Integer> map = new java.util.ArrayList<>();

            int i = 0;
            int len = sub.length();
            while (i < len) {
                char c = sub.charAt(i);

                // Check for Start Marker: \u200C optionally followed by {\d+}
                if (c == '\u200C') {
                    i++; // Skip \u200C
                    // Skip potential {digits}
                    if (i < len && sub.charAt(i) == '{') {
                        // Fast forward until }
                        int j = i + 1;
                        while (j < len && Character.isDigit(sub.charAt(j))) {
                            j++;
                        }
                        if (j < len && sub.charAt(j) == '}') {
                            i = j + 1; // Skip past }
                        }
                        // If pattern didn't match {digits}, we just skipped \u200C.
                        // The '{' remains as valid text?
                        // In our strict app logic, \u200C always precedes the color tag or is a legacy
                        // marker.
                        // Ideally we should be stricter, but skipping {digits} block after 200C is safe
                        // for this specific bug.
                        // If the user typed "\u200C{", they are weird.
                    }
                }
                // Check for End Marker: \u200D
                else if (c == '\u200D') {
                    i++;
                } else {
                    // Regular character
                    cleanSb.append(c);
                    map.add(startOffset + i); // Store absolute index in 'text'
                    i++;
                }
            }

            String cleanText = cleanSb.toString();

            // 3. Regex on Clean Text
            // Matches "@Book Chapter:Verse" followed by one or more whitespace characters
            // at the end ($)
            java.util.regex.Pattern pattern = java.util.regex.Pattern
                    .compile("(@([a-zA-Z0-9\\s]+ \\d+:\\d+(?:-\\d+)?))\\s+$");
            java.util.regex.Matcher matcher = pattern.matcher(cleanText);

            if (matcher.find()) {
                String reference = matcher.group(2).trim(); // "Book Chapter:Verse"

                int cleanStart = matcher.start();
                int cleanEnd = matcher.end(); // Exclusive

                // 4. Map Clean Indices back to Raw Indices
                if (cleanStart >= map.size())
                    return; // Safety

                int rawStart = map.get(cleanStart);
                int rawEnd;

                if (cleanEnd < map.size()) {
                    rawEnd = map.get(cleanEnd);
                } else {
                    // If match goes to the very end of clean text (which implies end of raw text
                    // too, mostly)
                    // We use the full length of the passed text (cursorPos)
                    if (cleanEnd == cleanText.length()) {
                        rawEnd = text.length();
                    } else {
                        // Should not be reachable given strict mapping,
                        // unless we stripped trailing markers at the very end?
                        // If we stripped markers at the end, map.size() < raw text length.
                        // But cleanEnd == map.size().
                        // map.get(cleanEnd) is IndexOutOfBounds.
                        // In that case, we can assume it extends to the end of the processed window...
                        // but simpler to just say rawEnd = text.length() (cursorPos)
                        // because the regex is anchored to '$' of the passed text segment.
                        rawEnd = text.length();
                    }
                }

                fetchVerse(reference, rawStart, rawEnd);
            }
        } catch (Exception e) {
            e.printStackTrace();
            // Show toast to help user/dev identify the crash cause
            new android.os.Handler(android.os.Looper.getMainLooper()).post(
                    () -> Toast.makeText(this, "Error in Magic Verse: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void fetchVerse(String reference, int startIdx, int endIdx) {
        // Parse reference to find Book, Chapter, Verse for DB lookup
        // Ref format: "Book Name Chapter:Verse" or "Book Name Chapter:Start-End"
        // e.g. "John 3:16" or "1 Samuel 2:10"

        AppExecutors.getInstance().diskIO().execute(() -> {
            try {
                // 1. Check Local DB
                BibleDao dao = database.bibleDao();
                String refTrimmed = reference.trim();
                int lastSpace = refTrimmed.lastIndexOf(' ');

                if (lastSpace != -1) {
                    String book = refTrimmed.substring(0, lastSpace).trim();
                    String versePart = refTrimmed.substring(lastSpace + 1).trim();
                    String[] cv = versePart.split(":");

                    if (cv.length == 2) {
                        int chapter = Integer.parseInt(cv[0]);
                        String verseNumStr = cv[1];

                        StringBuilder sb = new StringBuilder();
                        boolean foundLocally = false;

                        if (verseNumStr.contains("-")) {
                            // Range lookup
                            String[] range = verseNumStr.split("-");
                            int startV = Integer.parseInt(range[0]);
                            int endV = Integer.parseInt(range[1]);
                            List<Verse> verses = dao.getVersesInRange(currentTranslation, book, chapter, startV, endV);

                            if (verses != null && !verses.isEmpty() && verses.size() == (endV - startV + 1)) {
                                foundLocally = true;
                                for (Verse v : verses) {
                                    sb.append(v.getBook()).append(" ").append(v.getChapter()).append(":")
                                            .append(v.getVerse()).append("\n");
                                    sb.append("\u200B\"").append(v.getText()).append("\"\u200B\n\n");
                                }
                            }
                        } else {
                            // Single verse lookup
                            int verseNum = Integer.parseInt(verseNumStr);
                            Verse v = dao.getVerse(currentTranslation, book, chapter, verseNum);
                            if (v != null) {
                                foundLocally = true;
                                sb.append(reference).append("\n");
                                sb.append("\u200B\"").append(v.getText()).append("\"\u200B"); // Single verse format
                                                                                              // matches existing logic
                            }
                        }

                        if (foundLocally) {
                            if (sb.length() > 2 && sb.toString().endsWith("\n\n")) {
                                sb.setLength(sb.length() - 2);
                            }
                            String finalInfo = sb.toString();

                            AppExecutors.getInstance().mainThread().execute(() -> {
                                replaceTextWithVerse(startIdx, endIdx, "", finalInfo);
                            });
                            return; // Done
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
                // Fallback to network on error
            }

            // 2. Fetch from Network if not found or parsing failed
            AppExecutors.getInstance().mainThread().execute(() -> {
                fetchVerseNetwork(reference, startIdx, endIdx);
            });
        });
    }

    private void fetchVerseNetwork(String reference, int startIdx, int endIdx) {
        com.simplenotes.api.ApiClient.getService().getVerse(reference, currentTranslation)
                .enqueue(new retrofit2.Callback<com.simplenotes.api.BibleResponse>() {
                    @Override
                    public void onResponse(retrofit2.Call<com.simplenotes.api.BibleResponse> call,
                            retrofit2.Response<com.simplenotes.api.BibleResponse> response) {
                        if (response.isSuccessful() && response.body() != null) {
                            com.simplenotes.api.BibleResponse body = response.body();

                            // Save to Cache (Background)
                            AppExecutors.getInstance().diskIO().execute(() -> {
                                if (body.getVerses() != null) {
                                    for (com.simplenotes.api.BibleResponse.Verse apiVerse : body.getVerses()) {
                                        database.bibleDao().insertVerse(new Verse(
                                                currentTranslation,
                                                apiVerse.getBookName(),
                                                apiVerse.getChapter(),
                                                apiVerse.getVerse(),
                                                apiVerse.getText()));
                                    }
                                } else if (body.getText() != null) {
                                    // Single verse response might not give broken down details easily if API
                                    // doesn't return list
                                    // But Bible-api.com usually returns 'verses' array even for single.
                                    // We'll skip caching complex partials for simplicity if list is missing
                                }
                            });

                            // UI Update
                            if (body.getVerses() != null && !body.getVerses().isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (com.simplenotes.api.BibleResponse.Verse v : body.getVerses()) {
                                    String ref = v.getBookName() + " " + v.getChapter() + ":" + v.getVerse();
                                    sb.append(ref).append("\n");
                                    sb.append("\u200B\"").append(v.getText()).append("\"\u200B\n\n");
                                }
                                if (sb.length() > 2)
                                    sb.setLength(sb.length() - 2);
                                replaceTextWithVerse(startIdx, endIdx, "", sb.toString());

                            } else {
                                String verseText = body.getText();
                                if (verseText != null) {
                                    replaceTextWithVerse(startIdx, endIdx, reference, verseText);
                                }
                            }
                        }
                    }

                    @Override
                    public void onFailure(retrofit2.Call<com.simplenotes.api.BibleResponse> call, Throwable t) {
                        Toast.makeText(NoteActivity.this, "Failed to fetch verse", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void replaceTextWithVerse(int start, int end, String reference, String verseText) {
        isTyping = true;
        try {
            android.text.Editable editable = editTextContent.getText();

            // Safety check indices
            if (start < 0 || end > editable.length() || start > end) {
                return;
            }

            SpannableStringBuilder ssb = new SpannableStringBuilder();

            if (!reference.isEmpty()) {
                // Format: Reference (Newline) "Verse"
                ssb.append(reference).append("\n");

                // Invisible marker to identify Bible verses for styling persistence
                String marker = "\u200B";
                String formattedVerse = marker + "\"" + verseText + "\"" + marker;
                ssb.append(formattedVerse);
            } else {
                // Pre-formatted block (Multi-verse)
                ssb.append(verseText);
            }

            // Apply Pending Styles to the new content (Sticky Formatting for Magic Fetch)
            if (pendingBold)
                ssb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, ssb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (pendingItalic)
                ssb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), 0, ssb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (pendingUnderline)
                ssb.setSpan(new android.text.style.UnderlineSpan(), 0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (pendingTextColor != null)
                ssb.setSpan(new android.text.style.ForegroundColorSpan(pendingTextColor), 0, ssb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (pendingHighlightColor != null) {
                // Highlighting is tricky because it usually involves markers.
                // For now, let's skip manual marker insertion here and rely on applyStyling if
                // we set the span?
                // Actually, sticky highlight inserts markers.
                // But here we are inserting a VERSE which relies on \u200B markers.
                // Nesting markers might be complex. Let's just stick to font styles for now.
            }

            // Replace the trigger characters
            editable.replace(start, end, ssb);

            // Re-apply styling (will handle the new content)
            applyVerseStyling();
        } finally {
            isTyping = false;
        }
    }

    private void fetchAndInsertReferTo(String reference, String versionId, int insertPos) {
        // Reuse fetch logic but with specific insertion
        AppExecutors.getInstance().diskIO().execute(() -> {
            // 1. Try Local DB
            BibleDao dao = database.bibleDao();
            String refTrimmed = reference.trim();
            // Simple parsing (same as magic fetch)
            int lastSpace = refTrimmed.lastIndexOf(' '); // e.g. "Genesis 1:1" -> "Genesis" "1:1"

            String finalVerseText = null;
            boolean found = false;

            if (lastSpace != -1) {
                try {
                    String book = refTrimmed.substring(0, lastSpace).trim();
                    String versePart = refTrimmed.substring(lastSpace + 1).trim();
                    String[] cv = versePart.split(":");

                    if (cv.length == 2) {
                        int chapter = Integer.parseInt(cv[0]);
                        if (cv[1].contains("-")) {
                            // Range
                            String[] range = cv[1].split("-");
                            int startV = Integer.parseInt(range[0]);
                            int endV = Integer.parseInt(range[1]);
                            List<Verse> verses = dao.getVersesInRange(versionId, book, chapter, startV, endV);
                            if (verses != null && !verses.isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (Verse v : verses) {
                                    sb.append(v.getText()).append(" ");
                                }
                                finalVerseText = sb.toString().trim();
                                found = true;
                            }
                        } else {
                            int verseNum = Integer.parseInt(cv[1]);
                            Verse v = dao.getVerse(versionId, book, chapter, verseNum);
                            if (v != null) {
                                finalVerseText = v.getText();
                                found = true;
                            }
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            if (found && finalVerseText != null) {
                String textToInsert = finalVerseText;
                AppExecutors.getInstance().mainThread().execute(() -> {
                    insertReferToText(textToInsert, insertPos);
                });
            } else {
                // 2. Network Fallback
                AppExecutors.getInstance().mainThread().execute(() -> {
                    fetchReferToNetwork(reference, versionId, insertPos);
                });
            }
        });
    }

    private void fetchReferToNetwork(String reference, String versionId, int insertPos) {
        com.simplenotes.api.ApiClient.getService().getVerse(reference, versionId)
                .enqueue(new retrofit2.Callback<com.simplenotes.api.BibleResponse>() {
                    @Override
                    public void onResponse(retrofit2.Call<com.simplenotes.api.BibleResponse> call,
                            retrofit2.Response<com.simplenotes.api.BibleResponse> response) {
                        if (response.isSuccessful() && response.body() != null) {
                            String text = response.body().getText();
                            if (response.body().getVerses() != null && !response.body().getVerses().isEmpty()) {
                                StringBuilder sb = new StringBuilder();
                                for (com.simplenotes.api.BibleResponse.Verse v : response.body().getVerses()) {
                                    sb.append(v.getText()).append(" ");
                                }
                                text = sb.toString().trim();
                            }

                            if (text != null) {
                                // Cache it
                                String finalText = text;
                                AppExecutors.getInstance().diskIO().execute(() -> {
                                    if (response.body().getVerses() != null) {
                                        for (com.simplenotes.api.BibleResponse.Verse v : response.body().getVerses()) {
                                            database.bibleDao().insertVerse(new Verse(versionId, v.getBookName(),
                                                    v.getChapter(), v.getVerse(), v.getText()));
                                        }
                                    }
                                });

                                // Update UI
                                insertReferToText(text, insertPos);
                            }
                        } else {
                            Toast.makeText(NoteActivity.this, "Failed to fetch reference", Toast.LENGTH_SHORT).show();
                        }
                    }

                    @Override
                    public void onFailure(retrofit2.Call<com.simplenotes.api.BibleResponse> call, Throwable t) {
                        Toast.makeText(NoteActivity.this, "Network error", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void insertReferToText(String text, int position) {
        if (editTextContent.getText() == null)
            return;

        SpannableStringBuilder ssb = new SpannableStringBuilder();
        ssb.append("\n");
        ssb.append(text);

        int len = editTextContent.getText().length();
        int safePos = Math.min(len, Math.max(0, position));

        editTextContent.getText().insert(safePos, ssb);
    }

    private void initializeHighlightColors() {
        highlightColors = new int[] {
                ContextCompat.getColor(this, R.color.highlight_gold),
                ContextCompat.getColor(this, R.color.highlight_blue),
                ContextCompat.getColor(this, R.color.highlight_green),
                ContextCompat.getColor(this, R.color.highlight_pink),
                ContextCompat.getColor(this, R.color.highlight_purple),
                ContextCompat.getColor(this, R.color.highlight_peach)
        };

        textColors = new int[] {
                ContextCompat.getColor(this, R.color.text_black),
                ContextCompat.getColor(this, R.color.text_grey),
                ContextCompat.getColor(this, R.color.text_red),
                ContextCompat.getColor(this, R.color.text_orange),
                ContextCompat.getColor(this, R.color.text_yellow),
                ContextCompat.getColor(this, R.color.text_green),
                ContextCompat.getColor(this, R.color.text_teal),
                ContextCompat.getColor(this, R.color.text_blue),
                ContextCompat.getColor(this, R.color.text_indigo),
                ContextCompat.getColor(this, R.color.text_purple),
                ContextCompat.getColor(this, R.color.text_pink),
                ContextCompat.getColor(this, R.color.text_brown)
        };
    }

    private void showHighlightColorPicker(android.view.ActionMode mode) {
        int start = editTextContent.getSelectionStart();
        int end = editTextContent.getSelectionEnd();

        if (start == end && mode != null) {
            // mode implies we were triggered from selection menu, but selection is empty?
            // Should not happen, but safe guard.
            return;
        }

        // We don't easily know the CURRENT highlight color of the selection without
        // parsing.
        // Default to -1 (none selected) or 0?
        // Current selection color? Hard to determine. Default to 0 (None)
        int selectedIndex = 0; // Default to "None"

        int[] displayColors = prependZero(highlightColors);

        ColorBottomSheet sheet = ColorBottomSheet.newInstance("Highlight color", displayColors, selectedIndex);
        sheet.setListener(index -> {
            if (index == 0) {
                removeHighlight(start, end);
            } else {
                applyHighlight(index - 1, start, end); // Map back to 0-based
            }
            if (mode != null)
                mode.finish();
            sheet.dismiss();
        });
        sheet.show(getSupportFragmentManager(), "HighlightSheet");
    }

    // Sticky Highlight Picker
    private void showStickyHighlightPicker() {
        // Map pending (null/0-based) to UI (0=None, 1..N=Colors)
        int selectedIndex = (pendingHighlightColor == null) ? 0 : pendingHighlightColor + 1;

        int[] displayColors = prependZero(highlightColors);

        ColorBottomSheet sheet = ColorBottomSheet.newInstance("Highlight color", displayColors, selectedIndex);
        sheet.setListener(index -> {
            if (index == 0)
                pendingHighlightColor = null;
            else
                pendingHighlightColor = index - 1;

            updateToolbarUI();
            sheet.dismiss();
        });
        sheet.show(getSupportFragmentManager(), "StickyHighlightSheet");
    }

    // Setup Formatting Listeners
    private void setupFormattingButtons() {
        // [VERIFICATION] Binding toolbar actions to rich text logic
        btnBold.setOnClickListener(v -> {
            if (hasSelection())
                toggleStyle(Typeface.BOLD);
            else {
                pendingBold = !pendingBold;
                manualOverridePosition = editTextContent.getSelectionStart(); // Lock this choice
                updateToolbarUI();
            }
        });
        btnItalic.setOnClickListener(v -> {
            if (hasSelection())
                toggleStyle(Typeface.ITALIC);
            else {
                pendingItalic = !pendingItalic;
                manualOverridePosition = editTextContent.getSelectionStart(); // Lock this choice
                updateToolbarUI();
            }
        });
        btnUnderline.setOnClickListener(v -> {
            if (hasSelection())
                toggleUnderline();
            else {
                pendingUnderline = !pendingUnderline;
                manualOverridePosition = editTextContent.getSelectionStart(); // Lock this choice
                updateToolbarUI();
            }
        });
        btnTextColor.setOnClickListener(v -> showTextColorPicker());
        btnBackendColor.setOnClickListener(v -> showHighlightPickerLogic());
    }

    private boolean hasSelection() {
        int start = editTextContent.getSelectionStart();
        int end = editTextContent.getSelectionEnd();
        return start != end && start >= 0;
    }

    private void showHighlightPickerLogic() {
        if (hasSelection()) {
            showHighlightColorPicker(null);
        } else {
            showStickyHighlightPicker();
        }
    }

    private void toggleStyle(int style) {
        int start = editTextContent.getSelectionStart();
        int end = editTextContent.getSelectionEnd();
        if (start == end)
            return;

        Spannable str = editTextContent.getText();
        StyleSpan[] spans = str.getSpans(start, end, StyleSpan.class);
        boolean exists = false;
        for (StyleSpan span : spans) {
            if (span.getStyle() == style) {
                if (str.getSpanStart(span) < start || str.getSpanEnd(span) > end) {
                    // Span extends outside selection
                }
                exists = true;
                str.removeSpan(span);
            }
        }

        if (!exists) {
            str.setSpan(new StyleSpan(style), start, end, Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        }
    }

    private void toggleUnderline() {
        int start = editTextContent.getSelectionStart();
        int end = editTextContent.getSelectionEnd();
        if (start == end)
            return;

        Spannable str = editTextContent.getText();
        UnderlineSpan[] spans = str.getSpans(start, end, UnderlineSpan.class);
        boolean exists = false;
        for (UnderlineSpan span : spans) {
            exists = true;
            str.removeSpan(span);
        }

        if (!exists) {
            str.setSpan(new UnderlineSpan(), start, end, Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        }
    }

    private void showTextColorPicker() {
        int start = editTextContent.getSelectionStart();
        int end = editTextContent.getSelectionEnd();

        // Find selected index logic
        // UI Index: 0 = Default, 1..N = Colors
        int selectedIndex = 0; // Default to "None"
        if (pendingTextColor != null) {
            for (int i = 0; i < textColors.length; i++) {
                if (textColors[i] == pendingTextColor) {
                    selectedIndex = i + 1; // Map to UI
                    break;
                }
            }
        }

        int[] displayColors = prependZero(textColors);

        ColorBottomSheet sheet = ColorBottomSheet.newInstance("Font color", displayColors, selectedIndex);
        sheet.setListener(index -> {
            if (hasSelection()) {
                if (index == 0) {
                    // Clear Color Spans
                    removeTextColor(start, end);
                } else {
                    editTextContent.getText().setSpan(new ForegroundColorSpan(textColors[index - 1]), start, end,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else {
                if (index == 0)
                    pendingTextColor = null;
                else
                    pendingTextColor = textColors[index - 1];
                updateToolbarUI();
            }
            sheet.dismiss();
        });
        sheet.show(getSupportFragmentManager(), "TextColorSheet");
    }

    private void removeTextColor(int start, int end) {
        if (start >= end)
            return;
        Spannable str = editTextContent.getText();
        ForegroundColorSpan[] spans = str.getSpans(start, end, ForegroundColorSpan.class);
        for (ForegroundColorSpan span : spans) {
            int s = str.getSpanStart(span);
            int e = str.getSpanEnd(span);
            str.removeSpan(span);

            // Restore parts outside selection
            if (s < start)
                str.setSpan(new ForegroundColorSpan(span.getForegroundColor()), s, start,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (e > end)
                str.setSpan(new ForegroundColorSpan(span.getForegroundColor()), end, e,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void applyHighlight(int colorIndex, int start, int end) {
        isTyping = true;
        try {
            android.text.Editable text = editTextContent.getText();
            String str = text.toString();

            // Robust Smart Expansion using Regex
            // 1. Expand START to include preceding OR overlapping marker \u200C{digits}
            // Scan for all markers. If start falls INSIDE or AT THE END of a marker, expand
            // to marker start.
            java.util.regex.Matcher startMatcher = java.util.regex.Pattern.compile("\u200C\\{\\d+\\}").matcher(str);
            while (startMatcher.find()) {
                int mStart = startMatcher.start();
                int mEnd = startMatcher.end();
                // If selection starts inside the marker (mStart < start < mEnd)
                // OR exactly at the end (start == mEnd)
                if (start > mStart && start <= mEnd) {
                    start = mStart;
                    break;
                }
            }

            // 2. Expand END to include succeeding marker \u200D (or legacy \u200C)
            // Check immediate char at 'end'
            if (end < str.length()) {
                char c = str.charAt(end);
                if (c == '\u200D' || c == '\u200C') {
                    end++;
                }
            }

            if (start < 0 || end < 0 || start >= end)
                return;

            // Use SpannableStringBuilder to preserve existing spans (Bold, Italic, Color)
            // while stripping out old markers.
            android.text.SpannableStringBuilder content = new android.text.SpannableStringBuilder(
                    text.subSequence(start, end));

            // Remove existing markers patterns from the content
            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("\u200C|\u200D|\\{\\d+\\}");
            java.util.regex.Matcher matcher = pattern.matcher(content);

            while (matcher.find()) {
                content.delete(matcher.start(), matcher.end());
                matcher.reset(content);
            }

            // Also remove any existing RoundedHighlighterSpan or HiddenSpan
            Object[] oldSpans = content.getSpans(0, content.length(), Object.class);
            for (Object span : oldSpans) {
                if (span instanceof RoundedHighlighterSpan || span instanceof HiddenSpan) {
                    content.removeSpan(span);
                }
            }

            // Construct final wrapped text
            android.text.SpannableStringBuilder finalSSB = new android.text.SpannableStringBuilder();
            finalSSB.append("\u200C{" + colorIndex + "}");
            finalSSB.append(content);
            finalSSB.append("\u200D");

            text.replace(start, end, finalSSB);
            applyStyling();
        } finally {
            isTyping = false;
        }
    }

    private void removeHighlight(int start, int end) {
        isTyping = true;
        try {
            android.text.Editable text = editTextContent.getText();
            String str = text.toString();

            // Mirror START expansion
            java.util.regex.Matcher startMatcher = java.util.regex.Pattern.compile("\u200C\\{\\d+\\}").matcher(str);
            while (startMatcher.find()) {
                int mStart = startMatcher.start();
                int mEnd = startMatcher.end();
                if (start > mStart && start <= mEnd) {
                    start = mStart;
                    break;
                }
            }

            // Mirror END expansion
            if (end < str.length()) {
                char c = str.charAt(end);
                if (c == '\u200D' || c == '\u200C') {
                    end++;
                }
            }

            if (start < 0 || end < 0 || start >= end)
                return;

            // Use SpannableStringBuilder to preserve existing spans (Bold, Italic, Color)
            // while stripping out old markers.
            android.text.SpannableStringBuilder content = new android.text.SpannableStringBuilder(
                    text.subSequence(start, end));

            // Remove existing markers patterns from the content
            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("\u200C|\u200D|\\{\\d+\\}");
            java.util.regex.Matcher matcher = pattern.matcher(content);

            while (matcher.find()) {
                content.delete(matcher.start(), matcher.end());
                matcher.reset(content);
            }

            // Also remove any existing RoundedHighlighterSpan or HiddenSpan
            Object[] oldSpans = content.getSpans(0, content.length(), Object.class);
            for (Object span : oldSpans) {
                if (span instanceof RoundedHighlighterSpan || span instanceof HiddenSpan) {
                    content.removeSpan(span);
                }
            }

            text.replace(start, end, content);
            applyStyling();
        } finally {
            isTyping = false;
        }
    }

    private void applyStyling() {
        android.text.Editable text = editTextContent.getText();
        String content = text.toString();

        // 0. AUTO-MIGRATION: Fix Legacy Closers in-place so existing spans (including images) are preserved
        java.util.regex.Matcher migrationMatcher = java.util.regex.Pattern.compile("\u200C(?![{])").matcher(content);
        java.util.List<int[]> legacyRanges = new java.util.ArrayList<>();
        while (migrationMatcher.find()) {
            legacyRanges.add(new int[] { migrationMatcher.start(), migrationMatcher.end() });
        }
        if (!legacyRanges.isEmpty()) {
            boolean prevTyping = isTyping;
            isTyping = true;
            try {
                for (int i = legacyRanges.size() - 1; i >= 0; i--) {
                    int[] range = legacyRanges.get(i);
                    text.replace(range[0], range[1], "\u200D");
                }
            } finally {
                isTyping = prevTyping;
            }
            content = text.toString();
        }

        // 1. Clear ONLY Auto Spans (Leave user's Bold/Italic/Color intact)
        AutoColorSpan[] autoSpans = text.getSpans(0, text.length(), AutoColorSpan.class);
        for (AutoColorSpan span : autoSpans)
            text.removeSpan(span);

        RoundedHighlighterSpan[] roundedSpans = text.getSpans(0, text.length(), RoundedHighlighterSpan.class);
        for (RoundedHighlighterSpan span : roundedSpans)
            text.removeSpan(span);

        HiddenSpan[] hiddenSpans = text.getSpans(0, text.length(), HiddenSpan.class);
        for (HiddenSpan span : hiddenSpans)
            text.removeSpan(span);

        // 2. Hide ALL Markers Globally (Robustness)
        java.util.regex.Pattern markerPattern = java.util.regex.Pattern.compile("(\u200C(\\{\\d+\\})?)|\u200D");
        java.util.regex.Matcher markerMatcher = markerPattern.matcher(content);

        while (markerMatcher.find()) {
            text.setSpan(new HiddenSpan(), markerMatcher.start(), markerMatcher.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 3. Bible Verse Styling
        java.util.regex.Pattern versePattern = java.util.regex.Pattern.compile("\u200B(.*?)\u200B",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher verseMatcher = versePattern.matcher(content);

        int defaultVerseColor = (styleEnabled && customMagicColor != 0) ? customMagicColor
                : ContextCompat.getColor(this, R.color.bible_gold); // Default or Custom

        while (verseMatcher.find()) {
            // Hide the \u200B markers
            text.setSpan(new HiddenSpan(), verseMatcher.start(), verseMatcher.start(1),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new HiddenSpan(), verseMatcher.end(1), verseMatcher.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

            // Check if user has already colored this text
            ForegroundColorSpan[] userColors = text.getSpans(verseMatcher.start(1), verseMatcher.end(1),
                    ForegroundColorSpan.class);
            boolean hasUserColor = false;
            for (ForegroundColorSpan span : userColors) {
                if (!(span instanceof AutoColorSpan)) {
                    hasUserColor = true;
                    break;
                }
            }

            // Only apply default gold if no user color is present
            if (!hasUserColor) {
                text.setSpan(new AutoColorSpan(defaultVerseColor), verseMatcher.start(1), verseMatcher.end(1),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            // Apply Custom Background Highlight for Magic Verse
            // REMOVED
        }

        // 4. Highlight Coloring
        // [FIX] Make leading \u200C optional to handle cases where it might be stripped
        // or missing
        // This prevents {0} from being visible if \u200C is lost.
        java.util.regex.Pattern highlightPattern = java.util.regex.Pattern.compile("(?:\u200C)?\\{(\\d+)\\}(.*?)\u200D",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher highlightMatcher = highlightPattern.matcher(content);

        int textColor = ContextCompat.getColor(this, R.color.black);

        while (highlightMatcher.find()) {
            try {
                int colorIndex = Integer.parseInt(highlightMatcher.group(1));

                // Explicitly hide markers with HiddenSpan
                text.setSpan(new HiddenSpan(), highlightMatcher.start(), highlightMatcher.start(2),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new HiddenSpan(), highlightMatcher.end(2), highlightMatcher.end(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

                if (colorIndex >= 0 && colorIndex < highlightColors.length) {
                    int bgColor = highlightColors[colorIndex];

                    // Apply Rounded Highlighter
                    text.setSpan(new RoundedHighlighterSpan(bgColor, 12f),
                            highlightMatcher.start(2),
                            highlightMatcher.end(2),
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } catch (Exception e) {
                android.util.Log.w("NoteActivity", "Error applying highlight span", e);
            }
        }
    }

    private void applyVerseStyling() {
        applyStyling();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadSettings();

        // Restore exact JSON state (including hidden markers) ONLY after process recreation/rotation.
        // Skipping redundant reloads on normal onResume() avoids re-decoding photos,
        // resetting cursor position, or racing with newly captured images.
        if (needsRestoreOnResume && currentNote != null && editTextContent != null) {
            needsRestoreOnResume = false;
            String jsonContent = currentNote.getContent();
            if (com.simplenotes.utils.RichTextUtils.isJson(jsonContent)) {
                isLoading = true;
                try {
                    android.text.Spannable restored = com.simplenotes.utils.RichTextUtils.fromJson(jsonContent, this);
                    editTextContent.setText(restored);
                } finally {
                    isLoading = false;
                }
                refreshInlineImagesAsync();
            }
        }

        // Post to ensure View state restoration is complete before we mess with spans
        if (editTextContent != null) {
            editTextContent.post(() -> applyVerseStyling());
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingCameraRelativePath != null) {
            outState.putString("pending_camera_path", pendingCameraRelativePath);
        }
        if (currentNote != null) {
            currentNote.setTitle(editTextTitle.getText().toString().trim());

            // [FIX] Save EXACT JSON state (with markers) to Bundle
            // Do NOT clean markers here, so we can restore exact state on rotation
            String content = com.simplenotes.utils.RichTextUtils.toJson(editTextContent.getText());
            currentNote.setContent(content);

            outState.putSerializable("current_note", currentNote);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveNote();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Cancel any pending debounced styling to avoid callbacks on a dead Activity
        stylingHandler.removeCallbacks(stylingRunnable);
    }

    private void saveNote() {
        if (currentNote == null)
            return;

        String title = editTextTitle.getText().toString().trim();

        // 1. Clone the text so we don't mess up the editor state
        android.text.Editable currentEditable = editTextContent.getText();
        if (currentEditable == null)
            return;
        SpannableStringBuilder ssb = new SpannableStringBuilder(currentEditable);
        SpannableStringBuilder cleanSsb = new SpannableStringBuilder(ssb);

        // 2. Remove text covered by HiddenSpan (Markers)
        HiddenSpan[] hiddenSpans = cleanSsb.getSpans(0, cleanSsb.length(), HiddenSpan.class);
        java.util.Arrays.sort(hiddenSpans, (o1, o2) -> {
            int s1 = cleanSsb.getSpanStart(o1);
            int s2 = cleanSsb.getSpanStart(o2);
            return Integer.compare(s2, s1);
        });

        for (HiddenSpan span : hiddenSpans) {
            int start = cleanSsb.getSpanStart(span);
            int end = cleanSsb.getSpanEnd(span);
            if (start >= 0 && end <= cleanSsb.length() && start < end) {
                cleanSsb.delete(start, end);
            }
            cleanSsb.removeSpan(span);
        }

        String content = com.simplenotes.utils.RichTextUtils.toJson(cleanSsb);

        currentNote.setTitle(title);
        currentNote.setContent(content);
        currentNote.setTimestamp(System.currentTimeMillis());

        AppExecutors.getInstance().diskIO().execute(() -> {
            database.noteDao().insert(currentNote);
        });
    }

    // [FIX] Re-inject markers into clean text for editing logic compatibility
    private Spannable reinjectMarkers(Spannable s) {
        if (s == null)
            return null;
        SpannableStringBuilder ssb = new SpannableStringBuilder(s);

        RoundedHighlighterSpan[] spans = ssb.getSpans(0, ssb.length(), RoundedHighlighterSpan.class);
        // Sort spans? Order might matter if nested, but highlights usually flat.
        // If we modify text (insert), subsequent spans shift automatically? Yes,
        // SpannableStringBuilder handles it.
        // Valid for standard spans. But RoundedHighlighterSpan is attached to the text.
        // We must iterate backwards to keep indices valid?
        // Actually, if we insert at 10, a span at 20 moves to 25. Correct.
        // A span at 5..15 becomes 5..20? Yes.

        // Loop backwards just in case
        java.util.Arrays.sort(spans, (o1, o2) -> Integer.compare(ssb.getSpanStart(o2), ssb.getSpanStart(o1)));

        for (RoundedHighlighterSpan span : spans) {
            int start = ssb.getSpanStart(span);
            int end = ssb.getSpanEnd(span);
            int color = span.getBackgroundColor();

            // Find color index
            int colorIndex = -1;
            for (int i = 0; i < highlightColors.length; i++) {
                if (highlightColors[i] == color) {
                    colorIndex = i;
                    break;
                }
            }
            if (colorIndex == -1)
                colorIndex = 0; // Default or fallback

            // Insert End Marker first (doesn't shift start)
            ssb.insert(end, "\u200D");
            // Insert Start Marker
            ssb.insert(start, "\u200C{" + colorIndex + "}");

            // Note: The original generic RoundedHighlighterSpan from JSON covers the
            // "clean" text.
            // After insertion, it covers "Marker + Clean + Marker"?
            // Yes, standard behavior is expand-on-insert if strict?
            // Actually, we rely on applyStyling to RE-PARSE everything.
            // So we don't care if the span expands. applyStyling will remove old spans and
            // create new ones.
        }
        return ssb;
    }

    private int[] prependZero(int[] original) {
        int[] result = new int[original.length + 1];
        result[0] = 0; // The "None" value
        System.arraycopy(original, 0, result, 1, original.length);
        return result;
    }

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(SettingsActivity.PREFS_NAME, MODE_PRIVATE);
        styleEnabled = prefs.getBoolean(SettingsActivity.KEY_ENABLED, false);

        if (styleEnabled) {
            customBold = prefs.getBoolean(SettingsActivity.KEY_TEXT_BOLD, false);
            customItalic = prefs.getBoolean(SettingsActivity.KEY_TEXT_ITALIC, false);
            customUnderline = prefs.getBoolean(SettingsActivity.KEY_TEXT_UNDERLINE, false);

            int textIdx = prefs.getInt(SettingsActivity.KEY_TEXT_COLOR_INDEX, 0);
            if (textIdx > 0 && textIdx <= textColors.length)
                customTextColor = textColors[textIdx - 1];

            int magicIdx = prefs.getInt(SettingsActivity.KEY_MAGIC_COLOR_INDEX, 0);
            if (magicIdx > 0 && magicIdx <= textColors.length)
                customMagicColor = textColors[magicIdx - 1];

            // Apply Text Settings
            if (customTextColor != 0)
                editTextContent.setTextColor(customTextColor);

            int style = Typeface.NORMAL;
            if (customBold && customItalic)
                style = Typeface.BOLD_ITALIC;
            else if (customBold)
                style = Typeface.BOLD;
            else if (customItalic)
                style = Typeface.ITALIC;

            editTextContent.setTypeface(Typeface.create(Typeface.DEFAULT, style));

            // Underline is paint flag
            if (customUnderline) {
                editTextContent.getPaint().setUnderlineText(true);
            }
        }
    }

    // ─── Inline Photos (Camera & Gallery) ─────────────────────────────────────

    private void initPhotoLaunchers() {
        takePictureLauncher = registerForActivityResult(
                new ActivityResultContracts.TakePicture(),
                success -> {
                    final String tempRelPath = pendingCameraRelativePath;
                    pendingCameraRelativePath = null;
                    if (tempRelPath == null) {
                        return;
                    }
                    if (!success) {
                        AppExecutors.getInstance().diskIO().execute(() ->
                                ImageStorageUtils.deleteImageFile(getApplicationContext(), tempRelPath));
                        return;
                    }
                    AppExecutors.getInstance().diskIO().execute(() -> {
                        File tempFile = ImageStorageUtils.resolveSafeFile(getApplicationContext(), tempRelPath);
                        if (tempFile == null || !tempFile.exists()) {
                            AppExecutors.getInstance().mainThread().execute(() ->
                                    Toast.makeText(NoteActivity.this, "Captured photo not found", Toast.LENGTH_SHORT).show());
                            return;
                        }
                        try {
                            String savedRelPath = ImageStorageUtils.processAndSaveFile(getApplicationContext(), tempFile);
                            tempFile.delete();
                            AppExecutors.getInstance().mainThread().execute(() -> showPhotoConfirmDialog(savedRelPath));
                        } catch (IOException e) {
                            tempFile.delete();
                            android.util.Log.e("NoteActivity", "Failed to process captured photo", e);
                            AppExecutors.getInstance().mainThread().execute(() ->
                                    Toast.makeText(NoteActivity.this, "Failed to save photo", Toast.LENGTH_SHORT).show());
                        }
                    });
                });

        pickImageLauncher = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri == null) {
                        return;
                    }
                    AppExecutors.getInstance().diskIO().execute(() -> {
                        try {
                            String savedRelPath = ImageStorageUtils.processAndSaveUri(getApplicationContext(), uri);
                            AppExecutors.getInstance().mainThread().execute(() -> showPhotoConfirmDialog(savedRelPath));
                        } catch (IOException e) {
                            android.util.Log.e("NoteActivity", "Failed to process gallery image", e);
                            AppExecutors.getInstance().mainThread().execute(() ->
                                    Toast.makeText(NoteActivity.this, "Failed to load selected photo", Toast.LENGTH_SHORT).show());
                        }
                    });
                });
    }

    private void showPhotoSourceSheet() {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_photo_source, null);
        view.findViewById(R.id.optionCamera).setOnClickListener(v -> {
            sheet.dismiss();
            launchCamera();
        });
        view.findViewById(R.id.optionGallery).setOnClickListener(v -> {
            sheet.dismiss();
            launchGallery();
        });
        sheet.setContentView(view);
        sheet.show();
    }

    private void launchCamera() {
        File tempFile = null;
        try {
            tempFile = ImageStorageUtils.createTempCameraFile(this);
            pendingCameraRelativePath = ImageStorageUtils.toRelativePath(tempFile);
            Uri photoUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", tempFile);
            takePictureLauncher.launch(photoUri);
        } catch (Exception e) {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete();
            }
            pendingCameraRelativePath = null;
            android.util.Log.e("NoteActivity", "Unable to launch camera", e);
            Toast.makeText(this, "Unable to open camera", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchGallery() {
        try {
            pickImageLauncher.launch("image/*");
        } catch (Exception e) {
            android.util.Log.e("NoteActivity", "Unable to launch gallery", e);
            Toast.makeText(this, "Unable to open gallery", Toast.LENGTH_SHORT).show();
        }
    }

    private void showPhotoConfirmDialog(String relativePath) {
        final android.content.Context appContext = getApplicationContext();
        if (isFinishing() || isDestroyed()) {
            AppExecutors.getInstance().diskIO().execute(() ->
                    ImageStorageUtils.deleteImageFile(appContext, relativePath));
            return;
        }

        // Decode preview bitmap off the main thread to avoid UI jank/ANR
        AppExecutors.getInstance().diskIO().execute(() -> {
            final Bitmap bitmap = ImageStorageUtils.loadPreviewBitmap(appContext, relativePath, 1080);
            AppExecutors.getInstance().mainThread().execute(() -> {
                if (isFinishing() || isDestroyed()) {
                    AppExecutors.getInstance().diskIO().execute(() ->
                            ImageStorageUtils.deleteImageFile(appContext, relativePath));
                    return;
                }
                if (bitmap == null) {
                    AppExecutors.getInstance().diskIO().execute(() ->
                            ImageStorageUtils.deleteImageFile(appContext, relativePath));
                    Toast.makeText(NoteActivity.this, "Could not preview photo", Toast.LENGTH_SHORT).show();
                    return;
                }

                View dialogView = getLayoutInflater().inflate(R.layout.dialog_photo_preview, null);
                ImageView preview = dialogView.findViewById(R.id.imageViewPreview);
                MaterialButton btnCancel = dialogView.findViewById(R.id.btnPreviewNegative);
                MaterialButton btnAdd = dialogView.findViewById(R.id.btnPreviewPositive);

                btnCancel.setText("Cancel");
                btnAdd.setText("Add Photo");
                preview.setImageBitmap(bitmap);

                final boolean[] added = { false };
                AlertDialog dialog = new AlertDialog.Builder(NoteActivity.this)
                        .setView(dialogView)
                        .setCancelable(true)
                        .create();

                btnCancel.setOnClickListener(v -> dialog.dismiss());
                btnAdd.setOnClickListener(v -> {
                    added[0] = true;
                    dialog.dismiss();
                    insertPhotoAtCursor(relativePath);
                });
                dialog.setOnDismissListener(d -> {
                    preview.setImageDrawable(null);
                    if (!added[0]) {
                        AppExecutors.getInstance().diskIO().execute(() ->
                                ImageStorageUtils.deleteImageFile(appContext, relativePath));
                    }
                });
                dialog.show();
            });
        });
    }

    private int getEditorMaxImageWidthPx() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        float density = getResources().getDisplayMetrics().density;
        return Math.min(1080, Math.max(240, screenW - Math.round(96f * density)));
    }

    private void insertPhotoAtCursor(String relativePath) {
        android.text.Editable editable = editTextContent.getText();
        if (editable == null) {
            return;
        }

        int maxWidth = getEditorMaxImageWidthPx();
        Drawable drawable = ImageStorageUtils.getCachedDrawableForEditor(this, relativePath, maxWidth);
        boolean needsAsyncLoad = (drawable == null);
        if (needsAsyncLoad) {
            drawable = ImageStorageUtils.createLoadingPlaceholderDrawable(maxWidth);
        }

        int rawStart = Math.max(0, editTextContent.getSelectionStart());
        int rawEnd = Math.max(0, editTextContent.getSelectionEnd());
        int start = Math.min(rawStart, rawEnd);
        int end = Math.max(rawStart, rawEnd);

        boolean prevTyping = isTyping;
        isTyping = true;
        try {
            if (start != end && end <= editable.length()) {
                editable.delete(start, end);
            }
            int insertPos = Math.min(start, editable.length());
            if (insertPos > 0 && editable.charAt(insertPos - 1) != '\n') {
                editable.insert(insertPos, "\n");
                insertPos++;
            }
            editable.insert(insertPos, String.valueOf(ImageStorageUtils.OBJECT_REPLACEMENT_CHAR));
            editable.setSpan(new NoteImageSpan(drawable, relativePath),
                    insertPos, insertPos + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int afterImg = insertPos + 1;
            editable.insert(afterImg, "\n");
            editTextContent.setSelection(Math.min(afterImg + 1, editable.length()));
        } finally {
            isTyping = prevTyping;
        }

        saveNote();
        if (needsAsyncLoad) {
            refreshInlineImagesAsync();
        }
    }

    private void refreshInlineImagesAsync() {
        final android.text.Editable editable = editTextContent.getText();
        if (editable == null || editable.length() == 0) {
            return;
        }
        final NoteImageSpan[] spans = editable.getSpans(0, editable.length(), NoteImageSpan.class);
        if (spans == null || spans.length == 0) {
            return;
        }
        final int maxWidth = getEditorMaxImageWidthPx();
        final android.content.Context appContext = getApplicationContext();
        final java.util.List<NoteImageSpan> toLoad = new java.util.ArrayList<>();
        for (NoteImageSpan span : spans) {
            if (ImageStorageUtils.getCachedDrawableForEditor(appContext, span.getRelativePath(), maxWidth) == null) {
                toLoad.add(span);
            }
        }
        if (toLoad.isEmpty()) {
            return;
        }
        AppExecutors.getInstance().diskIO().execute(() -> {
            for (NoteImageSpan span : toLoad) {
                final String relPath = span.getRelativePath();
                final Drawable loaded = ImageStorageUtils.loadDrawableForEditor(appContext, relPath, maxWidth);
                AppExecutors.getInstance().mainThread().execute(() -> {
                    if (isFinishing() || isDestroyed() || editTextContent == null) {
                        return;
                    }
                    android.text.Editable current = editTextContent.getText();
                    if (current == null) {
                        return;
                    }
                    int start = current.getSpanStart(span);
                    int end = current.getSpanEnd(span);
                    if (start >= 0 && end > start && end <= current.length()) {
                        boolean prevTyping = isTyping;
                        isTyping = true;
                        try {
                            current.removeSpan(span);
                            current.setSpan(new NoteImageSpan(loaded, relPath),
                                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        } finally {
                            isTyping = prevTyping;
                        }
                        editTextContent.requestLayout();
                        editTextContent.invalidate();
                    }
                });
            }
        });
    }

    private void setupInlineImageClickListener() {
        final float tapSlopPx = 16f * getResources().getDisplayMetrics().density;
        editTextContent.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                photoTouchDownX = event.getX();
                photoTouchDownY = event.getY();
                return false;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float dx = Math.abs(event.getX() - photoTouchDownX);
                float dy = Math.abs(event.getY() - photoTouchDownY);
                if (dx <= tapSlopPx && dy <= tapSlopPx) {
                    NoteImageSpan tapped = findTappedImageSpan(event.getX(), event.getY());
                    if (tapped != null) {
                        showPhotoViewerDialog(tapped);
                        return true;
                    }
                }
            }
            return false;
        });
    }

    private NoteImageSpan findTappedImageSpan(float touchX, float touchY) {
        android.text.Layout layout = editTextContent.getLayout();
        android.text.Editable editable = editTextContent.getText();
        if (layout == null || editable == null || editable.length() == 0) {
            return null;
        }

        int x = (int) touchX - editTextContent.getTotalPaddingLeft() + editTextContent.getScrollX();
        int y = (int) touchY - editTextContent.getTotalPaddingTop() + editTextContent.getScrollY();
        if (x < 0 || y < 0) {
            return null;
        }

        int line = layout.getLineForVertical(y);
        if (line < 0 || line >= layout.getLineCount()) {
            return null;
        }
        if (y < layout.getLineTop(line) || y > layout.getLineBottom(line)) {
            return null;
        }
        if (x > layout.getLineRight(line)) {
            return null;
        }

        int offset = layout.getOffsetForHorizontal(line, x);
        NoteImageSpan[] spans = editable.getSpans(offset, offset, NoteImageSpan.class);
        if (spans.length > 0) {
            return spans[0];
        }
        if (offset > 0) {
            spans = editable.getSpans(offset - 1, offset, NoteImageSpan.class);
            if (spans.length > 0) {
                return spans[0];
            }
        }
        return null;
    }

    private void showPhotoViewerDialog(NoteImageSpan span) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        final String relativePath = span.getRelativePath();
        final android.content.Context appContext = getApplicationContext();

        // Decode viewer bitmap off the main thread
        AppExecutors.getInstance().diskIO().execute(() -> {
            final Bitmap bitmap = ImageStorageUtils.loadPreviewBitmap(appContext, relativePath, 1280);
            AppExecutors.getInstance().mainThread().execute(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                View dialogView = getLayoutInflater().inflate(R.layout.dialog_photo_preview, null);
                ImageView preview = dialogView.findViewById(R.id.imageViewPreview);
                MaterialButton btnClose = dialogView.findViewById(R.id.btnPreviewNegative);
                MaterialButton btnDelete = dialogView.findViewById(R.id.btnPreviewPositive);

                btnClose.setText("Close");
                btnDelete.setText("Delete");

                if (bitmap != null) {
                    preview.setImageBitmap(bitmap);
                } else {
                    preview.setImageDrawable(span.getDrawable());
                }

                AlertDialog dialog = new AlertDialog.Builder(NoteActivity.this)
                        .setView(dialogView)
                        .setCancelable(true)
                        .create();

                btnClose.setOnClickListener(v -> dialog.dismiss());
                btnDelete.setOnClickListener(v -> {
                    dialog.dismiss();
                    removeInlineImage(span);
                });
                dialog.setOnDismissListener(d -> preview.setImageDrawable(null));
                dialog.show();
            });
        });
    }

    private void removeInlineImage(NoteImageSpan span) {
        android.text.Editable editable = editTextContent.getText();
        if (editable == null) {
            return;
        }
        int start = editable.getSpanStart(span);
        int end = editable.getSpanEnd(span);
        if (start < 0 || end <= start || end > editable.length()) {
            return;
        }
        String relativePath = span.getRelativePath();
        final android.content.Context appContext = getApplicationContext();

        boolean prevTyping = isTyping;
        isTyping = true;
        try {
            editable.removeSpan(span);
            int delEnd = end;
            if (delEnd < editable.length() && editable.charAt(delEnd) == '\n') {
                delEnd++;
            }
            editable.delete(start, delEnd);
        } finally {
            isTyping = prevTyping;
        }

        AppExecutors.getInstance().diskIO().execute(() ->
                ImageStorageUtils.deleteImageFile(appContext, relativePath));
        saveNote();
    }
}