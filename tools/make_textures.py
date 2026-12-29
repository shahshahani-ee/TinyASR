"""Draws the seamless tiles in ui/textures (shown at half size, so they are sharp on high-density screens)."""
import random
from pathlib import Path

from PIL import Image

OUT = Path(__file__).parent.parent / "ui" / "textures"
SIZE = 320


def tile(name, value):
    """`value(x, y)`: −1 … 1, darker or lighter than the color below, as black or white with that opacity."""
    image = Image.new("LA", (SIZE, SIZE))
    image.putdata([(255 if v > 0 else 0, round(abs(v) * 255 / 3) * 3) for y in range(SIZE) for x in range(SIZE) for v in [value(x, y)]])
    image.save(OUT / name, optimize=True)


def weave(rng):
    """A twill: diagonal ribs of short threads, no two quite the same."""
    rib, thread = 10, 20
    tone = {(a, b): rng.gauss(0, 0.012) for a in range(SIZE // rib) for b in range(SIZE // thread)}

    def value(x, y):
        along = (x + y) % SIZE
        across = (x - y) % rib
        shade = (0.05, 0.075, 0.075, 0.05, 0.02, -0.02, -0.06, -0.09, -0.08, -0.02)[across]
        return shade + tone[((x - y) % SIZE) // rib, along // thread] + rng.gauss(0, 0.012)

    return lambda x, y: 0.55 * value(x, y)


def grain(rng, strength):
    """Paper: soft specks two pixels wide."""
    half = SIZE // 2
    coarse = [[rng.gauss(0, strength) for _ in range(half)] for _ in range(half)]
    return lambda x, y: coarse[y // 2][x // 2] + rng.gauss(0, strength / 2)


rng = random.Random(1)
OUT.mkdir(exist_ok=True)
tile("weave.png", weave(rng))
tile("grain.png", grain(rng, 0.018))
