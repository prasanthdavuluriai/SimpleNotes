# Bible Notes (SimpleNotes)

An Android Java note-taking app tailored for Bible study, featuring rich text formatting, inline Bible verse lookup ("Magic Fetch"), offline translations, customizable styling, and Google Drive cloud backup.

- **Package**: `com.simplenotes`
- **Version**: `2.0 (Final)` (`versionCode 4`)
- **SDK**: `minSdk 21` / `compileSdk 33` / `targetSdk 33`
- **Language / Tooling**: Java 8, Android Gradle Plugin `8.1.0`, Room `2.5.2`, Retrofit `2.9.0`, Material Components `1.9.0`, Google Drive API v3

## Features

- **Notes Management**: Persistent Room SQLite database (`notes-db`, schema v3 with explicit migrations), `DiffUtil`-backed `RecyclerView`, live search across titles and content, pin/unpin ordering, delete confirmation with Undo `Snackbar`, and HTML note export/sharing via `FileProvider`.
- **Rich Text Editor**: Bold, italic, underline, 12 text colors, and 6 rounded highlighter colors (`RoundedHighlighterSpan`) via a horizontal toolbar and `ColorBottomSheet`. Supports sticky typing styles, debounced styling updates, JSON span serialization (`RichTextUtils`) with legacy HTML fallback, and state preservation across rotation.
- **Bible Verse Lookup ("Magic Fetch")**: Type `@Book ch:v` or `@Book ch:v-v` with book-name autocomplete (`BibleTokenizer`), or select text and tap **"Refer to.."** in the floating action menu. Fetches verses online via `https://bible-api.com/` or locally from downloaded translations.
- **Offline Bible Translations**: Download full translations from GitHub into Room for offline lookup (KJV, BBE, NIV, NLT, Arabic, Chinese, Esperanto, Finnish, French, German, Greek, Korean, Portuguese, Romanian, Russian, Spanish, Vietnamese, and Telugu). `WEB`, `ASV`, and `Cherokee` are labeled **(Online only)** because no offline dataset URL is configured.
- **Style Settings**: Toggle default note styling, bold/italic/underline defaults, and custom text and magic-verse colors in `SettingsActivity` (`SharedPreferences`: `note_style_prefs`).
- **Google Drive Cloud Backup & Restore**: Sign in via Google Play Services Auth (`DriveScopes.DRIVE_APPDATA`) to back up and restore `simplenotes_backup.json` in Drive's hidden app data folder, using timestamp-based merge conflict resolution.

## Project Structure

```
SimpleNotes/
├── .github/workflows/build.yml        # CI workflow (debug APK, release APK, AAB)
├── app/
│   ├── build.gradle                   # App config, Room schema export, optional release signing
│   ├── proguard-rules.pro             # Keep rules for Room, Gson/Retrofit, and Drive API
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/simplenotes/
│       │   │   ├── AppDatabase.java           # Room DB (v3) with MIGRATION_1_2 & MIGRATION_2_3
│       │   │   ├── AppExecutors.java          # Disk/network/main-thread executors
│       │   │   ├── Note.java / NoteDao.java   # Notes entity & DAO
│       │   │   ├── NotesListActivity.java     # Main list, search, delete+undo, share
│       │   │   ├── NotesAdapter.java          # DiffUtil adapter & popup menu
│       │   │   ├── NoteActivity.java          # Editor, formatting, Magic Fetch, save/restore
│       │   │   ├── RichEditText.java          # Selection callback, "Refer to..", tokenizer filter
│       │   │   ├── ColorBottomSheet.java      # Color swatch picker sheet
│       │   │   ├── RoundedHighlighterSpan.java / HiddenSpan.java / AutoColorSpan.java
│       │   │   ├── BibleData.java / BibleDao.java / Verse.java / BibleVersion.java
│       │   │   ├── BibleVersionSheet.java     # Version switcher & offline downloader UI
│       │   │   ├── SettingsActivity.java      # Default styles & Drive backup controls
│       │   │   ├── api/
│       │   │   │   ├── ApiClient.java / BibleApiService.java / BibleResponse.java
│       │   │   │   └── BibleDownloader.java   # Bulk & per-book offline Bible downloader
│       │   │   └── utils/
│       │   │       ├── RichTextUtils.java     # JSON <-> Spannable serializer
│       │   │       └── GoogleDriveBackupManager.java
│       │   └── res/                           # Layouts, drawables, colors, strings, themes
│       └── test/java/com/simplenotes/         # JUnit + Robolectric unit tests
├── BIbleNotesPRD.pdf                  # Product requirements document
├── sanitize_logo.ps1                  # Helper script to re-encode app_logo.png
├── build.gradle / settings.gradle / gradle.properties
└── gradlew / gradlew.bat
```

## Building

### Local Build

```bash
# Debug APK
./gradlew assembleDebug

# Release APK (unsigned unless signing env vars are set)
./gradlew assembleRelease

# Android App Bundle
./gradlew bundleRelease

# Unit tests
./gradlew testDebugUnitTest
```

### Release Signing

`app/build.gradle` configures release signing from environment variables when all four are set:

- `KEYSTORE_PATH`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

When omitted, `assembleRelease` produces an unsigned APK (`app/build/outputs/apk/release/app-release-unsigned.apk`), matching the CI artifact upload path in `.github/workflows/build.yml`. Note that `minifyEnabled` is currently `false`; ProGuard keep rules are prepared in `app/proguard-rules.pro` for future enablement after device testing.

### Re-encoding the App Logo

```powershell
.\sanitize_logo.ps1 -Source "path\to\logo.png"
```

Outputs to `app\src\main\res\drawable\app_logo.png` by default (override with `-Destination`).

## Testing

Unit tests live under `app/src/test/java/com/simplenotes/` and use JUnit 4 with Robolectric (`RichTextUtilsTest`, `NoteAndBibleDataTest`).

## Database Schema & Migrations

Room exports schemas to `app/schemas/` (`exportSchema = true`). Existing migrations preserve user data across upgrades:

- **v1 → v2**: Adds `notes.isPinned` (`INTEGER NOT NULL DEFAULT 0`).
- **v2 → v3**: Creates `verses` (with unique index on `translationId, book, chapter, verse`) and `bible_versions`.
