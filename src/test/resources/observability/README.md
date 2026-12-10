# Pinned observability inputs (LLD 12.6)

`registry.json` is a copy of `platform-gincommon`'s `internal/obsregistry/registry.json` plus the changes this service needs
governance to ratify. It is what `metricslint check -registry` reads in CI until those changes are in `platform-gincommon`.

Changes against the `platform-gincommon` copy (each is a dependency on Observability governance):

1. `exempt_prefixes` gains `jvm_` (LLD 12.2: Micrometer's JVM binders stay on beside `process_*`).
2. Label `code` is added.
3. Four `platform_pades_augment_*` metrics are added, owner `platform-pades-augmenter`.
4. The help text of `platform_dependency_request_seconds` notes `dependency=ocsp|crl`.
5. The `domain` vocabulary is **not** changed: it has no value for this service (see the Phase 4 report). Tests export `documents`.
