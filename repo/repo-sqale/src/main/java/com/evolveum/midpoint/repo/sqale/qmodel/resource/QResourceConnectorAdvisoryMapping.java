/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.resource;

import static com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType.*;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.PrismConstants;
import com.evolveum.midpoint.repo.sqale.SqaleRepoContext;
import com.evolveum.midpoint.repo.sqale.qmodel.common.QContainerMapping;
import com.evolveum.midpoint.repo.sqlbase.JdbcSession;
import com.evolveum.midpoint.repo.sqlbase.mapping.TableRelationResolver;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;

/** Mapping between {@link QResourceConnectorAdvisory} and {@link ResourceConnectorAdvisoryType}. */
public class QResourceConnectorAdvisoryMapping extends QContainerMapping<ResourceConnectorAdvisoryType, QResourceConnectorAdvisory, MResourceConnectorAdvisory, MResource> {

    public static final String DEFAULT_ALIAS_NAME = "rca";

    private static QResourceConnectorAdvisoryMapping instance;

    public static QResourceConnectorAdvisoryMapping init(@NotNull SqaleRepoContext repositoryContext) {
        if (needsInitialization(instance, repositoryContext)) {
            instance = new QResourceConnectorAdvisoryMapping(repositoryContext);
        }
        return get();
    }

    public static QResourceConnectorAdvisoryMapping get() {
        return Objects.requireNonNull(instance);
    }

    private QResourceConnectorAdvisoryMapping(@NotNull SqaleRepoContext repositoryContext) {
        super(QResourceConnectorAdvisory.TABLE_NAME, DEFAULT_ALIAS_NAME,
                ResourceConnectorAdvisoryType.class, QResourceConnectorAdvisory.class, repositoryContext);

        addRelationResolver(PrismConstants.T_PARENT,
                TableRelationResolver.usingJoin(
                        QResourceMapping::get,
                        (q, p) -> q.ownerOid.eq(p.oid)));

        addItemMapping(F_KIND, enumMapper(q -> q.kind));
        addItemMapping(F_SEVERITY, enumMapper(q -> q.severity));
        addItemMapping(F_IGNORED, booleanMapper(q -> q.ignored));
    }

    @Override
    protected QResourceConnectorAdvisory newAliasInstance(String alias) {
        return new QResourceConnectorAdvisory(alias);
    }

    @Override
    public MResourceConnectorAdvisory newRowObject() {
        return new MResourceConnectorAdvisory();
    }

    @Override
    public MResourceConnectorAdvisory newRowObject(MResource ownerRow) {
        MResourceConnectorAdvisory row = newRowObject();
        row.ownerOid = ownerRow.oid;
        return row;
    }

    @Override
    public MResourceConnectorAdvisory insert(ResourceConnectorAdvisoryType advisory, MResource ownerRow, JdbcSession jdbcSession) throws SchemaException {
        MResourceConnectorAdvisory row = initRowObject(advisory, ownerRow);
        row.kind = advisory.getKind();
        row.severity = advisory.getSeverity();
        row.ignored = Boolean.TRUE.equals(advisory.isIgnored());

        insert(row, jdbcSession);
        return row;
    }
}
