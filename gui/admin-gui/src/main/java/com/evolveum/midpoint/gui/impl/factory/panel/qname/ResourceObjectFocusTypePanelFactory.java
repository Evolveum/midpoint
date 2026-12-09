/*
 * Copyright (C) 2010-2024 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.factory.panel.qname;

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import javax.xml.namespace.QName;

import com.evolveum.midpoint.gui.impl.component.form.CreateObjectForReferencePanel;
import com.evolveum.midpoint.gui.impl.event.FormComponentUpdatingEvent;
import com.evolveum.midpoint.web.component.dialog.ConfirmationResult;
import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.impl.page.admin.resource.component.wizard.schemaHandling.objectType.smart.SmartIntegrationUtils;
import com.evolveum.midpoint.gui.impl.validator.ResourceObjectFocusTypeValidator;

import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.smart.api.SmartIntegrationService;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.exception.*;
import com.evolveum.midpoint.web.component.dialog.ConfirmationOption;
import com.evolveum.midpoint.web.component.dialog.SuggestionOption;
import com.evolveum.midpoint.web.component.dialog.privacy.DataAccessPermission;
import com.evolveum.midpoint.web.component.input.DropDownChoiceSuggestPanel;

import jakarta.annotation.PostConstruct;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.event.IEvent;
import org.apache.wicket.validation.Validatable;
import org.apache.wicket.markup.html.form.DropDownChoice;
import org.apache.wicket.model.Model;
import org.jetbrains.annotations.NotNull;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.gui.api.prism.wrapper.ItemWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismValueWrapper;
import com.evolveum.midpoint.gui.api.util.ObjectTypeListUtil;
import com.evolveum.midpoint.gui.impl.factory.panel.AbstractInputGuiComponentFactory;
import com.evolveum.midpoint.gui.impl.factory.panel.PrismPropertyPanelContext;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.web.component.input.QNameObjectTypeChoiceRenderer;
import com.evolveum.midpoint.web.component.prism.InputPanel;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * @author katkav
 */
@Component
public class ResourceObjectFocusTypePanelFactory extends AbstractInputGuiComponentFactory<QName> implements Serializable {

    @PostConstruct
    public void register() {
        getRegistry().addToRegistry(this);
    }

    @Override
    public <IW extends ItemWrapper<?, ?>, VW extends PrismValueWrapper<?>> boolean match(@NotNull IW wrapper, VW valueWrapper) {

        if (wrapper.getPath() == null) {
            return false;
        }

        return ItemPath.create(
                        ResourceType.F_SCHEMA_HANDLING,
                        SchemaHandlingType.F_OBJECT_TYPE,
                        ResourceObjectTypeDefinitionType.F_FOCUS,
                        ResourceObjectFocusSpecificationType.F_TYPE)
                .equivalent(wrapper.getPath().namedSegmentsOnly());
    }

    protected List<QName> getTypesList(PrismPropertyPanelContext<QName> panelCtx) {
        return ObjectTypeListUtil.createFocusTypeList(panelCtx.getPageBase());
    }

    @Override
    public Integer getOrder() {
        return 9999;
    }

