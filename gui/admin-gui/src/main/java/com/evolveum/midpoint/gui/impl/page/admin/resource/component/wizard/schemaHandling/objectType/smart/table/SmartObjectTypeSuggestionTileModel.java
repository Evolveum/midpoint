/*
 * Copyright (C) 2010-2024 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.gui.impl.page.admin.resource.component.wizard.schemaHandling.objectType.smart.table;

import com.evolveum.midpoint.gui.api.GuiStyleConstants;
import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismContainerValueWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismContainerWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismPropertyWrapper;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.api.util.WebModelServiceUtils;
import com.evolveum.midpoint.gui.impl.component.tile.TemplateTile;
import com.evolveum.midpoint.gui.impl.page.admin.resource.component.wizard.basic.ObjectClassWrapper;
import com.evolveum.midpoint.schema.util.SmartMetadataUtil;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.web.component.util.SelectableBean;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ArchetypeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectFocusSpecificationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectTypeDefinitionType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectTypeDelineationType;

import com.evolveum.prism.xml.ns._public.query_3.SearchFilterType;

import org.apache.cxf.common.util.StringUtils;
import org.apache.wicket.model.IModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.evolveum.midpoint.gui.api.util.LocalizationUtil.translate;

public class SmartObjectTypeSuggestionTileModel<T extends PrismContainerValueWrapper<ResourceObjectTypeDefinitionType>> extends TemplateTile<T> {

    private String icon;
    private String name;
    private String description;
    private String kind;
    private String intent;
    private final String resourceOid;
    QName focusType;

    public SmartObjectTypeSuggestionTileModel(T valueWrapper, String resourceOid) {
        super(valueWrapper);

        setValue(valueWrapper);
        ResourceObjectTypeDefinitionType suggestion = valueWrapper.getRealValue();

        this.icon = GuiStyleConstants.CLASS_ICON_OUTLIER;
        this.description = suggestion.getDescription();
        this.kind = suggestion.getKind().value();
        this.intent = suggestion.getIntent();
        this.name = suggestion.getDisplayName();
        this.resourceOid = resourceOid;

        ResourceObjectFocusSpecificationType focus = suggestion.getFocus();
        this.focusType = focus != null && focus.getType() != null ? focus.getType() : null;
    }

    protected List<IModel<String>> buildChipsData(PageBase pageBase) {
        var wrapper = getValue();
        if (wrapper == null || wrapper.getRealValue() == null) {
            return Collections.emptyList();
        }

        ResourceObjectTypeDefinitionType value = wrapper.getRealValue();
        String unknownText = translate("SmartObjectTypeSuggestionTileModel.unknown");

        var chips = new ArrayList<IModel<String>>();

        addChip(pageBase, chips, Keys.KIND,
                value.getKind() != null ? value.getKind().value() : unknownText);

        addChip(pageBase, chips, Keys.INTENT,
                value.getIntent() != null ? value.getIntent() : unknownText);

        ResourceObjectTypeDelineationType del = value.getDelineation();
        addChip(pageBase, chips, SmartObjectTypeSuggestionTileModel.Keys.OBJECT_CLASS,
                del != null && del.getObjectClass() != null ? del.getObjectClass().getLocalPart() : unknownText);

        addChip(pageBase, chips, SmartObjectTypeSuggestionTileModel.Keys.FOCUS_TYPE,
                focusType != null && focusType.getLocalPart() != null ? focusType.getLocalPart() : unknownText);

        var focus = value.getFocus();
        var archetype = focus != null ? focus.getArchetypeRef() : null;
        if (archetype != null) {
            addChip(pageBase, chips, Keys.ARCHETYPE, resolveArchetypeName(pageBase, archetype));
        }

        return Collections.unmodifiableList(chips);
    }
    private static String resolveArchetypeName(PageBase pageBase, ObjectReferenceType ref) {
        String oid = ref.getOid();
        if (oid != null && !oid.isBlank()) {
            var task = pageBase.createSimpleTask(SmartObjectTypeSuggestionTileModel.class.getName() + ".resolveArchetypeName");
            var archetype = WebModelServiceUtils.loadObject(ArchetypeType.class, oid, pageBase, task, task.getResult());
            String name = WebComponentUtil.getDisplayNameOrName(archetype);
            if (name != null && !name.isBlank() && !name.equals(oid)) {
                return name;
            }
        }

        String targetName = ref.getTargetName() != null
                ? WebComponentUtil.getTranslatedPolyString(ref.getTargetName())
                : null;
        return targetName != null && !targetName.equals(oid) ? targetName : null;
    }

    private static void addChip(
            PageBase pageBase,
            List<IModel<String>> chips,
            String key,
            String value) {
        if (value != null && !value.isBlank()) {
            chips.add(pageBase.createStringResource(key, value));
        }
    }

    private static final class Keys {
        static final String KIND = "SmartSuggestObjectTypeTileModel.kind";
        static final String INTENT = "SmartSuggestObjectTypeTileModel.intent";
        static final String OBJECT_CLASS = "SmartSuggestObjectTypeTileModel.delineationClass";
        static final String FOCUS_TYPE = "SmartSuggestObjectTypeTileModel.focusType";
        static final String ARCHETYPE = "SmartSuggestObjectTypeTileModel.archetype";

        private Keys() {
        }
    }

    private String extractName(@NotNull SelectableBean<ObjectClassWrapper> wrapper) {
        String rawName = wrapper.getValue().getObjectClassNameAsString();
        return StringUtils.capitalize(rawName);
    }

    @Override
    public String getIcon() {
        return icon;
    }

    @Override
    public void setIcon(String icon) {
        this.icon = icon;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getIntent() {
        return intent;
    }

    public void setIntent(String intent) {
        this.intent = intent;
    }

    public ResourceObjectTypeDefinitionType getObjectTypeSuggestion() {
        return getValue().getRealValue();
    }

    public PrismPropertyWrapper<SearchFilterType> getFilterPropertyValueWrapper() {
        try {
            PrismContainerValueWrapper<ResourceObjectTypeDelineationType> containerValue =
                    getValue().findContainerValue(ResourceObjectTypeDefinitionType.F_DELINEATION);
            if (containerValue == null) {
                return null;
            }

            return containerValue.findItem(ResourceObjectTypeDelineationType.F_FILTER);
        } catch (SchemaException e) {
            throw new RuntimeException(e);
        }
    }

    public PrismPropertyWrapper<SearchFilterType> getBaseContexFilterPropertyValueWrapper() {
        try {
            PrismContainerWrapper<ResourceObjectReferenceType> containerWrapper = findBaseContextWrapper();
            if (containerWrapper == null) {return null;}
            return containerWrapper.findProperty(ResourceObjectReferenceType.F_FILTER);
        } catch (SchemaException e) {
            throw new RuntimeException(e);
        }
    }

    public PrismPropertyWrapper<QName> getBaseContexObjectClassPropertyValueWrapper() {
        try {
            PrismContainerWrapper<ResourceObjectReferenceType> containerWrapper = findBaseContextWrapper();
            if (containerWrapper == null) {return null;}
            return containerWrapper.findProperty(ResourceObjectReferenceType.F_OBJECT_CLASS);
        } catch (SchemaException e) {
            throw new RuntimeException(e);
        }
    }

    private @Nullable PrismContainerWrapper<ResourceObjectReferenceType> findBaseContextWrapper() throws SchemaException {
        PrismContainerValueWrapper<ResourceObjectTypeDelineationType> containerValue =
                getValue().findContainerValue(ResourceObjectTypeDefinitionType.F_DELINEATION);
        if (containerValue == null) {
            return null;
        }

        PrismContainerWrapper<ResourceObjectReferenceType> containerWrapper =
                containerValue.findItem(ResourceObjectTypeDelineationType.F_BASE_CONTEXT);
        if (containerWrapper == null) {
            return null;
        }
        return containerWrapper;
    }

    protected boolean hasFilterErrors() {
        return getFilterPropertyValueWrapper().getValues().stream()
                .anyMatch(v -> SmartMetadataUtil.isMarkedAsInvalid(v.getNewValue()))
                || getBaseContexFilterPropertyValueWrapper().getValues().stream()
                .anyMatch(v -> SmartMetadataUtil.isMarkedAsInvalid(v.getNewValue()));
    }

    protected String getResourceOid() {
        return resourceOid;
    }

    protected QName getObjectClass() {
        ResourceObjectTypeDefinitionType suggestion = getValue().getRealValue();
        if (suggestion == null || suggestion.getDelineation() == null) {
            return null;
        }
        return suggestion.getDelineation().getObjectClass();
    }

    public boolean baseContexFilterExists() {
        var resourceDef = getValue().getRealValue();
        if (resourceDef == null || resourceDef.getDelineation() == null) {
            return false;
        }
        ResourceObjectReferenceType baseContext = resourceDef.getDelineation().getBaseContext();
        return baseContext != null && baseContext.getFilter() != null;
    }

    public boolean filterExists() {
        var resourceDef = getValue().getRealValue();
        if (resourceDef == null || resourceDef.getDelineation() == null) {
            return false;
        }
        List<SearchFilterType> filter = resourceDef.getDelineation().getFilter();
        //TODO there should be issue (check why in some case we get null filter[0])
        return filter != null && !filter.isEmpty() && filter.get(0) != null;
    }

    public boolean isAnyFilterExists() {
        return filterExists() || baseContexFilterExists();
    }
}
