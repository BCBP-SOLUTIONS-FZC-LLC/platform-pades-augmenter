Add a new bounded failure `reason` to the service. A reason is also a metric label (LLD §12.2), so this is an LLD change: check first. A new error `code` or HTTP status is **not** a reason: it is a contract change and needs a new path version, so stop and ask.

Given a reason name (e.g. "ocsp_unsigned"):

1. **Check the LLD** (`docs/lld/platform-pades-augmenter-lld.md`, §8.1 and §12.2) and `ARCHITECTURE.md` (error handling table): the reason must be listed there, or the user must have approved adding it. If neither, stop and ask. Do not invent reasons.
2. **Choose the code** it belongs to (`bad_input`, `revoked`, `evidence_unavailable`, `unavailable`) and the HTTP status the code already uses. Reasons are plain strings: PKI reasons are in `pki/PkiReason`, the rest are passed to `ExtendException.badInput`, `evidence`, `revoked` or `unavailable` where the failure happens.
3. **Use it** at the failure site, with a fixed short message: no document byte, certificate subject, response body or exception message. Keep the label bounded (snake_case, no value from the request).
4. **Tests** in the same commit: the failure path returns the code, the status and the reason, no PDF, and the log line carries no content. `MetricsContractTest` and `LogConformanceTest` must still pass.
5. **Docs:** the reason lists in `ARCHITECTURE.md` (error handling table and the signals section), `README.md` (input validation table), LLD §12.2 via `docs/delta/lld-delta-report.md` if it is not in the LLD, and `CHANGELOG.md` (a new reason is a MINOR change, `### Added`). Update `.claude/CLAUDE.md` if the count of reasons changes.
6. Run `scripts/mvn.sh -B -ntp verify` and `bash scripts/docs-check.sh`.
