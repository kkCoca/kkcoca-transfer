# Changelog

All notable changes to KKCoca Transfer will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project intends to follow [Semantic Versioning](https://semver.org/) after its first stable release.

## [Unreleased]

No unreleased changes.

## [1.0.2] - 2026-12-04

### Added

- NOTICE file; copyright attributed to The KKCoca Transfer Authors and bundled into the JAR as `META-INF/NOTICE`.
- Maven POM metadata (`url`, `scm`, `developers`) for the public repository.
- Structural test for the history-order transfer definition example.
- `release` Maven profile (GPG signing + Sonatype Central publishing plugin) and a tag-triggered release workflow for Maven Central publishing.

### Changed

- Maven groupId changed from `io.kkcoca` to `io.github.kkcoca`; Java packages under `io.kkcoca.transfer` are unchanged.
- Public documentation aligned with the current `createTask`/`TaskExecuteResult` API; references to removed order scenario tests now point to the cross-process recovery scenario test.
- `docs/recommended-path-validation.md` removed from the public export allowlist until its supporting tests are restored.

## [1.0.1] - 2026-11-17

### Fixed

- Relation filter values that are blank strings are now treated as absent relations, matching `null`. Previously a blank value (e.g. an empty `PROCESS_ID` on an archived record) was passed to JDBC binding against a numeric child column and raised `NumberFormatException`, failing the whole batch SYNC stage. Found and verified against a real archive database.

## [1.0.0] - 2026-11-09

First frozen release. The artifact version is fixed at `1.0.0` so the internal host product depends on a reproducible, non-SNAPSHOT Engine build. This freezes the internal artifact version; formal public Maven Central publishing governance (copyright entity, SCM/URL/developer metadata, signing, dependency license audit) is tracked separately and is not claimed complete by this version.

### Added

- Standalone Spring Boot Engine for root-object-driven transfer of related data.
- `TransferInstance` task and scope definition model.
- Unified normal, multi-level, shared, and recursive relation execution.
- Task/Batch/Item control ledger, recovery, Verify, and Cleaner lifecycle.
- Public repository export boundary, neutral scenarios, and release artifact audit.
- Complete history-order transfer definition example covering multi-level, shared, `skipClean()`, and recursive relations, plus an executable cross-process checkpoint-recovery scenario test through the public API.
- Isolated Maven consumer gate proving that a standalone Spring Boot project can use the packaged JAR and published POM without Reactor source access.
- Public-content audit for product identifiers, internal references, private addresses, local paths, key material, and literal credentials.

### Changed

- Cleaner authorization is now declared by `TransferInstance.cleanEnabled()` and materialized into each Item as `NOT_CLEANED` or `SKIPPED`.
- Relation nodes can opt out of source cleanup with `TransferObjectRelation.skipClean()`.
- Inline and scheduled Cleaner recovery now use persisted Item clean status instead of a process-wide switch.
- Relation definitions now require explicit database filter column names; Java property-to-column name conversion has been removed.

### Removed

- Removed `datatransfer.engine.clean-enabled` and `EngineProperties.cleanEnabled`; migrate cleanup intent to `TransferInstance.cleanEnabled()`.
- Removed the Clean-mode branches and setters from `TaskEngine`, `BatchQueue`, `BatchExecutor`, `ControlService`, and related DAO APIs.

## [0.1.0-SNAPSHOT]

Development snapshot. It is not a formally released or compatibility-stable version.
