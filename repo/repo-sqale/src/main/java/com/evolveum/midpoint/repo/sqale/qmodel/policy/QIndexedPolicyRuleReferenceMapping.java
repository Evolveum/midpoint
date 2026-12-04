/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import com.querydsl.core.types.Predicate;
import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.repo.sqale.SqaleRepoContext;
import com.evolveum.midpoint.repo.sqale.qmodel.object.MObject;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QReferenceMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.role.QAbstractRoleMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.role.QArchetypeMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.tag.QMarkMapping;

/**
 * Read-only mapping of the {@value #TABLE_NAME} view for one reference type.
 * There is one instance per {@link MPolicyReferenceType}: the type is a constant in the
 * correlation predicate, so e.g. exclusion/targetRef never matches a requirement target.
 *
 * @param <AOR> type of the row of the object owning the rule
 */
public class QIndexedPolicyRuleReferenceMapping<AOR extends MObject>
        extends QReferenceMapping<QPolicyRuleReference, MPolicyRuleReference, QPolicyRule<AOR>, MPolicyRule> {

    public static final String TABLE_NAME = "m_ref_indexed_policy_rule";
    public static final String DEFAULT_ALIAS_NAME = "iprref";

    private static final Map<MPolicyReferenceType, QIndexedPolicyRuleReferenceMapping<?>> INSTANCES =
            new EnumMap<>(MPolicyReferenceType.class);

    private final MPolicyReferenceType type;

    public static <AOR extends MObject> QIndexedPolicyRuleReferenceMapping<AOR> initForType(
            @NotNull MPolicyReferenceType type, @NotNull SqaleRepoContext repositoryContext) {
        if (needsInitialization(INSTANCES.get(type), repositoryContext)) {
            INSTANCES.put(type, new QIndexedPolicyRuleReferenceMapping<>(type, repositoryContext));
        }
        return getForType(type);
    }

    public static <AOR extends MObject> QIndexedPolicyRuleReferenceMapping<AOR> getForType(
            @NotNull MPolicyReferenceType type) {
        //noinspection unchecked
        return (QIndexedPolicyRuleReferenceMapping<AOR>) Objects.requireNonNull(INSTANCES.get(type));
    }

    private QIndexedPolicyRuleReferenceMapping(
            @NotNull MPolicyReferenceType type, @NotNull SqaleRepoContext repositoryContext) {
        super(TABLE_NAME, DEFAULT_ALIAS_NAME, QPolicyRuleReference.class, repositoryContext,
                targetMapping(type));
        this.type = type;
    }

    /** Mapping of the reference target, for ref/@/... paths; follows the default target type. */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Supplier targetMapping(MPolicyReferenceType type) {
        return switch (type.getDefaultTargetType()) {
            case MARK -> (Supplier) QMarkMapping::getInstance;
            case ARCHETYPE -> (Supplier) QArchetypeMapping::getArchetypeMapping;
            default -> (Supplier) QAbstractRoleMapping::getAbstractRoleMapping;
        };
    }

    @Override
    protected QPolicyRuleReference newAliasInstance(String alias) {
        return new QPolicyRuleReference(alias, tableName());
    }

    @Override
    public BiFunction<QPolicyRule<AOR>, QPolicyRuleReference, Predicate> correlationPredicate() {
        return (rule, ref) -> rule.ownerOid.eq(ref.ownerOid)
                .and(rule.cid.eq(ref.policyRuleCid))
                .and(ref.policyReferenceType.eq(type));      // constant of this instance
    }

    @Override
    public MPolicyRuleReference newRowObject(MPolicyRule ownerRow) {
        throw new UnsupportedOperationException("The indexed policy rule reference view is read-only");
    }
}
