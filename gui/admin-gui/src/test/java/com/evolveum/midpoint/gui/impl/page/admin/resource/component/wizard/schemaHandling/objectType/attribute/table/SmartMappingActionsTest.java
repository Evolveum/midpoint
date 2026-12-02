/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.gui.impl.page.admin.resource.component.wizard.schemaHandling.objectType.attribute.table;

import static org.assertj.core.api.Assertions.assertThat;

import org.testng.annotations.Test;

import com.evolveum.midpoint.gui.api.util.MappingDirection;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.web.AbstractGuiUnitTest;
import com.evolveum.midpoint.xml.ns._public.common.common_3.InlineOutboundMappingsDefinitionType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.MappingType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.OutboundMappingType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;

/**
 * The outbound mapping of a resource is a plain {@link MappingType}.
 * The simulation task needs it in the {@link OutboundMappingType} form.
 */
public class SmartMappingActionsTest extends AbstractGuiUnitTest {

    private static final ItemPathType REF = new ItemPathType(ItemPath.create("employeeNumber"));

    @Test
    public void plainOutboundMapping_createInlineMappingDefinition_mappingIsInOutboundOfTheDefinition() {
        given("Outbound mapping of a resource, which is a plain MappingType.");
        MappingType mapping = new MappingType().name("manual outbound");

        when("The inline mapping definition for the simulation task is created.");
        var definition = (InlineOutboundMappingsDefinitionType) SmartMappingActions.createInlineMappingDefinition(
                MappingDirection.OUTBOUND, mapping, REF);

        then("The mapping is in the outbound part of the definition.");
        assertThat(definition.getRef()).isEqualTo(REF);
        assertThat(definition.getOutbound()).hasSize(1);
        assertThat(definition.getOutbound().get(0).getName()).isEqualTo("manual outbound");
    }

    @Test
    public void outboundMappingType_createInlineMappingDefinition_mappingIsInOutboundOfTheDefinition() {
        given("Outbound mapping, which is already the OutboundMappingType.");
        MappingType mapping = new OutboundMappingType().name("suggested outbound");

        when("The inline mapping definition for the simulation task is created.");
        var definition = (InlineOutboundMappingsDefinitionType) SmartMappingActions.createInlineMappingDefinition(
                MappingDirection.OUTBOUND, mapping, REF);

        then("The mapping is in the outbound part of the definition.");
        assertThat(definition.getOutbound()).hasSize(1);
        assertThat(definition.getOutbound().get(0).getName()).isEqualTo("suggested outbound");
    }
}
