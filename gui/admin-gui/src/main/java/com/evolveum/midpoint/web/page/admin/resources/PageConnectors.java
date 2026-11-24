/*
 * Copyright (c) 2010-2017 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.web.page.admin.resources;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.extensions.markup.html.repeater.data.grid.ICellPopulator;
import org.apache.wicket.extensions.markup.html.repeater.data.table.AbstractColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.IColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.PropertyColumn;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.repeater.Item;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import com.evolveum.midpoint.authentication.api.authorization.AuthorizationAction;
import com.evolveum.midpoint.authentication.api.authorization.PageDescriptor;
import com.evolveum.midpoint.authentication.api.authorization.Url;
import com.evolveum.midpoint.gui.api.GuiStyleConstants;
import com.evolveum.midpoint.gui.api.component.MainObjectListPanel;
import com.evolveum.midpoint.gui.api.component.data.provider.ISelectableDataProvider;
import com.evolveum.midpoint.gui.api.component.wizard.WizardModel;
import com.evolveum.midpoint.gui.api.model.LoadableModel;
import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.api.util.WebModelServiceUtils;
import com.evolveum.midpoint.gui.impl.component.search.Search;
import com.evolveum.midpoint.gui.impl.component.search.SearchBuilder;
import com.evolveum.midpoint.gui.impl.page.admin.connector.development.PageConnectorDevelopment;
import com.evolveum.midpoint.gui.impl.page.admin.connector.development.component.wizard.scimrest.basic.ApplicationIdentificationConnectorStepPanel;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.schema.GetOperationOptions;
import com.evolveum.midpoint.schema.SelectorOptions;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.result.OperationResultStatus;
import com.evolveum.midpoint.security.api.AuthorizationConstants;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.MiscUtil;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.logging.LoggingUtils;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.web.component.AjaxIconButton;
import com.evolveum.midpoint.web.component.data.column.ColumnMenuAction;
import com.evolveum.midpoint.web.component.dialog.ConfirmationPanel;
import com.evolveum.midpoint.web.component.dialog.DeleteConfirmationPanel;
import com.evolveum.midpoint.web.component.form.MidpointForm;
import com.evolveum.midpoint.web.component.menu.cog.InlineMenuItem;
import com.evolveum.midpoint.web.component.menu.cog.InlineMenuItemAction;
import com.evolveum.midpoint.web.component.util.SelectableBean;
import com.evolveum.midpoint.web.component.util.VisibleBehaviour;
import com.evolveum.midpoint.web.page.admin.PageAdmin;
import com.evolveum.midpoint.web.session.UserProfileStorage;
import com.evolveum.midpoint.web.util.OnePageParameterEncoder;
import com.evolveum.midpoint.web.util.TaskOperationUtils;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeLocalConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.TaskType;

/**
 * TEMPORARY, UNFINISHED, just a placeholder
 */
@PageDescriptor(
        urls = {
                @Url(mountUrl = "/admin/connector")
        },
        action = {
        @AuthorizationAction(actionUri = AuthorizationConstants.AUTZ_UI_CONNECTORS_ALL_URL, label = "PageAdminResources.auth.connectorsAll.label", description = "PageAdminResources.auth.connectorsAll.description"),
        @AuthorizationAction(actionUri = AuthorizationConstants.AUTZ_UI_CONNECTORS_ALL_URL, label = "PageResources.auth.connectors.label", description = "PageResources.auth.connectors.description") })
public class PageConnectors extends PageAdmin {
    private static final long serialVersionUID = 1L;

    private static final Trace LOGGER = TraceManager.getTrace(PageConnectors.class);
    private static final String DOT_CLASS = PageConnectors.class.getName() + ".";

    private static final String OPERATION_DELETE_CONNECTORS = DOT_CLASS + "deleteConnectors";
    private static final String OPERATION_DEVELOP_CONNECTOR = DOT_CLASS + "developConnector";
    private static final String OPERATION_LOAD_NODES = DOT_CLASS + "loadNodes";
    private static final String OPERATION_LOAD_ADVISORY_REFRESH_TASK = DOT_CLASS + "loadAdvisoryRefreshTask";

    private static final String ID_MAIN_FORM = "mainForm";
    private static final String ID_TABLE = "table";
    private static final String ID_CHECK_NOW = "checkNow";

    private IModel<Search> searchModel;
    private IModel<NodeLoadResult> nodesModel;
    private IModel<TaskType> advisoryRefreshTaskModel;

    private record NodeLoadResult(List<NodeType> nodes, boolean successful) implements Serializable {
    }

    public PageConnectors() {
        this(true);
    }

