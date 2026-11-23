/*
 * Copyright (c) 2021 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.ucf.api;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorHostType;

/**
 * Listener for connector inventory changes reported by a connector factory.
 */
public interface ConnectorDiscoveryListener {

    /**
     * Notifies that the connector inventory may have changed,
     * requiring connector discovery to be repeated.
     *
     * @param host null for local connectors
     */
    void newConnectorDiscovered(ConnectorHostType host);
}
