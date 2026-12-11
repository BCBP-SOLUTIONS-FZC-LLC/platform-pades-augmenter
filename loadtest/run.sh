#!/usr/bin/env bash
# LLD 15.5 baseline harness (local). One run per document size: start the SL-R-1 PKI/TSA generator (live OCSP, CRL), sign a document
# of that size as PAdES-B-T, start the service image like a pod (read-only, non-root, memory limit), sweep the concurrency, and
# record latency, errors, JVM heap and GC (from /metrics) and container CPU and memory (docker stats).
#   GEN       built generator (platform-sealing test/contract/spike/sl-r-1/gen)   IMAGE   service image   OUT   results dir
#   SIZES     megabytes list (default "0.5 5 20")   LEVELS  workers list (default "1 2 4 8 16")   SECS per level (default 30)
#   CPUS      container CPU quota (default 2)       MEM  (default 3g)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
: "${GEN:?}" "${OUT:?}"; IMAGE="${IMAGE:-platform-pades-augmenter:dev}"
SIZES="${SIZES:-0.5 5 20}"; LEVELS="${LEVELS:-1 2 4 8 16}"; SECS="${SECS:-30}"; CPUS="${CPUS:-2}"; MEM="${MEM:-3g}"
mkdir -p "$OUT"
cleanup() { docker rm -f aug-load >/dev/null 2>&1 || true; [ -n "${genpid:-}" ] && kill "$genpid" 2>/dev/null || true; }
trap cleanup EXIT
metric() { curl -s "localhost:$mport/metrics" | awk -v n="$1" '$1 ~ "^"n"(\\{|$)" {s+=$NF} END{printf "%.6f", s}'; }
for mb in $SIZES; do
  d="$OUT/size-$mb"; mkdir -p "$d"; cleanup; pkill -f "$GEN" 2>/dev/null || true; sleep 1
  python3 "$here/mkpdf.py" "$mb" "$d/input.pdf"
  "$GEN" "$d" "$d/input.pdf" fluent > "$d/gen.log" 2>&1 & genpid=$!
  for _ in $(seq 1 60); do grep -q READY "$d/gen.log" && break; sleep 1; done; grep -q READY "$d/gen.log"
  port=$(python3 -c 'import socket;s=socket.socket();s.bind(("",0));print(s.getsockname()[1])')
  mport=$(python3 -c 'import socket;s=socket.socket();s.bind(("",0));print(s.getsockname()[1])')
  cat "$d/sealing-intermediate.pem" "$d/tsa-intermediate.pem" > "$d/inters.pem"
  docker run -d --name aug-load --read-only --tmpfs /tmp:size=64m --cap-drop ALL --cpus "$CPUS" --memory "$MEM" \
    --add-host host.docker.internal:host-gateway -v "$(cd "$d" && pwd)":/cfg:ro -p "$port":8080 -p "$mport":9090 \
    -e OBSERVABILITY_DOMAIN=documents -e APP_ENV=dev -e OTEL_SERVICE_NAME=platform-pades-augmenter -e OTEL_TRACES_EXPORTER=none \
    -e AUGMENTER_TRUST_ROOTS_FILE=/cfg/root.pem -e AUGMENTER_TRUST_INTERMEDIATES_FILE=/cfg/inters.pem -e AUGMENTER_PKI_CA_FILE=/cfg/root.pem \
    -e AUGMENTER_PKI_URL_PREFIXES=http://host.docker.internal:18090/ "$IMAGE" >/dev/null
  for _ in $(seq 1 90); do curl -fs "localhost:$mport/readyz" >/dev/null 2>&1 && break; sleep 1; done
  # the signed input, once, from the generator
  cp "$d/bt.pdf" "$d/bt-input.pdf"; ls -l "$d/bt-input.pdf" | awk '{print "B-T input bytes:", $5}' | tee "$d/size.txt"
  curl -s -o /dev/null -w "warm-up %{http_code}\n" -X POST -H 'Content-Type: application/pdf' --data-binary @"$d/bt-input.pdf" "localhost:$port/v1/extend" | tee -a "$d/size.txt"
  for w in $LEVELS; do
    g0=$(metric jvm_gc_pause_seconds_sum); n0=$(metric jvm_gc_pause_seconds_count)
    ( while :; do
        h=$(curl -s "localhost:$mport/metrics" | awk '/^jvm_memory_used_bytes\{.*area="heap"/ {s+=$NF} END{printf "%d", s}')
        st=$(docker stats --no-stream --format '{{.CPUPerc}} {{.MemUsage}}' aug-load | awk '{print $1, $2}')
        echo "$h $st" >> "$d/samples-$w.txt"; sleep 2; done ) & sp=$!
    python3 "$here/load.py" "http://localhost:$port" "$d/bt-input.pdf" "$w" "$SECS" > "$d/level-$w.json"
    kill "$sp" 2>/dev/null || true; wait "$sp" 2>/dev/null || true
    g1=$(metric jvm_gc_pause_seconds_sum); n1=$(metric jvm_gc_pause_seconds_count)
    python3 - "$d" "$w" "$g0" "$g1" "$n0" "$n1" <<'PY'
import json,sys
d,w,g0,g1,n0,n1=sys.argv[1],sys.argv[2],*map(float,sys.argv[3:])
r=json.load(open(f"{d}/level-{w}.json"))
rows=[l.split() for l in open(f"{d}/samples-{w}.txt") if l.strip()]
r["heap_used_max_mb"]=round(max(float(x[0]) for x in rows)/1048576,1) if rows else None
r["cpu_pct_max"]=max(float(x[1].strip('%')) for x in rows) if rows else None
r["gc_pause_total_s"]=round(g1-g0,3); r["gc_pauses"]=int(n1-n0)
json.dump(r,open(f"{d}/level-{w}.json","w")); print(d.split('/')[-1], json.dumps(r))
PY
  done
  { docker logs aug-load 2>&1 | grep -c '"level":"error"' || true; } | sed 's/^/error log lines: /' | tee -a "$d/size.txt"
  docker stats --no-stream --format 'final container memory: {{.MemUsage}}' aug-load | tee -a "$d/size.txt"
done
