#!/usr/bin/env python3
"""Downloads the scored photos (Open Images, listed as CC BY 2.0, and public domain photos from PD12M) and crops them to the
camera preview's shape. Usage: fetch.py <manifest.csv> <out dir> [<shard> <shards>]
An id ending in "-dim" is the same photo as a dim, zoomed-in preview frame (see dim()).
The photos are never committed; credits.csv and sources-2.csv have the licence and source."""
import csv, io, os, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image, ImageFilter, ImageOps
Image.MAX_IMAGE_PIXELS = None

manifest, out = sys.argv[1:3]
shard, shards = (int(sys.argv[3]), int(sys.argv[4])) if len(sys.argv) > 3 else (0, 1)
os.makedirs(out, exist_ok=True)

def dim(im, seed):
    """A simulated indoor preview frame at high ISO: closer crop, darker, warmer, soft and noisy."""
    w, h = im.size
    im = im.crop((int(w * .15), int(h * .15), int(w * .85), int(h * .85))).resize((w, h), Image.LANCZOS).filter(ImageFilter.GaussianBlur(1.3))
    rng = np.random.default_rng(seed)
    a = (np.asarray(im, np.float32) / 255) ** 2.2 * 0.55 * np.array([1.08, 1.0, 0.78], np.float32)
    a = a + rng.normal(0, 1, a.shape).astype(np.float32) * np.sqrt(a * 0.0035 + 0.00002)
    return Image.fromarray((np.clip(a, 0, 1) ** (1 / 2.2) * 255 + 0.5).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.6))

def fetch(i):
    source = i.removesuffix("-dim")
    url = URL.get(source) or f"https://open-images-dataset.s3.amazonaws.com/test/{source}.jpg"
    for attempt in range(4):
        try:
            data = urllib.request.urlopen(url, timeout=60).read()
            break
        except OSError:
            if attempt == 3: raise
            time.sleep(2 ** attempt)
    im = Image.open(io.BytesIO(data)).convert("RGB")
    im = ImageOps.fit(im, (640, 480) if im.width >= im.height else (480, 640), Image.LANCZOS)
    if i.endswith("-dim"): im = dim(im, int(source.lstrip("p"), 16) % 2**32)
    im.save(f"{out}/{i}.jpg", quality=95)

# manifest-2.csv's photos: id and address
src = os.path.join(os.path.dirname(manifest), "sources-2.csv")
URL = {r["id"]: r["url"] for r in csv.DictReader(open(src))} if os.path.exists(src) else {}
ids = [r["id"] for r in csv.DictReader(open(manifest))][shard::shards]
with ThreadPoolExecutor(8) as ex: list(ex.map(fetch, ids))
print(f"{len(ids)} photos in {out}")
