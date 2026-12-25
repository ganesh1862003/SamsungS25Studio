#!/usr/bin/env python3
"""Downloads the scored photos (Open Images V7 test set, listed as CC BY 2.0) and crops them to the
camera preview's shape. Usage: fetch.py <manifest.csv> <out dir> [<shard> <shards>]
The photos are never committed; credits.csv has each author, title, licence and source page."""
import csv, io, os, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageOps

manifest, out = sys.argv[1:3]
shard, shards = (int(sys.argv[3]), int(sys.argv[4])) if len(sys.argv) > 3 else (0, 1)
os.makedirs(out, exist_ok=True)

def fetch(i):
    url = f"https://open-images-dataset.s3.amazonaws.com/test/{i}.jpg"
    for attempt in range(4):
        try:
            data = urllib.request.urlopen(url, timeout=30).read()
            break
        except OSError:
            if attempt == 3: raise
            time.sleep(2 ** attempt)
    im = Image.open(io.BytesIO(data)).convert("RGB")
    ImageOps.fit(im, (640, 480) if im.width >= im.height else (480, 640), Image.LANCZOS).save(f"{out}/{i}.jpg", quality=95)

ids = [r["id"] for r in csv.DictReader(open(manifest))][shard::shards]
with ThreadPoolExecutor(8) as ex: list(ex.map(fetch, ids))
print(f"{len(ids)} photos in {out}")
