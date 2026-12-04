/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import javax.xml.namespace.QName;

import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.sqale.mapping.SqaleNestedMapping;
import com.evolveum.midpoint.repo.sqlbase.mapping.DefaultItemSqlMapper;

import com.evolveum.midpoint.xml.ns._public.common.common_3.IndexedPolicyConstraintTargetsType;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.PrismConstants;
import com.evolveum.midpoint.repo.sqale.SqaleRepoContext;
import com.evolveum.midpoint.repo.sqale.qmodel.common.QContainerMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.object.MObject;
import com.evolveum.midpoint.repo.sqale.qmodel.object.QAssignmentHolderMapping;
import com.evolveum.midpoint.repo.sqlbase.JdbcSession;
import com.evolveum.midpoint.repo.sqlbase.mapping.TableRelationResolver;
import com.evolveum.midpoint.xml.ns._public.common.common_3.IndexedPolicyRuleType;

/**
 * Read-only mapping of the {@value #TABLE_NAME} view: all indexed policy rules of an object,
 * from assignments, inducements, marks and task activities. Used only for searching
 * through {@code indexedPolicyRules/policyRule}.
 *
 * @param <OR> type of the owner row
 */
public class QIndexedPolicyRuleMapping<OR extends MObject>
        extends QContainerMapping<IndexedPolicyRuleType, QPolicyRule<OR>, MPolicyRule, OR> {

    public static final String TABLE_NAME = "m_indexed_policy_rule";
    public static final String DEFAULT_ALIAS_NAME = "ipr";

    private static QIndexedPolicyRuleMapping<?> instance;

    public static <OR extends MObject> QIndexedPolicyRuleMapping<OR> init(
            @NotNull SqaleRepoContext repositoryContext) {
        if (needsInitialization(instance, repositoryContext)) {
            instance = new QIndexedPolicyRuleMapping<>(repositoryContext);
        }
        return get();
    }

    public static <OR extends MObject> QIndexedPolicyRuleMapping<OR> get() {
        //noinspection unchecked
        return (QIndexedPolicyRuleMapping<OR>) Objects.requireNonNull(instance);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private QIndexedPolicyRuleMapping(@NotNull SqaleRepoContext repositoryContext) {
        super(TABLE_NAME, DEFAULT_ALIAS_NAME,
                IndexedPolicyRuleType.class, (Class) QPolicyRule.class, repositoryContext);

        // from the rule to the single object that defines it → JOIN is fine here
        addRelationResolver(PrismConstants.T_PARENT,
                TableRelationResolver.usingJoin(
                        QAssignmentHolderMapping::getAssignmentHolderMapping,
                        (q, p) -> q.ownerOid.eq(p.oid)));

        // constraint = "exclusion" → policyRuleConstraints contains its m_uri ID
        addItemMapping(IndexedPolicyRuleType.F_CONSTRAINT, multiValueMapper(
                q -> q.policyRuleConstraints, Integer.class, "INTEGER",
                (QName name) -> PolicyRuleIndexSupport.uriIdForSearch(repositoryContext, name),
                null));
        addItemMapping(IndexedPolicyRuleType.F_ACTION, multiValueMapper(
                q -> q.policyRuleActions, Integer.class, "INTEGER",
                (QName name) -> PolicyRuleIndexSupport.uriIdForSearch(repositoryContext, name),
                null));
        addItemMapping(IndexedPolicyRuleType.F_LOCATION,
                new DefaultItemSqlMapper<>(ctx -> new PolicyRuleLocationFilterProcessor(ctx)));
        // references: one ref mapping per reference type, placed at its path under policyRule
        Map<QName, SqaleNestedMapping<IndexedPolicyConstraintTargetsType, QPolicyRule<OR>, MPolicyRule>>
                constraintMappings = new HashMap<>();
        for (MPolicyReferenceType type : MPolicyReferenceType.values()) {
            QIndexedPolicyRuleReferenceMapping<OR> refMapping =
                    QIndexedPolicyRuleReferenceMapping.initForType(type, repositoryContext);
            ItemPath path = type.getPath();
            if (path.size() == 1) {
                // markRef directly in the rule
                addRefMapping(path.firstName(), refMapping);
            } else {
                // exclusion/targetRef, …: nested mapping per constraint kind, created once
                constraintMappings
                        .computeIfAbsent(path.firstName(),
                                name -> addNestedMapping(name, IndexedPolicyConstraintTargetsType.class))
                        .addRefMapping(path.lastName(), refMapping);
            }
        }




    }

    @Override
    protected QPolicyRule<OR> newAliasInstance(String alias) {
        return new QPolicyRule<>(alias, tableName());
    }

    @Override
    public MPolicyRule newRowObject() {
        return new MPolicyRule();
    }

    @Override
    public MPolicyRule insert(IndexedPolicyRuleType rule, OR ownerRow, JdbcSession jdbcSession) {
        throw new UnsupportedOperationException("The indexed policy rule view is read-only");
    }
}