    @Override
    protected InputPanel getPanel(PrismPropertyPanelContext<QName> panelCtx) {
        List<QName> types = getTypesList(panelCtx);
        WebComponentUtil.sortObjectTypeList(types);

        DropDownChoiceSuggestPanel<QName> typePanel =
                new DropDownChoiceSuggestPanel<>(
                        panelCtx.getComponentId(),
                        panelCtx.getRealValueModel(),
                        Model.ofList(types),
                        new QNameObjectTypeChoiceRenderer(),
                        true) {

                    private final ResourceObjectFocusTypeValidator validator = new ResourceObjectFocusTypeValidator(
                            panelCtx.getItemWrapperModel(), panelCtx.getPageBase());

                    @Override
                    protected void onInitialize() {
                        super.onInitialize();
                        getBaseFormComponent().add(validator);
                    }

                    @Override
                    public void onEvent(IEvent<?> event) {
                        super.onEvent(event);
                        if (!(event.getPayload() instanceof FormComponentUpdatingEvent update)) {
                            return;
                        }
                        var focus = panelCtx.getItemWrapperModel().getObject()
                                .getParentContainerValue(ResourceObjectFocusSpecificationType.class);
                        if (update.component() != getBaseFormComponent()
                                && !(focus != null && update.component() instanceof CreateObjectForReferencePanel<?> panel
                                        && panel.isArchetypeFor(focus))) {
                            return;
                        }
                        if (update.component() == getBaseFormComponent()) {
                            validator.setFocusTypeUpdating(true);
                        }
                        // Form change events can arrive before the input model is updated.
                        update.AjaxRequestTarget().addListener(new AjaxRequestTarget.IListener() {
                            @Override
                            public void onBeforeRespond(Map<String, org.apache.wicket.Component> components, AjaxRequestTarget target) {
                                refreshValidation(target);
                            }
                        });
                    }

                    private void refreshValidation(AjaxRequestTarget target) {
                        var input = getBaseFormComponent();
                        validator.setFocusTypeUpdating(false);
                        input.getFeedbackMessages().clear();
                        var value = new Validatable<>(input.getModelObject());
                        validator.validate(value);
                        value.getErrors().forEach(input::error);
                        target.add(input, panelCtx.getFeedback());
                    }

                    @Override
                    protected boolean isSuggestContainerVisible() {
                        return SmartIntegrationUtils.isSmartIntegrationAuthorized(getPageBase());
                    }

                    @Override
                    public SuggestionOption getSuggestionOption() {
                        return SuggestionOption.aiOnly(List.of(ConfirmationOption.selectedOf(DataAccessPermission.SCHEMA_ACCESS)));
                    }

                    @Override
                    protected void onSuggestAction(@NotNull AjaxRequestTarget target,
                            ConfirmationResult<DataAccessPermission> confirmationResult) {
                        DropDownChoice<QName> baseFormComponent = getBaseFormComponent();
                        executeSuggestFocusTypeOperation(
                                confirmationResult,
                                getPageBase(),
                                baseFormComponent,
                                panelCtx,
                                target);
                        refreshValidation(target);
                    }
                };

        typePanel.setOutputMarkupId(true);

        return typePanel;
    }

    //NOTE: If we decide to submit suggestion in the task, we should implement more complex panel with logicDto provider.
    private void executeSuggestFocusTypeOperation(
            ConfirmationResult<DataAccessPermission> confirmationResult, @NotNull PageBase pageBase,
            @NotNull DropDownChoice<QName> baseFormComponent,
            @NotNull PrismPropertyPanelContext<QName> panelCtx,
            @NotNull AjaxRequestTarget target) {
        var itemWrapper = panelCtx.getItemWrapperModel().getObject();

        ResourceObjectTypeDefinitionType objectTypeDef =
                (ResourceObjectTypeDefinitionType) itemWrapper
                        .getParent().getParent().getParent()
                        .getRealValue();

        ResourceType resource =
                (ResourceType) itemWrapper
                        .getParent().getParent().getParent()
                        .getParent().getParent().getParent().getParent()
                        .getRealValue();

        final String resourceOid = resource != null ? resource.getOid() : null;

        Task task = pageBase.createSimpleTask("Suggest focus type");
        OperationResult result = task.getResult();

        final List<DataAccessPermissionType> permissions = confirmationResult.selectedOptions().stream()
                .map(DataAccessPermission::toSchemaType)
                .toList();
        try {
            SmartIntegrationService sis = pageBase.getSmartIntegrationService();
            FocusTypeSuggestionType suggestion = sis.suggestFocusType(resourceOid, objectTypeDef, permissions, task,
                    result);
            if (suggestion != null && suggestion.getFocusType() != null) {
                QName focusType = suggestion.getFocusType();
                baseFormComponent.setModelObject(focusType);
                target.add(baseFormComponent);
            } else {
                result.recordWarning("No suitable type suggestion was found.");
            }
        } catch (CommonException e) {
            result.recordFatalError("Couldn't suggest focus type: " + e.getMessage(), e);
        }

        pageBase.showResult(result);
    }
}
