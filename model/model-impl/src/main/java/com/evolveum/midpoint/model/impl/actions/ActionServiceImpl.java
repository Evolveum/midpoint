/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.model.impl.actions;

import com.evolveum.midpoint.model.api.ActionService;
import com.evolveum.midpoint.model.api.ServerInformation;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;

import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ActionServiceImpl implements ActionService {

    @Autowired private ServerInformationProvider serverInformationProvider;

    @Override
    public @NotNull ServerInformation getServerInformation(@NotNull Task task, @NotNull OperationResult parentResult) {
        OperationResult result = parentResult.createSubresult(GET_SERVER_INFORMATION);
        try {
            return serverInformationProvider.getServerInformation(task, result);
        } catch (Throwable t) {
            result.recordException(t);
            throw t;
        } finally {
            result.close();
        }
    }
}
