/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.util.Collection;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.crypto.EncryptionException;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Matcher for prohibited items without any matching configuration.
 *
 * Exact, case-sensitive comparison, as before 4.12. `PolyString` values are compared by `toString()`,
 * i.e. by `orig` only. Kept unchanged on purpose, so that existing policies behave exactly as before.
 */
final class LegacyProhibitedValueMatcher implements ProhibitedValueMatcher {

    @NotNull private final Protector protector;

    LegacyProhibitedValueMatcher(@NotNull Protector protector) {
        this.protector = protector;
    }

    @Override
    public boolean matches(@NotNull String value, @NotNull Collection<?> realValues) {
        for (Object objectRealValue : realValues) {
            if (objectRealValue instanceof String) {
                if (value.equals(objectRealValue)) {
                    return true;
                }
            } else if (objectRealValue instanceof ProtectedStringType) {
                ProtectedStringType newPasswordPs = new ProtectedStringType().clearValue(value);
                try {
                    if (protector.compareCleartext(newPasswordPs, (ProtectedStringType) objectRealValue)) {
                        return true;
                    }
                } catch (SchemaException | EncryptionException e) {
                    throw new SystemException(e);
                }
            } else {
                if (value.equals(objectRealValue.toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "LegacyProhibitedValueMatcher";
    }
}
