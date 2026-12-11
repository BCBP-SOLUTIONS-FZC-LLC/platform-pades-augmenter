#!/usr/bin/env python3
"""Closed-loop load against POST /v1/extend with N concurrent workers for D seconds.
usage: load.py <base-url> <pdf> <workers> <seconds>   (prints one JSON object)"""
import http.client, json, statistics, sys, threading, time
from urllib.parse import urlparse
base, pdf, workers, secs = sys.argv[1], open(sys.argv[2], "rb").read(), int(sys.argv[3]), float(sys.argv[4])
u = urlparse(base)
lat, codes, lock = [], {}, threading.Lock()
stop = time.time() + secs

def worker():
    c = http.client.HTTPConnection(u.hostname, u.port, timeout=30)
    while time.time() < stop:
        t0 = time.perf_counter()
        try:
            c.request("POST", "/v1/extend", pdf, {"Content-Type": "application/pdf"})
            r = c.getresponse(); r.read(); code = r.status
        except Exception:
            code = 0; c.close(); c = http.client.HTTPConnection(u.hostname, u.port, timeout=30)
        dt = time.perf_counter() - t0
        with lock:
            codes[code] = codes.get(code, 0) + 1
            if code == 200: lat.append(dt)

ts = [threading.Thread(target=worker) for _ in range(workers)]
t0 = time.time()
[t.start() for t in ts]; [t.join() for t in ts]
el = time.time() - t0
lat.sort()
q = lambda p: lat[min(len(lat) - 1, int(p * len(lat)))] if lat else None
print(json.dumps({"workers": workers, "seconds": round(el, 1), "ok": len(lat), "codes": codes,
                  "rps": round(len(lat) / el, 2), "p50": q(.50), "p95": q(.95), "p99": q(.99), "max": lat[-1] if lat else None}))
