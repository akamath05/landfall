"""Time the API's main queries against a running stack.

    python3 scripts/latency.py [--base http://localhost:8080] [-n 200] [--actions 50]

Each query runs a few times to warm up, then n times; prints p50/p95/p99 in ms.
--actions also times the evacuate action on that many hospitals in Alaska. It
changes data, so only use it on a local stack you will reset.
"""

import argparse
import json
import statistics
import time
import urllib.request

QUERIES = {
    "search 'ian'": "/api/search?q=ian&limit=20",
    "search hospitals, filtered": "/api/search?q=memorial&type=Hospital&filter=state:FL&limit=20",
    "hospitals within 50 mi": "/api/near?type=Hospital&lat=26.6&lon=-82.2&radiusMi=50",
    "hospitals in 64 kt swath": "/api/within?type=Hospital&shapeType=WindSwath&shapeId=AL092022-64",
    "shelters in 64 kt swath": "/api/within?type=Shelter&shapeType=WindSwath&shapeId=AL092022-64&limit=5000",
    "object + link counts": "/api/objects/Hospital/100244",
    "storm -> counties (geometry)": "/api/objects/Storm/AL092022/links/stormAffectsCounty?limit=5000",
}


def get(base, path):
    with urllib.request.urlopen(base + path) as r:
        return r.read()


def timed(fn):
    t = time.perf_counter()
    fn()
    return (time.perf_counter() - t) * 1000


def report(name, ms):
    ms = sorted(ms)
    q = statistics.quantiles(ms, n=100)
    print(f"{name:32s} p50 {q[49]:6.1f}  p95 {q[94]:6.1f}  p99 {q[98]:6.1f}  ms  (n={len(ms)})")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://localhost:8080")
    ap.add_argument("-n", type=int, default=200)
    ap.add_argument("--actions", type=int, default=0)
    args = ap.parse_args()

    for name, path in QUERIES.items():
        for _ in range(10):
            get(args.base, path)
        report(name, [timed(lambda: get(args.base, path)) for _ in range(args.n)])

    if args.actions:
        hits = json.loads(get(args.base, f"/api/search?type=Hospital&filter=state:AK&limit={args.actions}"))["hits"]
        times = []
        for h in hits:
            body = json.dumps({"objectId": h["id"], "parameters": {"reason": "latency test"}}).encode()
            req = urllib.request.Request(
                args.base + "/api/actions/markEvacuating",
                data=body,
                headers={"Content-Type": "application/json", "X-Landfall-User": "latency"},
            )
            times.append(timed(lambda: urllib.request.urlopen(req).read()))
        report("evacuate action (write path)", times)


if __name__ == "__main__":
    main()
