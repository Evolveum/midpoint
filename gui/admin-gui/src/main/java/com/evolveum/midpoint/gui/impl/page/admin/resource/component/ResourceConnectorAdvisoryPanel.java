/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.page.admin.resource.component;

import java.io.Serial;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.Component;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.extensions.markup.html.repeater.data.grid.ICellPopulator;
import org.apache.wicket.extensions.markup.html.repeater.data.table.AbstractColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.IColumn;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.repeater.Item;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.model.StringResourceModel;

import com.evolveum.midpoint.gui.api.component.Badge;
import com.evolveum.midpoint.gui.api.component.BadgePanel;
import com.evolveum.midpoint.gui.api.util.LocalizationUtil;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.impl.component.data.provider.ListDataProvider;
import com.evolveum.midpoint.gui.impl.page.admin.AbstractObjectMainPanel;
import com.evolveum.midpoint.gui.impl.page.admin.resource.ResourceDetailsModel;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.web.application.PanelDisplay;
import com.evolveum.midpoint.web.application.PanelInstance;
import com.evolveum.midpoint.web.application.PanelType;
import com.evolveum.midpoint.web.component.data.BoxedTablePanel;
import com.evolveum.midpoint.web.component.data.column.ObjectReferenceColumnPanel;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryProposalType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ContainerPanelConfigurationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.OperationTypeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

@PanelType(name = "resourceConnectorAdvisories")
@PanelInstance(
        identifier = "resourceConnectorAdvisories",
        applicableForType = ResourceType.class,
        applicableForOperation = OperationTypeType.MODIFY,
        display = @PanelDisplay(
                label = "ResourceConnectorAdvisoryPanel.label",
                icon = "fa fa-exclamation-triangle",
                order = 105))
public class ResourceConnectorAdvisoryPanel extends AbstractObjectMainPanel<ResourceType, ResourceDetailsModel> {

    @Serial private static final long serialVersionUID = 1L;

    private static final String ID_ADVISORIES_TABLE = "advisoriesTable";
    private static final String ID_ADVISORY_CELL = "advisoryCell";
    private static final String ID_SEVERITY_CELL = "severityCell";
    private static final String ID_CONNECTOR_CELL = "connectorCell";
    private static final String ID_REFERENCE_CELL = "referenceCell";

    public ResourceConnectorAdvisoryPanel(String id, ResourceDetailsModel model, ContainerPanelConfigurationType config) {
        super(id, model, config);
    }

