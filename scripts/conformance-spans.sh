#!/usr/bin/env bash
# LLD 12.6 check 3 (spans): run the built image with the OpenTelemetry agent exporting to the log, send a request that carries a
# marker string, and assert: a server span exists for POST /v1/extend with the expected status, no body, header or marker appears
# in any span line, and trace ids reach the log lines. Resource attributes come from the Deployment (OTEL_RESOURCE_ATTRIBUTES) and
# are covered by the chart render check in CI; the agent's logging exporter does not print them.
#   IMAGE  image to test (default platform-pades-augmenter:dev)
set -euo pipefail
IMAGE="${IMAGE:-platform-pades-augmenter:dev}"
work="$(mktemp -d)"; trap 'docker rm -f aug-spans >/dev/null 2>&1 || true; rm -rf "$work"' EXIT
here="$(cd "$(dirname "$0")/.." && pwd)"
python3 - "$here/src/test/resources/testdata/eudss-pki.pem" "$work" <<'PY'
import re,sys
b=re.findall(r'-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----\n',open(sys.argv[1]).read(),re.S)
open(sys.argv[2]+'/roots.pem','w').write(b[0]); open(sys.argv[2]+'/inters.pem','w').write(b[1]+b[2]); open(sys.argv[2]+'/ca.pem','w').write(b[0])
PY
# the container runs as a non-root user that does not own this directory: mktemp makes it private (0700), so open it up
# (public test certificates only)
chmod 755 "$work" && chmod 644 "$work"/*.pem
port="$(python3 -c 'import socket;s=socket.socket();s.bind(("",0));print(s.getsockname()[1])')"
docker run -d --name aug-spans --read-only --tmpfs /tmp:size=64m --cap-drop ALL -v "$work":/cfg:ro -p "$port":8080 \
  -e OBSERVABILITY_DOMAIN=documents -e APP_ENV=dev -e OTEL_SERVICE_NAME=platform-pades-augmenter \
  -e OTEL_TRACES_EXPORTER=logging \
  -e AUGMENTER_TRUST_ROOTS_FILE=/cfg/roots.pem -e AUGMENTER_TRUST_INTERMEDIATES_FILE=/cfg/inters.pem -e AUGMENTER_PKI_CA_FILE=/cfg/ca.pem \
  -e AUGMENTER_PKI_URL_PREFIXES=https://openbao.invalid:8200/v1/ "$IMAGE" >/dev/null
# wait until the service answers (a CI runner starts the JVM and the agent slower than a laptop); a 400 means it is up
ready=0
for _ in $(seq 1 180); do
  code="$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/pdf' --data-binary 'TENDER-SECRET-MARKER-7f3a9c' "localhost:$port/v1/extend" || true)"
  [ "$code" = 400 ] && { ready=1; break; }
  sleep 1
done
if [ "$ready" != 1 ]; then
  echo "FAIL: the service did not answer within 180 s (last status ${code:-none}); container state and the last log lines:" >&2
  docker inspect -f 'status={{.State.Status}} exit={{.State.ExitCode}} oom={{.State.OOMKilled}}' aug-spans >&2 || true
  docker logs --tail 40 aug-spans 2>&1 | grep -v TENDER-SECRET-MARKER >&2 || true
  exit 1
fi
# a well-formed but unsigned PDF carrying the marker: it passes the cheap checks and fails inside the extension (bad_input)
python3 - "$work/unsigned.pdf" <<'PY'
import sys
b=b"%PDF-1.7\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 10 10]>>endobj\ntrailer<</Root 1 0 R/Size 4>>\n%TENDER-SECRET-MARKER-7f3a9c\n%%EOF\n"
open(sys.argv[1],"wb").write(b)
PY
curl -s -o /dev/null -X POST -H 'Content-Type: application/pdf' --data-binary @"$work/unsigned.pdf" "localhost:$port/v1/extend" || true
sleep 3
logs="$(docker logs aug-spans 2>&1)"
spans="$(grep 'LoggingSpanExporter' <<<"$logs" || true)"
[ -z "${DUMP:-}" ] || echo "$spans" >&2
fail=0
check() { if ! eval "$2"; then echo "FAIL: $1" >&2; fail=1; else echo "ok:   $1"; fi; }
check "a SERVER span for POST /v1/extend with status 400" 'grep -q "SERVER" <<<"$spans" && grep -q "url.path=/v1/extend" <<<"$spans" && grep -q "http.response.status_code=400" <<<"$spans"'
check "an augmenter.extend span carries outcome=failure code=bad_input" 'grep ".augmenter.extend." <<<"$spans" | grep -q "outcome=failure" && grep ".augmenter.extend." <<<"$spans" | grep -q "code=bad_input"'
check "no marker in any span line"   '! grep -q TENDER-SECRET-MARKER <<<"$spans"'
check "no marker anywhere in the container output" '! grep -q TENDER-SECRET-MARKER <<<"$logs"'
check "no body or header capture attributes" '! grep -Eq "http\.request\.body|http\.response\.body|http\.request\.header\.|http\.response\.header\." <<<"$spans"'
check "trace_id reaches the log lines" 'grep -q "\"trace_id\":\"" <<<"$logs"'
exit "$fail"
