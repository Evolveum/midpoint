/*
 * Copyright (C) 2010-2022 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.ninja.impl;

import static com.evolveum.midpoint.common.configuration.api.MidpointConfiguration.AUDIT_CONFIGURATION;
import static com.evolveum.midpoint.common.configuration.api.MidpointConfiguration.REPOSITORY_CONFIGURATION;

import java.io.Closeable;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.evolveum.midpoint.schema.processor.ResourceSchemaRegistry;

import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericXmlApplicationContext;

import com.evolveum.midpoint.audit.api.AuditService;
import com.evolveum.midpoint.common.configuration.api.MidpointConfiguration;
import com.evolveum.midpoint.ninja.action.BaseOptions;
import com.evolveum.midpoint.ninja.action.ConnectionOptions;
import com.evolveum.midpoint.ninja.action.PolyStringNormalizerOptions;
import com.evolveum.midpoint.ninja.util.NinjaUtils;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.query.QueryConverter;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.repo.sqale.SqaleRepositoryConfiguration;
import com.evolveum.midpoint.repo.sqlbase.JdbcRepositoryConfiguration;
import com.evolveum.midpoint.schema.SchemaService;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringNormalizerConfigurationType;

/**
 * Created by Viliam Repan (lazyman).
 */
public class NinjaContext implements Closeable {

    private static final String REPOSITORY_SERVICE_BEAN = "repositoryService";
    private static final String AUDIT_SERVICE_BEAN = "auditService";

    private static final String CTX_NINJA = "classpath*:ctx-ninja.xml";
    private static final String RESOURCE_SCHEMA_REGISTRY_BEAN = "resourceSchemaRegistry";

    public final PrintStream out;

    public final PrintStream err;

    private final List<Object> options;

    private final NinjaApplicationContextLevel applicationContextLevel;

    private Log log;

    private GenericXmlApplicationContext applicationContext;

    private MidpointConfiguration midpointConfiguration;

    private RepositoryService repository;

    private AuditService auditService;

    private PrismContext prismContext;

    private SchemaService schemaService;

    private final Map<String, String> systemPropertiesBackup = new HashMap<>();
    private ResourceSchemaRegistry resourceSchemaRegistry;

    public NinjaContext(
            @NotNull PrintStream out,
            @NotNull PrintStream err,
            @NotNull List<Object> options,
            @NotNull NinjaApplicationContextLevel applicationContextLevel) {

        this.out = out;
        this.err = err;
        this.options = options;
        this.applicationContextLevel = applicationContextLevel;
    }

    @Override
    public void close() {
        if (applicationContext != null) {
            applicationContext.close();
        }

        systemPropertiesBackup.forEach((k, v) -> {
            if (v == null) {
                System.clearProperty(k);
            } else {
                System.setProperty(k, v);
            }
        });
    }

    public Log initializeLogging(LogTarget target) {
        LogVerbosity verbosity = getLogLevel();
        PrintStream stream = target == LogTarget.SYSTEM_OUT ? out : err;

        log = new Log(verbosity, stream);

        return log;
    }

    private LogVerbosity getLogLevel() {
        BaseOptions base = getOptions(BaseOptions.class);
        if (base == null) {
            return LogVerbosity.DEFAULT;
        }

        if (base.isVerbose()) {
            return LogVerbosity.VERBOSE;
        }

        if (base.isSilent()) {
            return LogVerbosity.SILENT;
        }

        return LogVerbosity.DEFAULT;
    }

    public void setLog(Log log) {
        this.log = log;
    }