    public PageConnectors(boolean clearSessionPaging) {
        this(clearSessionPaging, "");
    }

    public PageConnectors(String searchText) {
        this(true, searchText);
    }

    public PageConnectors(boolean clearSessionPaging, String searchText) {

        searchModel = new LoadableModel<>(false) {
            private static final long serialVersionUID = 1L;

            @Override
            protected Search load() {
                return new SearchBuilder(ConnectorType.class).modelServiceLocator(PageConnectors.this).build();
            }
        };
        nodesModel = new LoadableModel<>() {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected NodeLoadResult load() {
                OperationResult result = new OperationResult(OPERATION_LOAD_NODES);
                List<NodeType> nodes = WebModelServiceUtils.searchObjects(
                                NodeType.class, null, result, PageConnectors.this)
                        .stream()
                        .map(object -> object.asObjectable())
                        .toList();
                result.close();
                if (WebComponentUtil.showResultInPage(result)) {
                    showResult(result, false);
                }
                return new NodeLoadResult(nodes, !result.isError());
            }
        };
        advisoryRefreshTaskModel = new LoadableModel<>() {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected TaskType load() {
                Task operationTask = createSimpleTask(OPERATION_LOAD_ADVISORY_REFRESH_TASK);
                PrismObject<TaskType> taskObject = WebModelServiceUtils.loadObject(
                        TaskType.class, SystemObjectsType.TASK_CONNECTOR_ADVISORY_REFRESH.value(),
                        PageConnectors.this, operationTask, operationTask.getResult());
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

        Form mainForm = new MidpointForm(ID_MAIN_FORM);
        add(mainForm);

        AjaxIconButton checkNow = new AjaxIconButton(
                ID_CHECK_NOW, Model.of(GuiStyleConstants.CLASS_REFRESH), Model.of("Check now")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            public void onClick(AjaxRequestTarget target) {
                OperationResult result = TaskOperationUtils.runNowPerformed(
                        List.of(SystemObjectsType.TASK_CONNECTOR_ADVISORY_REFRESH.value()), PageConnectors.this);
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
            return task != null && WebComponentUtil.canRunNowTask(task, PageConnectors.this);
        }));
        mainForm.add(checkNow);

        MainObjectListPanel<ConnectorType> table = new MainObjectListPanel<>(ID_TABLE, ConnectorType.class) {
            @Override
            protected void objectDetailsPerformed(ConnectorType host) {
            }

            @Override
            protected UserProfileStorage.TableId getTableId() {
                return UserProfileStorage.TableId.PAGE_CONNECTORS;
            }

            @Override
            protected List<InlineMenuItem> createInlineMenu() {
                return createRowActions();
            }

            @Override
            protected List<IColumn<SelectableBean<ConnectorType>, String>> createDefaultColumns() {
                return PageConnectors.this.initColumns();
            }

            @Override
            protected boolean isCreateNewObjectVisible() {
                return false;
            }

            @Override
            protected boolean isObjectDetailsEnabled(IModel<SelectableBean<ConnectorType>> rowModel) {
                return false;
            }

            @Override
            protected ISelectableDataProvider<SelectableBean<ConnectorType>> createProvider() {
                return createSelectableBeanObjectDataProvider(null, null, getQueryOptions());
            }
        };
        table.setOutputMarkupId(true);
        mainForm.add(table);
    }

    private List<IColumn<SelectableBean<ConnectorType>, String>> initColumns() {
        List<IColumn<SelectableBean<ConnectorType>, String>> columns = new ArrayList<>();

        columns.add(new PropertyColumn(createStringResource("PageConnectors.column.displayName"), "value.displayName"));
        columns.add(
                new PropertyColumn(createStringResource("PageConnectors.column.connectorType"), "value.connectorType"));
        columns.add(new PropertyColumn(createStringResource("PageConnectors.column.connectorVersion"), "value.connectorVersion"));
        columns.add(new AbstractColumn<>(Model.of("Cluster availability")) {
            @Override
            public void populateItem(
                    Item<ICellPopulator<SelectableBean<ConnectorType>>> item,
                    String componentId,
                    IModel<SelectableBean<ConnectorType>> rowModel) {
                item.add(new Label(componentId, () -> getClusterAvailability(rowModel.getObject().getValue())));
            }
        });
        //columns.add(new PropertyColumn(createStringResource("PageConnectors.column.connectorBundle"), "value.connectorBundle"));

        return columns;
    }

    private String getClusterAvailability(ConnectorType connector) {
        if (connector.getConnectorHostRef() != null) {
            if (Boolean.TRUE.equals(connector.isAvailable())) {
                return "Available (remote connector)";
            } else if (Boolean.FALSE.equals(connector.isAvailable())) {
                return "Unavailable (remote connector)";
            } else {
                return "Unknown (remote connector)";
            }
        }

        NodeLoadResult nodeLoadResult = nodesModel.getObject();
        if (!nodeLoadResult.successful()) {
            return "Unknown (node information could not be loaded)";
        }

        List<NodeType> aliveNodes = nodeLoadResult.nodes().stream()
                .filter(getTaskManager()::isUpAndAlive)
                .toList();
        if (aliveNodes.isEmpty()) {
            return "Unknown (no UP and alive nodes)";
        }

        long availableNodes = aliveNodes.stream()
                .filter(node -> isConnectorPresent(node, connector.getOid()))
                .count();
        String aggregate;
        if (availableNodes == aliveNodes.size()) {
            aggregate = "Available on all nodes (" + availableNodes + "/" + aliveNodes.size() + ")";
        } else if (availableNodes > 0) {
            aggregate = "Available on some nodes (" + availableNodes + "/" + aliveNodes.size() + ")";
        } else {
            aggregate = "Unavailable on all nodes (0/" + aliveNodes.size() + ")";
        }
        String perNode = aliveNodes.stream()
                .map(node -> getNodeName(node) + ": "
                        + (isConnectorPresent(node, connector.getOid()) ? "present" : "absent"))
                .collect(Collectors.joining("; "));
        return aggregate + " — " + perNode;
    }

    private boolean isConnectorPresent(NodeType node, String connectorOid) {
        return node.getLocalConnector().stream()
                .map(NodeLocalConnectorType::getConnectorRef)
                .anyMatch(ref -> ref != null && Objects.equals(connectorOid, ref.getOid()));
    }

    private String getNodeName(NodeType node) {
        return StringUtils.defaultIfBlank(
                WebComponentUtil.getDisplayNameOrName(node.asPrismObject()),
                StringUtils.defaultIfBlank(node.getNodeIdentifier(), node.getOid()));
    }

    @Override
    protected void onDetach() {
        nodesModel.detach();
        advisoryRefreshTaskModel.detach();
        super.onDetach();
    }

    private List<InlineMenuItem> createRowActions() {
        List<InlineMenuItem> menuItems = new ArrayList<>();
        menuItems.add(new InlineMenuItem(createStringResource("PageBase.button.delete")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBean<ConnectorType>>() {
                    @Serial private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        deleteConnectorPerformed(target, getRowModel() != null ? getRowModel().getObject().getValue() : null);
                    }
                };
            }
        });

