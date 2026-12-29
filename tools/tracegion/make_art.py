"""Draws Tracegion's logo into every place the app keeps one: the start-up animation (raw/splash.json),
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
from PIL import Image, ImageDraw, ImageFont

RES = "app/src/main/res/"
FONT_FILE = sys.argv[1]
BG = (13, 16, 29)
OPTIONS = ["ORIGINAL", "ARCTIC_BLUE", "EMERALD", "ROSE_GOLD", "COPPER", "GRAPHITE"]


def weight(value):
    buf = io.BytesIO()
    instantiateVariableFont(TTFont(FONT_FILE), {"wght": value}).save(buf)
    return buf.getvalue()


HEAVY, BOLD = weight(800), weight(700)

# The mark, in units around its own centre: a T drawn as a trace, whose bar ends in a separate point.
# (name of the recolourable layer, left, top, right, bottom, corner radius, gradient start, gradient end)
MARK = [
    ("Iris", -39, -66, 39, 140, 39, (0, -66), (0, 140)),
    ("Aqua", -140, -140, 46, -62, 39, (-140, -101), (46, -101)),
    ("Upper fold", 62, -140, 140, -62, 39, (62, -140), (140, -62)),
]
K = 0.5523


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
    for name, l, t, r, b, rad, gs, ge in MARK:
        mask = Image.new("L", img.size)
        ImageDraw.Draw(mask).rounded_rectangle(
            [cx + l * scale, cy + t * scale, cx + r * scale, cy + b * scale], rad * scale, fill=255)
        at = lambda p: (cx + p[0] * scale, cy + p[1] * scale)
        img.paste(gradient(img.size, [rgb(c) for c in palette["logo"][name]], at(gs), at(ge)), (0, 0), mask)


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
        draw_mark(img, 864, 864, 2.9, p)
        save(img, (432, 432), f"drawable-nodpi/ic_launcher_foreground{suffix}.webp")

        img = Image.new("RGBA", (768, 768), BG + (255,))
        draw_mark(img, 384, 384, 1.75, p)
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
        draw_mark(img, 64 * s, 88 * s, 0.25 * s, p)
        img.paste((255, 255, 255, 255), (0, 0, w, h), text_mask((w, h), "TRACEGION", HEAVY, 112 * s, 88 * s, 184 * s, .02))
        img.paste(gradient((w, h), [rgb(c) for c in p["launcher"]], (112 * s, 0), (296 * s, 0)), (0, 0),
                  text_mask((w, h), "LAUNCHER", BOLD, 113 * s, 109 * s, 182 * s, .32))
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


def rounded(l, t, r, b, rad):
    c = rad * K
    return {"c": True,
            "v": [[l + rad, t], [r - rad, t], [r, t + rad], [r, b - rad], [r - rad, b], [l + rad, b], [l, b - rad], [l, t + rad]],
            "i": [[-c, 0], [0, 0], [0, -c], [0, 0], [c, 0], [0, 0], [0, c], [0, 0]],
            "o": [[0, 0], [c, 0], [0, 0], [0, c], [0, 0], [-c, 0], [0, 0], [0, -c]]}


def animation(palettes):
    path = RES + "raw/splash.json"
    data = json.load(open(path))
    # The mark's flight (grow, settle, slide to the left) is the original null layer; everything it carries is ours.
    symbol = next(copy.deepcopy(l) for l in data["layers"] if l["nm"] == "Symbol")
    p = palettes["ORIGINAL"]
    layers = [symbol]
    for i, (name, l, t, r, b, rad, gs, ge) in reversed(list(enumerate(MARK))):
        fill = gradient_fill(p["logo"][name], gs, ge)
        layers.append(shape_layer(name, 10 + i, [group(paths([rounded(l, t, r, b, rad)]) + [fill])],
                                  transform(p=still([FLIGHT_SHIFT, 0, 0])), 1))
    white = {"ty": "fl", "nm": "White", "c": still([1, 1, 1, 1]), "o": still(100), "r": 1}
    for i, glyph in enumerate(outlines("TRACEGION", HEAVY, 558, 766, 758, .02)):
        t = 36 + i * 2
        layers.append(shape_layer(f"Letter {i + 1}", 20 + i, [group(paths(glyph) + [white])],
                                  transform(moving((t, [0]), (t + 12, [100])), moving((t, [-60, 0, 0]), (t + 16, [0, 0, 0])))))
    word = [q for glyph in outlines("LAUNCHER", BOLD, 561, 846, 752, .32) for q in glyph]
    # The app switches these two by layer opacity, so the fade is on the group inside.
    fade = moving((52, [0]), (72, [100]))
    layers.append(shape_layer("LAUNCHER", 40, [group(paths(word) + [white], fade)], transform()))
    layers.append(shape_layer("LAUNCHER_COLOR", 41, [
        group(paths(word) + [gradient_fill(p["launcher"], (561, 0), (1313, 0))], fade)], transform(still(0))))
    data["layers"], data["assets"] = layers, []
    json.dump(data, open(path, "w"), separators=(",", ":"))


SPLASH_FIT = 0.801  # Android draws the still this much larger than the animation.
FLIGHT_SHIFT = 15.5  # The original flight starts this far left of centre.
if __name__ == "__main__":
    palettes = json.load(open(RES + "raw/splash_palettes.json"))
    stills(palettes)
    animation(palettes)
