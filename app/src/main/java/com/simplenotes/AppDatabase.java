package com.simplenotes;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

@Database(entities = { Note.class, Verse.class, BibleVersion.class }, version = 3, exportSchema = true)
public abstract class AppDatabase extends RoomDatabase {
    public abstract NoteDao noteDao();

    public abstract BibleDao bibleDao();

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE notes ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0");
        }
    };

    static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS `verses` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`translationId` TEXT, "
                    + "`book` TEXT, "
                    + "`chapter` INTEGER NOT NULL, "
                    + "`verse` INTEGER NOT NULL, "
                    + "`text` TEXT)");
            database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "`index_verses_translationId_book_chapter_verse` "
                    + "ON `verses` (`translationId`, `book`, `chapter`, `verse`)");
            database.execSQL("CREATE TABLE IF NOT EXISTS `bible_versions` ("
                    + "`id` TEXT NOT NULL, "
                    + "`name` TEXT, "
                    + "`isDownloaded` INTEGER NOT NULL, "
                    + "PRIMARY KEY(`id`))");
        }
    };

    private static AppDatabase INSTANCE;

    public static AppDatabase getDatabase(Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(context.getApplicationContext(),
                            AppDatabase.class, "notes-db")
                            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}
