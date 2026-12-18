/*
 * Copyright (c) 2010-2024 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.web.component.input.validator;

import com.evolveum.midpoint.gui.api.util.LocalizationUtil;
import com.evolveum.midpoint.gui.impl.prism.wrapper.PrismPropertyValueWrapper;

import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.util.LocalizableMessage;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.web.component.message.FeedbackAlerts;
import com.evolveum.midpoint.web.security.MidPointApplication;
import com.evolveum.prism.xml.ns._public.types_3.ExternalDataType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.Application;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.model.IModel;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.validation.INullAcceptingValidator;
import org.apache.wicket.validation.IValidatable;
import org.apache.wicket.validation.ValidationError;

import java.util.Optional;

public class ProtectedStringValidatorForKeyField implements INullAcceptingValidator<String> {

    private static final Trace LOGGER = TraceManager.getTrace(ProtectedStringValidatorForKeyField.class);

    private static final long serialVersionUID = 1L;

    private final IModel<PrismPropertyValueWrapper<ProtectedStringType>> protectedValueWrapperModel;
    private final FeedbackAlerts feedback;

    public ProtectedStringValidatorForKeyField(IModel<PrismPropertyValueWrapper<ProtectedStringType>> protectedValueWrapperModel, FeedbackAlerts feedback) {
        this.protectedValueWrapperModel = protectedValueWrapperModel;
        this.feedback = feedback;
    }

    @Override
    public void validate(IValidatable<String> validatable) {
        if (protectedValueWrapperModel == null || protectedValueWrapperModel.getObject() == null) {
            return;
        }

        ProtectedStringType realValue = protectedValueWrapperModel.getObject().getRealValue();
        ProtectedStringType protectedType = realValue != null ? realValue.clone() : new ProtectedStringType();

        ExternalDataType externalData = protectedType.getExternalData();
        protectedType.clear();

        if (externalData == null) {
            externalData = new ExternalDataType();
        }

        externalData.setKey(validatable.getValue());
        if (externalData.getProvider() == null && externalData.getKey() == null) {
            return;
        }
        protectedType.setExternalData(externalData);

        try {
            getProtector().decrypt(protectedType);
        } catch (Exception e) {
            LOGGER.debug("Couldn't process secret provider.", e);
            ValidationError err = new ValidationError();
            if (e instanceof CommonException commonException) {
                LocalizableMessage friendlyMessage = commonException.getUserFriendlyMessage();
                if (friendlyMessage != null) {
                    err.setMessage(LocalizationUtil.translateMessage(friendlyMessage));
                } else if (StringUtils.isNotBlank(commonException.getLocalizedMessage())) {
                    err.setMessage(commonException.getLocalizedMessage());
                } else {
                    err.addKey("ProtectedStringValidatorForKeyField.secretProviderError");
                }
            } else {
                err.addKey("ProtectedStringValidatorForKeyField.secretProviderError");
            }
            validatable.error(err);
        }

        if (feedback != null) {
            Optional<AjaxRequestTarget> target = RequestCycle.get().find(AjaxRequestTarget.class);
            target.ifPresent(ajaxRequestTarget -> ajaxRequestTarget.add(feedback));
        }
    }

    private Protector getProtector() {
        return ((MidPointApplication) Application.get()).getProtector();
    }
}
