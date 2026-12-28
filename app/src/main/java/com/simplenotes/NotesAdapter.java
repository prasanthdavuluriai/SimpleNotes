package com.simplenotes;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class NotesAdapter extends RecyclerView.Adapter<NotesAdapter.NoteViewHolder> {

    // Static to avoid creating a new instance per list item scroll
    private static final SimpleDateFormat DATE_FORMAT =
            new SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault());

    private final List<Note> notes;
    private OnNoteClickListener onNoteClickListener;
    private OnNoteActionListener onNoteActionListener;

    public interface OnNoteClickListener {
        void onNoteClick(Note note);
    }

    public interface OnNoteActionListener {
        void onAction(Note note, Action action);
    }

    public enum Action {
        DELETE,
        PIN,
        UNPIN,
        SHARE
    }

    public NotesAdapter(List<Note> notes) {
        this.notes = notes != null ? new ArrayList<>(notes) : new ArrayList<>();
    }

    public void setOnNoteClickListener(OnNoteClickListener listener) {
        this.onNoteClickListener = listener;
    }

    public void setOnNoteActionListener(OnNoteActionListener listener) {
        this.onNoteActionListener = listener;
    }

    /**
     * Updates the list using DiffUtil for smooth, efficient animations
     * instead of notifyDataSetChanged() which redraws everything.
     */
    public void updateNotes(List<Note> newNotes) {
        if (newNotes == null) newNotes = new ArrayList<>();
        DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(new NotesDiffCallback(this.notes, newNotes));
        this.notes.clear();
        this.notes.addAll(newNotes);
        diffResult.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public NoteViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_note, parent, false);
        return new NoteViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull NoteViewHolder holder, int position) {
        holder.bind(notes.get(position));
    }

    @Override
    public int getItemCount() {
        return notes.size();
    }

    class NoteViewHolder extends RecyclerView.ViewHolder {
        private final TextView textViewTitle;
        private final TextView textViewContent;
        private final TextView textViewTimestamp;
        private final android.widget.ImageView imageViewPin;
        private final android.widget.ImageButton buttonMore;

        public NoteViewHolder(@NonNull View itemView) {
            super(itemView);
            textViewTitle = itemView.findViewById(R.id.textViewTitle);
            textViewContent = itemView.findViewById(R.id.textViewContent);
            textViewTimestamp = itemView.findViewById(R.id.textViewTimestamp);
            imageViewPin = itemView.findViewById(R.id.imageViewPin);
            buttonMore = itemView.findViewById(R.id.buttonMore);

            itemView.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (onNoteClickListener != null && pos != RecyclerView.NO_POSITION && pos < notes.size()) {
                    onNoteClickListener.onNoteClick(notes.get(pos));
                }
            });

            buttonMore.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION && pos < notes.size()) {
                    showPopupMenu(v, notes.get(pos));
                }
            });
        }

        private void showPopupMenu(View view, Note note) {
            android.widget.PopupMenu popup = new android.widget.PopupMenu(view.getContext(), view);
            popup.getMenu().add(0, 1, 0, note.isPinned() ? "Unpin" : "Pin");
            popup.getMenu().add(0, 2, 0, "Share");
            popup.getMenu().add(0, 3, 0, "Delete");

            popup.setOnMenuItemClickListener(item -> {
                if (onNoteActionListener == null) return false;
                switch (item.getItemId()) {
                    case 1:
                        onNoteActionListener.onAction(note, note.isPinned() ? Action.UNPIN : Action.PIN);
                        return true;
                    case 2:
                        onNoteActionListener.onAction(note, Action.SHARE);
                        return true;
                    case 3:
                        onNoteActionListener.onAction(note, Action.DELETE);
                        return true;
                    default:
                        return false;
                }
            });
            popup.show();
        }

        public void bind(Note note) {
            if (note == null) return;

            String title = note.getTitle();
            textViewTitle.setText((title == null || title.isEmpty()) ? "Untitled" : title);

            String content = note.getContent();
            if (content == null || content.isEmpty()) {
                textViewContent.setText("No content");
            } else if (content.trim().startsWith("{")) {
                // JSON format: extract plain text for preview
                try {
                    org.json.JSONObject json = new org.json.JSONObject(content);
                    String preview = json.optString("text", "");
                    // Strip any lingering invisible markers and label inline photos for preview
                    preview = preview.replaceAll("\u200C(\\{\\d+\\})?|\u200D|\u200B", "")
                            .replace("\uFFFC", "[Photo]")
                            .trim();
                    textViewContent.setText(preview.isEmpty() ? "No content" : preview);
                } catch (Exception e) {
                    android.util.Log.w("NotesAdapter", "Failed to parse note JSON for preview", e);
                    textViewContent.setText("No content");
                }
            } else {
                // Legacy HTML or plain text
                CharSequence styledText = android.text.Html.fromHtml(content,
                        android.text.Html.FROM_HTML_MODE_LEGACY);
                String cleanText = styledText.toString()
                        .replaceAll("\u200C(\\{\\d+\\})?|\u200D|\u200B", "")
                        .replace("\uFFFC", "[Photo]")
                        .trim();
                textViewContent.setText(cleanText.isEmpty() ? "No content" : cleanText);
            }

            textViewTimestamp.setText(DATE_FORMAT.format(new Date(note.getTimestamp())));
            imageViewPin.setVisibility(note.isPinned() ? View.VISIBLE : View.GONE);
        }
    }

    // ─── DiffUtil Callback ────────────────────────────────────────────────────

    private static class NotesDiffCallback extends DiffUtil.Callback {
        private final List<Note> oldList;
        private final List<Note> newList;

        NotesDiffCallback(List<Note> oldList, List<Note> newList) {
            this.oldList = oldList;
            this.newList = newList;
        }

        @Override
        public int getOldListSize() {
            return oldList.size();
        }

        @Override
        public int getNewListSize() {
            return newList.size();
        }

        @Override
        public boolean areItemsTheSame(int oldPos, int newPos) {
            // Notes are "the same item" if they share the same DB id
            return oldList.get(oldPos).getId() == newList.get(newPos).getId();
        }

        @Override
        public boolean areContentsTheSame(int oldPos, int newPos) {
            Note o = oldList.get(oldPos);
            Note n = newList.get(newPos);
            return o.getTimestamp() == n.getTimestamp()
                    && o.isPinned() == n.isPinned()
                    && Objects.equals(o.getTitle(), n.getTitle())
                    && Objects.equals(o.getContent(), n.getContent());
        }
    }
}