    private synchronized void setupRepositoryViaMidPointHome(ConnectionOptions options) {
        if (applicationContext != null) {
            // Guard if method is entered multiple times during multi-threaded invocation
            return;
        }
        if (applicationContextLevel == NinjaApplicationContextLevel.NONE) {
            throw new IllegalStateException("Application context shouldn't be initialized");
        }

        log.info("Initializing using midpoint home ({})", applicationContextLevel);

        backupAndUpdateSystemProperty(MidpointConfiguration.MIDPOINT_SILENT_PROPERTY, "true");

        String midpointHome = options.getMidpointHome();

        backupAndUpdateSystemProperty(MidpointConfiguration.MIDPOINT_HOME_PROPERTY, midpointHome);
        overrideRepoConfiguration(options);
        ignoreDatabaseInitializeOptions();

        GenericXmlApplicationContext ctx = new GenericXmlApplicationContext();
        ctx.load(CTX_NINJA);
        ctx.load(applicationContextLevel.contexts);
        ctx.refresh();

        applicationContext = ctx;

        if (applicationContextLevel.containsPrismInitialization()) {
            updatePolyStringNormalizationConfiguration(ctx.getBean(PrismContext.class));
        }
    }

    private void backupAndUpdateSystemProperty(String key, String value) {
        String oldValue = System.getProperty(key);
        systemPropertiesBackup.put(key, oldValue);

        if (value != null) {
            System.setProperty(key, value);
        } else {
            System.clearProperty(key);
        }
    }

    private void overrideRepoConfiguration(ConnectionOptions options) {
        if (options.getUrl() != null) {
            backupAndUpdateSystemProperty(REPOSITORY_CONFIGURATION + '.' + JdbcRepositoryConfiguration.PROPERTY_JDBC_URL,
                    options.getUrl());
            backupAndUpdateSystemProperty(REPOSITORY_CONFIGURATION + '.' + JdbcRepositoryConfiguration.PROPERTY_DATABASE,
                    getDatabase(options.getUrl()));
        }

        if (options.getUsername() != null) {
            backupAndUpdateSystemProperty(REPOSITORY_CONFIGURATION + '.' + JdbcRepositoryConfiguration.PROPERTY_JDBC_USERNAME,
                    options.getUsername());
        }

        if (options.getPassword() != null) {
            backupAndUpdateSystemProperty(REPOSITORY_CONFIGURATION + '.' + JdbcRepositoryConfiguration.PROPERTY_JDBC_PASSWORD,
                    options.getPassword());
        }

        // TODO how to override audit repo? the same options?
    }

    /**
     * Ninja never initializes the database on startup, even if it is enabled in config.xml
     * or via system property; the database can be created explicitly by the run-sql command.
     */
    private void ignoreDatabaseInitializeOptions() {
        backupAndUpdateSystemProperty(
                REPOSITORY_CONFIGURATION + '.' + SqaleRepositoryConfiguration.PROPERTY_INITIALIZE, "false");
        backupAndUpdateSystemProperty(
                AUDIT_CONFIGURATION + '.' + SqaleRepositoryConfiguration.PROPERTY_INITIALIZE, "false");
    }

    private String getDatabase(String url) {
        String postfix = url.replaceFirst("jdbc:", "").toLowerCase();
        if (postfix.startsWith("postgresql")) {
            return "postgresql";
        } else if (postfix.startsWith("sqlserver")) {
            return "sqlserver";
        } else if (postfix.startsWith("oracle")) {
            return "oracle";
        }

        throw new IllegalStateException("Unknown database for url " + url);
    }

    public ApplicationContext getApplicationContext() {
        if (applicationContext != null) {
            return applicationContext;
        }

        ConnectionOptions opts = getOptions(ConnectionOptions.class);
        if (opts == null) {
            throw new IllegalStateException("Couldn't setup application context, ConnectionOptions is not defined (null)");
        }
        setupRepositoryViaMidPointHome(opts);

        return applicationContext;
    }

    public <T> T getOptions(Class<T> type) {
        return NinjaUtils.getOptions(options, type);
    }

    public List<Object> getAllOptions() {
        return options;
    }

    public MidpointConfiguration getMidpointConfiguration() {
        if (midpointConfiguration != null) {
            return midpointConfiguration;
        }

        midpointConfiguration = getApplicationContext().getBean(MidpointConfiguration.class);
        return midpointConfiguration;
    }

