"""Frozen features of the larger models, for the learning photos (f_), the earlier test photos (d_) and the pool (p_).
features.py <timm model> ..."""
import csv, json, os, sys
import numpy as np
from feat import feats
from head import R
rows = [r for f in ("manifest.csv", "manifest-2.csv") for r in csv.DictReader(open(R + f))]
sets = {"f": [r["id"] for r in rows if not r["set"].startswith(("test-", "fresh-", "round3-"))], "d": [r["id"] for r in rows if r["set"].startswith("test-")],
        "p": sorted(json.load(open("pool.json")))}
np.save("ids_learn.npy", sets["f"]); np.save("ids_dev.npy", sets["d"]); np.save("ids_pool.npy", sets["p"])
for name in sys.argv[1:]:
    for k, ids in sets.items():
        out = f"{k}_{name.split('.')[0]}.npy"
        if not os.path.exists(out):
            np.save(out, feats(name, [(f"pool/{i}.jpg", False) if k == "p" else (f"lab/{i.removesuffix('-dim')}.jpg", i.endswith("-dim")) for i in ids]))
