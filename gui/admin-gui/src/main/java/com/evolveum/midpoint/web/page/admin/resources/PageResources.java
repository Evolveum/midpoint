/*
 * Copyright (C) 2010-2020 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.web.page.admin.resources;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import com.evolveum.midpoint.gui.impl.component.data.column.LifecycleStateBadgeColumn;

import com.evolveum.midpoint.prism.PrismContainerDefinition;
import com.evolveum.midpoint.prism.PrismContext;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.extensions.markup.html.repeater.data.sort.SortOrder;
import org.apache.wicket.extensions.markup.html.repeater.data.table.IColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.PropertyColumn;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.model.StringResourceModel;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import com.evolveum.midpoint.authentication.api.authorization.AuthorizationAction;
import com.evolveum.midpoint.authentication.api.authorization.PageDescriptor;
import com.evolveum.midpoint.authentication.api.authorization.Url;
import com.evolveum.midpoint.gui.api.GuiStyleConstants;
import com.evolveum.midpoint.gui.api.component.MainObjectListPanel;
import com.evolveum.midpoint.gui.api.component.data.provider.ISelectableDataProvider;
import com.evolveum.midpoint.gui.api.model.LoadableModel;
import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.api.util.GuiDisplayTypeUtil;
import com.evolveum.midpoint.gui.api.util.LocalizationUtil;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.api.util.WebModelServiceUtils;
import com.evolveum.midpoint.gui.impl.component.data.provider.SelectableBeanObjectDataProvider;
import com.evolveum.midpoint.gui.impl.component.icon.CompositedIconBuilder;
import com.evolveum.midpoint.gui.impl.component.search.Search;
import com.evolveum.midpoint.gui.impl.component.search.SearchValue;
import com.evolveum.midpoint.gui.impl.component.search.wrapper.ChoicesSearchItemWrapper;
import com.evolveum.midpoint.gui.impl.component.search.wrapper.PropertySearchItemWrapper;
import com.evolveum.midpoint.gui.impl.page.admin.AbstractPageObjectDetails;
import com.evolveum.midpoint.gui.impl.page.admin.resource.PageResource;
import com.evolveum.midpoint.gui.impl.util.ProvisioningObjectsUtil;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.query.ObjectFilter;
import com.evolveum.midpoint.prism.query.ObjectQuery;
import com.evolveum.midpoint.schema.GetOperationOptions;
import com.evolveum.midpoint.schema.SelectorOptions;
import com.evolveum.midpoint.schema.expression.VariablesMap;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.result.OperationResultStatus;
import com.evolveum.midpoint.schema.util.WorkItemId;
import com.evolveum.midpoint.schema.util.cases.CaseTypeUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil;
import com.evolveum.midpoint.security.api.AuthorizationConstants;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.MiscUtil;
import com.evolveum.midpoint.util.DisplayableValue;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.logging.LoggingUtils;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.web.application.CollectionInstance;
import com.evolveum.midpoint.web.application.PanelDisplay;
import com.evolveum.midpoint.web.component.AjaxIconButton;
import com.evolveum.midpoint.web.component.data.column.ColumnMenuAction;
import com.evolveum.midpoint.web.component.data.column.IconColumn;
import com.evolveum.midpoint.web.component.dialog.ConfirmationPanel;
import com.evolveum.midpoint.web.component.dialog.DeleteConfirmationPanel;
import com.evolveum.midpoint.web.component.form.MidpointForm;
import com.evolveum.midpoint.web.component.menu.cog.ButtonInlineMenuItem;
import com.evolveum.midpoint.web.component.menu.cog.InlineMenuItem;
import com.evolveum.midpoint.web.component.menu.cog.InlineMenuItemAction;
import com.evolveum.midpoint.web.component.util.SelectableBean;
import com.evolveum.midpoint.web.component.util.SelectableBeanImpl;
import com.evolveum.midpoint.web.component.util.VisibleBehaviour;
import com.evolveum.midpoint.web.page.admin.PageAdmin;
import com.evolveum.midpoint.web.page.admin.cases.PageCaseWorkItem;
import com.evolveum.midpoint.web.page.admin.configuration.PageDebugView;
import com.evolveum.midpoint.web.session.UserProfileStorage;
import com.evolveum.midpoint.web.util.OnePageParameterEncoder;
import com.evolveum.midpoint.web.util.TaskOperationUtils;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseWorkItemType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.DisplayType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.TaskType;

/**
 * @author lazyman
 */
