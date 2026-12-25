#!/usr/bin/env python3
"""Scores the scenes the app picked against manifest.csv. Usage: report.py <scenes.csv> [<per-photo out.csv>]
right   = the camera card names an accepted scene
unclear = the card says "Scene unclear" or "General", so the app stays neutral
wrong   = the card names a scene that isn't in the photo"""
import collections, csv, os, sys

here = os.path.dirname(os.path.abspath(__file__))
truth = {r["id"]: r for r in csv.DictReader(open(os.path.join(here, "manifest.csv")))}

def outcome(accept, shown):
    if shown in accept: return "right"
    return "unclear" if shown in ("UNCLEAR", "GENERAL") else "wrong"

def main():
    rows = list(csv.DictReader(open(sys.argv[1])))
    for shift, dim in (("0.0", False), ("-2.0", False), ("2.0", False), ("0.0", True)):
        c = collections.Counter(outcome(truth[r["id"]]["accept"].split("|"), r["shown"]) for r in rows if r["ev_shift"] == shift and r["id"].endswith("-dim") == dim)
        if not c: continue
        n = sum(c.values())
        print(f"{'simulated dim close-ups' if dim else 'photos'}, light {float(shift):+.0f} EV: {n} photos, " + ", ".join(f"{k} {c[k]} ({100 * c[k] / n:.1f}%)" for k in ("right", "unclear", "wrong")))
    sets = collections.defaultdict(collections.Counter); as_what = collections.defaultdict(collections.Counter)
    out = []
    for r in rows:
        if r["ev_shift"] != "0.0": continue
        t = truth[r["id"]]; o = outcome(t["accept"].split("|"), r["shown"])
        sets[t["set"]][o] += 1; out.append((r["id"], t["set"], t["accept"], t["light"], r["subject"], r["confidence"], r["shown"], o))
        if o == "wrong": as_what[t["set"]][r["shown"]] += 1
    print(f"\n{'set':14}{'n':>4}{'right':>7}{'unclear':>9}{'wrong':>7}  wrong as")
    for s, c in sorted(sets.items(), key=lambda x: x[1]["right"] / sum(x[1].values())):
        n = sum(c.values())
        print(f"{s:14}{n:4}{100 * c['right'] / n:6.0f}%{100 * c['unclear'] / n:8.0f}%{100 * c['wrong'] / n:6.0f}%  " + ", ".join(f"{k} {v}" for k, v in as_what[s].most_common(5)))
    if len(sys.argv) > 2:
        w = csv.writer(open(sys.argv[2], "w", newline="")); w.writerow("id,set,accept,light,subject,confidence,shown,outcome".split(",")); w.writerows(sorted(out))

if __name__ == "__main__": main()
