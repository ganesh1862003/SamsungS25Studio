#!/usr/bin/env python3
"""Lists the photos of manifest-2.csv that have no recording yet in todo.csv, so that new photos don't repeat the old ones."""
import csv, gzip, json, os
D = os.path.dirname(os.path.abspath(__file__)) + "/"
done = {json.loads(l)["id"] for l in gzip.open(D + "observations-2.jsonl.gz", "rt")} if os.path.exists(D + "observations-2.jsonl.gz") else set()
rows = list(csv.reader(open(D + "manifest-2.csv")))
left = [r for r in rows[1:] if r[0] not in done]
csv.writer(open(D + "todo.csv", "w", newline=""), lineterminator="\n").writerows([rows[0]] + left)
print(f"{len(left)} of {len(rows) - 1} photos to record")
