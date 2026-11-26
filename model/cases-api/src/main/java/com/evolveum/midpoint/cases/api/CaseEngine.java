/*
 * Copyright (C) 2010-2022 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.cases.api;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.exception.CommonException;

/**
 * Manages case lifecycle operations.
 */
public interface CaseEngine {

    /**
     * Closes the specified case with the given outcome.
     *
     * <p>This is a trusted internal operation. In particular, it does not perform the user-facing case cancellation
     * authorization check. The case is processed through the standard engine closing and finalization lifecycle.</p>
     */
    void closeCase(
            @NotNull String caseOid,
            @NotNull String outcome,
            @NotNull Task task,
            @NotNull OperationResult result)
            throws CommonException;
}