@PageDescriptor(
        urls = {
                @Url(mountUrl = "/admin/resources", matchUrlForSecurity = "/admin/resources")
        },
        action = {
                @AuthorizationAction(actionUri = AuthorizationConstants.AUTZ_UI_RESOURCES_ALL_URL,
                        label = "PageAdminResources.auth.resourcesAll.label",
                        description = "PageAdminResources.auth.resourcesAll.description"),
                @AuthorizationAction(actionUri = AuthorizationConstants.AUTZ_UI_RESOURCES_URL,
                        label = "PageResources.auth.resources.label",
                        description = "PageResources.auth.resources.description"),
                @AuthorizationAction(actionUri = AuthorizationConstants.AUTZ_UI_RESOURCES_VIEW_URL,
                        label = "PageResources.auth.resources.view.label",
                        description = "PageResources.auth.resources.view.description")
        })
@CollectionInstance(identifier = "allResources", applicableForType = ResourceType.class,
        display = @PanelDisplay(label = "PageAdmin.menu.top.resources.list", singularLabel = "ObjectType.resource", icon = GuiStyleConstants.CLASS_OBJECT_RESOURCE_ICON))
public class PageResources extends PageAdmin {

    private static final long serialVersionUID = 1L;
    private static final Trace LOGGER = TraceManager.getTrace(PageResources.class);
    private static final String DOT_CLASS = PageResources.class.getName() + ".";
    private static final String OPERATION_TEST_RESOURCE = DOT_CLASS + "testResource";
    private static final String OPERATION_DELETE_RESOURCES = DOT_CLASS + "deleteResources";
    private static final String OPERATION_REFRESH_SCHEMA = DOT_CLASS + "refreshSchema";
    private static final String OPERATION_SET_MAINTENANCE = DOT_CLASS + "setMaintenance";
    private static final String OPERATION_LOAD_ADVISORY_REFRESH_TASK = DOT_CLASS + "loadAdvisoryRefreshTask";
    private static final String OPERATION_LOAD_UPGRADE_CASES = DOT_CLASS + "loadUpgradeCases";

    private static final String PANEL_RESOURCE_CONNECTOR_ADVISORIES = "resourceConnectorAdvisories";
    private static final ItemPath CONNECTOR_ADVISORY_SEVERITY_PATH = ItemPath.create(
            ResourceType.F_CONNECTOR_ADVISORY, ResourceConnectorAdvisoryType.F_SEVERITY);

    private static final String ID_MAIN_FORM = "mainForm";
    private static final String ID_TABLE = "table";
    private static final String ID_CHECK_NOW = "checkNow";

    private ResourceType singleDelete;
    private IModel<TaskType> advisoryRefreshTaskModel;

    public PageResources() {
        this(null);
    }

    public PageResources(PageParameters params) {
        super();
        advisoryRefreshTaskModel = new LoadableModel<>() {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected TaskType load() {
                Task operationTask = createSimpleTask(OPERATION_LOAD_ADVISORY_REFRESH_TASK);
                PrismObject<TaskType> taskObject = WebModelServiceUtils.loadObject(
                        TaskType.class, SystemObjectsType.TASK_CONNECTOR_ADVISORY_REFRESH.value(),
                        PageResources.this, operationTask, operationTask.getResult());
                return taskObject != null ? taskObject.asObjectable() : null;
            }
        };
    }

