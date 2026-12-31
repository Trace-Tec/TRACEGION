"""Draws Monolith's logo into every place the app keeps one: the start-up animation (raw/splash.json),
the splash still, the app icons and the TV banners, in each icon colour.

Run from the repository root: python3 tools/tracegion/make_art.py <Montserrat variable font .ttf>
Needs: pip install pillow fonttools. Montserrat is under the SIL Open Font License.
"""
import copy
import io
import json
import sys

from fontTools.pens.basePen import BasePen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from PIL import Image, ImageDraw, ImageFilter, ImageFont

RES = "app/src/main/res/"
FONT_FILE = sys.argv[1]
BG = (4, 6, 13)
NAME = "MONOLITH"
OPTIONS = ["ORIGINAL", "ARCTIC_BLUE", "EMERALD", "ROSE_GOLD", "COPPER", "GRAPHITE"]


def weight(value):
    buf = io.BytesIO()
    instantiateVariableFont(TTFont(FONT_FILE), {"wght": value}).save(buf)
    return buf.getvalue()


HEAVY = weight(800)


def baseline(middle, width, spacing=.02):
    """Where the name, [width] wide, stands for its capitals to be centred on [middle]: level with the mark."""
    font = TTFont(io.BytesIO(HEAVY))
    glyphs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    px = width / (sum(glyphs[cmap[ord(c)]].width for c in NAME) / upm + spacing * (len(NAME) - 1))
    return middle + px * font["OS/2"].sCapHeight / upm / 2

# The mark, in units around its own centre: a monolith of steel seen from below, one edge towards the viewer, with light
# along its outline. (name of the recolourable layer, or None for plain steel; corners; colours; gradient start and end)
STEEL_LEFT = ["#3D4B6B", "#7FA3C9", "#22304C", "#6FE3F2", "#1B2A45"]
STEEL_FRONT = ["#7E6BC9", "#C9CFF2", "#FFFFFF", "#A9B6D2", "#F2F6FF", "#5A5F86"]
MARK = [
    ("Aqua", [(-67, 131), (-22, 150), (-28, -152), (-59, -129)], None, (0, -140), (0, 140)),
    ("Iris", [(-28, 150), (69, 129), (58, -127), (-34, -152)], None, (0, -140), (0, 140)),
    (None, [(-59, 125), (-22, 141), (-28, -141), (-52, -122)], STEEL_LEFT, (0, -140), (0, 140)),
    (None, [(-22, 141), (61, 123), (51, -120), (-28, -141)], STEEL_FRONT, (-10, -140), (24, 140)),
    ("Upper fold", [(-24.5, 140), (-19.5, 140), (-25.5, -140), (-30.5, -140)], None, (0, -140), (0, 140)),
]


def rgb(hex_colour):
    return tuple(int(hex_colour[i:i + 2], 16) for i in (1, 3, 5))


# ---- Stills ----
def gradient(size, colours, start, end):
    """A size[0] x size[1] picture with [colours] spread evenly from start to end."""
    w, h = size
    dx, dy = end[0] - start[0], end[1] - start[1]
    length = dx * dx + dy * dy
    n = 128
    ramp = Image.new("RGB", (n, n))
    px = ramp.load()
    for y in range(n):
        for x in range(n):
            t = (((x + .5) / n * w - start[0]) * dx + ((y + .5) / n * h - start[1]) * dy) / length
            t = min(max(t, 0), 1) * (len(colours) - 1)
            i = min(int(t), len(colours) - 2)
            px[x, y] = tuple(round(a + (b - a) * (t - i)) for a, b in zip(colours[i], colours[i + 1]))
    return ramp.resize(size, Image.BICUBIC).convert("RGBA")


