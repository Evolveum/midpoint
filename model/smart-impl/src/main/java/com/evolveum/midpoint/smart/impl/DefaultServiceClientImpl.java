/*
 * Copyright (C) 2010-2025 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.smart.impl;

import java.util.Date;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.cxf.jaxrs.client.WebClient;
import org.apache.cxf.transports.http.configuration.HTTPClientPolicy;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.VisibleForTesting;

import com.evolveum.midpoint.common.configuration.api.MidpointConfiguration;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.smart.api.ClientCallContext;
import com.evolveum.midpoint.smart.api.ServiceClient;
import com.evolveum.midpoint.smart.api.info.AiInfo;
import com.evolveum.midpoint.smart.api.info.HealthStatus;
import com.evolveum.midpoint.util.MiscUtil;
import com.evolveum.midpoint.util.exception.ConfigurationException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SmartIntegrationConfigurationType;

/**
 * A client for the remote Smart integration service (the real one, accessible via HTTP).
 */
public class DefaultServiceClientImpl implements ServiceClient {

    private static final Trace LOGGER = TraceManager.getTrace(DefaultServiceClientImpl.class);

    /** @see #getPath(Method) */
    private static final String URL_PREFIX = "/api/v1/";
    private static final String API_KEY_HEADER = "X-Gravitee-Api-Key";
    private static final String METHOD_SUGGEST_OBJECT_TYPES = "objectType/suggestObjectType"; // TODO This should be plural!
    private static final String METHOD_SUGGEST_FOCUS_TYPE = "focusType/suggestFocusType";
    private static final String METHOD_SUGGEST_ARCHETYPE = "archetype/suggestArchetype";
    private static final String METHOD_MATCH_SCHEMA = "matching/matchSchema";
    private static final String METHOD_SUGGEST_MAPPING = "mapping/suggestMapping";
    private static final String METHOD_SUGGEST_CATEGORICAL_MAPPING = "mapping/suggestCategoricalMapping";

    /** The client used to access the remote service. */
    private final WebClient webClient;

    /** API key sent with every request; null if not configured. */
    @Nullable private final String apiKey;

    /** Thread pool for async invocations. */
    private final ExecutorService executorService;

    /** Timeout for receiving answer from the Python service. Later it will be configurable. */
    private static final long DEFAULT_RECEIVE_TIMEOUT = 120_000;
    /** Default thread pool size for parallel AI service calls. */
    private static final int DEFAULT_THREAD_POOL_SIZE = 20;

    DefaultServiceClientImpl(@Nullable SmartIntegrationConfigurationType configurationBean, @Nullable String apiKey) throws ConfigurationException {
        webClient = WebClient.create(getServiceUrl(configurationBean), true);
        this.apiKey = apiKey;

        var conduit = WebClient.getConfig(webClient).getHttpConduit();
        var policy = new HTTPClientPolicy();
        policy.setReceiveTimeout(getReceiveTimeout(configurationBean));
        conduit.setClient(policy);

        this.executorService = Executors.newFixedThreadPool(
                DEFAULT_THREAD_POOL_SIZE,
                r -> {
                    Thread t = new Thread(r);
                    t.setName("smart-service-client-" + t.getId());
                    t.setDaemon(true);
                    return t;
                });
    }

    private static long getReceiveTimeout(@Nullable SmartIntegrationConfigurationType configurationBean) {
        if (configurationBean == null || configurationBean.getServiceResponseTimeout() == null) {
            return DEFAULT_RECEIVE_TIMEOUT;
        }

        return configurationBean.getServiceResponseTimeout().getTimeInMillis(new Date());
    }

    private static String getServiceUrl(@Nullable SmartIntegrationConfigurationType configurationBean)
            throws ConfigurationException {
        var urlOverride = getServiceUrlOverride();
        if (urlOverride != null) {
            return urlOverride;
        }
        return MiscUtil.configNonNull(
                configurationBean != null ? configurationBean.getServiceUrl() : null,
                "Smart integration service URL is not configured. "
                        + "Please set it in the configuration or via system property "
                        + MidpointConfiguration.SMART_INTEGRATION_SERVICE_URL_OVERRIDE);
    }

    private static String getServiceUrlOverride() {
        return System.getProperty(MidpointConfiguration.SMART_INTEGRATION_SERVICE_URL_OVERRIDE);
    }

    @VisibleForTesting
    public static boolean hasServiceUrlOverride() {
        return getServiceUrlOverride() != null;
    }

