# platform-pades-augmenter

Stateless Java 21 / Spring Boot 4 service that extends a PAdES-B-T PDF (already signed and
timestamped by `platform-sealing`) to **PAdES-B-LT** with EU DSS 6.5.1, then checks its own output.

- Architecture: [`ARCHITECTURE.md`](ARCHITECTURE.md) (layers, flows, invariants, failure domains, testing)
- Design: [`docs/lld/platform-pades-augmenter-lld.md`](docs/lld/platform-pades-augmenter-lld.md); where the code differs: [`docs/delta/lld-delta-report.md`](docs/delta/lld-delta-report.md)
- Build plan: [`docs/lld/platform-pades-augmenter-implementation-prompt.md`](docs/lld/platform-pades-augmenter-implementation-prompt.md)
- API: `POST /v1/extend` (`application/pdf` in and out); health and metrics on the management port.

**Status:** Phases 0 to 5 are implemented and tested; production sizing, the EU DSS licence answer (AUG-OQ-1) and the first CI run on GitHub are open (see `ARCHITECTURE.md`, status table).

## Build

```sh
./mvnw verify                       # build, unit tests, JaCoCo, Checkstyle, SpotBugs, SBOM
./mvnw -Pdependency-scan verify     # OWASP Dependency-Check (blocking on CVSS >= 7)
./mvnw -Plicense-check verify       # licence allowlist
docker build -t platform-pades-augmenter:dev .
```

Maven repository layout: base package `ae.bcbpsolutions.platform.augmenter`
(`api`, `extend`, `dss`, `pki`, `limits`, `config`, `observability`).

## Rules that matter

Never touch the signed revision; memory only, no bodies in telemetry; EU DSS used as unmodified
separate JARs. See LLD 1.2, 7.2, 11 and AUG-OQ-1.

## Observability and deployment (Phase 4)

- **Metrics** (`/metrics`, management port): `platform_pades_augment_*`, `platform_dependency_request_seconds`, and the Standard's
  `platform_http_*` server metric; `jvm_*` and `process_*` are kept; histogram buckets are the Standard's presets
  (`observability/Buckets`). `docs/observability/metric-registry.md` is generated from the pinned registry
  (`src/test/resources/observability/registry.json`, see its README for what governance still has to ratify).
- **Logs**: one JSON object per line: `ts`, `level`, `msg`, `domain`, `service`, `environment`, `trace_id`/`span_id` (from the agent).
- **Traces**: the OpenTelemetry Java agent (pinned by version and SHA-256 in the `Dockerfile`) exports spans only; metrics and logs
  stay with Micrometer and Logback.
- **Conformance** (blocking in CI): `scripts/conformance-metrics.sh` (metricslint on the scrape), `LogConformanceTest`
  (log fields), `scripts/conformance-spans.sh` (spans on the built image).
- **Deployment**: Helm chart in `deploy/helm/platform-pades-augmenter` (Deployment, Service, PDB, HPA, NetworkPolicy,
  ServiceMonitor, Istio resources). Principals, hosts and ConfigMap names are values; required values fail the render.
  `helm lint` and `kubeconform` run in CI; Istio and ServiceMonitor CRD schemas are not validated (no schemas are bundled).
- **Manual**: `docs/manual/acrobat-ltv-check.md`.

## End-to-end tests

`src/test/java/.../e2e/ImageE2ETest` runs the built image like a pod (non-root, read-only root filesystem, no capabilities,
in-memory `/tmp`) against a test PKI served from the test JVM, over HTTP only. It needs Docker and the image:

```
docker build -t platform-pades-augmenter:dev .
./mvnw -Pe2e test          # skips, saying why, if Docker or the image is missing
```

It is outside the default build (`@Tag("e2e")`); CI runs it in the `e2e` job.

## Local stack (docker-compose.yaml)

`scripts/compose-up.sh` starts the image built from this repository next to a test PKI (`pkisrv`, built from the sibling
`platform-sealing` repository, which must be checked out next to this one and needs Go on the host). The augmenter runs like a
pod (read-only root, `/tmp` in memory, no capabilities, 3 GiB). Host ports: API 38080, management 39090, PKI 38081
(`API_PORT`, `MGMT_PORT`, `PKI_PORT` override them). Stop with `docker compose down -v`.

`scripts/make-bt.sh` makes a PAdES-B-T PDF signed under that PKI (platform-sealing's `SealPDF`, through its `test/e2e/mkbt`), writes it
to `.run/out/bt.pdf`, and runs it through the augmenter into `.run/out/lt.pdf`. Run it after each `compose-up.sh`: the PKI is new every start.

This is not the full `platform-sealing` end-to-end stack (that has OpenBao and a timestamp authority, and lives in
`platform-sealing/docker-compose.yaml`), and the e2e tests here (`./mvnw -Pe2e test`) do not use it.
