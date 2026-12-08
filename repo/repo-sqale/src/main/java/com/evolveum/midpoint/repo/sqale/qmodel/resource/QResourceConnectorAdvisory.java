/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.resource;

import java.sql.Types;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.BooleanPath;
import com.querydsl.core.types.dsl.EnumPath;
import com.querydsl.sql.ColumnMetadata;

import com.evolveum.midpoint.repo.sqale.qmodel.common.QContainer;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;

/** Querydsl query type for {@value #TABLE_NAME} table. */
@SuppressWarnings("unused")
public class QResourceConnectorAdvisory extends QContainer<MResourceConnectorAdvisory, MResource> {

    private static final long serialVersionUID = 1L;

    public static final String TABLE_NAME = "m_resource_connector_advisory";

    public static final ColumnMetadata KIND = ColumnMetadata.named("kind").ofType(Types.OTHER).notNull();
    public static final ColumnMetadata SEVERITY = ColumnMetadata.named("severity").ofType(Types.OTHER);
    public static final ColumnMetadata IGNORED = ColumnMetadata.named("ignored").ofType(Types.BOOLEAN).notNull();

    public final EnumPath<ConnectorAdvisoryKindType> kind = createEnum("kind", ConnectorAdvisoryKindType.class, KIND);
    public final EnumPath<ConnectorAdvisorySeverityType> severity = createEnum("severity", ConnectorAdvisorySeverityType.class, SEVERITY);
    public final BooleanPath ignored = createBoolean("ignored", IGNORED);

    public QResourceConnectorAdvisory(String variable) {
        this(variable, DEFAULT_SCHEMA_NAME, TABLE_NAME);
    }

    public QResourceConnectorAdvisory(String variable, String schema, String table) {
        super(MResourceConnectorAdvisory.class, variable, schema, table);
    }

    @Override
    public BooleanExpression isOwnedBy(MResource ownerRow) {
        return ownerOid.eq(ownerRow.oid);
    }
}
