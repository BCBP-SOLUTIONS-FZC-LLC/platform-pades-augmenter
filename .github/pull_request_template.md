## Description
What changes, and the LLD section it implements (§ number).

---

## Type of Change
- [ ] Bug fix
- [ ] New feature
- [ ] Refactor
- [ ] Documentation
- [ ] Test
- [ ] Breaking change (request, response or error codes: a new path version, LLD 17.2)
- [ ] EU DSS upgrade (contract-sensitive, LLD 17.3)
- [ ] New metric, span or log field (registry entry, conformance checks)
- [ ] Dependency, base image or JDK bump

---

## Testing
- [ ] Unit tests added/updated, in the same commit
- [ ] Integration and contract tests unchanged, or changed on purpose (frozen evidence, LLD 15.3)
- [ ] `./mvnw verify` passes (JaCoCo ≥ 90 % on `extend`, `dss`, `pki`, `api`; Checkstyle and SpotBugs clean)
- [ ] `./mvnw -Pe2e test` run if the change touches the image, the Dockerfile, hardening or the management endpoints
- [ ] `scripts/conformance-metrics.sh` and `scripts/conformance-spans.sh` run if a metric, span or log field changed
- [ ] A real extension run (`scripts/compose-up.sh`, `scripts/make-bt.sh`) if the DSS configuration or the output changed
- [ ] Manual testing performed (if required)

---

## Checklist

### Code Quality
- [ ] Checkstyle and SpotBugs pass with no new suppression
- [ ] The git hooks were not skipped (`scripts/install-hooks.sh`); CI runs the same gates
- [ ] No debug logs / commented-out code
- [ ] No secrets hardcoded
- [ ] Configuration fails fast: an invalid or missing value stops startup

### Contract with `platform-sealing` (it re-checks every output, never trusts it)
- [ ] The signed revision is never touched: the output starts with the exact input bytes
- [ ] The output is exactly one incremental DSS-only update (LLD `platform-sealing` §7.5.2)
- [ ] Error codes and HTTP statuses unchanged (`revoked` 422, `evidence_unavailable` 503, `bad_input` 400/413, `unavailable` 503/500), or a new path version
- [ ] `revoked` and stale-evidence decisions still come from the request-scoped evidence recorder
- [ ] If output bytes changed: the appended objects were diffed and are still within the allowlist, and both LLDs are updated

### Document Handling (tender documents are customer content)
- [ ] Memory only: no disk, no temp files, no `File`, no `Files.createTemp*` (`NoTempFilesTest`)
- [ ] No body, no document metadata and no exception message in logs, traces, metrics or error bodies
- [ ] Heap and core dumps stay disabled in the Dockerfile (`NoDumpsTest`)
- [ ] Size and concurrency limits are checked before work starts and responses are read through caps

### Observability
- [ ] Metric, log and span names follow the Observability Standard (`LogConformanceTest`, `metricslint`, `conformance-spans.sh`)
- [ ] `outcome`, `code` and `reason` labels are bounded; no tenant, tender or document value is a label or span attribute

### Security and Supply Chain
- [ ] No dependency added outside LLD §3.1 (adding one needs approval)
- [ ] EU DSS stays unmodified, as separate JARs (AUG-OQ-1)
- [ ] No new OWASP suppression, or one with reason, owner and expiry in `config/dependency-check-suppressions.xml`
- [ ] Image runs non-root on a read-only root with all capabilities dropped

### Documentation
- [ ] `CHANGELOG.md` updated under Unreleased (CI requires it for `src/main`, `pom.xml`, the Dockerfile and `deploy/`)
- [ ] `docs/delta/lld-delta-report.md` has a new entry if the code departs from the LLD
- [ ] `ARCHITECTURE.md`, `docs/architecture/mermaid/` and `ArchitectureTest` updated together (if layering, flows or invariants changed); `scripts/docs-check.sh` passes
- [ ] README updated (if endpoints, env vars or defaults changed)
- [ ] Helm chart values and `ci-values.yaml` updated (if a setting changed)

---

## Related Issue
Closes #<issue-id>

---

## Deployment Notes
Anything the deployer must know: new or changed `AUGMENTER_*` settings, sizing, a `platform-sealing` change that must deploy first or together (LLD 17.3), a new egress rule.
