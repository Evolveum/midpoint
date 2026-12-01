/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.repo.sqale.qmodel.task;

import com.evolveum.midpoint.repo.sqale.qmodel.policy.QPolicyRule;
import com.evolveum.midpoint.repo.sqale.qmodel.policy.QPolicyRuleMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QObjectReference;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QObjectReferenceMapping;
import com.evolveum.midpoint.repo.sqlbase.JdbcSession;
import com.evolveum.midpoint.schema.policy.ActivityPoliciesCollector;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class TaskActivityPolicyIndex {
    private static final Trace LOGGER = TraceManager.getTrace(TaskActivityPolicyIndex.class);

    private TaskActivityPolicyIndex() {
    }

    /** Stores the index of a task that has no index rows yet. */
    public static void store(
            @NotNull MTask taskRow, @Nullable ActivityDefinitionType activity, @NotNull JdbcSession jdbcSession)
            throws SchemaException {
        QPolicyRuleMapping<MTask> ruleMapping = QPolicyRuleMapping.get();
        QObjectReferenceMapping<?, QTask, MTask> policyRefMapping = QObjectReferenceMapping.getForTaskPolicy();

        // (relationId, targetOid) is the key of the policy reference within one task
        Set<List<Object>> storedPolicyRefs = new HashSet<>();

        for (ActivityPoliciesType policies : ActivityPoliciesCollector.collect(activity)) {
            for (PolicyRuleType rule : policies.getPolicy()) {
                if (rule.asPrismContainerValue().getId() == null) {
                    // Should not happen, the repository assigns the IDs before this is called.
                    LOGGER.warn("Activity policy without container ID in task {} is not indexed: {}",
                            taskRow.oid, rule);
                    continue;
                }
                ruleMapping.insert(rule, taskRow, jdbcSession);
            }

            for (ObjectReferenceType policyRef : policies.getPolicyRef()) {
                ObjectReferenceType ref = storableRef(policyRef);
                if (ref == null) {
                    continue;
                }
                Integer relationId =
                        policyRefMapping.repositoryContext().processCacheableRelation(ref.getRelation());
                if (storedPolicyRefs.add(List.of(relationId, ref.getOid()))) {
                    policyRefMapping.insert(ref, taskRow, jdbcSession);
                }
            }
        }
    }

    /**
     * Returns the reference in the form that can be stored, or null if it is not to be indexed:
     * a reference without OID (target given by a filter) or with an OID that is not a UUID.
     */
    private static ObjectReferenceType storableRef(ObjectReferenceType ref) {
        if (ref.getOid() == null) {
            return null;
        }
        try {
            //noinspection ResultOfMethodCallIgnored
            UUID.fromString(ref.getOid());
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (ref.getType() != null) {
            return ref;
        }
        // The target type column is mandatory; policyRef points to an abstract role (preferably a policy).
        return new ObjectReferenceType()
                .oid(ref.getOid())
                .type(AbstractRoleType.COMPLEX_TYPE)
                .relation(ref.getRelation());
    }

    public static void replace(
            @NotNull MTask taskRow, @Nullable ActivityDefinitionType activity, @NotNull JdbcSession jdbcSession)
            throws SchemaException {
        delete(taskRow, jdbcSession);
        store(taskRow, activity, jdbcSession);
    }

    private static void delete(MTask taskRow, JdbcSession jdbcSession) {
        // References of the rules are deleted by the cascade.
        QPolicyRule<MTask> rule = QPolicyRuleMapping.<MTask>get().defaultAlias();
        jdbcSession.newDelete(rule)
                .where(rule.isOwnedBy(taskRow))
                .execute();

        QObjectReference<MTask> policyRef =
                QObjectReferenceMapping.<QTask, MTask>getForTaskPolicy().defaultAlias();
        jdbcSession.newDelete(policyRef)
                .where(policyRef.isOwnedBy(taskRow))
                .execute();
    }
}