        var developMenu = new InlineMenuItem(createStringResource("PageConnectors.button.developConnector")) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            public InlineMenuItemAction initAction() {
                return new ColumnMenuAction<SelectableBean<ConnectorType>>() {
                    @Serial private static final long serialVersionUID = 1L;

                    @Override
                    public void onClick(AjaxRequestTarget target) {
                        developConnectorPerformed(target, getRowModel() != null ? getRowModel().getObject().getValue() : null);
                    }
                };
            }
        };
        developMenu.setVisibilityChecker((rowModel, isHeader) -> {
            if (isHeader || !getMidpointConfiguration().isConnectorDevelopmentToolsEnabled()) {
                return false;
            }
            var casted = (Model<SelectableBean<ConnectorType>>) rowModel;
            if (casted != null && casted.getObject() != null && casted.getObject().getValue() != null) {
                return getConnectorService().isManifestBasedConnector(casted.getObject().getValue());
            }
            return false;
        });
        menuItems.add(developMenu);
        return menuItems;
    }

    /**
     * Starts (or reuses) the connector development of the selected low-code (manifest-based)
     * connector - the connector's bundle is copied under a new minor version instead of a fresh
     * framework template being downloaded, so the original connector stays installed.
     */
    private void developConnectorPerformed(AjaxRequestTarget target, ConnectorType selectedConnector) {
        List<ConnectorType> selected = selectedConnector != null
                ? List.of(selectedConnector)
                : getObjectListPanel().getSelectedRealObjects();
        if (selected.isEmpty()) {
            warn(getString("PageConnectors.message.noConnectorSelected"));
            target.add(getFeedbackPanel());
            return;
        }
        if (selected.size() > 1) {
            warn(getString("PageConnectors.message.singleConnectorForDevelopment"));
            target.add(getFeedbackPanel());
            return;
        }

        var connector = selected.get(0);
        var task = createSimpleTask(OPERATION_DEVELOP_CONNECTOR);
        var result = task.getResult();
        try {
            if (!getConnectorService().isManifestBasedConnector(connector)) {
                error(getString("PageConnectors.message.developConnectorNotManifestBased"));
                target.add(getFeedbackPanel());
                return;
            }

            var development = getConnectorService().startFromExisting(connector, task, result);
            // the imported development already has its application details filled in, so the wizard
            // would otherwise skip straight to the documentation step - open it on the
            // application identification step instead, so the pre-filled values can be reviewed
            PageParameters parameters = new PageParameters();
            parameters.add(OnePageParameterEncoder.PARAMETER, development.getOid());
            parameters.add(WizardModel.PARAM_STEP, ApplicationIdentificationConnectorStepPanel.PANEL_TYPE);
            ((PageBase) getPage()).navigateToNext(PageConnectorDevelopment.class, parameters);
        } catch (CommonException e) {
            result.recordFatalError(getString("PageConnectors.message.developConnectorFailed"), e);
            showResult(result);
            target.add(getFeedbackPanel());
        }
    }

    private void deleteConnectorPerformed(AjaxRequestTarget target, ConnectorType selectedConnector) {
        List<ConnectorType> selected = selectedConnector != null
                ? List.of(selectedConnector)
                : getObjectListPanel().getSelectedRealObjects();
        if (selected.isEmpty()) {
            warn(getString("PageConnectors.message.noConnectorSelected"));
            target.add(getFeedbackPanel());
            return;
        }

        ConfirmationPanel dialog = new DeleteConfirmationPanel(((PageBase) getPage()).getMainPopupBodyId(),
                createDeleteConfirmString("PageConnectors.message.deleteConnectorConfirm",
                        "PageConnectors.message.deleteConnectorsConfirm", selected)) {
            private static final long serialVersionUID = 1L;

            @Override
            public void yesPerformed(AjaxRequestTarget target) {
                deleteConnectorConfirmedPerformed(target, selected);
            }
        };
        ((PageBase) getPage()).showMainPopup(dialog, target);

    }

    private MainObjectListPanel<ConnectorType> getObjectListPanel() {
        return (MainObjectListPanel<ConnectorType>) get(createComponentPath(ID_MAIN_FORM, ID_TABLE));
    }

    /**
     * @param oneDeleteKey
     *            message if deleting one item
     * @param moreDeleteKey
     *            message if deleting more items
     */
    private IModel<String> createDeleteConfirmString(final String oneDeleteKey, final String moreDeleteKey,
            final List<ConnectorType> selected) {
        return new IModel<String>() {
            private static final long serialVersionUID = 1L;
            @Override
            public String getObject() {
                String confirmation;
                switch (selected.size()) {
                    case 1:
                        ConnectorType first = selected.get(0);
                        String name = WebComponentUtil
                                .getName(first);
                        confirmation = createStringResource(oneDeleteKey, name).getString();
                        break;
                    default:
                        confirmation = createStringResource(moreDeleteKey, selected.size()).getString();
                        break;
                }
                String note = createStringResource("PageConnectors.message.deleteConnectorNote").getString();
                return confirmation + " " + note;
            }
        };
    }

    private void deleteConnectorConfirmedPerformed(AjaxRequestTarget target, List<ConnectorType> selected) {
        OperationResult result = new OperationResult(OPERATION_DELETE_CONNECTORS);
        for (ConnectorType selectable : selected) {
            try {
                Task task = createSimpleTask(OPERATION_DELETE_CONNECTORS);

                if (selectable != null) {
                    ObjectDelta<ConnectorType> delta = getPrismContext().deltaFactory().object().createDeleteDelta(ConnectorType.class,
                            selectable.getOid());
                    getModelService().executeChanges(MiscUtil.createCollection(delta), null, task,
                            result);
                }
            } catch (Exception ex) {
                result.recordPartialError(createStringResource("PageConnectors.message.deleteConnectorConfirmedPerformed.partialError").getString(), ex);
                LoggingUtils.logUnexpectedException(LOGGER, "Couldn't delete connector", ex);
            }
        }

        result.recomputeStatus();
        if (result.isSuccess()) {
            result.recordStatus(OperationResultStatus.SUCCESS, createStringResource("PageConnectors.message.deleteConnectorConfirmedPerformed.success").getString());
        }

        getObjectListPanel().clearCache();

        showResult(result);
        target.add(getFeedbackPanel(), getObjectListPanel());
    }

    private Collection<SelectorOptions<GetOperationOptions>> getQueryOptions(){
        return SelectorOptions.createCollection(GetOperationOptions.createNoFetch());
    }
}
