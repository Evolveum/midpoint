/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import javax.xml.namespace.QName;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.sqale.qmodel.object.MObjectType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ExclusionPolicyConstraintType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.HasAssignmentPolicyConstraintType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.PolicyConstraintsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.PolicyRuleType;

/**
 * Counterpart of the PostgreSQL enum `PolicyReferenceType`: which reference of an indexed policy rule
 * a row of a policy rule reference table holds.
 *
 * Each value is identified by the path of the reference relative to the policy rule
 * (e.g. `markRef`, `exclusion/targetRef`), which is also its path under `IndexedPolicyRuleType`.
 * It also defines the target type used when the reference does not specify one.
 * Keep in sync with the enum in the database scripts and with the reference items
 * of `IndexedPolicyRuleType` in the schema.
 */
public enum MPolicyReferenceType {

    MARK(MObjectType.MARK, PolicyRuleType.F_MARK_REF),

    EXCLUSION_TARGET(MObjectType.ABSTRACT_ROLE,
            PolicyConstraintsType.F_EXCLUSION, ExclusionPolicyConstraintType.F_TARGET_REF),
    EXCLUSION_TARGET_ARCHETYPE(MObjectType.ARCHETYPE,
            PolicyConstraintsType.F_EXCLUSION, ExclusionPolicyConstraintType.F_TARGET_ARCHETYPE_REF),

    REQUIREMENT_TARGET(MObjectType.ABSTRACT_ROLE,
            PolicyConstraintsType.F_REQUIREMENT, ExclusionPolicyConstraintType.F_TARGET_REF),
    REQUIREMENT_TARGET_ARCHETYPE(MObjectType.ARCHETYPE,
            PolicyConstraintsType.F_REQUIREMENT, ExclusionPolicyConstraintType.F_TARGET_ARCHETYPE_REF),

    HAS_ASSIGNMENT_TARGET(MObjectType.ABSTRACT_ROLE,
            PolicyConstraintsType.F_HAS_ASSIGNMENT, HasAssignmentPolicyConstraintType.F_TARGET_REF),
    HAS_ASSIGNMENT_TARGET_ARCHETYPE(MObjectType.ARCHETYPE,
            PolicyConstraintsType.F_HAS_ASSIGNMENT, HasAssignmentPolicyConstraintType.F_TARGET_ARCHETYPE_REF),

    HAS_NO_ASSIGNMENT_TARGET(MObjectType.ABSTRACT_ROLE,
            PolicyConstraintsType.F_HAS_NO_ASSIGNMENT, HasAssignmentPolicyConstraintType.F_TARGET_REF),
    HAS_NO_ASSIGNMENT_TARGET_ARCHETYPE(MObjectType.ARCHETYPE,
            PolicyConstraintsType.F_HAS_NO_ASSIGNMENT, HasAssignmentPolicyConstraintType.F_TARGET_ARCHETYPE_REF);

    private final MObjectType defaultTargetType;
    private final ItemPath path;

    /** Reference directly in the policy rule, e.g. markRef. */
    MPolicyReferenceType(MObjectType defaultTargetType, QName refItem) {
        this.defaultTargetType = defaultTargetType;
        this.path = ItemPath.create(refItem);
    }

    /** Reference in a constraint, e.g. exclusion/targetRef. */
    MPolicyReferenceType(MObjectType defaultTargetType, QName constraint, QName refItem) {
        this.defaultTargetType = defaultTargetType;
        this.path = ItemPath.create(constraint, refItem);
    }

    /** Path of the reference relative to the policy rule. */
    public @NotNull ItemPath getPath() {
        return path;
    }

    /** Target type used when the reference does not specify one. */
    public @NotNull MObjectType getDefaultTargetType() {
        return defaultTargetType;
    }

    /**
     * Returns the type for the path of the reference relative to the policy rule.
     *
     * @throws IllegalStateException if the path is not indexed; this means the extraction
     * and this enum are out of sync
     */
    public static @NotNull MPolicyReferenceType from(@NotNull ItemPath path) {
        for (MPolicyReferenceType type : values()) {
            if (type.path.equivalent(path)) {
                return type;
            }
        }
        throw new IllegalStateException("No policy reference type for " + path);
    }
}
