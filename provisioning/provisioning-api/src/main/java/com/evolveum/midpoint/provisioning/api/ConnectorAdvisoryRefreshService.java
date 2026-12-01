/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.api;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.exception.CommonException;

/** Reconciles connector advisories and their cases for an individual resource. */
public interface ConnectorAdvisoryRefreshService {

    void refreshResource(
            @NotNull String resourceOid,
            @NotNull Task task,
            @NotNull OperationResult result) throws CommonException;
}
