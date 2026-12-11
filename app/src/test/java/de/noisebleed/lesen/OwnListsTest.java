package de.noisebleed.lesen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import de.noisebleed.lesen.words.OwnLists;
import de.noisebleed.lesen.words.WordList;

/** Dieselben Fälle wie die Tests zu parseOwnList in web/test/lesen.test.mjs. */
public class OwnListsTest {

    @Test
    public void oneWordPerLineTitleFromFileName() {
        WordList l = OwnLists.parse("﻿und\r\n\r\n  oder \r\nE-Mail\r\nund\r\n# Kommentar\r\n", "Meine_Wörter.txt");
        assertEquals("eigene-meine-woerter", l.id);
        assertEquals("Meine Wörter", l.title);
        assertEquals("Eigene Liste", l.description);
        assertEquals(60, l.seconds);
        assertEquals(Arrays.asList("und", "oder", "E-Mail"), l.words);
        assertTrue(l.pairs.isEmpty());
        assertTrue(OwnLists.isOwn(l));
    }

    @Test
    public void twoWordsPerLineArePairsWithHeaders() {
        WordList l = OwnLists.parse("# Titel: Tiere\n# Sekunden: 90\nHaus\u00A0Maus\nKuh, Schuh\nTanne – Kanne\n"
                + "Tanne\tWanne\nMaus;Haus\nRabe - Gabe\n", "x.txt");
        assertEquals("eigene-tiere", l.id);
        assertEquals("Tiere", l.title);
        assertEquals(90, l.seconds);
        assertEquals(Arrays.asList(Arrays.asList("Haus", "Maus"), Arrays.asList("Kuh", "Schuh"),
                Arrays.asList("Tanne", "Kanne"), Arrays.asList("Tanne", "Wanne"), Arrays.asList("Rabe", "Gabe")),
                l.pairs);
        assertEquals(Arrays.asList("Haus", "Maus", "Kuh", "Schuh", "Tanne", "Kanne", "Wanne", "Rabe", "Gabe"),
                l.words);
    }

    private static void fails(String text, String part) {
        try {
            OwnLists.parse(text, "a.txt");
            fail("kein Fehler für " + part);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(part));
        }
    }

    @Test
    public void errorsNameTheLine() {
        fails("Haus Maus\nKuh\n", "Zeile 2");
        fails("und\nHaus Maus", "Zeile 2");
        fails("ein zwei drei", "mehr als zwei");
        fails("Maus Maus", "dasselbe");
        fails("# Sekunden: 5\nund", "Zeile 1");
        fails("# Sekunden: viel\nund", "Sekunden");
        fails("\n# nur Kommentar\n", "Keine Wörter");
        fails(String.join("", Collections.nCopies(41, "x")), "zu lang");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 501; i++) {
            many.append('w').append(i).append('\n');
        }
        fails(many.toString(), "Höchstens");
    }

    @Test
    public void idAndCharset() {
        assertEquals("eigene-uebungen-fuer-bob", OwnLists.id("Übungen für Bob!"));
        assertEquals("eigene-liste", OwnLists.id("???"));
        assertEquals("Eigene Liste", OwnLists.parse("und", "").title);
        assertEquals("Bär", OwnLists.decode("Bär".getBytes(StandardCharsets.UTF_8)));
        assertEquals("Bär", OwnLists.decode(new byte[]{0x42, (byte) 0xe4, 0x72})); // Windows-1252
    }

    @Test
    public void survivesTheStorageRoundTrip() throws Exception {
        WordList l = OwnLists.parse("# Sekunden: 45\nKuh Schuh", "p.txt");
        WordList back = WordList.fromJson(l.toJson());
        assertEquals(l.id, back.id);
        assertEquals(45, back.seconds);
        assertEquals(l.pairs, back.pairs);
    }
}
