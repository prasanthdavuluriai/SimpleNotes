package com.simplenotes;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.ImageButton;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import java.util.ArrayList;
import java.util.List;
import android.net.Uri;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public class NotesListActivity extends AppCompatActivity {
    private RecyclerView recyclerViewNotes;
    private FloatingActionButton fabAddNote;
    private TextView textViewEmpty;
    private EditText editTextSearch;
    private NotesAdapter notesAdapter;
    private AppDatabase database;

    // Holds the full unfiltered list so search can filter locally without extra DB calls
    private List<Note> allNotes = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notes_list);

        database = AppDatabase.getDatabase(this);

        initViews();
        setupRecyclerView();
        setupFab();
        setupSearch();
        loadNotes();
    }

    private void initViews() {
        // Single source of truth for each view — no duplicate findViewByIds
        recyclerViewNotes = findViewById(R.id.recyclerViewNotes);
        fabAddNote = findViewById(R.id.fabAddNote);
        textViewEmpty = findViewById(R.id.textViewEmpty);
        editTextSearch = findViewById(R.id.editTextSearch);

        ImageButton btnSettings = findViewById(R.id.btnSettings);
        btnSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
    }

    private void setupRecyclerView() {
        recyclerViewNotes.setLayoutManager(new LinearLayoutManager(this));
        notesAdapter = new NotesAdapter(null);
        notesAdapter.setOnNoteClickListener(this::openNoteActivity);
        notesAdapter.setOnNoteActionListener(this::handleNoteAction);
        recyclerViewNotes.setAdapter(notesAdapter);
    }

    private void setupSearch() {
        editTextSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                filterNotes(s.toString().trim());
            }
        });
    }

    /** Filters the already-loaded list in memory — no extra DB call needed. */
    private void filterNotes(String query) {
        if (query.isEmpty()) {
            notesAdapter.updateNotes(allNotes);
            updateEmptyState(allNotes);
            return;
        }

        String lower = query.toLowerCase();
        List<Note> filtered = new ArrayList<>();
        for (Note note : allNotes) {
            String title = note.getTitle() != null ? note.getTitle().toLowerCase() : "";
            String content = note.getContent() != null ? note.getContent().toLowerCase() : "";
            if (title.contains(lower) || content.contains(lower)) {
                filtered.add(note);
            }
        }
        notesAdapter.updateNotes(filtered);
        updateEmptyState(filtered);
    }

    private void openNoteActivity(Note note) {
        Intent intent = new Intent(this, NoteActivity.class);
        intent.putExtra("note", note);
        intent.putExtra("isNewNote", false);
        startActivity(intent);
    }

    private void setupFab() {
        fabAddNote.setOnClickListener(v -> {
            Intent intent = new Intent(this, NoteActivity.class);
            intent.putExtra("isNewNote", true);
            startActivity(intent);
        });
    }

    private void handleNoteAction(Note note, NotesAdapter.Action action) {
        switch (action) {
            case DELETE:
                confirmDeleteNote(note);
                break;
            case PIN:
                togglePin(note, true);
                break;
            case UNPIN:
                togglePin(note, false);
                break;
            case SHARE:
                shareNoteAsFile(note);
                break;
        }
    }

    /**
     * Shows a confirmation dialog before deleting, then offers an Undo Snackbar.
     * This prevents accidental permanent data loss.
     */
    private void confirmDeleteNote(Note note) {
        String title = (note.getTitle() == null || note.getTitle().isEmpty()) ? "Untitled" : note.getTitle();
        new AlertDialog.Builder(this)
                .setTitle("Delete Note")
                .setMessage("Delete \"" + title + "\"? This cannot be undone.")
                .setPositiveButton("Delete", (dialog, which) -> deleteNoteWithUndo(note))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteNoteWithUndo(Note note) {
        final android.content.Context appContext = getApplicationContext();
        final List<String> imagePaths = com.simplenotes.utils.ImageStorageUtils
                .extractImagePathsFromJson(note.getContent());

        // Optimistically remove from UI
        allNotes.remove(note);
        filterNotes(editTextSearch.getText().toString().trim());

        Snackbar.make(recyclerViewNotes, "Note deleted", Snackbar.LENGTH_LONG)
                .setAction("UNDO", v -> {
                    // Re-add to top of list and save back to DB
                    allNotes.add(0, note);
                    filterNotes(editTextSearch.getText().toString().trim());
                    AppExecutors.getInstance().diskIO().execute(() ->
                            database.noteDao().insert(note));
                })
                .addCallback(new Snackbar.Callback() {
                    @Override
                    public void onDismissed(Snackbar snackbar, int event) {
                        // Committed — only actually delete from DB & disk if user did NOT undo
                        if (event != DISMISS_EVENT_ACTION) {
                            AppExecutors.getInstance().diskIO().execute(() -> {
                                database.noteDao().delete(note);
                                com.simplenotes.utils.ImageStorageUtils.deleteImages(appContext, imagePaths);
                            });
                        }
                    }
                })
                .show();
    }

    private void shareNoteAsFile(Note note) {
        try {
            File cachePath = new File(getCacheDir(), "shared_notes");
            cachePath.mkdirs();

            String safeTitle = (note.getTitle() == null || note.getTitle().isEmpty()) ? "Untitled" : note.getTitle();
            String fileName = safeTitle.replaceAll("[^a-zA-Z0-9.\\-]", "_") + ".html";
            File newFile = new File(cachePath, fileName);

            String rawContent = note.getContent() == null ? "" : note.getContent();
            String finalContent;

            if (com.simplenotes.utils.RichTextUtils.isJson(rawContent)) {
                try {
                    android.text.Spannable text = com.simplenotes.utils.RichTextUtils.fromJson(rawContent);
                    finalContent = android.text.Html.toHtml(text,
                            android.text.Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE);
                } catch (Exception e) {
                    finalContent = rawContent;
                }
            } else {
                finalContent = rawContent;
            }

            try (FileOutputStream stream = new FileOutputStream(newFile)) {
                stream.write(finalContent.getBytes());
            }

            Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", newFile);
            if (contentUri != null) {
                Intent shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                shareIntent.setDataAndType(contentUri, "text/html");
                shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
                startActivity(Intent.createChooser(shareIntent, "Share Note via"));
            }

        } catch (IOException e) {
            android.util.Log.e("NotesListActivity", "Error sharing note", e);
            Toast.makeText(this, "Error sharing note", Toast.LENGTH_SHORT).show();
        }
    }

    private void togglePin(Note note, boolean pin) {
        note.setPinned(pin);
        AppExecutors.getInstance().diskIO().execute(() -> {
            database.noteDao().update(note);
            loadNotes();
        });
    }

    private void loadNotes() {
        AppExecutors.getInstance().diskIO().execute(() -> {
            List<Note> notes = database.noteDao().getAllNotes();
            AppExecutors.getInstance().mainThread().execute(() -> {
                allNotes.clear();
                if (notes != null) allNotes.addAll(notes);
                // Re-apply any active search filter after refresh
                filterNotes(editTextSearch != null ? editTextSearch.getText().toString().trim() : "");
                updateEmptyState(allNotes);
            });
        });
    }

    private void updateEmptyState(List<Note> notes) {
        boolean empty = notes == null || notes.isEmpty();
        recyclerViewNotes.setVisibility(empty ? View.GONE : View.VISIBLE);
        textViewEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadNotes();
    }
}