    @Override
    protected void onInitialize() {
        super.onInitialize();
        initLayout();
    }

    protected void initLayout() {

        Form<?> mainForm = new MidpointForm<>(ID_MAIN_FORM);
        add(mainForm);

        AjaxIconButton checkNow = new AjaxIconButton(
                ID_CHECK_NOW,
                Model.of(GuiStyleConstants.CLASS_REFRESH),
                createStringResource("PageResources.button.checkNow")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            public void onClick(AjaxRequestTarget target) {
                OperationResult result = TaskOperationUtils.runNowPerformed(
                        List.of(SystemObjectsType.TASK_CONNECTOR_ADVISORY_REFRESH.value()), PageResources.this);
                showResult(result);
                advisoryRefreshTaskModel.detach();
                target.add(this);
                target.add(getFeedbackPanel());
            }
        };
        checkNow.showTitleAsLabel(true);
        checkNow.setOutputMarkupPlaceholderTag(true);
        checkNow.add(new VisibleBehaviour(() -> {
            TaskType task = advisoryRefreshTaskModel.getObject();
            return task != null && WebComponentUtil.canRunNowTask(task, PageResources.this);
        }));
        mainForm.add(checkNow);

        MainObjectListPanel<ResourceType> table = new MainObjectListPanel<>(ID_TABLE, ResourceType.class) {

            @Override
            protected void objectDetailsPerformed(ResourceType object) {
                super.objectDetailsPerformed(object);
            }

            @Override
            protected ISelectableDataProvider<SelectableBean<ResourceType>> createProvider() {
                if (isNativeRepo() && getPageParameters().isEmpty()) {
                    SelectableBeanObjectDataProvider<ResourceType> provider = createSelectableBeanObjectDataProvider(() ->
                            getCustomizeContentQuery(), null, getQueryOptions());
                    provider.setEmptyListOnNullQuery(true);
                    provider.setSort(ResourceType.F_NAME.getLocalPart(), SortOrder.ASCENDING);
                    provider.setDefaultCountIfNull(Integer.MAX_VALUE);
                    return provider;
                } else {
                    return createSelectableBeanObjectDataProvider(null, null, getQueryOptions());
                }
            }

            @Override
            protected UserProfileStorage.TableId getTableId() {
                return UserProfileStorage.TableId.TABLE_RESOURCES;
            }

            @Override
            protected List<IColumn<SelectableBean<ResourceType>, String>> createDefaultColumns() {
                return PageResources.this.initResourceColumns();
            }

            @Override
            protected List<InlineMenuItem> createInlineMenu() {
                return PageResources.this.createRowMenuItems();
            }

            @Override
            protected Search createSearch() {
                Search search = super.createSearch();
                boolean severityFilterPresent = search.getItems().stream()
                        .anyMatch(item -> item instanceof PropertySearchItemWrapper<?> propertyItem
                                && CONNECTOR_ADVISORY_SEVERITY_PATH.equivalent(propertyItem.getPath()));
                if (!severityFilterPresent) {
                    search.getItems().add(PageResources.this.createConnectorAdvisorySeveritySearchItem());
                }
                return search;
            }
        };
        table.setOutputMarkupId(true);
        mainForm.add(table);

        table.setAdditionalBoxCssClasses(GuiStyleConstants.CLASS_OBJECT_RESOURCE_BOX_CSS_CLASSES);

    }

    @Override
    protected void onDetach() {
        advisoryRefreshTaskModel.detach();
        super.onDetach();
    }

    protected ObjectQuery getCustomizeContentQuery() {
        return getPrismContext().queryFor(ResourceType.class)
                .not().item(ResourceType.F_TEMPLATE).eq(true)
                .and()
                .not().item(ResourceType.F_ABSTRACT).eq(true)
                .build();
    }

    private Collection<SelectorOptions<GetOperationOptions>> getQueryOptions() {
        return getOperationOptionsBuilder()
                .noFetch()
                .item(ResourceType.F_CONNECTOR_REF).resolve()
                .build();
    }

