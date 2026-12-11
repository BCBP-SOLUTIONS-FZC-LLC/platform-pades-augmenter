#!/usr/bin/env bash
# Asserts on the RENDERED chart what lint and kubeconform cannot see: the mesh and network rules that, when wrong, silently drop
# traffic (the collector in another namespace, the sidecar's route to istiod, the OTLP port and protocol) and the pod hardening.
# Uses `helm` when installed, otherwise the alpine/helm image. Needs python3 with PyYAML.
set -euo pipefail
cd "$(dirname "$0")/.."
chart=deploy/helm/platform-pades-augmenter

render() { # extra helm args
  if command -v helm >/dev/null; then
    helm template r "$chart" -f "$chart/ci-values.yaml" "$@"
  else
    docker run --rm -v "$PWD/deploy/helm:/c" alpine/helm:3.16.2 template r /c/platform-pades-augmenter \
      -f /c/platform-pades-augmenter/ci-values.yaml "${@//$chart//c/platform-pades-augmenter}"
  fi
}

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
render > "$tmp/istio-on.yaml"
render --set istio.enabled=false > "$tmp/istio-off.yaml"

python3 - "$tmp/istio-on.yaml" "$tmp/istio-off.yaml" <<'PY'
import sys, yaml

def load(p):
    return [d for d in yaml.safe_load_all(open(p)) if d]

def of(docs, kind):
    return [d for d in docs if d.get("kind") == kind]

fail = []
def check(ok, msg):
    if not ok:
        fail.append(msg)

on, off = load(sys.argv[1]), load(sys.argv[2])

# --- ci-values.yaml: collector otel-collector.observability.svc in namespace "observability", OpenBao in "openbao"
sidecar = of(on, "Sidecar")
check(len(sidecar) == 1, "exactly one Sidecar expected with istio.enabled")
if sidecar:
    s = sidecar[0]["spec"]
    hosts = s["egress"][0]["hosts"]
    check(s["outboundTrafficPolicy"]["mode"] == "REGISTRY_ONLY", "Sidecar must be REGISTRY_ONLY")
    check("observability/otel-collector.observability.svc" in hosts,
          f"Sidecar must name the collector's namespace (observability/<host>), got {hosts}")
    check("./openbao.example" in hosts, f"Sidecar must allow OpenBao from this namespace, got {hosts}")
    check(not any(h == "./otel-collector.observability.svc" for h in hosts),
          "Sidecar must not use ./ for a collector in another namespace")

np = of(on, "NetworkPolicy")[0]["spec"]
egress_ports = lambda pol: {(p["port"], p.get("protocol", "TCP")) for r in pol["egress"] for p in r.get("ports", [])}
ports = egress_ports(np)
check((15012, "TCP") in ports, "NetworkPolicy must let the sidecar reach istiod (15012)")
check((53, "UDP") in ports and (53, "TCP") in ports, "NetworkPolicy must allow DNS")
check((8200, "TCP") in ports, "NetworkPolicy must allow OpenBao")
check((4317, "TCP") in ports, "NetworkPolicy must allow the OTLP collector")
istiod = [r for r in np["egress"] if any(p["port"] == 15012 for p in r.get("ports", []))]
check(bool(istiod) and istiod[0]["to"][0]["namespaceSelector"]["matchLabels"].get("kubernetes.io/metadata.name") == "istio-system",
      "the istiod rule must select the istio namespace")

dep = of(on, "Deployment")[0]["spec"]["template"]["spec"]
c = dep["containers"][0]
env = {e["name"]: e.get("value") for e in c["env"]}
check(env.get("OTEL_EXPORTER_OTLP_PROTOCOL") == "grpc", "OTLP must be gRPC (the chart's collector port is 4317)")
check(env.get("OTEL_EXPORTER_OTLP_ENDPOINT", "").endswith(":4317"), "OTLP endpoint must use the collectorPort")
check(dep["securityContext"].get("runAsNonRoot") is True and dep["securityContext"].get("runAsUser") == 65532, "pod must run as 65532, non-root")
sc = c["securityContext"]
check(sc.get("readOnlyRootFilesystem") is True and sc.get("allowPrivilegeEscalation") is False and sc["capabilities"]["drop"] == ["ALL"],
      "container must be read-only, non-escalating, with all capabilities dropped")
check(dep.get("automountServiceAccountToken") is False, "the service account token must not be mounted")
tmpvol = [v for v in dep["volumes"] if v["name"] == "tmp"]
check(bool(tmpvol) and tmpvol[0]["emptyDir"].get("medium") == "Memory" and "sizeLimit" in tmpvol[0]["emptyDir"], "/tmp must be a size-limited in-memory volume")
check(env.get("AUGMENTER_MAX_PDF_BYTES") is not None and env.get("AUGMENTER_MAX_CONCURRENT") is not None, "limits must be set by the chart")

authz = [d for d in of(on, "AuthorizationPolicy") if d["metadata"]["name"].endswith("-api")]
check(bool(authz) and authz[0]["spec"]["rules"][0]["to"][0]["operation"]["paths"] == ["/v1/extend"], "the API policy must allow only /v1/extend")

# --- istio.enabled=false: no mesh objects, no istiod rule
check(not of(off, "Sidecar") and not of(off, "AuthorizationPolicy") and not of(off, "PeerAuthentication"), "no Istio objects when istio.enabled=false")
check((15012, "TCP") not in egress_ports(of(off, "NetworkPolicy")[0]["spec"]), "no istiod egress when istio.enabled=false")

if fail:
    print("chart-check FAILED:")
    for f in fail:
        print("  - " + f)
    sys.exit(1)
print("chart-check: rendered mesh, network and pod rules are as expected")
PY