    @Override
    protected void initLayout() {
        IModel<List<ResourceConnectorAdvisoryType>> advisoriesModel = () -> getObjectDetailsModels()
                .getObjectType()
                .getConnectorAdvisory()
                .stream()
                .filter(advisory -> !Boolean.TRUE.equals(advisory.isIgnored()))
                .toList();

        ListDataProvider<ResourceConnectorAdvisoryType> provider =
                new ListDataProvider<>(this, advisoriesModel);
        BoxedTablePanel<ResourceConnectorAdvisoryType> table = new BoxedTablePanel<>(
                ID_ADVISORIES_TABLE, provider, createColumns()) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected boolean hideFooterIfSinglePage() {
                return true;
            }

            @Override
            public boolean displayIsolatedNoValuePanel() {
                return provider.size() == 0;
            }

            @Override
            protected String getNoValuePanelAdditionalCssClass() {
                return "";
            }

            @Override
            protected StringResourceModel getNoValuePanelCustomSubTitleModel() {
                return new StringResourceModel(
                        "ResourceConnectorAdvisoryPanel.noActiveAdvisories", ResourceConnectorAdvisoryPanel.this)
                        .setDefaultValue("There are no active connector advisories.");
            }
        };
        add(table);
    }

    private List<IColumn<ResourceConnectorAdvisoryType, String>> createColumns() {
        List<IColumn<ResourceConnectorAdvisoryType, String>> columns = new ArrayList<>();

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.advisory", "Advisory")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                item.add(createAdvisoryCell(componentId, rowModel.getObject()));
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.severity", "Severity")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                ResourceConnectorAdvisoryType advisory = rowModel.getObject();
                Fragment fragment = new Fragment(componentId, ID_SEVERITY_CELL, ResourceConnectorAdvisoryPanel.this);
                fragment.add(new BadgePanel("severity", () -> new Badge(
                        getSeverityBadgeClass(advisory.getSeverity()),
                        createLocalizedEnumModel(
                                advisory.getSeverity(),
                                advisory.getSeverity() != null ? advisory.getSeverity().value() : null)
                                .getObject())));
                item.add(fragment);
            }

            @Override
            public String getCssClass() {
                return "text-nowrap align-middle";
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.currentConnector", "Current connector")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                ConnectorAdvisoryConnectorType current = rowModel.getObject().getCurrent();
                item.add(createConnectorCell(
                        componentId,
                        current != null ? current.getConnectorRef() : null,
                        current != null ? current.getVersion() : null));
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.proposedConnector", "Proposed connector")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                ConnectorAdvisoryProposalType proposed = rowModel.getObject().getProposed();
                item.add(createConnectorCell(
                        componentId,
                        proposed != null ? proposed.getConnectorRef() : null,
                        proposed != null ? proposed.getVersion() : null));
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.reference", "Reference")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                item.add(createReferenceCell(componentId, rowModel.getObject()));
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.case", "Case")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                item.add(createCaseCell(componentId, rowModel.getObject().getCaseRef()));
            }
        });

        columns.add(new AbstractColumn<>(createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.column.detected", "Detected")) {
            @Override
            public void populateItem(Item<ICellPopulator<ResourceConnectorAdvisoryType>> item,
                    String componentId, IModel<ResourceConnectorAdvisoryType> rowModel) {
                Label detected = new Label(componentId,
                        WebComponentUtil.formatDate(rowModel.getObject().getTimestamp()));
                detected.add(AttributeAppender.append("class", "text-body-secondary"));
                item.add(detected);
            }

            @Override
            public String getCssClass() {
                return "text-nowrap align-middle";
            }
        });

        return columns;
    }

    private Component createAdvisoryCell(String id, ResourceConnectorAdvisoryType advisory) {
        Fragment fragment = new Fragment(id, ID_ADVISORY_CELL, this);
        fragment.add(new Label("kind", createLocalizedEnumModel(
                advisory.getKind(), advisory.getKind() != null ? advisory.getKind().value() : null)));

        WebMarkupContainer messageContainer = new WebMarkupContainer("messageContainer");
        messageContainer.add(new Label("message", advisory.getMessage() != null
                ? LocalizationUtil.translateMessage(advisory.getMessage()) : null));
        messageContainer.setVisible(advisory.getMessage() != null);
        fragment.add(messageContainer);
        return fragment;
    }

    private Component createConnectorCell(String id, ObjectReferenceType connectorRef, String version) {
        Fragment fragment = new Fragment(id, ID_CONNECTOR_CELL, this);
        ObjectReferenceType displayRef = cloneReference(connectorRef);
        ObjectReferenceColumnPanel referencePanel = createReferencePanel("connector", displayRef, false);
        referencePanel.setVisible(displayRef != null);
        fragment.add(referencePanel);
        fragment.add(new Label("version", () -> getVersionToDisplay(displayRef, version)));
        fragment.add(new Label("notApplicable", "\u2014")
                .setVisible(displayRef == null && StringUtils.isBlank(version)));
        return fragment;
    }

    private Component createReferenceCell(String id, ResourceConnectorAdvisoryType advisory) {
        Fragment fragment = new Fragment(id, ID_REFERENCE_CELL, this);
        fragment.add(new Label("originLabel", createOriginLabelModel(advisory)));

        WebMarkupContainer holderContainer = new WebMarkupContainer("holderContainer");
        holderContainer.add(new Label("holderLabel", createStringResourceWithFallback(
                "ResourceConnectorAdvisoryPanel.reference.definedOn", "Defined on")));
        holderContainer.add(createReferencePanel(
                "holder", cloneReference(advisory.getHolderRef()), true));
        holderContainer.setVisible(advisory.getHolderRef() != null);
        fragment.add(holderContainer);

        ItemPath path = advisory.getPath() != null ? advisory.getPath().getItemPath() : null;
        fragment.add(new Label("path", path != null ? path.toString() : null));
        return fragment;
    }

    private Component createCaseCell(String id, ObjectReferenceType caseRef) {
        if (caseRef == null || StringUtils.isBlank(caseRef.getOid())) {
            return new Label(id, "\u2014");
        }
        return new ObjectReferenceColumnPanel(id, Model.of(caseRef));
    }

    private IModel<String> createStringResourceWithFallback(String key, String fallback) {
        return new StringResourceModel(key, this).setDefaultValue(fallback);
    }

    private IModel<String> createLocalizedEnumModel(Enum<?> value, String fallbackValue) {
        if (value == null) {
            return Model.of("");
        }
        return new StringResourceModel(LocalizationUtil.createKeyForEnum(value), this)
                .setDefaultValue(toDisplayName(fallbackValue));
    }

    private String toDisplayName(String value) {
        if (StringUtils.isBlank(value)) {
            return "";
        }
        return StringUtils.capitalize(
                StringUtils.join(StringUtils.splitByCharacterTypeCamelCase(value), ' ')
                        .toLowerCase(Locale.ROOT));
    }

    private String getSeverityBadgeClass(ConnectorAdvisorySeverityType severity) {
        if (severity == ConnectorAdvisorySeverityType.HIGH) {
            return Badge.State.DANGER.getCss();
        } else if (severity == ConnectorAdvisorySeverityType.MEDIUM) {
            return Badge.State.WARNING.getCss();
        } else if (severity == ConnectorAdvisorySeverityType.LOW) {
            return Badge.State.INFO.getCss();
        } else {
            return Badge.State.SECONDARY.getCss();
        }
    }

    private IModel<String> createOriginLabelModel(ResourceConnectorAdvisoryType advisory) {
        ItemPath path = advisory.getPath() != null ? advisory.getPath().getItemPath() : null;
        boolean inherited = advisory.getHolderRef() != null;
        if (path != null && path.equivalent(ResourceType.F_CONNECTOR_REF)) {
            return new StringResourceModel(
                    inherited
                            ? "ResourceConnectorAdvisoryPanel.origin.inheritedMain"
                            : "ResourceConnectorAdvisoryPanel.origin.main",
                    this)
                    .setDefaultValue(inherited ? "Inherited main connector" : "Main connector");
        }
        if (path != null && path.startsWithName(ResourceType.F_ADDITIONAL_CONNECTOR)) {
            Long id = path.size() > 1 ? ItemPath.toIdOrNull(path.getSegment(1)) : null;
            String fallback = inherited ? "Inherited additional connector" : "Additional connector";
            if (id != null) {
                fallback += " #" + id;
            }
            return new StringResourceModel(
                    inherited
                            ? "ResourceConnectorAdvisoryPanel.origin.inheritedAdditional"
                            : "ResourceConnectorAdvisoryPanel.origin.additional",
                    this)
                    .setDefaultValue(fallback)
                    .setParameters(id != null ? " #" + id : "");
        }
        return new StringResourceModel(
                inherited
                        ? "ResourceConnectorAdvisoryPanel.origin.inheritedOther"
                        : "ResourceConnectorAdvisoryPanel.origin.other",
                this)
                .setDefaultValue(inherited ? "Inherited connector reference" : "Connector reference");
    }

    private String getVersionToDisplay(ObjectReferenceType reference, String version) {
        if (StringUtils.isBlank(version)) {
            return null;
        }
        String connectorName = reference != null && reference.getObject() != null
                ? WebComponentUtil.getDisplayNameOrName(reference.getObject())
                : reference != null ? WebComponentUtil.getName(reference, true) : null;
        return StringUtils.contains(connectorName, version) ? null : version;
    }

    private ObjectReferenceType cloneReference(ObjectReferenceType reference) {
        return reference != null ? reference.clone() : null;
    }

    private ObjectReferenceColumnPanel createReferencePanel(
            String id, ObjectReferenceType reference, boolean linkEnabled) {
        return new ObjectReferenceColumnPanel(id, Model.of(reference)) {
            @Serial private static final long serialVersionUID = 1L;

            @Override
            protected boolean isLinkEnabled() {
                return linkEnabled && super.isLinkEnabled();
            }
        };
    }
}
