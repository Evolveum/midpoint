/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.web.security;

import org.apache.wicket.core.request.handler.IPageProvider;
import org.apache.wicket.core.request.handler.RenderPageRequestHandler;
import org.apache.wicket.request.IRequestHandler;
import org.apache.wicket.request.component.IRequestablePage;
import org.apache.wicket.request.cycle.IRequestCycleListener;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.http.WebRequest;

import com.evolveum.midpoint.gui.api.page.PageAdminLTE;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

/**
 * Gives an already rendered page a new page id (a new page version) when a non-Ajax request renders it again,
 * e.g. on page reload, on Back/Forward, or when a browser tab is duplicated.
 * Requests that create a new page instance (URL without a page id, expired page) aren't affected.
 *
 * A duplicated browser tab loads the same URL, with the same page id, as the original tab, so without this listener
 * both tabs use the same page instance. Rendering it in the duplicated tab increases its render count,
 * and the next Ajax request from the original tab fails as stale: the page is only rendered again
 * and the requested action isn't done.
 * With a new page id, the duplicated tab gets its own version and the previous one stays in the page store,
 * so the original tab can go on with it.
 */
public class RerenderedPageVersioningListener implements IRequestCycleListener {

    private static final Trace LOGGER = TraceManager.getTrace(RerenderedPageVersioningListener.class);

    @Override
    public void onRequestHandlerResolved(RequestCycle cycle, IRequestHandler handler) {
        if (!(handler instanceof RenderPageRequestHandler renderPageRequestHandler)) {
            return;
        }
        if (cycle.getRequest() instanceof WebRequest webRequest && webRequest.isAjax()) {
            return;
        }

        IPageProvider pageProvider = renderPageRequestHandler.getPageProvider();
        if (!pageProvider.hasPageInstance() || pageProvider.doesProvideNewPage()) {
            return;
        }

        IRequestablePage requestablePage = pageProvider.getPageInstance();
        if (!(requestablePage instanceof PageAdminLTE page) || page.getRenderCount() == 0) {
            return;
        }

        int previousPageId = page.getPageId();
        page.dirty(false);
        if (page.getPageId() != previousPageId) {
            LOGGER.trace("Page {} rendered again, page id {} changed to {}",
                    page.getClass().getSimpleName(), previousPageId, page.getPageId());
        }
    }
}
