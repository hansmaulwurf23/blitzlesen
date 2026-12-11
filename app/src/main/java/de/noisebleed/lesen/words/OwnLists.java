package de.noisebleed.lesen.words;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Eigene Wortlisten aus einer Textdatei: ein Wort pro Zeile, oder zwei Wörter pro Zeile für Paare
 * (getrennt durch Leerzeichen, Tab, Komma, Semikolon oder Gedankenstrich), nicht gemischt. Leere
 * Zeilen und Zeilen mit # zählen nicht; "# Titel: …" und "# Sekunden: 90" setzen Titel und
 * Rundendauer, sonst gelten der Dateiname und eine Minute. Dieselben Regeln wie parseOwnList in
 * web/lesen.js; ohne Android-Abhängigkeiten, getestet in OwnListsTest.
 */
public final class OwnLists {

    /** Kennungen eigener Listen beginnen so; offizielle Listen tun das nie. */
    public static final String PREFIX = "eigene-";
    public static final String DESCRIPTION = "Eigene Liste";
    static final int MAX_ENTRIES = 500;
    static final int MAX_WORD = 40;
    static final int MIN_SECONDS = 10;
    static final int MAX_SECONDS = 600;

    private static final Pattern HEADER = Pattern.compile("^#\\s*([A-Za-zÄÖÜäöü]+)\\s*:\\s*(.*)$");
    /**
     * Leerraum zwischen den Wörtern, auch geschützte Leerzeichen. Ausdrücklich statt mit
     * Pattern.UNICODE_CHARACTER_CLASS: das kennt Android (ICU) nicht und stürzt beim Laden der Klasse ab.
     */
    private static final Pattern SPACES = Pattern.compile("[\\s\\u00A0\\u2007\\u202F\\u3000\\uFEFF]+");

    private OwnLists() {
    }

    public static boolean isOwn(WordList list) {
        return list.id.startsWith(PREFIX);
    }

    /** UTF-8, und wenn das nicht passt, Windows-1252 (ältere Windows-Editoren). */
    public static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("windows-1252"));
        }
    }

    /** Kennung zum Titel: "Meine Wörter" → "eigene-meine-woerter". */
    public static String id(String title) {
        String slug = title.toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > 40) {
            slug = slug.substring(0, 40).replaceAll("-+$", "");
        }
        return PREFIX + (slug.isEmpty() ? "liste" : slug);
    }

    /** Liest die Datei; IllegalArgumentException mit deutscher Meldung, wenn sie nicht passt. */
    public static WordList parse(String text, String fileName) {
        String title = "";
        int seconds = WordList.DEFAULT_SECONDS;
        Set<String> words = new LinkedHashSet<>();
        List<List<String>> pairs = new ArrayList<>();
        Set<String> pairKeys = new HashSet<>();
        int kind = 0; // 1 Wörter, 2 Paare
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        String[] lines = text.split("\r\n|\r|\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = trim(lines[i]);
            String at = "Zeile " + (i + 1);
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#")) {
                Matcher header = HEADER.matcher(line);
                if (header.matches()) {
                    String key = header.group(1).toLowerCase(Locale.ROOT);
                    String value = trim(header.group(2));
                    if (key.equals("titel") || key.equals("name")) {
                        title = value;
                    } else if (key.equals("sekunden") || key.equals("zeit")) {
                        int n = value.matches("\\d{1,6}") ? Integer.parseInt(value) : -1;
                        if (n < MIN_SECONDS || n > MAX_SECONDS) {
                            throw new IllegalArgumentException(at + ": Sekunden zwischen " + MIN_SECONDS
                                    + " und " + MAX_SECONDS + " angeben");
                        }
                        seconds = n;
                    }
                }
                continue;
            }
            List<String> tokens = new ArrayList<>();
            for (String t : SPACES.split(line.replaceAll("[,;–—]", " "))) {
                if (!t.isEmpty() && !t.matches("-+")) {
                    tokens.add(t);
                }
            }
            if (tokens.isEmpty()) {
                continue;
            }
            if (tokens.size() > 2) {
                throw new IllegalArgumentException(at + ": mehr als zwei Wörter („" + line + "“)");
            }
            for (String t : tokens) {
                if (t.length() > MAX_WORD) {
                    throw new IllegalArgumentException(at + ": Wort zu lang („" + t.substring(0, 20) + "…“)");
                }
            }
            if (kind == 0) {
                kind = tokens.size();
            } else if (kind != tokens.size()) {
                throw new IllegalArgumentException(at + ": " + (kind == 1 ? "zwei Wörter" : "nur ein Wort")
                        + ", die Zeilen davor hatten " + (kind == 1 ? "eins" : "zwei")
                        + ". Eine Liste hat entweder ein Wort oder zwei Wörter pro Zeile.");
            }
            if (tokens.size() == 2) {
                String a = tokens.get(0);
                String b = tokens.get(1);
                if (a.equals(b)) {
                    throw new IllegalArgumentException(at + ": zweimal dasselbe Wort („" + a + "“)");
                }
                if (pairKeys.add(a.compareTo(b) < 0 ? a + "\n" + b : b + "\n" + a)) {
                    pairs.add(Arrays.asList(a, b));
                }
            }
            words.addAll(tokens);
            if (words.size() > MAX_ENTRIES || pairs.size() > MAX_ENTRIES) {
                throw new IllegalArgumentException("Höchstens " + MAX_ENTRIES + " Wörter pro Liste");
            }
        }
        if (words.isEmpty()) {
            throw new IllegalArgumentException("Keine Wörter in der Datei");
        }
        if (title.isEmpty()) {
            title = trim(fileName.replaceAll("^.*[\\\\/]", "").replaceAll("\\.[^.]*$", "").replace('_', ' '));
            if (title.isEmpty()) {
                title = "Eigene Liste";
            }
        }
        if (title.length() > 40) {
            title = trim(title.substring(0, 40));
        }
        return new WordList(id(title), title, DESCRIPTION, new ArrayList<>(words), seconds,
                kind == 2 ? pairs : new ArrayList<>());
    }

    /** Wie String.trim() in JavaScript: auch geschützte Leerzeichen und BOM. */
    private static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isSpace(s.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
    }
}
