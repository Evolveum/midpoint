/*
 * Copyright (C) 2010-2025 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.smart.api;

import java.util.concurrent.CompletableFuture;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.smart.api.info.AiInfo;
import com.evolveum.midpoint.util.exception.SchemaException;

/**
 * Generic interface for a client that communicates with a remote service.
 * Can point to a real remote service or to a mock for testing purposes.
 */
public interface ServiceClient extends AutoCloseable {

    /** Invokes the specified method on the remote microservice (or on its substitution) with the given request. */
    default <REQ, RESP> RESP invoke(Method method, REQ request, Class<RESP> responseClass) throws SchemaException {
        return invoke(method, request, responseClass, ClientCallContext.empty());
    }

    /** Invokes the specified method with caller-side context. */
    <REQ, RESP> RESP invoke(Method method, REQ request, Class<RESP> responseClass, ClientCallContext callContext)
            throws SchemaException;

    /**
     * Asynchronously invokes the specified method on the remote microservice.
     * Returns a CompletableFuture that will complete with the response or exceptionally with SchemaException.
     */
    default <REQ, RESP> CompletableFuture<RESP> invokeAsync(Method method, REQ request, Class<RESP> responseClass) {
        return invokeAsync(method, request, responseClass, ClientCallContext.empty());
    }

    /** Asynchronously invokes the specified method with caller-side context. */
    <REQ, RESP> CompletableFuture<RESP> invokeAsync(
            Method method, REQ request, Class<RESP> responseClass, ClientCallContext callContext);

    /**
     * Returns AI provider and model info fetched from the remote service health endpoint.
     * Returns AI info with error status if the information is unavailable.
     */
    default @NotNull AiInfo getAiInfo() {
        return AiInfo.unavailable();
    }

    @Override
    void close();

    enum Method {
        SUGGEST_OBJECT_TYPES, SUGGEST_FOCUS_TYPE, SUGGEST_ARCHETYPE, MATCH_SCHEMA, SUGGEST_MAPPING, SUGGEST_CATEGORICAL_MAPPING;
    }
}
