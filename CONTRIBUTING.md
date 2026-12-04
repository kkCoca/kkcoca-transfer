# Contributing to KKCoca Transfer

Thank you for considering a contribution. KKCoca Transfer is a focused framework: changes should strengthen root-object-driven transfer of related data without turning the project into a general ETL platform or a table synchronization tool.

## Before you start

- Read the [project positioning](docs/positioning.md) and [project charter](docs/project-charter.md).
- Open an issue before a large feature, public API change, new database claim, or execution-model change.
- Keep pull requests focused and independently reviewable.
- Never include production credentials, internal repository addresses, private JDBC drivers, customer data, or unredacted logs.

## Build and test

The project requires JDK 8 and Maven 3.6 or later.

```bash
mvn clean verify
```

Every pull request must keep this command passing. Add tests in `src/test` for behavior changes. Framework scenarios must use neutral business names and must not depend on a private host application.

Database compatibility and performance claims require evidence bound to the database version, JDBC driver, JDK, test level, and date. Unit tests alone are not sufficient evidence for such claims.

## Change expectations

- Preserve Java 8 and Spring Boot 2.7 compatibility unless a version policy change is agreed first.
- Prefer clear, minimal APIs and avoid speculative extension points.
- Keep business correctness, object relations, and real verification rules in the host application.
- Update README, configuration, extension-point, and release documentation when public behavior changes.
- Record user-visible changes under `Unreleased` in `CHANGELOG.md`.

## Pull requests

A pull request should explain:

1. the problem and why it belongs in KKCoca Transfer;
2. the behavior or API changed;
3. the verification performed and its result;
4. compatibility, database, recovery, or Cleaner risks;
5. documentation and migration impact.

By contributing, you agree that your contribution is submitted under the Apache License 2.0, as described in section 5 of that license.