    private ButtonInlineMenuItem.VisibilityChecker isInlineButtonVisible() {
        return (rowModel, isHeader) -> {
            boolean templateCategory = false;
            SelectableBean<ResourceType> object = (SelectableBean<ResourceType>) rowModel.getObject();
            if (object != null && object.getValue() != null) {
                templateCategory = !WebComponentUtil.isTemplateCategory(object.getValue());
            }
            return templateCategory;
        };
    }

    private List<InlineMenuItem> createRowMenuItems() {

        List<InlineMenuItem> menuItems = new ArrayList<>();

        ButtonInlineMenuItem buttonInlineMenuItem = new ButtonInlineMenuItem(createStringResource("PageResources.inlineMenuItem.test")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                        testResourcePerformed(target, rowDto.getValue());
                    }
                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }

            @Override
            public CompositedIconBuilder getIconCompositedBuilder() {
                return getDefaultCompositedIconBuilder(GuiStyleConstants.CLASS_TEST_CONNECTION_MENU_ITEM);
            }
        };

        buttonInlineMenuItem.setVisibilityChecker(isInlineButtonVisible());
        menuItems.add(buttonInlineMenuItem);

        InlineMenuItem upgradeConnector = new InlineMenuItem(createStringResource("PageResources.inlineMenuItem.upgradeConnector")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    @Serial private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> row = getRowModel().getObject();
                        upgradeConnectorPerformed(row.getValue());
                    }
                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }

            @Override
            public CompositedIconBuilder getIconCompositedBuilder() {
                return getDefaultCompositedIconBuilder(GuiStyleConstants.CLASS_OBJECT_CONNECTOR_ICON);
            }
        };
        upgradeConnector.setVisibilityChecker((rowModel, isHeader) -> {
            if (isHeader || rowModel == null) {
                return false;
            }
            SelectableBean<ResourceType> row = (SelectableBean<ResourceType>) rowModel.getObject();
            return row != null && !getEligibleUpgradeAdvisories(row.getValue()).isEmpty();
        });
        menuItems.add(upgradeConnector);

        menuItems.add(new ButtonInlineMenuItem(createStringResource("pageResources.button.editAsXml")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                        editAsXmlPerformed(rowDto.getValue());
                    }
                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }

            @Override
            public CompositedIconBuilder getIconCompositedBuilder() {
                return getDefaultCompositedIconBuilder(GuiStyleConstants.CLASS_EDIT_MENU_ITEM);
            }
        });

        InlineMenuItem inlineMenuItem = new InlineMenuItem(createStringResource("pageResource.button.refreshSchema")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                        refreshSchemaPerformed(rowDto.getValue(), target);
                    }
                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }
        };

        inlineMenuItem.setVisibilityChecker(isInlineButtonVisible());
        menuItems.add(inlineMenuItem);

        menuItems.add(new ButtonInlineMenuItem(createStringResource("PageBase.button.delete")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        if (getRowModel() == null) {
                            deleteResourcePerformed(target, null);
                        } else {
                            SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                            deleteResourcePerformed(target, rowDto.getValue());
                        }
                    }
                };
            }

            @Override
            public CompositedIconBuilder getIconCompositedBuilder() {
                return getDefaultCompositedIconBuilder(GuiStyleConstants.CLASS_DELETE_MENU_ITEM);
            }
        });

        menuItems.add(new InlineMenuItem(createStringResource("pageResources.inlineMenuItem.deleteSyncToken")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                        deleteResourceSyncTokenPerformed(target, rowDto.getValue());
                    }

                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }

        });

        menuItems.add(new InlineMenuItem(createStringResource("pageResources.inlineMenuItem.toggleMaintenance")) {
            private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBeanImpl<ResourceType>>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        SelectableBeanImpl<ResourceType> rowDto = getRowModel().getObject();
                        ProvisioningObjectsUtil.toggleResourceMaintenance(rowDto.getValue().asPrismContainer(),
                                OPERATION_SET_MAINTENANCE, target, PageResources.this);
                        target.add(getResourceTable());
                    }
                };
            }

            @Override
            public boolean isHeaderMenuItem() {
                return false;
            }
        });

        return menuItems;
    }

    private List<ResourceConnectorAdvisoryType> getEligibleUpgradeAdvisories(ResourceType resource) {
        if (resource == null) {
            return List.of();
        }
        return resource.getConnectorAdvisory().stream()
                .filter(advisory -> advisory.getKind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE)
                .filter(advisory -> !Boolean.TRUE.equals(advisory.isIgnored()))
                .filter(ConnectorAdvisoryCaseUtil::hasActionableReplacement)
                .filter(ConnectorAdvisoryCaseUtil::hasSupportedDirectConnectorReference)
                .filter(advisory -> advisory.getCaseRef() != null
                        && StringUtils.isNotBlank(advisory.getCaseRef().getOid()))
                .toList();
    }

    private void upgradeConnectorPerformed(ResourceType resource) {
        List<ResourceConnectorAdvisoryType> advisories = getEligibleUpgradeAdvisories(resource);
        List<ActionableWorkItem> actionableWorkItems = new ArrayList<>();
        List<String> loadedCaseOids = new ArrayList<>();
        Task task = createSimpleTask(OPERATION_LOAD_UPGRADE_CASES);
        OperationResult result = task.getResult();

        for (ResourceConnectorAdvisoryType advisory : advisories) {
            String caseOid = advisory.getCaseRef().getOid();
            if (loadedCaseOids.contains(caseOid)) {
                continue;
            }
            loadedCaseOids.add(caseOid);
            try {
                PrismObject<CaseType> caseObject = getModelService().getObject(
                        CaseType.class, caseOid, null, task, result);
                CaseType aCase = caseObject.asObjectable();
                if (!CaseTypeUtil.isConnectorAdvisoryCase(aCase)
                        || CaseTypeUtil.isClosed(aCase)
                        || aCase.getObjectRef() == null
                        || StringUtils.isBlank(aCase.getObjectRef().getOid())
                        || !StringUtils.equals(aCase.getObjectRef().getOid(), resource.getOid())
                        || aCase.getConnectorAdvisoryContext() == null
                        || aCase.getConnectorAdvisoryContext().getAdvisory() == null
                        || !ConnectorAdvisoryCaseUtil.hasSameMaterialDetails(
                                advisory, aCase.getConnectorAdvisoryContext().getAdvisory())) {
                    continue;
                }
                for (CaseWorkItemType workItem : aCase.getWorkItem()) {
                    if (workItem.getId() != null && !CaseTypeUtil.isCaseWorkItemClosed(workItem)) {
                        actionableWorkItems.add(new ActionableWorkItem(caseOid, workItem.getId()));
                    }
                }
            } catch (CommonException e) {
                result.muteLastSubresultError();
                LOGGER.debug("Couldn't load connector upgrade case {} for resource {}", caseOid, resource.getOid(), e);
            }
        }

        if (actionableWorkItems.size() == 1) {
            ActionableWorkItem workItem = actionableWorkItems.get(0);
            PageParameters parameters = new PageParameters();
            parameters.add(
                    OnePageParameterEncoder.PARAMETER,
                    WorkItemId.createWorkItemId(workItem.caseOid(), workItem.workItemId()));
            navigateToNext(PageCaseWorkItem.class, parameters);
        } else {
            navigateToConnectorAdvisories(resource);
        }
    }

    private void navigateToConnectorAdvisories(ResourceType resource) {
        PageParameters parameters = new PageParameters();
        parameters.add(OnePageParameterEncoder.PARAMETER, resource.getOid());
        parameters.add(AbstractPageObjectDetails.PARAM_PANEL_ID, PANEL_RESOURCE_CONNECTOR_ADVISORIES);
        navigateToNext(PageResource.class, parameters);
    }

    private record ActionableWorkItem(String caseOid, Long workItemId) {
    }

    private List<IColumn<SelectableBean<ResourceType>, String>> initResourceColumns() {
        List<IColumn<SelectableBean<ResourceType>, String>> columns = new ArrayList<>();

        columns.add(new PropertyColumn<>(createStringResource("pageResources.connector"),
                SelectableBeanImpl.F_VALUE + ".connectorRef.objectable.name"));
        columns.add(new PropertyColumn<>(createStringResource("pageResources.version"),
                SelectableBeanImpl.F_VALUE + ".connectorRef.objectable.connectorVersion"));

        columns.add(new IconColumn<>(new StringResourceModel(
                "pageResources.connectorAdvisory", this).setDefaultValue("Connector advisory")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected DisplayType getIconDisplayType(IModel<SelectableBean<ResourceType>> rowModel) {
                SelectableBean<ResourceType> row = rowModel.getObject();
                ConnectorAdvisorySeverityType severity = getHighestActiveConnectorAdvisorySeverity(
                        row != null ? row.getValue() : null);
                if (severity == null) {
                    return null;
                }
                return GuiDisplayTypeUtil.createDisplayType(
                        getConnectorAdvisoryIconCssClass(severity), "", LocalizationUtil.translateEnum(severity));
            }
        });

        IModel<PrismContainerDefinition<ResourceType>> def =
                () -> PrismContext.get().getSchemaRegistry().findObjectDefinitionByCompileTimeClass(ResourceType.class);
        columns.add(new LifecycleStateBadgeColumn<>(def, PageResources.this));

        return columns;
    }

    private ConnectorAdvisorySeverityType getHighestActiveConnectorAdvisorySeverity(ResourceType resource) {
        ConnectorAdvisorySeverityType highest = null;
        if (resource == null) {
            return null;
        }
        for (var advisory : resource.getConnectorAdvisory()) {
            if (Boolean.TRUE.equals(advisory.isIgnored())) {
                continue;
            }
            ConnectorAdvisorySeverityType severity = advisory.getSeverity();
            if (severity == ConnectorAdvisorySeverityType.HIGH) {
                return severity;
            } else if (severity == ConnectorAdvisorySeverityType.MEDIUM) {
                highest = severity;
            } else if (severity == ConnectorAdvisorySeverityType.LOW && highest == null) {
                highest = severity;
            }
        }
        return highest;
    }

    private HighestConnectorAdvisorySeveritySearchItem createConnectorAdvisorySeveritySearchItem() {
        List<DisplayableValue<ConnectorAdvisorySeverityType>> values = List.of(
                new SearchValue<>(ConnectorAdvisorySeverityType.HIGH,
                        createStringResource("PageResources.search.connectorAdvisorySeverity.high").getString()),
                new SearchValue<>(ConnectorAdvisorySeverityType.MEDIUM,
                        createStringResource("PageResources.search.connectorAdvisorySeverity.medium").getString()),
                new SearchValue<>(ConnectorAdvisorySeverityType.LOW,
                        createStringResource("PageResources.search.connectorAdvisorySeverity.low").getString()));
        HighestConnectorAdvisorySeveritySearchItem item =
                new HighestConnectorAdvisorySeveritySearchItem(values);
        item.setName(createStringResource("PageResources.search.highestConnectorAdvisorySeverity"));
        item.setVisible(false);
        item.setCanConfigure(true);
        return item;
    }

    private static class HighestConnectorAdvisorySeveritySearchItem
            extends ChoicesSearchItemWrapper<ConnectorAdvisorySeverityType> {

        @Serial private static final long serialVersionUID = 1L;

        private HighestConnectorAdvisorySeveritySearchItem(
                List<DisplayableValue<ConnectorAdvisorySeverityType>> availableValues) {
            super(CONNECTOR_ADVISORY_SEVERITY_PATH, availableValues);
        }

        @Override
        public ObjectFilter createFilter(Class type, PageBase pageBase, VariablesMap variables) {
            ConnectorAdvisorySeverityType severity = getValue().getValue();
            if (severity == null) {
                return null;
            }

            ObjectFilter selectedSeverity = createActiveAdvisorySeverityFilter(type, severity);
            var queryFactory = PrismContext.get().queryFactory();
            return switch (severity) {
                case HIGH -> selectedSeverity;
                case MEDIUM -> queryFactory.createAnd(
                        selectedSeverity,
                        queryFactory.createNot(
                                createActiveAdvisorySeverityFilter(type, ConnectorAdvisorySeverityType.HIGH)));
                case LOW -> queryFactory.createAnd(
                        selectedSeverity,
                        queryFactory.createNot(
                                createActiveAdvisorySeverityFilter(type, ConnectorAdvisorySeverityType.MEDIUM)),
                        queryFactory.createNot(
                                createActiveAdvisorySeverityFilter(type, ConnectorAdvisorySeverityType.HIGH)));
            };
        }

        private ObjectFilter createActiveAdvisorySeverityFilter(
                Class type, ConnectorAdvisorySeverityType severity) {
            return PrismContext.get().queryFor(type)
                    .exists(ResourceType.F_CONNECTOR_ADVISORY)
                    .block()
                    .item(ResourceConnectorAdvisoryType.F_IGNORED).eq(false)
                    .and()
                    .item(ResourceConnectorAdvisoryType.F_SEVERITY).eq(severity)
                    .endBlock()
                    .buildFilter();
        }
    }

    private String getConnectorAdvisoryIconCssClass(ConnectorAdvisorySeverityType severity) {
        if (severity == ConnectorAdvisorySeverityType.HIGH) {
            return "fa fa-exclamation-triangle text-danger";
        } else if (severity == ConnectorAdvisorySeverityType.MEDIUM) {
            return "fa fa-exclamation-triangle text-warning";
        } else {
            return "fa fa-exclamation-triangle text-info";
        }
    }

    private List<ResourceType> isAnyResourceSelected(ResourceType single) {
        return single != null
                ? Collections.singletonList(single)
                : getResourceTable().getSelectedRealObjects();

    }

    private void refreshSchemaPerformed(ResourceType resource, AjaxRequestTarget target) {
        ConfirmationPanel dialog = new ConfirmationPanel(((PageBase) getPage()).getMainPopupBodyId(),
                createStringResource("pageResources.message.refreshResourceSchemaConfirm")) {
            @Override
            public void yesPerformed(AjaxRequestTarget target) {
                ProvisioningObjectsUtil.refreshResourceSchema(resource.asPrismObject(),
                        OPERATION_REFRESH_SCHEMA, target, PageResources.this);
            }
        };
        ((PageBase) getPage()).showMainPopup(dialog, target);
    }

    private void deleteResourcePerformed(AjaxRequestTarget target, ResourceType single) {
        List<ResourceType> selected = isAnyResourceSelected(single);
        if (selected.size() < 1) {
            warn(createStringResource("pageResources.message.noResourceSelected").getString());
            target.add(getFeedbackPanel());
            return;
        }

        singleDelete = single;

        if (selected.isEmpty()) {
            return;
        }

        ConfirmationPanel dialog = new DeleteConfirmationPanel(((PageBase) getPage()).getMainPopupBodyId(),
                createDeleteConfirmString("pageResources.message.deleteResourceConfirm",
                        "pageResources.message.deleteResourcesConfirm")) {
            @Override
            public void yesPerformed(AjaxRequestTarget target) {
                deleteResourceConfirmedPerformed(target);
            }
        };
        ((PageBase) getPage()).showMainPopup(dialog, target);
    }

    private MainObjectListPanel<ResourceType> getResourceTable() {
        return (MainObjectListPanel<ResourceType>) get(createComponentPath(ID_MAIN_FORM, ID_TABLE));
    }

    /**
     * @param oneDeleteKey message if deleting one item
     * @param moreDeleteKey message if deleting more items
     */
    private IModel<String> createDeleteConfirmString(
            final String oneDeleteKey, final String moreDeleteKey) {
        return new IModel<String>() {

            @Override
            public String getObject() {
                List<ResourceType> selected = new ArrayList<>();
                if (singleDelete != null) {
                    selected.add(singleDelete);
                } else {
                    selected = getResourceTable().getSelectedRealObjects();
                }

                if (selected.size() == 1) {
                    String name = WebComponentUtil.getName(selected.get(0));
                    return createStringResource(oneDeleteKey, name).getString();
                }
                return createStringResource(moreDeleteKey, selected.size()).getString();
            }
        };
    }

    private void deleteResourceConfirmedPerformed(AjaxRequestTarget target) {
        List<ResourceType> selected = new ArrayList<>();

        if (singleDelete != null) {
            selected.add(singleDelete);
        } else {
            selected = getResourceTable().getSelectedRealObjects();
        }

        OperationResult result = new OperationResult(OPERATION_DELETE_RESOURCES);
        for (ResourceType resource : selected) {
            try {
                Task task = createSimpleTask(OPERATION_DELETE_RESOURCES);

                ObjectDelta<ResourceType> delta = getPrismContext().deltaFactory().object().createDeleteDelta(ResourceType.class,
                        resource.getOid());
                getModelService().executeChanges(MiscUtil.createCollection(delta), null, task,
                        result);
            } catch (Exception ex) {
                result.recordPartialError(createStringResource(
                        "PageResources.message.deleteResourceConfirmedPerformed.partialError").getString(), ex);
                LoggingUtils.logUnexpectedException(LOGGER, "Couldn't delete resource", ex);
            }
        }

        result.recomputeStatus();
        if (result.isSuccess()) {
            result.recordStatus(OperationResultStatus.SUCCESS, createStringResource(
                    "PageResources.message.deleteResourceConfirmedPerformed.success").getString());
        }

        getResourceTable().clearCache();

        showResult(result);
        target.add(getFeedbackPanel(), getResourceTable());
    }

    private void testResourcePerformed(AjaxRequestTarget target, ResourceType resourceType) {

        OperationResult result = new OperationResult(OPERATION_TEST_RESOURCE);

        if (StringUtils.isEmpty(resourceType.getOid())) {
            result.recordFatalError(createStringResource(
                    "PageResources.message.testResourcePerformed.partialError").getString());
        }

        Task task = createSimpleTask(OPERATION_TEST_RESOURCE);
        try {
            getModelService().testResource(resourceType.getOid(), task, result);
            // todo de-duplicate code (see the same operation in PageResource)
            // this provides some additional tests, namely a test for schema
            // handling section
            getModelService().getObject(ResourceType.class, resourceType.getOid(), null, task, result);
        } catch (Exception ex) {
            result.recordFatalError(createStringResource(
                    "PageResources.message.testResourcePerformed.fatalError").getString(), ex);
        }

        result.close();

        showResult(result);
        target.add(getFeedbackPanel());
        target.add(getResourceTable());
    }

    private void deleteResourceSyncTokenPerformed(AjaxRequestTarget target, ResourceType resourceType) {
        WebComponentUtil.deleteSyncTokenPerformed(target, resourceType, PageResources.this);
    }

    private void editAsXmlPerformed(ResourceType resourceType) {
        PageParameters parameters = new PageParameters();
        parameters.add(PageDebugView.PARAM_OBJECT_ID, resourceType.getOid());
        parameters.add(PageDebugView.PARAM_OBJECT_TYPE, ResourceType.class.getSimpleName());
        navigateToNext(PageDebugView.class, parameters);
    }

    @Override
    protected List<String> pageParametersToBeRemoved() {
        return List.of(PageBase.PARAMETER_SEARCH_BY_NAME);
    }

}
