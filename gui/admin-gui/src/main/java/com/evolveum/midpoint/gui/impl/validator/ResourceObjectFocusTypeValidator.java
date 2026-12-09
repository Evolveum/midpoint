/*
 * Copyright (C) 2010-2024 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.validator;

import com.evolveum.midpoint.gui.api.page.PageAdminLTE;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismContainerValueWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismPropertyWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismReferenceWrapper;
import com.evolveum.midpoint.gui.api.util.LocalizationUtil;
import com.evolveum.midpoint.gui.impl.prism.wrapper.CreateObjectForReferenceValueWrapper;
import com.evolveum.midpoint.gui.impl.prism.wrapper.PrismReferenceValueWrapperImpl;
import com.evolveum.midpoint.prism.Referencable;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectFocusSpecificationType;

import org.apache.wicket.MetaDataKey;
import org.apache.wicket.model.IModel;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.validation.INullAcceptingValidator;
import org.apache.wicket.validation.IValidatable;
import org.apache.wicket.validation.ValidationError;

import javax.xml.namespace.QName;

public class ResourceObjectFocusTypeValidator implements INullAcceptingValidator<QName> {

    private static final Trace LOGGER = TraceManager.getTrace(ResourceObjectFocusTypeValidator.class);

    private static final MetaDataKey<Boolean> FOCUS_TYPE_UPDATING = new MetaDataKey<>() {};

    private final IModel<PrismPropertyWrapper<QName>> itemModel;

    private final PageAdminLTE page;

    public ResourceObjectFocusTypeValidator(IModel<PrismPropertyWrapper<QName>> itemModel, PageAdminLTE page) {
        this.itemModel = itemModel;
        this.page = page;
    }

    public void setFocusTypeUpdating(boolean updating) {
        RequestCycle.get().setMetaData(FOCUS_TYPE_UPDATING, updating);
    }

    @Override
    public void validate(IValidatable<QName> validatable) {
        PrismContainerValueWrapper<ResourceObjectFocusSpecificationType> parent =
                itemModel.getObject().getParentContainerValue(ResourceObjectFocusSpecificationType.class);

        if (parent == null) {
            return;
        }

        boolean checkNull = false;
        try {
            PrismReferenceWrapper<Referencable> archetypeWrapper =
                    parent.findReference(ResourceObjectFocusSpecificationType.F_ARCHETYPE_REF);
            if (archetypeWrapper == null) {
                return;
            }
            PrismReferenceValueWrapperImpl<Referencable> archetypeValueWrapper = archetypeWrapper.getValue();
            if (!(archetypeValueWrapper instanceof CreateObjectForReferenceValueWrapper<Referencable>)) {
                return;
            }
            checkNull = archetypeValueWrapper.isNewObjectModelCreated();
            QName focusType = validatable.getValue();
            String archetypeOid = archetypeValueWrapper.getNewValue().getOid();
            if (focusType != null && archetypeOid != null
                    && !Boolean.TRUE.equals(RequestCycle.get().getMetaData(FOCUS_TYPE_UPDATING))) {
                var task = page.createSimpleTask("Validate archetype");
                if (!page.getSmartIntegrationService().isSuggestedArchetypeEligible(focusType, archetypeOid, task, task.getResult())) {
                    validatable.error(new ValidationError().setMessage(
                            LocalizationUtil.translate("ResourceObjectFocusTypeValidator.incompatibleArchetype")));
                }
            }
        } catch (SchemaException e) {
            LOGGER.debug("Could not resolve the archetype reference", e);
        } catch (CommonException e) {
            LOGGER.debug("Could not validate the archetype", e);
            validatable.error(new ValidationError().setMessage(
                    LocalizationUtil.translate("ResourceObjectFocusTypeValidator.archetypeValidationFailed")));
        }

        QName value = validatable.getValue();
        if (value == null && checkNull) {
            ValidationError error = new ValidationError();
            error.setMessage(LocalizationUtil.translate("ResourceObjectFocusTypeValidator.nullValueDuringCreatingOfArchetype", new Object[] {value}));
            validatable.error(error);
        }
        if(value == null) {
            ValidationError error = new ValidationError();
            error.setMessage(LocalizationUtil.translate("ResourceObjectFocusTypeValidator.focusRequired", new Object[] {value}));
            validatable.error(error);
        }
    }
}
