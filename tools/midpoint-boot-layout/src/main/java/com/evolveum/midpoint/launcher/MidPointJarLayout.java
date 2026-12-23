/*
 * Copyright (C) 2010-2022 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.launcher;

import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.loader.tools.Layouts;
import org.springframework.boot.loader.tools.LibraryScope;

public class MidPointJarLayout extends Layouts.Jar implements MidPointLayoutCommon {

    private static final String BUNDLED_CONNECTOR_LOCATION = "BOOT-INF/classes/META-INF/midpoint/bundled-connectors/";
    private static final Set<String> BUNDLED_CONNECTOR_ARTIFACTS = Set.of("connector-ldap", "connector-databasetable", "connector-csv");
    private static final Pattern VERSIONED_JAR = Pattern.compile("(.+?)-[0-9][a-zA-Z0-9._-]*\\.jar");

    @Override
    public String getLauncherClassName() {
        return MidPointLauncher.class.getName();
    }

    @Override
    public String getLibraryLocation(String libraryName, LibraryScope scope) {
        var matcher = VERSIONED_JAR.matcher(libraryName);
        if (matcher.matches() && BUNDLED_CONNECTOR_ARTIFACTS.contains(matcher.group(1))) {
            return BUNDLED_CONNECTOR_LOCATION;
        }
        return super.getLibraryLocation(libraryName, scope);
    }
}
