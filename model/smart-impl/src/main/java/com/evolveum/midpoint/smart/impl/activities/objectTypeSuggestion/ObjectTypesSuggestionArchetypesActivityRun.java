/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.smart.impl.activities.objectTypeSuggestion;

import com.evolveum.midpoint.schema.util.SmartMetadataUtil;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.repo.common.activity.run.ActivityRunInstantiationContext;
import com.evolveum.midpoint.repo.common.activity.run.ActivityRunResult;
import com.evolveum.midpoint.repo.common.activity.run.LocalActivityRun;
import com.evolveum.midpoint.schema.processor.ResourceObjectTypeIdentification;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.smart.impl.SmartIntegrationBeans;
import com.evolveum.midpoint.smart.impl.activities.Util;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.logging.LoggingUtils;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.DataAccessPermissionType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectTypesSuggestionType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectTypesSuggestionWorkStateType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectFocusSpecificationType;

class ObjectTypesSuggestionArchetypesActivityRun
        extends LocalActivityRun<
        ObjectTypesSuggestionWorkDefinition,
        ObjectTypesSuggestionActivityHandler,
        ObjectTypesSuggestionWorkStateType> {

    private static final Trace LOGGER = TraceManager.getTrace(ObjectTypesSuggestionArchetypesActivityRun.class);

    ObjectTypesSuggestionArchetypesActivityRun(
            ActivityRunInstantiationContext<ObjectTypesSuggestionWorkDefinition, ObjectTypesSuggestionActivityHandler> context) {
        super(context);
        setInstanceReady();
    }

    @Override
    protected @NotNull ActivityRunResult runLocally(OperationResult result) throws CommonException {
        var task = getRunningTask();
        var parentState = Util.getParentState(this, result);
        var workDefinition = getWorkDefinition();
        var resourceOid = workDefinition.getResourceOid();
        var permissions = workDefinition.getPermissions();

        if (!permissions.contains(DataAccessPermissionType.ARCHETYPE_ACCESS)
                || !permissions.contains(DataAccessPermissionType.OBJECT_TYPE_DETAILS_ACCESS)) {
            LOGGER.debug("Skipping archetype suggestions because archetype or object type details access was not granted");
            return ActivityRunResult.success();
        }

        var suggestedObjectTypesClone = parentState.getWorkStateItemRealValueClone(
                ObjectTypesSuggestionWorkStateType.F_RESULT, ObjectTypesSuggestionType.class);

        if (suggestedObjectTypesClone == null) {
            LOGGER.debug("No object types suggestion found in work state; skipping archetype suggestions");
            return ActivityRunResult.success();
        }

        var service = SmartIntegrationBeans.get().smartIntegrationService;
        for (var objectTypeBean : suggestedObjectTypesClone.getObjectType()) {
            var focus = objectTypeBean.getFocus();
            if (focus == null || focus.getType() == null || focus.getArchetypeRef() != null) {
                continue;
            }
            LOGGER.debug("Going to suggest archetype for resource {} and object type:\n{}",
                    resourceOid, objectTypeBean.debugDumpLazily(1));
            try {
                var archetype = service.suggestArchetype(resourceOid, objectTypeBean, permissions, task, result);
                if (archetype != null) {
                    focus.setArchetypeRef(archetype);
                    SmartMetadataUtil.markAsAiProvided(focus, ResourceObjectFocusSpecificationType.F_ARCHETYPE_REF);
                }
            } catch (Exception e) {
                LoggingUtils.logException(LOGGER, "Couldn't complete archetype suggestion for resource {} and object type {}",
                        e, resourceOid, ResourceObjectTypeIdentification.of(objectTypeBean));
                // TODO report the error somehow (probably after making this activity iterative)
            }
        }
        parentState.setWorkStateItemRealValues(ObjectTypesSuggestionWorkStateType.F_RESULT, suggestedObjectTypesClone);
        parentState.flushPendingTaskModifications(result);
        LOGGER.debug("Suggestions written to the work state:\n{}", suggestedObjectTypesClone.debugDump(1));

        return ActivityRunResult.success();
    }
}