    public RepositoryService getRepository() {
        if (repository != null) {
            return repository;
        }

        repository = getApplicationContext().getBean(REPOSITORY_SERVICE_BEAN, RepositoryService.class);
        return repository;
    }

    public synchronized ResourceSchemaRegistry getResourceSchemaRegistry() {
        if (resourceSchemaRegistry != null) {
            return resourceSchemaRegistry;
        }

        resourceSchemaRegistry = getApplicationContext().getBean(RESOURCE_SCHEMA_REGISTRY_BEAN, ResourceSchemaRegistry.class);
        resourceSchemaRegistry.registerResourceObjectLoader( oid -> {
            try {
                var result = new OperationResult("loading object");
                return getRepository().getObject(ResourceType.class, oid, null, result);
            } catch (Exception e) {
                // Fail silently.
            }
            return null;
                }
        );

        return resourceSchemaRegistry;
    }

    public AuditService getAuditService() {
        if (auditService != null) {
            return auditService;
        }

        auditService = getApplicationContext().getBean(AUDIT_SERVICE_BEAN, AuditService.class);
        return auditService;
    }

    public boolean isVerbose() {
        BaseOptions base = getOptions(BaseOptions.class);
        return base.isVerbose();
    }

    public boolean isBatchMode() {
        BaseOptions base = getOptions(BaseOptions.class);
        return base.isBatchMode();
    }

    public boolean isUserMode() {
        // TODO: Maybe we should better distinguish between user interactive mode and script mode
        return !isBatchMode();
    }

    public Charset getCharset() {
        BaseOptions base = getOptions(BaseOptions.class);
        String charset = base.getCharset();

        return Charset.forName(charset);
    }

    public PrismContext getPrismContext() {
        if (prismContext != null) {
            return prismContext;
        }

        prismContext = getApplicationContext().getBean(PrismContext.class);

        return prismContext;
    }

    private void updatePolyStringNormalizationConfiguration(PrismContext ctx) {
        if (!shouldUseCustomPolyStringNormalizer()) {
            return;
        }

        try {
            PolyStringNormalizerConfigurationType psnConfiguration = createPolyStringNormalizerConfiguration();
            ctx.configurePolyStringNormalizer(psnConfiguration);
        } catch (Exception ex) {
            throw new IllegalStateException("Couldn't setup custom PolyString normalizer configuration", ex);
        }
    }

    private PolyStringNormalizerConfigurationType createPolyStringNormalizerConfiguration() {
        BaseOptions base = getOptions(BaseOptions.class);
        PolyStringNormalizerOptions opts = base.getPolyStringNormalizerOptions();

        PolyStringNormalizerConfigurationType config = new PolyStringNormalizerConfigurationType();
        config.setClassName(opts.getPsnClassName());
        config.setTrim(opts.isPsnTrim());
        config.setNfkd(opts.isPsnNfkd());
        config.setTrimWhitespace(opts.isPsnTrimWhitespace());
        config.setLowercase(opts.isPsnLowercase());

        return config;
    }

    private boolean shouldUseCustomPolyStringNormalizer() {
        BaseOptions base = getOptions(BaseOptions.class);
        PolyStringNormalizerOptions opts = base.getPolyStringNormalizerOptions();

        return StringUtils.isNotEmpty(opts.getPsnClassName()) ||
                opts.isPsnTrim() != null ||
                opts.isPsnNfkd() != null ||
                opts.isPsnTrimWhitespace() != null ||
                opts.isPsnLowercase() != null;
    }

    public SchemaService getSchemaService() {
        if (schemaService != null) {
            return schemaService;
        }

        schemaService = applicationContext.getBean(SchemaService.class);

        return schemaService;
    }

    public Log getLog() {
        return log;
    }

    public QueryConverter getQueryConverter() {
        return prismContext.getQueryConverter();
    }
}
