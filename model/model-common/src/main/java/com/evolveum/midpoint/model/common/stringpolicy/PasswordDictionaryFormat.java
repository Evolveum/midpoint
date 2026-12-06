/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.jetbrains.annotations.NotNull;

/**
 * Format of a password dictionary file and the normalization used when words are compared.
 *
 * A dictionary file has one word per line, is encoded in UTF-8, and a line starting with `#` is a comment.
 */
final class PasswordDictionaryFormat {

    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");

    private PasswordDictionaryFormat() {
    }

    /**
     * Normalizes a value before it is compared with dictionary words.
     *
     * The same normalization is applied to the checked value and to the words of the dictionaries.
     * The value itself is never changed. The steps are:
     *
     * . Unicode normalization NFKC (e.g. full-width letters become ordinary letters),
     * . any sequence of white space becomes one space,
     * . leading and trailing white space is removed,
     * . lower case.
     */
    static @NotNull String normalize(@NotNull String value) {
        String composed = Normalizer.normalize(value, Normalizer.Form.NFKC);
        return WHITESPACE.matcher(composed).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }

    /** Reads the words of a dictionary, already normalized. */
    static @NotNull Set<String> read(@NotNull InputStream stream) throws IOException {
        Set<String> words = new HashSet<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            String word = normalize(stripped);
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        return words;
    }
}
