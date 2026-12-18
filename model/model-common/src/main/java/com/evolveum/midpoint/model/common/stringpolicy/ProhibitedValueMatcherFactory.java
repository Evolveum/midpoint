/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueItemType;

/**
 * Creates the matcher for a prohibited item. The only place that decides how an item is evaluated.
 */
final class ProhibitedValueMatcherFactory {

    @NotNull private final Protector protector;

    ProhibitedValueMatcherFactory(@NotNull Protector protector) {
        this.protector = protector;
    }

    @NotNull ProhibitedValueMatcher create(@NotNull ProhibitedValueItemType item) {
        return new LegacyProhibitedValueMatcher(protector);
    }
}
