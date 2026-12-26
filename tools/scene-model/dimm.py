"""dim() from auto-scene-score/fetch.py: a simulated dim, noisy, zoomed-in preview frame."""
import os
import numpy as np
from PIL import Image, ImageFilter
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "auto-scene-score", "fetch.py")).read()
exec(src[src.index("def dim("):src.index("def fetch(")])
