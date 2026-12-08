/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.resource;

import com.evolveum.midpoint.repo.sqale.qmodel.common.MContainer;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;

/** Querydsl "row bean" type related to {@link QResourceConnectorAdvisory}. */
public class MResourceConnectorAdvisory extends MContainer {

    public ConnectorAdvisoryKindType kind;
    public ConnectorAdvisorySeverityType severity;
    public Boolean ignored;
}
