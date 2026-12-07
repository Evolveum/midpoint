/*
 * Copyright (C) 2010-2021 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.object;

import static com.evolveum.midpoint.xml.ns._public.common.common_3.AssignmentHolderType.*;

import java.util.List;
import java.util.Objects;

import com.evolveum.midpoint.prism.Containerable;
import com.evolveum.midpoint.prism.PrismContainer;

import com.evolveum.midpoint.prism.path.PathSet;
import com.evolveum.midpoint.repo.sqale.SqaleUtils;
import com.evolveum.midpoint.repo.sqale.mapping.SqaleItemSqlMapper;
import com.evolveum.midpoint.repo.sqale.mapping.SqaleNestedMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.MAssignment;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.QAssignment;
import com.evolveum.midpoint.repo.sqale.qmodel.policy.IndexedPolicyRulesDeltaProcessor;
import com.evolveum.midpoint.repo.sqale.qmodel.policy.IndexedPolicyRulesResolver;
import com.evolveum.midpoint.repo.sqale.qmodel.policy.QIndexedPolicyRuleMapping;

import com.evolveum.midpoint.repo.sqale.qmodel.ref.QReferenceMapping;
import com.evolveum.midpoint.repo.sqlbase.mapping.TableRelationResolver;

import com.evolveum.midpoint.xml.ns._public.common.common_3.IndexedPolicyRulesType;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.repo.sqale.SqaleRepoContext;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.QAssignmentMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.common.MContainerType;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QObjectReferenceMapping;
import com.evolveum.midpoint.repo.sqlbase.JdbcSession;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AssignmentHolderType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AssignmentType;

/**
 * Mapping between {@link QAssignmentHolder} and {@link AssignmentHolderType}.
 *
 * @param <S> schema type for the assignment holder object
 * @param <Q> type of entity path
 * @param <R> row type related to the {@link Q}
 */
