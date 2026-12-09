/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

/**
 * Window id ("w") of a browser tab. The server keeps the UI state of each tab (selected panel, search, paging, ...)
 * under it, so that tabs don't overwrite each other's state.
 *
 * The id is kept in sessionStorage and sent in the page URL and in every Wicket Ajax call
 * (MidPointTheme.sendWindowIdInAjaxCalls() in midpoint-theme.js).
 * A tab opened as a copy of another tab (duplicated tab) gets a copy of its sessionStorage,
 * including the window id, so it has to get its own id.
 * A copy is recognized by the wPageShown entry in sessionStorage: a page sets it when it's shown and removes it when it's left.
 *
 * Only a duplicated tab starts with a copy of the original tab's UI state, every other new tab starts with an empty one.
 * A duplicated tab is loaded again with the window id of the original tab in the "wFrom" parameter,
 * so that the server gives it a copy of the original tab's UI state (see PageAdminLTE.getBrowserTabSessionStorage()).
 * The script then removes the parameter from the page URL.
 */
window.MidPointWindowId = {

    PAGE_SHOWN_KEY: 'wPageShown',

    // Has to match PageAdminLTE.PARAM_ORIGINAL_WINDOW_ID
    ORIGINAL_WINDOW_ID_PARAM: 'wFrom',

    /**
     * Gives the browser tab its own window id.
     * reloadOnNewWindowId is true when the page should be loaded again when the tab gets a new window id
     * (see PageAdminLTE.reloadIfWindowParameterIsAdded()).
     */
    init(reloadOnNewWindowId) {
        const isCopy = sessionStorage.getItem(this.PAGE_SHOWN_KEY) !== null;
        let windowId = sessionStorage.getItem('w');
        const url = new URL(window.location.href);

        if (!windowId || isCopy) {
            const originalWindowId = windowId;
            windowId = this.generateWindowId();
            sessionStorage.setItem('w', windowId);
            url.searchParams.set('w', windowId);

            if (reloadOnNewWindowId) {
                if (isCopy) {
                    sessionStorage.removeItem(this.PAGE_SHOWN_KEY);
                    if (this.isDuplicatedTab()) {
                        // The server gives this tab a copy of the UI state of the original tab
                        url.searchParams.set(this.ORIGINAL_WINDOW_ID_PARAM, originalWindowId);
                    }
                }
                // The page instance (Wicket page id, e.g. "5" in "?5&w=...") may belong to another tab
                // (copied tab, URL copied from another tab), this tab gets its own one.
                if (!url.pathname.endsWith('/wicket/page')) {
                    Array.from(url.searchParams.keys())
                        .filter(key => /^\d+$/.test(key) && url.searchParams.get(key) === '')
                        .forEach(key => url.searchParams.delete(key));
                }
                window.stop();
                window.location.replace(url);
                return;
            }
        }

        // Add the window id of this tab to the page URL if it's missing or different,
        // remove the window id of the original tab
        if (url.searchParams.get('w') !== windowId || url.searchParams.has(this.ORIGINAL_WINDOW_ID_PARAM)) {
            url.searchParams.set('w', windowId);
            url.searchParams.delete(this.ORIGINAL_WINDOW_ID_PARAM);
            window.history.replaceState({}, '', url);
        }

        const pageShownKey = this.PAGE_SHOWN_KEY;
        sessionStorage.setItem(pageShownKey, 'true');
        window.addEventListener('pagehide', () => sessionStorage.removeItem(pageShownKey));
        window.addEventListener('pageshow', () => sessionStorage.setItem(pageShownKey, 'true'));
    },

    /**
     * Returns true if the page was loaded as a duplicate of another tab,
     * false if it was loaded by a navigation, e.g. a link opened in a new tab.
     */
    isDuplicatedTab() {
        return performance.getEntriesByType('navigation')[0]?.type === 'back_forward';
    },

    generateWindowId() {
        // crypto.randomUUID() is only available in secure contexts (HTTPS/localhost)
        if (typeof crypto.randomUUID === 'function') {
            return crypto.randomUUID().substring(0, 8);
        }
        return Array.from(crypto.getRandomValues(new Uint8Array(4)), b => b.toString(16).padStart(2, '0')).join('');
    }
};
