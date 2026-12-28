package com.simplenotes;

import com.simplenotes.api.BibleDownloader;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NoteAndBibleDataTest {

    @Test
    public void testNoteConstructorsAndPinState() {
        Note empty = new Note();
        assertEquals("", empty.getTitle());
        assertEquals("", empty.getContent());
        assertFalse(empty.isPinned());
        assertTrue(empty.getId() > 0);
        assertTrue(empty.getTimestamp() > 0);

        Note note = new Note(42L, "Psalm 23", "The Lord is my shepherd", 1000L);
        assertEquals(42L, note.getId());
        assertEquals("Psalm 23", note.getTitle());
        assertEquals("The Lord is my shepherd", note.getContent());
        assertEquals(1000L, note.getTimestamp());

        note.setPinned(true);
        assertTrue(note.isPinned());
    }

    @Test
    public void testBibleDataHasUnique66CanonicalBooks() {
        assertEquals(66, BibleData.BOOKS.length);
        Set<String> seen = new HashSet<>();
        for (String book : BibleData.BOOKS) {
            assertFalse("Blank book name", book == null || book.trim().isEmpty());
            assertTrue("Duplicate book: " + book, seen.add(book));
        }
        assertEquals("Genesis", BibleData.BOOKS[0]);
        assertEquals("Revelation", BibleData.BOOKS[65]);
    }

    @Test
    public void testBibleDownloaderSupportedVersions() {
        assertTrue(BibleDownloader.isVersionSupported("kjv"));
        assertTrue(BibleDownloader.isVersionSupported("niv"));
        assertTrue(BibleDownloader.isVersionSupported("nlt"));
        assertTrue(BibleDownloader.isVersionSupported("tel"));

        // Online-only seeded versions
        assertFalse(BibleDownloader.isVersionSupported("web"));
        assertFalse(BibleDownloader.isVersionSupported("asv"));
        assertFalse(BibleDownloader.isVersionSupported("cherokee"));
    }
}
