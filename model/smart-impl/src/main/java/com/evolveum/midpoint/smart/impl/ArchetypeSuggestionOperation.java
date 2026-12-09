/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.smart.impl;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.xml.namespace.QName;

import com.evolveum.midpoint.smart.api.ServiceClient;
import com.evolveum.prism.xml.ns._public.query_3.SearchFilterType;

import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.model.api.ModelInteractionService;
import com.evolveum.midpoint.model.api.ModelService;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.schema.constants.ObjectTypes;
import com.evolveum.midpoint.schema.processor.ResourceObjectTypeIdentification;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ArchetypeTypeUtil;
import com.evolveum.midpoint.schema.util.MiscSchemaUtil;
import com.evolveum.midpoint.schema.util.ObjectTypeUtil;
import com.evolveum.midpoint.smart.api.InsufficientPermissionsException;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

import static com.evolveum.midpoint.smart.api.ServiceClient.Method.SUGGEST_ARCHETYPE;

/** Recommends an existing structural archetype for a resource object type. */
final class ArchetypeSuggestionOperation {

    private final OperationContext ctx;
    private final ModelService modelService;
    private final ModelInteractionService modelInteractionService;

    ArchetypeSuggestionOperation(OperationContext ctx, ModelService modelService, ModelInteractionService interactionService) {
        this.ctx = ctx;
        this.modelService = modelService;
        this.modelInteractionService = interactionService;
    }

    static void checkPermissions(List<DataAccessPermissionType> permissions) throws InsufficientPermissionsException {
        if (!permissions.contains(DataAccessPermissionType.ARCHETYPE_ACCESS)) {
            throw new InsufficientPermissionsException("Archetype suggestion requires permission to share archetype details");
        }
        if (!permissions.contains(DataAccessPermissionType.OBJECT_TYPE_DETAILS_ACCESS)) {
            throw new InsufficientPermissionsException("Archetype suggestion requires permission to share object type details");
        }
    }

    /**
     * Returns a recommendation for the selected focus type, even if an archetype is already configured.
     * Returns {@code null} if the focus type or eligible candidates are missing, or the service provides no recommendation.
     * @throws SchemaException if the focus type is unsupported or the service returns an unknown candidate ID
     */
    @Nullable ObjectReferenceType suggest(
            ResourceObjectTypeDefinitionType definition, QName focusType,
            boolean shareSchema, OperationResult result) throws CommonException {
        if (focusType == null) {
            return null;
        }
        var request = new SiSuggestArchetypeRequestType().focusTypeName(focusType.getLocalPart());
        var candidates = collectCandidates(getHolderClass(focusType), request, result);
        if (candidates.isEmpty()) {
            return null;
        }

        request.setObjectType(createObjectTypePayload(definition));
        if (shareSchema) {
            request.setSchema(ResourceObjectClassSchemaSerializer.serialize(ctx.objectClassDefinition, ctx.resource));
        }

        SiSuggestArchetypeResponseType response = null;
        if (ctx.serviceClient != null) {
            response = ctx.serviceClient.invoke(ServiceClient.Method.SUGGEST_ARCHETYPE, request, SiSuggestArchetypeResponseType.class,
                    ctx.callContext(result));
        }

        if (response == null || response.getCandidateId() == null) {
            return null;
        }

        var reference = candidates.get(response.getCandidateId());
        if (reference == null) {
            throw new SchemaException("Archetype suggestion returned an unknown candidate ID");
        }
        return reference;
    }

    /**
     * Uses the cached holder-type matches to narrow the search, then loads them with the caller's read permissions.
     * Adds eligible candidates to the request using their OIDs as candidate IDs and returns the matching midPoint references.
     */
    private Map<String, ObjectReferenceType> collectCandidates(
            Class<? extends AssignmentHolderType> holderClass,
            SiSuggestArchetypeRequestType request,
            OperationResult result) throws CommonException {
        var holderCompatibleOids = modelInteractionService.getFilteredArchetypesByHolderType(holderClass, result).stream()
                .map(ArchetypeType::getOid)
                .collect(Collectors.toSet());
        if (holderCompatibleOids.isEmpty()) {
            return Map.of();
        }
        var candidates = new LinkedHashMap<String, ObjectReferenceType>();
        var visibleArchetypes = modelService.searchObjects(ArchetypeType.class,
                PrismContext.get().queryFor(ArchetypeType.class).id(holderCompatibleOids.toArray(String[]::new)).build(),
                null, ctx.task, result);
        for (var object : visibleArchetypes) {
            var archetype = object.asObjectable();
            if (!isEligible(archetype, holderClass) || archetype.getName() == null
                    || archetype.getName().getOrig() == null) {
                continue;
            }
            var oid = archetype.getOid();
            candidates.put(oid, ObjectTypeUtil.createObjectRef(oid, archetype.getName(), ObjectTypes.ARCHETYPE));
            request.getCandidates().add(new SiArchetypeCandidateType()
                    .id(oid).name(archetype.getName().getOrig()).description(archetype.getDescription()));
        }
        return candidates;
    }

    /** Builds the object type payload, including delineation and base-context filter text. */
    private SiArchetypeObjectTypeType createObjectTypePayload(ResourceObjectTypeDefinitionType definition) {
        var type = ResourceObjectTypeIdentification.of(definition);
        var objectType = new SiArchetypeObjectTypeType()
                .kind(type.getKind().value()).intent(type.getIntent())
                .objectClass(ctx.objectClassDefinition.getTypeName().getLocalPart())
                .displayName(definition.getDisplayName()).description(definition.getDescription());
        var delineation = definition.getDelineation();
        if (delineation != null) {
            delineation.getFilter().stream().map(SearchFilterType::getText).filter(java.util.Objects::nonNull)
                    .forEach(objectType.getFilters()::add);
            var baseContext = delineation.getBaseContext();
            if (baseContext != null && baseContext.getFilter() != null) {
                objectType.setBaseContextFilter(baseContext.getFilter().getText());
            }
        }
        return objectType;
    }

    static Class<? extends AssignmentHolderType> getHolderClass(QName focusType) throws SchemaException {
        var focusClass = focusType != null ? ObjectTypes.getObjectTypeClass(focusType) : null;
        if (focusClass == null || !FocusType.class.isAssignableFrom(focusClass)) {
            throw new SchemaException("Unsupported focus type for archetype suggestion: " + focusType);
        }
        return focusClass.asSubclass(AssignmentHolderType.class);
    }

    /** Checks for a structural archetype with an applicable assignment relation for the given holder class. */
    static boolean isEligible(ArchetypeType archetype, Class<? extends AssignmentHolderType> holderClass) {
        return ArchetypeTypeUtil.isStructural(archetype) && archetype.getAssignment().stream()
                .filter(assignment -> assignment.getCondition() == null)
                .filter(assignment -> assignment.getActivation() == null
                        || assignment.getActivation().getEffectiveStatus() != ActivationStatusType.DISABLED)
                .flatMap(assignment -> assignment.getAssignmentRelation().stream())
                .anyMatch(relation -> relation.getHolderArchetypeRef().isEmpty()
                        && (relation.getRelation().isEmpty()
                        || relation.getRelation().stream().anyMatch(PrismContext.get()::isDefaultRelation))
                        && (relation.getHolderType().isEmpty() || relation.getHolderType().stream()
                        .anyMatch(type -> MiscSchemaUtil.canBeAssignedFrom(type, holderClass))));
    }
}
