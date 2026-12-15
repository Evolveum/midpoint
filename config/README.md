# Moved: initial objects and SQL scripts

Initial objects and SQL schema scripts are no longer kept in this directory.

## Initial objects

Initial objects were moved to the `system-init` module and are maintained only there:

    repo/system-init/src/main/resources/initial-objects

MidPoint loads initial objects at runtime from the classpath (the `system-init` jar),
see `InitialDataImport` and ninja `initial-objects` command.

## SQL scripts

PostgreSQL schema scripts (native repository, audit, Quartz and their upgrade scripts)
were moved to the `repo-sqale` module and are maintained only there:

    repo/repo-sqale/src/main/resources/sql/native

MidPoint can run them on startup to initialize an empty database
(`midpoint.repository.initialize`, `midpoint.audit.initialize`),
see `SqaleDatabaseInitializer` and ninja `run-sql` command.

How to create the database manually or by midPoint on startup is described in
`docs/repository/native-postgresql/usage.adoc`
(https://docs.evolveum.com/midpoint/reference/master/repository/native-postgresql/usage/).

## Distribution

The binary distribution still contains both, assembled directly from the module sources
by `dist/src/main/assembly/dist.xml`:

* `doc/config/initial-objects`
* `doc/config/sql/native`