    /** Resets the client state (including headers) and re-applies headers common to all requests. */
    private void resetWebClient() {
        webClient.reset();
        if (apiKey != null) {
            webClient.header(API_KEY_HEADER, apiKey);
        }
    }

    @Override
    public @NotNull AiInfo getAiInfo() {
        resetWebClient();
        webClient.accept(MediaType.APPLICATION_JSON);
        webClient.path("/health");
        LOGGER.trace("Calling health endpoint: /health");
        try (var response = webClient.get()) {
            var statusType = response.getStatusInfo();
            var responseText = response.readEntity(String.class);
            if (statusType.getFamily() != Response.Status.Family.SUCCESSFUL) {
                throw new SystemException("Health endpoint returned non-success status: %s, response: %s".formatted(
                        response.getStatus(), responseText));
            }
            LOGGER.trace("Response from health endpoint (status: {}):\n{}",
                    statusType.getStatusCode(), responseText);
            try {
                var root = new ObjectMapper().readTree(responseText);
                var statusString = root.path("status").asText(null);
                var status = Objects.requireNonNullElse(HealthStatus.fromString(statusString), HealthStatus.ERROR);
                var metadata = root.path("metadata");
                return new AiInfo(metadata.path("provider").asText(null), metadata.path("model").asText(null), status);
            } catch (Exception e) {
                throw new SystemException("Failed to parse AI info from health endpoint: " + e.getMessage(), e);
            }
        }
    }

    /** A generic method that calls a remote service synchronously. Treats serialization/parsing of the exchanged data. */
    public <REQ, RESP> RESP invoke(Method method, REQ request, Class<RESP> responseClass, ClientCallContext callContext)
            throws SchemaException {
        // FIXME this is a temporary hack to work around limitations of our JSON serializer/deserializer.
        //  So we serialize/deserialize the data ourselves.
        var requestText = SmartServiceSerialization.serializeRequest(request);
        LOGGER.trace("Calling {} with request (class: {}):\n{}", method, request.getClass().getName(), requestText);
        resetWebClient();
        webClient.type(MediaType.APPLICATION_JSON);
        webClient.accept(MediaType.APPLICATION_JSON);
        webClient.path(getPath(method));
        try (var response = webClient.post(requestText)) {
            var statusType = response.getStatusInfo();
            var responseText = response.readEntity(String.class);
            LOGGER.trace("Response (status: {}, expected class: {}):\n{}",
                    statusType.getStatusCode(), responseClass, responseText);
            if (statusType.getFamily() == Response.Status.Family.SUCCESSFUL) {
                // Another hack: we don't have "parseRealValueContent" method that would parse the response.
                // So we wrap it in a JSON object that will look like a regularly serialized Item.
                var wrappedResponseText = "{ \"wrapper\": " + responseText + " }";
                return PrismContext.get().parserFor(wrappedResponseText).parseRealValue(responseClass);
            } else {
                throw new SystemException("Service call (%s) failed with status: %d %s. Response: %s".formatted(
                        method, statusType.getStatusCode(), statusType.getReasonPhrase(), responseText));
            }
        }
    }

    private static String getPath(Method method) {
        return switch (method) {
            case SUGGEST_OBJECT_TYPES -> URL_PREFIX + METHOD_SUGGEST_OBJECT_TYPES;
            case SUGGEST_FOCUS_TYPE -> URL_PREFIX + METHOD_SUGGEST_FOCUS_TYPE;
            case SUGGEST_ARCHETYPE -> URL_PREFIX + METHOD_SUGGEST_ARCHETYPE;
            case MATCH_SCHEMA -> URL_PREFIX + METHOD_MATCH_SCHEMA;
            case SUGGEST_MAPPING -> URL_PREFIX + METHOD_SUGGEST_MAPPING;
            case SUGGEST_CATEGORICAL_MAPPING -> URL_PREFIX + METHOD_SUGGEST_CATEGORICAL_MAPPING;
        };
    }

    /** A generic method that calls a remote service asynchronously. Returns a CompletableFuture. */
    @Override
    public <REQ, RESP> CompletableFuture<RESP> invokeAsync(Method method, REQ request, Class<RESP> responseClass, ClientCallContext callContext) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return invoke(method, request, responseClass, callContext);
            } catch (SchemaException e) {
                throw new RuntimeException(e);
            }
        }, executorService);
    }

    @Override
    public void close() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(60, TimeUnit.SECONDS)) {
                LOGGER.warn("Executor service did not terminate in time, forcing shutdown");
                executorService.shutdownNow();
            }
        } catch (InterruptedException e) {
            LOGGER.warn("Interrupted while waiting for executor service termination");
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
        webClient.close();
    }
}
