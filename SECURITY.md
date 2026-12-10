# Security policy

`platform-pades-augmenter` briefly holds tender documents in memory (LLD 11). Treat any suspected
leak of document content, or any way to make the service write outside the appended update, as a
security issue.

## Reporting

Report privately to Platform Security through the internal security channel. Do not open a public
issue and do not attach documents, certificates or logs containing document content.

## Scope and guarantees

- The service holds no key and signs nothing (AUG-P1).
- Memory only: no document bytes on disk, in logs, traces, metrics, heap dumps or core dumps (LLD 11).
- Caller authorization is enforced by the Istio mesh, not by the application (LLD 10.4).

Supported version: the latest release. Base image and dependencies are rebuilt weekly (LLD 17.4).
