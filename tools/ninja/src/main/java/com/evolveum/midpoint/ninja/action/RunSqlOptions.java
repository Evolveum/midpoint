/*
 * Copyright (c) 2010-2025 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.ninja.action;

import static com.evolveum.midpoint.ninja.action.upgrade.UpgradeConstants.SCRIPTS_DIRECTORY;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;

import com.evolveum.midpoint.ninja.util.NonBlankValidator;
import com.evolveum.midpoint.ninja.util.RunModeConverterValidator;
import com.evolveum.midpoint.repo.sqale.SqaleUtils;

@Parameters(resourceBundle = "messages", commandDescriptionKey = "runSql")
public class RunSqlOptions {

    public enum Mode {

        /**
         * This will create raw datasource from JDBC url/username/password. Midpoint home doesn't have to be defined.
         */
        RAW(Collections.emptyList(), Collections.emptyList()),

        /**
         * This mode will set up datasource based on midpoint home config.xml pointing to midpoint repository.
         */
        REPOSITORY(SqaleUtils.VersionedComponent.REPOSITORY),

        /**
         * This mode will set up datasource based on midpoint home config.xml pointing to midpoint audit database.
         */
        AUDIT(SqaleUtils.VersionedComponent.AUDIT);

        public final List<File> createScripts;

        public final List<File> updateScripts;

        Mode(List<File> createScripts, List<File> updateScripts) {
            this.createScripts = createScripts;
            this.updateScripts = updateScripts;
        }

        Mode(SqaleUtils.VersionedComponent component) {
            this(toScriptFiles(component.createScripts), toScriptFiles(component.upgradeScripts));
        }

        private static List<File> toScriptFiles(List<String> scriptNames) {
            return scriptNames.stream()
                    .map(name -> new File(SCRIPTS_DIRECTORY, name))
                    .toList();
        }
    }

    public static final String P_SCRIPTS_LONG = "--scripts";
    public static final String P_JDBC_URL_LONG = "--jdbc-url";
    public static final String P_JDBC_USERNAME_LONG = "--jdbc-username";
    public static final String P_JDBC_PASSWORD_LONG = "--jdbc-password";
    public static final String P_JDBC_ASK_PASSWORD_LONG = "--jdbc-ask-password";
    public static final String P_MODE = "--mode";
    public static final String P_UPGRADE = "--upgrade";
    public static final String P_CREATE = "--create";
    public static final String P_RESULT = "--result";

    @Parameter(names = { P_SCRIPTS_LONG }, descriptionKey = "runSql.scripts", variableArity = true)
    private List<File> scripts = new ArrayList<>();

    @Parameter(names = { P_MODE }, descriptionKey = "runSql.mode", validateWith = RunModeConverterValidator.class, converter = RunModeConverterValidator.class)
    private Mode mode;

    @Parameter(names = { P_JDBC_URL_LONG }, descriptionKey = "runSql.jdbcUrl", validateWith = NonBlankValidator.class)
    private String jdbcUrl;

    @Parameter(names = { P_JDBC_USERNAME_LONG }, descriptionKey = "runSql.jdbcUsername", validateWith = NonBlankValidator.class)
    private String jdbcUsername;

    @Parameter(names = { P_JDBC_PASSWORD_LONG }, descriptionKey = "runSql.jdbcPassword", validateWith = NonBlankValidator.class)
    private String jdbcPassword;

    @Parameter(names = { P_JDBC_ASK_PASSWORD_LONG }, descriptionKey = "runSql.jdbcAskPassword", password = true, validateWith = NonBlankValidator.class)
    private String jdbcAskPassword;

    @Parameter(names = { P_UPGRADE }, descriptionKey = "runSql.upgrade")
    private boolean upgrade;

    @Parameter(names = { P_CREATE }, descriptionKey = "runSql.create")
    private boolean create;

    @Parameter(names = { P_RESULT }, descriptionKey = "runSql.result")
    private boolean result;

    public List<File> getScripts() {
        return scripts;
    }

    public void setScripts(List<File> scripts) {
        this.scripts = scripts;
    }

    public String getJdbcUrl() {
        return jdbcUrl;
    }

    public void setJdbcUrl(String jdbcUrl) {
        this.jdbcUrl = jdbcUrl;
    }

    public String getJdbcUsername() {
        return jdbcUsername;
    }

    public void setJdbcUsername(String jdbcUsername) {
        this.jdbcUsername = jdbcUsername;
    }

    public String getJdbcPassword() {
        return jdbcPassword;
    }

    public void setJdbcPassword(String jdbcPassword) {
        this.jdbcPassword = jdbcPassword;
    }

    public String getJdbcAskPassword() {
        return jdbcAskPassword;
    }

    public void setJdbcAskPassword(String jdbcAskPassword) {
        this.jdbcAskPassword = jdbcAskPassword;
    }

    public String getPassword() {
        if (jdbcPassword != null) {
            return jdbcPassword;
        }

        return jdbcAskPassword;
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    public boolean getUpgrade() {
        return upgrade;
    }

    public void setUpgrade(boolean upgrade) {
        this.upgrade = upgrade;
    }

    public boolean getCreate() {
        return create;
    }

    public void setCreate(boolean create) {
        this.create = create;
    }

    public boolean getResult() {
        return result;
    }

    public void setResult(boolean result) {
        this.result = result;
    }
}
