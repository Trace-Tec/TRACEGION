"""Shows the services' wide logos as TMDB has them (its TV networks), white on each service's colour, as the What's New
page draws them. Needs TMDB_API_KEY and Pillow; prints the sheet for the log, never the key."""
import base64, io, json, os, sys, urllib.parse, urllib.request

from PIL import Image, ImageDraw

KEY = os.environ.get("TMDB_API_KEY", "")
WANT = {
    "Netflix": ([213], "E50914"), "Prime Video": ([1024], "0578FF"), "HBO Max": ([3186, 8304, 49], "5A1FD1"), "Apple TV": ([2552], "2B2B2E"),
    "Disney+": ([2739], "0B2A8A"), "Hulu": ([453], "0F9F57"), "Paramount+": ([4330], "0064FF"), "Peacock": ([3353], "1D1D1F"),
    "Discovery+": ([4353], "1B3FC4"), "MGM+": ([6219, 922], "8A6A1F"), "AMC+": ([4661, 174], "26262A"), "Starz": ([318], "0E3B43"), "Crunchyroll": ([1112], "F47521"),
}


def get(url):
    with urllib.request.urlopen(url, timeout=20) as r:
        return r.read()


def ask(path, **q):
    try:
        return json.loads(get("https://api.themoviedb.org/3/" + path + "?" + urllib.parse.urlencode({**q, "api_key": KEY})))
    except Exception as e:
        return {"error": f"{type(e).__name__} {getattr(e, 'code', '')}"}


def main():
    rows = []
    for name, (ids, colour) in WANT.items():
        for i in ids:
            d = ask(f"network/{i}")
            logos = ask(f"network/{i}/images").get("logos", [])
            print(name, i, d.get("name"), d.get("logo_path"), d.get("error", ""), [(l["file_path"], l["width"], l["height"]) for l in logos][:6])
            paths = list(dict.fromkeys(([d["logo_path"]] if d.get("logo_path") else []) + [l["file_path"] for l in logos]))[:3]
            rows.append((f"{name} {i}", colour, [p.replace(".svg", ".png") for p in paths]))
        for t in ("company",):
            found = ask(f"search/{t}", query=name).get("results", [])[:4]
            print("   companies:", [(c["id"], c["name"], c["logo_path"]) for c in found])
    sheet = Image.new("RGB", (1500, 110 * len(rows)), "#0b0e18")
    draw = ImageDraw.Draw(sheet)
    for y, (label, colour, paths) in enumerate(rows):
        draw.text((6, y * 110 + 48), label, fill="white")
        for x, p in enumerate(paths):
            try:
                im = Image.open(io.BytesIO(get("https://image.tmdb.org/t/p/w500" + p))).convert("RGBA")
            except Exception as e:
                print(label, p, type(e).__name__)
                continue
            a = im.getchannel("A")
            print("  ", label, p, im.size, "see-through" if a.getextrema()[0] == 0 else "SOLID")
            im.thumbnail((150, 52))
            left = 130 + x * 450
            draw.rounded_rectangle((left, y * 110 + 6, left + 210, y * 110 + 102), 48, fill="#e8e8e8")
            sheet.paste(im, (left + 105 - im.width // 2, y * 110 + 54 - im.height // 2), im)
            draw.rounded_rectangle((left + 220, y * 110 + 6, left + 430, y * 110 + 102), 48, fill="#" + colour)
            sheet.paste(Image.new("RGBA", im.size, "white"), (left + 325 - im.width // 2, y * 110 + 54 - im.height // 2), im.getchannel("A"))
    out = io.BytesIO()
    sheet.save(out, "PNG")
    text = base64.b64encode(out.getvalue()).decode()
    print("PICTURE wide-logos.png")
    for i in range(0, len(text), 3000):
        print("B64 " + text[i:i + 3000])
    print("END wide-logos.png")


main() if KEY else sys.exit("No TMDB key.")
