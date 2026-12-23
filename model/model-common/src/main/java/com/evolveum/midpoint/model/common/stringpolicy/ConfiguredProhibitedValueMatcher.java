/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.crypto.EncryptionException;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Matcher for prohibited items with matching configuration ({@code ProhibitedValueMatchingType}).
 *
 * The configuration only adds to the exact comparison: whatever {@link LegacyProhibitedValueMatcher} rejects
 * is rejected here as well. Hashed protected strings can be compared only in this way.
 *
 * Forms of the item values:
 *
 * . raw forms: strings, `orig` of poly strings, decrypted protected strings, `toString()` of anything else;
 * . with `tokenize`, parts of the raw forms and their concatenation, split *before* normalization,
 * as the default normalizer removes the separators;
 * . with `leetspeak`, all of these with leetspeak undone, so that values containing digits are found as well;
 * . with `normalization`, everything normalized by the PolyString normalizer; if the normalizer drops some letters
 * (e.g. the default one drops non-Latin ones), the form is compared ignoring only its case;
 * . with `substring`, white space removed;
 * . with `reversed`, the reversed forms added.
 *
 * Forms of the checked value: the value itself and, with `leetspeak`, the value with leetspeak undone
 * (*before* normalization, as the default normalizer removes characters like `@` or `$`), then normalized likewise.
 *
 * The value matches if any of its forms equals (or, with `substring`, contains) any form of the item values.
 * Item forms shorter than `minLength` are compared only for equality.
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
    @NotNull private final ProhibitedValueMatcher exactMatcher;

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
        this.exactMatcher = new LegacyProhibitedValueMatcher(protector);
    }

    /** Whether the value is prohibited from containing the item value (true) or only from being equal to it. */
    boolean isSubstring() {
        return substring;
    }

    @Override
    public boolean matches(@NotNull String value, @NotNull Collection<?> realValues) {
        if (exactMatcher.matches(value, realValues)) {
            return true;
        }

        Set<String> itemForms = itemForms(realValues);
        if (itemForms.isEmpty()) {
            return false;
        }
        for (String valueForm : valueForms(value)) {
            for (String itemForm : itemForms) {
                if (matchesForm(valueForm, itemForm)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesForm(String valueForm, String itemForm) {
        int maxOffset = valueForm.length() - itemForm.length();
        if (!substring || itemForm.length() < minLength) {
            return maxOffset == 0 && matchesAt(valueForm, 0, itemForm);
        }
        for (int offset = 0; offset <= maxOffset; offset++) {
            if (matchesAt(valueForm, offset, itemForm)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAt(String valueForm, int offset, String itemForm) {
        for (int i = 0; i < itemForm.length(); i++) {
            if (!matchesChar(valueForm.charAt(offset + i), itemForm.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * With leetspeak, 1 in the value stands for i or l, each occurrence on its own (e.g. "m11an" is "milan").
     * The letters i and l themselves are different, so that "Ali" does not prohibit "football".
     */
    private boolean matchesChar(char valueChar, char itemChar) {
        return valueChar == itemChar
                || leetspeak && valueChar == '1' && (itemChar == 'i' || itemChar == 'l');
    }

    private Set<String> itemForms(Collection<?> realValues) {
        Set<String> forms = new LinkedHashSet<>();
        for (Object realValue : realValues) {
            String rawForm = rawForm(realValue);
            if (rawForm != null) {
                forms.add(rawForm);
                if (tokenize) {
                    addTokens(forms, rawForm);
                }
            }
        }
        addLeetspeakUndone(forms);

        Set<String> result = new LinkedHashSet<>();
        for (String form : forms) {
            if (normalization) {
                String normalized = normalize(form);
                if (!isLossy(form, normalized)) {
                    addForm(result, normalized);
                }
                addForm(result, ignoreCase(form));
            } else {
                addForm(result, form);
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
        addLeetspeakUndone(forms);

        Set<String> result = new LinkedHashSet<>();
        for (String form : forms) {
            if (normalization) {
                addForm(result, normalize(form));
                addForm(result, ignoreCase(form));
            } else {
                addForm(result, form);
            }
        }
        return result;
    }

    private String rawForm(Object realValue) {
        if (realValue == null) {
            return null;
        } else if (realValue instanceof PolyString polyString) {
            return polyString.getOrig();
        } else if (realValue instanceof PolyStringType polyString) {
            return polyString.getOrig();
        } else if (realValue instanceof ProtectedStringType protectedString) {
            return cleartext(protectedString);
        } else {
            return realValue.toString();
        }
    }

    private static void addTokens(Set<String> forms, String rawForm) {
        List<String> tokens = new ArrayList<>();
        for (String token : TOKEN_SEPARATORS.split(rawForm)) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        forms.addAll(tokens);
        forms.add(String.join("", tokens));
    }

    /** The digit 1 is kept, see {@link #matchesChar(char, char)}. */
    private void addLeetspeakUndone(Set<String> forms) {
        if (leetspeak) {
            for (String form : List.copyOf(forms)) {
                forms.add(PasswordVariants.undoLeetspeak(form, '1'));
            }
        }
    }

    /**
     * Normalization by the PolyString normalizer. In addition, letters that do not decompose in Unicode (like "ł")
     * are replaced, and underscores are removed in the same way as other punctuation; the default normalizer
     * would drop the former and keep the latter.
     */
    private @NotNull String normalize(String form) {
        String normalized = normalizer.apply(StringUtils.stripAccents(form));
        return normalized != null ? normalized.replace("_", "") : "";
    }

    /** Fallback for letters that the PolyString normalizer drops. Empty if there are no letters or digits at all. */
    private static @NotNull String ignoreCase(String form) {
        return lettersAndDigits(form) > 0 ? PasswordDictionaryFormat.normalize(form) : "";
    }

    /**
     * Whether the normalizer dropped some letters or digits. The rest must not be used as a prohibited value:
     * e.g. "85" left from the non-Latin "Новак85" would prohibit unrelated values.
     */
    private static boolean isLossy(String form, String normalized) {
        return lettersAndDigits(normalized) < lettersAndDigits(Normalizer.normalize(form, Normalizer.Form.NFKD));
    }

    private static long lettersAndDigits(String form) {
        return form.codePoints().filter(Character::isLetterOrDigit).count();
    }

    /** White space is ignored for the substring comparison. */
    private void addForm(Set<String> forms, String form) {
        String prepared = substring ? WHITESPACE.matcher(form).replaceAll("") : form;
        if (!prepared.isEmpty()) {
            forms.add(prepared);
        }
    }

    /** Returns null for hashed values, these are compared only by the exact matcher. */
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

    @Override
    public String toString() {
        // No values here, safe to log.
        return "ConfiguredProhibitedValueMatcher{substring=" + substring + ", normalization=" + normalization
                + ", tokenize=" + tokenize + ", reversed=" + reversed + ", leetspeak=" + leetspeak
                + ", minLength=" + minLength + "}";
    }
}
