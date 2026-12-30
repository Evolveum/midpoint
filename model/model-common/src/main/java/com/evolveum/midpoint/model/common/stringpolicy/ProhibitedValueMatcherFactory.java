/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.util.function.UnaryOperator;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.util.exception.ConfigurationException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueItemType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueMatchingType;

/**
 * Creates the matcher for a prohibited item. The only place that reads the matching configuration.
 *
 * - The item's own `matching` is merged with `defaultMatching` of the set, option by option:
 * an option specified on the item wins, the others come from the default.
 * - Items on `credentials/password/value` (persona or projection passwords) never take the default matching.
 * - Without any matching, the item is evaluated by {@link LegacyProhibitedValueMatcher}, exactly as before 4.12.
 */
final class ProhibitedValueMatcherFactory {

    private static final Trace LOGGER = TraceManager.getTrace(ProhibitedValueMatcherFactory.class);

    // Defaults of ProhibitedValueMatchingType in the schema; JAXB returns null for options that are not specified.
    static final boolean DEFAULT_SUBSTRING = false;
    static final boolean DEFAULT_NORMALIZATION = true;
    static final boolean DEFAULT_TOKENIZE = false;
    static final boolean DEFAULT_REVERSED = false;
    static final boolean DEFAULT_LEETSPEAK = false;
    static final int DEFAULT_MIN_LENGTH = 3;

    @NotNull private final Protector protector;
    @NotNull private final UnaryOperator<String> normalizer;

    /**
     * @param normalizer the PolyString normalizer to use if normalization is on
     * (typically the default one from the prism context)
     */
    ProhibitedValueMatcherFactory(@NotNull Protector protector, @NotNull UnaryOperator<String> normalizer) {
        this.protector = protector;
        this.normalizer = normalizer;
    }

    @NotNull ProhibitedValueMatcher create(
            @NotNull ProhibitedValueItemType item, @Nullable ProhibitedValueMatchingType defaultMatching)
            throws ConfigurationException {

        boolean credential = isCredentialItem(item);
        ProhibitedValueMatchingType matching = credential ? item.getMatching() : merge(defaultMatching, item.getMatching());
        if (matching == null) {
            return new LegacyProhibitedValueMatcher(protector);
        }

        boolean substring = valueOrDefault(matching.isSubstring(), DEFAULT_SUBSTRING);
        int minLength = matching.getMinLength() != null ? matching.getMinLength() : DEFAULT_MIN_LENGTH;
        if (minLength < 0) {
            throw new ConfigurationException(
                    "Negative minLength (" + minLength + ") in matching of prohibited item " + item.getPath());
        }
        if (credential && substring) {
            LOGGER.debug("Prohibited item {} uses substring matching; hashed values of it can be compared"
                    + " only for equality", item.getPath());
        }

        return new ConfiguredProhibitedValueMatcher(
                substring,
                valueOrDefault(matching.isNormalization(), DEFAULT_NORMALIZATION),
                valueOrDefault(matching.isTokenize(), DEFAULT_TOKENIZE),
                valueOrDefault(matching.isReversed(), DEFAULT_REVERSED),
                valueOrDefault(matching.isLeetspeak(), DEFAULT_LEETSPEAK),
                minLength,
                protector,
                normalizer);
    }

    /** Option-by-option merge: options specified in `own` win. Returns null if neither is present. */
    static @Nullable ProhibitedValueMatchingType merge(
            @Nullable ProhibitedValueMatchingType defaults, @Nullable ProhibitedValueMatchingType own) {
        if (own == null) {
            return defaults;
        }
        if (defaults == null) {
            return own;
        }
        return new ProhibitedValueMatchingType()
                .substring(first(own.isSubstring(), defaults.isSubstring()))
                .normalization(first(own.isNormalization(), defaults.isNormalization()))
                .tokenize(first(own.isTokenize(), defaults.isTokenize()))
                .reversed(first(own.isReversed(), defaults.isReversed()))
                .leetspeak(first(own.isLeetspeak(), defaults.isLeetspeak()))
                .minLength(first(own.getMinLength(), defaults.getMinLength()));
    }

    private static boolean isCredentialItem(ProhibitedValueItemType item) {
        return item.getPath() != null
                && item.getPath().getItemPath().equivalent(SchemaConstants.PATH_PASSWORD_VALUE);
    }

    private static <T> T first(T a, T b) {
        return a != null ? a : b;
    }

    private static boolean valueOrDefault(Boolean value, boolean defaultValue) {
        return value != null ? value : defaultValue;
    }
}
