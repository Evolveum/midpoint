/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.model.api;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;

/**
 * Service for executing actions.
 *
 * See https://docs.evolveum.com/midpoint/devel/design/actions-4.12/.
 */
public interface ActionService {

    String CLASS_NAME_WITH_DOT = ActionService.class.getName() + ".";
    String GET_SERVER_INFORMATION = CLASS_NAME_WITH_DOT + "getServerInformation";

    /**
     * Provides identification of the server (version, cluster nodes, deployment, subscription, repository
     * implementation) and of the logged-in user in a single call.
     *
     * No specific authorization is needed to call this method. Instead, each section of the returned information tells
     * whether it is available to the caller. See {@link ServerInformation} for the authorizations needed.
     *
     * A failure to obtain a section does not throw an exception. It is recorded in the operation result.
     */
    @NotNull ServerInformation getServerInformation(@NotNull Task task, @NotNull OperationResult parentResult);
}