public class QAssignmentHolderMapping<
        S extends AssignmentHolderType, Q extends QAssignmentHolder<R>, R extends MObject>
        extends QObjectMapping<S, Q, R> {

    public static final String DEFAULT_ALIAS_NAME = "ah";
    private static QAssignmentHolderMapping<AssignmentHolderType, QAssignmentHolder<MObject>, MObject> instance;
    // Explanation in class Javadoc for SqaleTableMapping



    public static QAssignmentHolderMapping<?, ?, ?> initAssignmentHolderMapping(
            @NotNull SqaleRepoContext repositoryContext) {
        instance = new QAssignmentHolderMapping<>(QAssignmentHolder.TABLE_NAME, DEFAULT_ALIAS_NAME,
                AssignmentHolderType.class, QAssignmentHolder.CLASS,
                repositoryContext);
        return instance;
    }

    // Explanation in class Javadoc for SqaleTableMapping
    public static QAssignmentHolderMapping<?, ?, ?> getAssignmentHolderMapping() {
        return Objects.requireNonNull(instance);
    }

    protected QAssignmentHolderMapping(
            @NotNull String tableName,
            @NotNull String defaultAliasName,
            @NotNull Class<S> schemaType,
            @NotNull Class<Q> queryType,
            @NotNull SqaleRepoContext repositoryContext) {
        super(tableName, defaultAliasName, schemaType, queryType, repositoryContext);

        addContainerTableMapping(AssignmentHolderType.F_ASSIGNMENT,
                QAssignmentMapping.initAssignmentMapping(repositoryContext),
                joinOn((o, a) -> o.oid.eq(a.ownerOid)
                        .and(a.containerType.eq(MContainerType.ASSIGNMENT))));

        addRefMapping(F_ARCHETYPE_REF, QObjectReferenceMapping.initForArchetype(repositoryContext));
        addRefMapping(F_DELEGATED_REF, QObjectReferenceMapping.initForDelegated(repositoryContext));
        addRefMapping(F_ROLE_MEMBERSHIP_REF,
                QObjectReferenceMapping.initForRoleMembership(repositoryContext));

        // Search-only wrapper over the policy rule index; it has no table of its own.
        QIndexedPolicyRuleMapping<R> indexedRuleMapping = QIndexedPolicyRuleMapping.init(repositoryContext);
        SqaleNestedMapping<IndexedPolicyRulesType, Q, R> indexedPolicyRules =
                addNestedMapping(F_INDEXED_POLICY_RULES, IndexedPolicyRulesType.class);
        addRelationResolver(F_INDEXED_POLICY_RULES,new IndexedPolicyRulesResolver<>(indexedPolicyRules));
        addItemMapping(F_INDEXED_POLICY_RULES,new SqaleItemSqlMapper<>(IndexedPolicyRulesDeltaProcessor::new));
        // an object has many rules → EXISTS subquery, not JOIN
        indexedPolicyRules.addRelationResolver(IndexedPolicyRulesType.F_POLICY_RULE,
                TableRelationResolver.usingSubquery(
                        indexedRuleMapping,
                        (o, r) -> o.oid.eq(r.ownerOid)));
        // policyRef of task activities; other assignment holders have no rows in m_ref_task_policy
//noinspection unchecked,rawtypes
        indexedPolicyRules.addRefMapping(IndexedPolicyRulesType.F_POLICY_REF,
                (QReferenceMapping) QObjectReferenceMapping.initForTaskPolicy(repositoryContext));
    }

    @Override
    protected Q newAliasInstance(String alias) {
        //noinspection unchecked
        return (Q) new QAssignmentHolder<>(MObject.class, alias);
    }

    private void loadAssignments(S focus, JdbcSession jdbcSession) throws SchemaException {
        // Currently we don't consider container ids and load all identities/identity values.
        // FIXME: This should be probably API concept now - something like fetchNestedFullObjects
        QAssignmentMapping<R> mapping = QAssignmentMapping.getAssignmentMapping();
        QAssignment<R> q = mapping.defaultAlias();
        var query = jdbcSession.newQuery()
                .from(q)
                .select(q) // no complications here, we load it whole
                .where(q.ownerOid.eq(SqaleUtils.oidToUuid(focus.getOid())));
        for (MAssignment row : query.fetch()) {
            // Logic here should be probably if assignment have fullObject and assignments

            // FIXME: Migration needs testing for such scenarios
            // We have fullObject with assignments inlined
            // Object is readed, one assignment is modified
            // All assignments should have full object present / legacy assignments should be kept
            if (row.fullObject != null) {
                focus.assignment(mapping.toSchemaObject(row));
            }
        }
        // Setting "complete" for multi-value containers is quite verbose.
        PrismContainer<Containerable> identityContainer = focus.asPrismObject().findContainer(F_ASSIGNMENT);
        if (identityContainer != null) {
            identityContainer.setIncomplete(false);
        }
    }

    @Override
    public void storeRelatedEntities(
            @NotNull R row, @NotNull S schemaObject, @NotNull JdbcSession jdbcSession) throws SchemaException {

        if (schemaObject.getIndexedPolicyRules() != null) {
            throw new SchemaException(
                    "Indexed policy rules are maintained by the repository and cannot be provided: " + schemaObject);
        }
        super.storeRelatedEntities(row, schemaObject, jdbcSession);

        List<AssignmentType> assignments = schemaObject.getAssignment();
        if (!assignments.isEmpty()) {
            for (var assignment : assignments) {
                QAssignmentMapping.getAssignmentMapping().insert(assignment, row, jdbcSession);
            }
        }
        storeRefs(row, schemaObject.getArchetypeRef(),
                QObjectReferenceMapping.getForArchetype(), jdbcSession);
        storeRefs(row, schemaObject.getDelegatedRef(),
                QObjectReferenceMapping.getForDelegated(), jdbcSession);
        storeRefs(row, schemaObject.getRoleMembershipRef(),
                QObjectReferenceMapping.getForRoleMembership(), jdbcSession);
    }

    @Override
    protected void customizeFullObjectItemsToSkip(PathSet mutableSet) {
        super.customizeFullObjectItemsToSkip(mutableSet);
        mutableSet.add(F_INDEXED_POLICY_RULES);   // derived from the tables, never stored in the object
    }



}
