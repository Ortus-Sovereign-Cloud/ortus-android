#!/usr/bin/env python3
"""Fails when the app asked the test server for the same thing in a loop.

A screen that is made again and again (SwiftUI rebuilding what is open,
a Compose screen recomposed with new state) loads its data each time: the
person sees a screen that never settles, and the server sees one address
asked for many times a second. The UI tests only look at the screen at
the moments they check; this reads the server's access log (one JSON line
per request) after all of them and fails on any address the app asked for
more than MAX times within WINDOW seconds (writes: WRITE_MAX, as
typing saves as it goes and all of mail goes through one address).

The tests' own calls to the server (curl, the iOS test runner) are left
out: only the app's requests count.

    python3 tools/request-loops.py "$ORTUS_LOG" [--window 10] [--max 12]
"""
import argparse
import collections
import datetime
import json
import sys

parser = argparse.ArgumentParser()
parser.add_argument("log")
parser.add_argument("--window", type=int, default=10, help="seconds")
parser.add_argument("--max", type=int, default=12, help="loads (GET) of one address in a window")
parser.add_argument("--write-max", type=int, default=40, help="writes to one address in a window")
args = parser.parse_args()

TESTS = ("curl/", "Runner", "python-requests", "Python-urllib")

times = collections.defaultdict(list)
with open(args.log, encoding="utf-8", errors="replace") as f:
    for line in f:
        line = line.strip()
        if not line.startswith("{"):
            continue
        try:
            r = json.loads(line)
        except ValueError:
            continue
        path, at = r.get("path"), r.get("time")
        if not path or not at:
            continue
        agent = r.get("user_agent") or ""
        if any(t in agent for t in TESTS):
            continue
        when = datetime.datetime.fromisoformat(at.replace("Z", "+00:00")).timestamp()
        times[(r.get("method", "GET"), path.split("?")[0])].append(when)

worst = []
for key, seen in times.items():
    seen.sort()
    most, start = 0, 0
    for end, t in enumerate(seen):
        while t - seen[start] >= args.window:
            start += 1
        most = max(most, end - start + 1)
    worst.append((most, key))
worst.sort(reverse=True)

for most, (method, path) in worst[:5]:
    print(f"request-loops: {most:3d} in {args.window}s  {method} {path}")
looping = [(m, k) for m, k in worst if m > (args.max if k[0] == "GET" else args.write_max)]
if looping:
    for most, (method, path) in looping:
        print(f"request-loops: {method} {path} was asked for {most} times within {args.window} s (at most {args.max if method == 'GET' else args.write_max}): a screen is loading in a loop", file=sys.stderr)
    sys.exit(1)
print(f"request-loops: no address loaded more than {args.max} times (or written {args.write_max}) within {args.window} s ({sum(len(v) for v in times.values())} requests from the app)")
