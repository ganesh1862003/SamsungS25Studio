"""Frozen features of the larger models, for the learning photos (f_), the earlier test photos (d_), the fresh ones (r_) and
the two pools (p_, q_).
features.py <timm model> ..."""
import csv, json, os, sys
import numpy as np
from feat import feats
from head import R
rows = [r for f in ("manifest.csv", "manifest-2.csv") for r in csv.DictReader(open(R + f))]
sets = {"f": [r["id"] for r in rows if not r["set"].startswith(("test-", "fresh-", "round3-"))], "d": [r["id"] for r in rows if r["set"].startswith("test-")],
        "r": [r["id"] for r in rows if r["set"].startswith("fresh-")],
        "p": sorted(json.load(open("pool.json"))), "q": list(json.load(open("pool2.json")))}
np.save("ids_learn.npy", sets["f"]); np.save("ids_dev.npy", sets["d"]); np.save("ids_pool.npy", sets["p"]); np.save("ids_fresh.npy", sets["r"]); np.save("ids_pool2.npy", sets["q"])
for name in sys.argv[1:]:
    for k, ids in sets.items():
        out = f"{k}_{name.split('.')[0]}.npy"
        if not os.path.exists(out):
            np.save(out, feats(name, [(f"pool/{i}.jpg", False) if k in "pq" else (f"lab/{i.removesuffix('-dim')}.jpg", i.endswith("-dim")) for i in ids]))
