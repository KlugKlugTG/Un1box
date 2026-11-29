package org.un1box.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPathsTest {
    @Test
    fun childAndParentRoundTrip() {
        assertEquals("/var", GuestPaths.child("/", "var"))
        assertEquals("/var/mobile", GuestPaths.child("/var", "mobile"))
        assertEquals("/var", GuestPaths.parent("/var/mobile"))
        assertEquals("/", GuestPaths.parent("/var"))
        assertEquals("/", GuestPaths.parent("/"))
        assertEquals("mobile", GuestPaths.name("/var/mobile"))
    }

    @Test
    fun pathRulesMatchTheHelper() {
        assertTrue(GuestPaths.isValidPath("/"))
        assertTrue(GuestPaths.isValidPath("/var/mobile/Media"))
        assertFalse(GuestPaths.isValidPath(""))
        assertFalse(GuestPaths.isValidPath("var"))
        assertFalse(GuestPaths.isValidPath("/var/"))
        assertFalse(GuestPaths.isValidPath("/var//mobile"))
        assertFalse(GuestPaths.isValidPath("/var/../etc"))
        assertFalse(GuestPaths.isValidPath("/var/./mobile"))
        assertFalse(GuestPaths.isValidPath("/" + "a".repeat(GuestPaths.MAX_PATH)))
        assertTrue(GuestPaths.isValidPath("/" + "a".repeat(GuestPaths.MAX_PATH - 1)))
    }

    @Test
    fun namesAreOnePlainPathPart() {
        assertTrue(GuestPaths.isValidName("photo.jpg"))
        assertTrue(GuestPaths.isValidName("a b (2).txt"))
        assertFalse(GuestPaths.isValidName(""))
        assertFalse(GuestPaths.isValidName("   "))
        assertFalse(GuestPaths.isValidName("."))
        assertFalse(GuestPaths.isValidName(".."))
        assertFalse(GuestPaths.isValidName("a/b"))
        assertFalse(GuestPaths.isValidName("a\nb"))
        assertFalse(GuestPaths.isValidName("a".repeat(GuestPaths.MAX_NAME_BYTES + 1)))
    }

    @Test
    fun safeNameMakesAnyNameValid() {
        for (raw in listOf("", "..", "a/b", "tab\there", "x".repeat(400) + ".ipa")) {
            assertTrue(raw, GuestPaths.isValidName(GuestPaths.safeName(raw)))
        }
        assertEquals("a_b", GuestPaths.safeName("a/b"))
        assertTrue(GuestPaths.safeName("x".repeat(400) + ".ipa").endsWith(".ipa"))
    }

    @Test
    fun crumbsWalkFromTheRoot() {
        assertEquals(listOf("/" to "/"), GuestPaths.crumbs("/"))
        assertEquals(listOf("/" to "/", "var" to "/var", "mobile" to "/var/mobile"), GuestPaths.crumbs("/var/mobile"))
    }

    @Test
    fun withinIsAboutWholeParts() {
        assertTrue(GuestPaths.isWithin("/var/mobile", "/var"))
        assertTrue(GuestPaths.isWithin("/var", "/var"))
        assertFalse(GuestPaths.isWithin("/variable", "/var"))
        assertTrue(GuestPaths.isWithin("/anything", "/"))
    }

    @Test
    fun uniqueNameKeepsTheExtension() {
        assertEquals("a.txt", GuestPaths.uniqueName(emptySet(), "a.txt"))
        assertEquals("a (2).txt", GuestPaths.uniqueName(setOf("a.txt"), "a.txt"))
        assertEquals("a (3).txt", GuestPaths.uniqueName(setOf("a.txt", "a (2).txt"), "a.txt"))
        assertEquals("Makefile (2)", GuestPaths.uniqueName(setOf("Makefile"), "Makefile"))
        assertEquals(".hidden (2)", GuestPaths.uniqueName(setOf(".hidden"), ".hidden"))
    }

    @Test
    fun foldersAndLinksComeFirstThenByNameIgnoringCase() {
        fun entry(name: String, kind: GuestEntryKind) = GuestEntry(name, kind, 0, 0, null)
        val sorted = GuestPaths.sorted(listOf(
            entry("b.txt", GuestEntryKind.FILE), entry("Zed", GuestEntryKind.DIRECTORY),
            entry("A.txt", GuestEntryKind.FILE), entry("alpha", GuestEntryKind.DIRECTORY), entry("lnk", GuestEntryKind.LINK)))
        assertEquals(listOf("alpha", "lnk", "Zed", "A.txt", "b.txt"), sorted.map { it.name })
    }

    @Test
    fun entryKindsParseWhatTheHelperSays() {
        assertEquals(GuestEntryKind.DIRECTORY, GuestEntryKind.of("dir"))
        assertEquals(GuestEntryKind.FILE, GuestEntryKind.of("file"))
        assertEquals(GuestEntryKind.LINK, GuestEntryKind.of("link"))
        assertEquals(GuestEntryKind.OTHER, GuestEntryKind.of("other"))
        assertEquals(GuestEntryKind.OTHER, GuestEntryKind.of(""))
    }
}
