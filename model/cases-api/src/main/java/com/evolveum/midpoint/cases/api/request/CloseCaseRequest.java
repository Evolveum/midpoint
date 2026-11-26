/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.cases.api.request;

import org.jetbrains.annotations.NotNull;

/**
 * Trusted internal request to close the specified case with a required outcome.
 */
public class CloseCaseRequest extends Request {

    @NotNull private final String outcome;

    public CloseCaseRequest(@NotNull String caseOid, @NotNull String outcome) {
        super(caseOid, null);
        this.outcome = outcome;
    }

    public @NotNull String getOutcome() {
        return outcome;
    }

    @Override
    public String toString() {
        return "CloseCaseRequest{" +
                "caseOid='" + caseOid + '\'' +
                ", outcome='" + outcome + '\'' +
                '}';
    }
}
