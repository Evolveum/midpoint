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

/**
 * Decides whether a value (typically a password) matches the values of one prohibited item.
 *
 * Instances are created by {@link ProhibitedValueMatcherFactory} once per item and hold no state
 * that changes between calls.
 */
interface ProhibitedValueMatcher {

    /**
     * @param value the value being checked
     * @param realValues real values of the item taken from the origin object
     * (`String`, `PolyString`, `PolyStringType`, `ProtectedStringType` or anything else)
     * @return true if the value is prohibited
     */
    boolean matches(@NotNull String value, @NotNull Collection<?> realValues);
}
