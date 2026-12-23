/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.util.*;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.crypto.EncryptionException;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Matcher for prohibited items with matching configuration ({@code ProhibitedValueMatchingType}).
 *
 * Evaluation of the item values:
 *
 * . raw forms: strings, both `orig` and `norm` of poly strings, decrypted protected strings,
 * `toString()` of anything else; hashed protected strings are only compared for equality by the protector;
 * . with `tokenize`, parts of the raw forms and their concatenation, split *before* normalization,
 * as the default normalizer removes the separators;
 * . with `normalization`, everything normalized by the PolyString normalizer, empty results dropped;
 * . with `substring`, white space removed and forms shorter than `minLength` dropped;
 * . with `reversed`, the reversed forms added.
 *
 * Forms of the checked value: the value itself and, with `leetspeak`, the value with leetspeak undone
 * (*before* normalization, as the default normalizer removes characters like `@` or `$`), then normalized
 * and, with `substring`, without white space.
 *
 * The value matches if any of its forms equals (or, with `substring`, contains) any form of the item values.
 */
final class ConfiguredProhibitedValueMatcher implements ProhibitedValueMatcher {

    private static final Pattern TOKEN_SEPARATORS = Pattern.compile("[\\s\\-_.,;:/\\\\'\"()@+]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final boolean substring;
    private final boolean normalization;
    private final boolean tokenize;
    private final boolean reversed;
    private final boolean leetspeak;
    private final int minLength;

    @NotNull private final Protector protector;
    @NotNull private final UnaryOperator<String> normalizer;

    ConfiguredProhibitedValueMatcher(
            boolean substring, boolean normalization, boolean tokenize, boolean reversed, boolean leetspeak,
            int minLength, @NotNull Protector protector, @NotNull UnaryOperator<String> normalizer) {
        this.substring = substring;
        this.normalization = normalization;
        this.tokenize = tokenize;
        this.reversed = reversed;
        this.leetspeak = leetspeak;
        this.minLength = minLength;
        this.protector = protector;
        this.normalizer = normalizer;
    }

    /** Whether the value is prohibited from containing the item value (true) or only from being equal to it. */
    boolean isSubstring() {
        return substring;
    }

    @Override
    public boolean matches(@NotNull String value, @NotNull Collection<?> realValues) {
        Set<String> rawForms = new LinkedHashSet<>();
        for (Object realValue : realValues) {
            if (realValue instanceof ProtectedStringType protectedString && protectedString.isHashed()) {
                // Only equality can be checked for a hashed value.
                if (equalsHashed(value, protectedString)) {
                    return true;
                }
            } else {
                addRawForms(rawForms, realValue);
            }
        }

        Set<String> itemForms = itemForms(rawForms);
        if (itemForms.isEmpty()) {
            return false;
        }
        for (String valueForm : valueForms(value)) {
            for (String itemForm : itemForms) {
                if (substring ? valueForm.contains(itemForm) : valueForm.equals(itemForm)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void addRawForms(Set<String> rawForms, Object realValue) {
        if (realValue == null) {
            return;
        }
        if (realValue instanceof String string) {
            rawForms.add(string);
        } else if (realValue instanceof PolyString polyString) {
            addIfNotNull(rawForms, polyString.getOrig());
            addIfNotNull(rawForms, polyString.getNorm());
        } else if (realValue instanceof PolyStringType polyString) {
            addIfNotNull(rawForms, polyString.getOrig());
            addIfNotNull(rawForms, polyString.getNorm());
        } else if (realValue instanceof ProtectedStringType protectedString) {
            addIfNotNull(rawForms, cleartext(protectedString));
        } else {
            rawForms.add(realValue.toString());
        }
    }

    private Set<String> itemForms(Set<String> rawForms) {
        Set<String> forms = new LinkedHashSet<>(rawForms);
        if (tokenize) {
            for (String rawForm : rawForms) {
                List<String> tokens = new ArrayList<>();
                for (String token : TOKEN_SEPARATORS.split(rawForm)) {
                    if (!token.isEmpty()) {
                        tokens.add(token);
                    }
                }
                forms.addAll(tokens);
                forms.add(String.join("", tokens));
            }
        }
        Set<String> result = new LinkedHashSet<>();
        for (String form : forms) {
            String prepared = prepare(form);
            if (prepared != null && !prepared.isEmpty() && (!substring || prepared.length() >= minLength)) {
                result.add(prepared);
            }
        }
        if (reversed) {
            for (String form : List.copyOf(result)) {
                result.add(new StringBuilder(form).reverse().toString());
            }
        }
        return result;
    }

    private Set<String> valueForms(String value) {
        Set<String> forms = new LinkedHashSet<>();
        forms.add(value);
        if (leetspeak) {
            forms.add(PasswordVariants.undoLeetspeak(value, 'i'));
            forms.add(PasswordVariants.undoLeetspeak(value, 'l'));
        }
        Set<String> result = new LinkedHashSet<>();
        for (String form : forms) {
            String prepared = prepare(form);
            if (prepared != null && !prepared.isEmpty()) {
                result.add(prepared);
            }
        }
        return result;
    }

    /** Normalization (if configured) and, for substring comparison, removal of white space. */
    private String prepare(String form) {
        String prepared = normalization ? normalizer.apply(form) : form;
        if (prepared != null && substring) {
            prepared = WHITESPACE.matcher(prepared).replaceAll("");
        }
        return prepared;
    }

    private boolean equalsHashed(String value, ProtectedStringType hashed) {
        try {
            return protector.compareCleartext(new ProtectedStringType().clearValue(value), hashed);
        } catch (SchemaException | EncryptionException e) {
            throw new SystemException(e);
        }
    }

    private String cleartext(ProtectedStringType protectedString) {
        if (protectedString.getClearValue() != null) {
            return protectedString.getClearValue();
        }
        if (protectedString.isEncrypted() || protectedString.isExternal()) {
            try {
                return protector.decryptString(protectedString);
            } catch (EncryptionException e) {
                throw new SystemException("Couldn't decrypt prohibited value: " + e.getMessage(), e);
            }
        }
        return null;
    }

    private static void addIfNotNull(Set<String> set, String value) {
        if (value != null) {
            set.add(value);
        }
    }

    @Override
    public String toString() {
        // No values here, safe to log.
        return "ConfiguredProhibitedValueMatcher{substring=" + substring + ", normalization=" + normalization
                + ", tokenize=" + tokenize + ", reversed=" + reversed + ", leetspeak=" + leetspeak
                + ", minLength=" + minLength + "}";
    }
}
