/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.schema.policy;

import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.PrismReferenceDefinition;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.schema.constants.ObjectTypes;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectType;

import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record IndexedRef(@NotNull ItemPath path,
                         @NotNull String targetOid,
                         @Nullable ObjectTypes targetType,
                         @NotNull QName relation) {
    public static @Nullable IndexedRef of(@NotNull ItemPath path, @Nullable ObjectReferenceType ref) {
        if (ref == null || ref.getOid() == null) {
            return null;
        }

        QName relation = ref.getRelation() != null ? ref.getRelation() : SchemaConstants.ORG_DEFAULT;
        QName typeName = ref.getType();
        ObjectTypes targetType = typeName != null ? ObjectTypes.getObjectTypeFromTypeQName(typeName) : null;
        return new IndexedRef(path, ref.getOid(), targetType, relation);

    }

    /**
     * Returns null when the reference has no OID: a target given only by a filter is not indexed.
     */

    private static QName targetType(ObjectReferenceType ref) {
        if (ref.getType() != null) {
            return ref.getType();
        }
        PrismReferenceDefinition definition = ref.asReferenceValue().getDefinition();
        return definition != null ? definition.getTargetTypeName() : null;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof IndexedRef other
                && path.equivalent(other.path)
                && targetOid.equals(other.targetOid)
                && relation.equals(other.relation);
    }

    @Override
    public int hashCode() {
        return Objects.hash(localNames(path), targetOid, relation.getLocalPart());
    }

    /** Local names of the path segments, e.g. [exclusion, targetRef]. */
    public static List<String> localNames(ItemPath path) {
        List<String> names = new ArrayList<>();
        for (Object segment : path.getSegments()) {
            names.add(ItemPath.toName(segment).getLocalPart());
        }
        return names;
    }
}
