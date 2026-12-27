#!/usr/bin/env python3
"""Scores the scenes the app picked. Usage: report.py <scenes.csv> [--new | --fresh | --round3 | --all]
Only the "test-" photos count, which nothing was learned from. --new scores the "test-new-" photos instead, chosen after
the first score had pointed at people, vehicles and plants. --all adds the photos the weights were learned from.
right   = the camera card names exactly a scene that was judged by eye to be in the photo
unclear = the card says "Scene unclear" or "General", so the app stays neutral
broad   = a related but less exact name, such as Animal for a cat or Person for a group
wrong   = any other scene"""
import collections, csv, os, sys

here = os.path.dirname(os.path.abspath(__file__))
truth = {r["id"]: r for f in ("manifest.csv", "manifest-2.csv") for r in csv.DictReader(open(os.path.join(here, f)))}
KINDS = ("right", "unclear", "broad", "wrong")
RELATED = {"PET": "ANIMAL", "BIRD": "ANIMAL", "ANIMAL": "PET", "PERSON": "GROUP", "GROUP": "PERSON", "DRINK": "FOOD",
           "FOOD": "DRINK", "FIREWORKS": "EVENT", "STREET": "CITYSCAPE BUILDING", "CITYSCAPE": "BUILDING STREET", "SPORT": "PERSON GROUP"}

def outcome(t, shown):
    exact = t["exact"].split("|")
    if shown in exact or (exact == ["GENERAL"] and shown == "UNCLEAR"): return "right"
    if shown in ("UNCLEAR", "GENERAL"): return "unclear"
    return "broad" if any(shown in RELATED.get(e, "").split() for e in exact) else "wrong"

def main():
    path = [a for a in sys.argv[1:] if not a.startswith("--")][0]
    def counts(set_):
        if "--all" in sys.argv: return True
        if "--fresh" in sys.argv: return set_.startswith("fresh-")
        if "--round3" in sys.argv: return set_.startswith("round3-")
        return set_.startswith("test-") and set_.startswith("test-new-") == ("--new" in sys.argv)
    rows = [r for r in csv.DictReader(open(path)) if r["id"] in truth and counts(truth[r["id"]]["set"])]
    for shift, dim in (("0.0", False), ("-2.0", False), ("2.0", False), ("0.0", True)):
        c = collections.Counter(outcome(truth[r["id"]], r["shown"]) for r in rows if r["ev_shift"] == shift and r["id"].endswith("-dim") == dim)
        if not c: continue
        n = sum(c.values())
        print(f"{'simulated dim close-ups' if dim else 'photos'}, light {float(shift):+.0f} EV: {n} photos, " + ", ".join(f"{k} {100 * c[k] / n:.1f}%" for k in KINDS))
    sets = collections.defaultdict(collections.Counter); as_what = collections.defaultdict(collections.Counter)
    for r in rows:
        if r["ev_shift"] != "0.0": continue
        t = truth[r["id"]]; o = outcome(t, r["shown"]); sets[t["set"]][o] += 1
        if o in ("broad", "wrong"): as_what[t["set"]][r["shown"]] += 1
    print(f"\n{'set':22}{'n':>4}" + "".join(f"{k:>9}" for k in KINDS) + "  shown instead")
    for s, c in sorted(sets.items(), key=lambda x: x[1]["right"] / sum(x[1].values())):
        n = sum(c.values())
        print(f"{s:22}{n:4}" + "".join(f"{100 * c[k] / n:8.0f}%" for k in KINDS) + "  " + ", ".join(f"{k} {v}" for k, v in as_what[s].most_common(4)))
    base = [c for s, c in sets.items() if "-dim-" not in s]
    print(f"\naverage over {len(base)} scenes: " + ", ".join(f"{k} {100 * sum(c[k] / sum(c.values()) for c in base) / len(base):.1f}%" for k in KINDS))

if __name__ == "__main__": main()
