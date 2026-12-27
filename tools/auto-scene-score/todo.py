#!/usr/bin/env python3
"""Lists the photos of manifest-2.csv that have no recording yet in todo.csv, so that new photos don't repeat the old ones.
The learning photos keep their recordings in observations-2.jsonl.gz, which learn.py reads. observations-3.jsonl.gz has the
photos that are only scored, as the app sees them now: delete it after a model change."""
import csv, gzip, json, os
D = os.path.dirname(os.path.abspath(__file__)) + "/"
f = D + "observations-3.jsonl.gz"
done = {json.loads(l)["id"] for l in gzip.open(f, "rt")} if os.path.exists(f) else set()
rows = list(csv.reader(open(D + "manifest-2.csv")))
left = [r for r in rows[1:] if r[0] not in done and r[1].startswith(("test-", "fresh-", "round3-"))]
csv.writer(open(D + "todo.csv", "w", newline=""), lineterminator="\n").writerows([rows[0]] + left)
print(f"{len(left)} photos to record")