def draw_mark(img, cx, cy, scale, palette):
    at = lambda p: (cx + p[0] * scale, cy + p[1] * scale)
    # Its light on the dark behind it.
    for name in ("Aqua", "Iris"):
        corners = next(m[1] for m in MARK if m[0] == name)
        mask = Image.new("L", img.size)
        ImageDraw.Draw(mask).polygon([at(p) for p in corners], fill=255)
        wide = mask.filter(ImageFilter.GaussianBlur(34 * scale)).point(lambda v: int(v * .75))
        img.paste(Image.new("RGBA", img.size, rgb(palette["logo"][name][len(palette["logo"][name]) // 2]) + (255,)), (0, 0), wide)
    for name, corners, colours, gs, ge in MARK:
        mask = Image.new("L", img.size)
        ImageDraw.Draw(mask).polygon([at(p) for p in corners], fill=255)
        img.paste(gradient(img.size, [rgb(c) for c in colours or palette["logo"][name]], at(gs), at(ge)), (0, 0), mask)


def text_mask(size, text, font_bytes, x, baseline, width, spacing):
    """[text] as a mask, [width] wide; [spacing] is the letter gap as a share of the font size."""
    probe = ImageFont.truetype(io.BytesIO(font_bytes), 1000)
    px = 1000 * width / (sum(probe.getlength(c) for c in text) + 1000 * spacing * (len(text) - 1))
    font = ImageFont.truetype(io.BytesIO(font_bytes), px)
    mask = Image.new("L", size)
    d = ImageDraw.Draw(mask)
    for c in text:
        d.text((x, baseline), c, fill=255, font=font, anchor="ls")
        x += font.getlength(c) + px * spacing
    return mask


def save(img, size, path):
    img.resize(size, Image.LANCZOS).save(RES + path, "WEBP", quality=95, method=6)


def stills(palettes):
    for option in OPTIONS:
        p = palettes[option]
        suffix = "" if option == "ORIGINAL" else "_" + option.lower()

        img = Image.new("RGBA", (1728, 1728))
        draw_mark(img, 864, 864, 3.1, p)
        save(img, (432, 432), f"drawable-nodpi/ic_launcher_foreground{suffix}.webp")

        img = Image.new("RGBA", (768, 768), BG + (255,))
        draw_mark(img, 384, 384, 2.05, p)
        save(img, (192, 192), f"mipmap-xxxhdpi/ic_launcher{suffix}.webp")

        s = 4
        w, h = 320 * s, 180 * s
        img = Image.new("RGBA", (w, h), BG + (255,))
        glow = Image.new("L", (64, 36))
        gp = glow.load()
        for y in range(36):
            for x in range(64):
                d = ((x - 32) / 26) ** 2 + ((y - 38) / 20) ** 2
                gp[x, y] = int(95 * max(0, 1 - d) ** 1.5)
        img.paste(Image.new("RGBA", (w, h), rgb(p["launcher"][-1]) + (255,)), (0, 0), glow.resize((w, h), Image.BICUBIC))
        draw_mark(img, 52 * s, 88 * s, 0.38 * s, p)
        # The name in polished steel, split by its horizon.
        steel = gradient((w, h), [rgb(c) for c in ("#FFFFFF", "#C3CFE4", "#8796B5", "#F0F6FF")], (0, 74 * s), (0, 102 * s))
        img.paste(steel, (0, 0), text_mask((w, h), NAME, HEAVY, 92 * s, baseline(88 * s, 206 * s), 206 * s, .05))
        save(img.convert("RGB"), (320, 180), f"mipmap-xhdpi/banner{suffix}.webp")

    img = Image.new("RGBA", (1540, 1540))
    # Sized to match the animation's first frame, so the one runs into the other.
    draw_mark(img, 770, 770, 3.249 * 1540 / 1536 * SPLASH_FIT, palettes["ORIGINAL"])
    save(img, (770, 770), "drawable-nodpi/ic_splash_logo.webp")


# ---- Animation ----
class Outline(BasePen):
    def __init__(self, glyphs, scale, dx, dy):
        super().__init__(glyphs)
        self.s, self.dx, self.dy, self.paths = scale, dx, dy, []

    def pt(self, p):
        return [round(self.dx + p[0] * self.s, 2), round(self.dy - p[1] * self.s, 2)]

    def _moveTo(self, p):
        self.paths.append({"v": [self.pt(p)], "i": [[0, 0]], "o": [[0, 0]], "c": True})

    def _lineTo(self, p):
        q = self.paths[-1]
        q["v"].append(self.pt(p)); q["i"].append([0, 0]); q["o"].append([0, 0])

    def _curveToOne(self, a, b, c):
        q = self.paths[-1]
        a, b, c, last = self.pt(a), self.pt(b), self.pt(c), q["v"][-1]
        q["o"][-1] = [round(a[0] - last[0], 2), round(a[1] - last[1], 2)]
        q["v"].append(c); q["i"].append([round(b[0] - c[0], 2), round(b[1] - c[1], 2)]); q["o"].append([0, 0])

    def _closePath(self):
        q = self.paths[-1]
        if len(q["v"]) > 1 and q["v"][0] == q["v"][-1]:
            q["i"][0] = q["i"][-1]
            for k in "vio":
                q[k].pop()


def outlines(text, font_bytes, x, baseline, width, spacing):
    font = TTFont(io.BytesIO(font_bytes))
    glyphs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    names = [cmap[ord(c)] for c in text]
    px = width / (sum(glyphs[n].width for n in names) / upm + spacing * (len(names) - 1))
    for n in names:
        pen = Outline(glyphs, px / upm, x, baseline)
        glyphs[n].draw(pen)
        yield pen.paths
        x += glyphs[n].width * px / upm + px * spacing


def still(v):
    return {"a": 0, "k": v}


def moving(*keys):
    ease = {"i": {"x": .3, "y": 1}, "o": {"x": .3, "y": 0}}
    # The last keyframe has no easing: with it, some players draw nothing.
    return {"a": 1, "k": [dict({"t": t, "s": v}, **(ease if i < len(keys) - 1 else {})) for i, (t, v) in enumerate(keys)]}


def transform(o=None, p=None):
    return {"a": still([0, 0, 0]), "o": o or still(100), "r": still(0), "s": still([100, 100, 100]), "p": p or still([0, 0, 0])}


def paths(items):
    return [{"ty": "sh", "nm": "Path", "ks": still(p)} for p in items]


def gradient_fill(colours, start, end):
    stops = []
    for i, c in enumerate(colours):
        stops += [round(i / (len(colours) - 1), 4)] + [round(v / 255, 4) for v in rgb(c)]
    return {"ty": "gf", "nm": "Gradient", "t": 1, "r": 1, "o": still(100),
            "g": {"p": len(colours), "k": still(stops)}, "s": still(list(start)), "e": still(list(end))}


def group(items, opacity=None):
    tr = {"ty": "tr", "a": still([0, 0]), "p": still([0, 0]), "s": still([100, 100]), "r": still(0), "o": opacity or still(100)}
    return {"ty": "gr", "nm": "Group", "it": items + [tr]}


def shape_layer(name, ind, shapes, ks, parent=None):
    layer = {"ddd": 0, "ind": ind, "ty": 4, "nm": name, "sr": 1, "ao": 0, "ip": 0, "op": 132, "st": 0, "bm": 0,
             "ks": ks, "shapes": shapes}
    if parent:
        layer["parent"] = parent
    return layer


def polygon(corners):
    none = [[0, 0]] * len(corners)
    return {"c": True, "v": [list(c) for c in corners], "i": none, "o": none}


def animation(palettes):
    path = RES + "raw/splash.json"
    data = json.load(open(path))
    # The mark's flight (grow, settle, slide to the left) is the original null layer; everything it carries is ours.
    symbol = next(copy.deepcopy(l) for l in data["layers"] if l["nm"] == "Symbol")
    p = palettes["ORIGINAL"]
    layers = [symbol]
    for i, (name, corners, colours, gs, ge) in reversed(list(enumerate(MARK))):
        fill = gradient_fill(colours or p["logo"][name], gs, ge)
        layers.append(shape_layer(name or f"Steel {i}", 10 + i, [group(paths([polygon(corners)]) + [fill])],
                                  transform(p=still([FLIGHT_SHIFT, 0, 0])), 1))
    white = {"ty": "fl", "nm": "White", "c": still([1, 1, 1, 1]), "o": still(100), "r": 1}
    for i, glyph in enumerate(outlines(NAME, HEAVY, 520, baseline(768, 790), 790, .05)):
        t = 36 + i * 2
        layers.append(shape_layer(f"Letter {i + 1}", 20 + i, [group(paths(glyph) + [white])],
                                  transform(moving((t, [0]), (t + 12, [100])), moving((t, [-60, 0, 0]), (t + 16, [0, 0, 0])))))
    data["layers"], data["assets"] = layers, []
    json.dump(data, open(path, "w"), separators=(",", ":"))


SPLASH_FIT = 0.801  # Android draws the still this much larger than the animation.
FLIGHT_SHIFT = 26  # The original flight starts this far left of centre.
if __name__ == "__main__":
    palettes = json.load(open(RES + "raw/splash_palettes.json"))
    stills(palettes)
    animation(palettes)
