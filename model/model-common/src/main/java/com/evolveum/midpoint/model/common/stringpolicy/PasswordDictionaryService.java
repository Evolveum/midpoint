/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.util.List;
import java.util.Set;

import org.jetbrains.annotations.NotNull;
import org.springframework.stereotype.Service;

import com.evolveum.midpoint.xml.ns._public.common.common_3.DictionaryCheckType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.LimitationsType;

/**
 * Checks values against all known password dictionaries.
 *
 * Every {@link PasswordDictionary} component is picked up automatically.
 */
@Service
public class PasswordDictionaryService {

    /** The default of minDictionaryWordLength in the schema. */
    private static final int DEFAULT_MIN_DICTIONARY_WORD_LENGTH = 4;

    private final List<PasswordDictionary> dictionaries;

    public PasswordDictionaryService(List<PasswordDictionary> dictionaries) {
        this.dictionaries = List.copyOf(dictionaries);
    }

    /**
     * Returns false if the value is found in a dictionary.
     *
     * Besides the value itself, its forms selected by the options of the check are looked up too.
     * Only the dictionaries that apply for the limitations are used.
     * Whether the check is enabled is decided by the caller.
     */
    public boolean isValid(@NotNull String value, @NotNull LimitationsType limitations) {
        DictionaryCheckType options = limitations.getDictionaryCheck();
        Set<String> candidates = PasswordVariants.candidates(value, options);

        for (String candidate : candidates) {
            if (isInDictionary(candidate, limitations)) {
                return false;
            }
        }
        if (options != null && Boolean.TRUE.equals(options.isSubstring())) {
            return !containsDictionaryWord(candidates, limitations, getMinDictionaryWordLength(options));
        }
        return true;
    }

    private int getMinDictionaryWordLength(DictionaryCheckType options) {
        Integer configured = options.getMinDictionaryWordLength();
        return configured != null ? configured : DEFAULT_MIN_DICTIONARY_WORD_LENGTH;
    }

    private boolean isInDictionary(String word, LimitationsType limitations) {
        return dictionaries.stream().anyMatch(dictionary -> dictionary.contains(word, limitations));
    }

    private boolean containsDictionaryWord(
            Set<String> candidates, LimitationsType limitations, int minDictionaryWordLength) {
        return dictionaries.stream()
                .flatMap(dictionary -> dictionary.words(limitations))
                .filter(word -> word.length() >= minDictionaryWordLength)
                .anyMatch(word -> candidates.stream().anyMatch(candidate -> candidate.contains(word)));
    }
}
