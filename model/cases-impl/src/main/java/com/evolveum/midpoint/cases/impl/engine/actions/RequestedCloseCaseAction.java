/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.cases.impl.engine.actions;

import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.cases.api.request.CloseCaseRequest;
import com.evolveum.midpoint.cases.impl.engine.CaseEngineOperationImpl;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.cases.CaseState;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

/**
 * Processes a trusted request to close a case, without user cancellation authorization.
 */
class RequestedCloseCaseAction extends RequestedAction<CloseCaseRequest> {

    private static final Trace LOGGER = TraceManager.getTrace(RequestedCloseCaseAction.class);

    public RequestedCloseCaseAction(CaseEngineOperationImpl operation, CloseCaseRequest request) {
        super(operation, request, LOGGER);
    }

    @Override
    public @Nullable Action executeInternal(OperationResult result) {
        CaseState state = CaseState.of(operation.getCurrentCase());
        if (state.isClosed()) {
            LOGGER.debug("Case {} is already closed, skipping the close request", operation.getCurrentCase());
            return null;
        }
        if (state.isClosing()) {
            LOGGER.debug("Case {} is already closing, proceeding with finalization", operation.getCurrentCase());
            return null;
        }
        return new CloseCaseAction(operation, request.getOutcome());
    }
}
