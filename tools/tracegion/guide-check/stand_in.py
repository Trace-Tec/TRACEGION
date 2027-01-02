"""A TV provider that exists only for the check: 150 channels, a guide with pictures, and one video for all of them.
With "sports" after the folder, its first channels show the games that are really on, or soon."""
import datetime
import http.server
import io
import json
import os
import subprocess
import sys
import time
import urllib.request

from PIL import Image, ImageDraw

WHERE = sys.argv[1]
ME = "http://10.0.2.2:8099"
CHANNELS = 150
NAMES = ["News at the Hour", "The Long Road Home", "Morning in the Kitchen", "General Hospital", "River Monsters", "Judge and Jury",
         "The Price of Gold", "Late Show", "Under the Southern Sky", "Storm Chasers", "Family Table", "Sunday Football Countdown"]
WORDS = ("A family finds an old letter in the attic and follows it across three states, while back home a storm closes in on "
         "the town and the sheriff has to choose between the people he has sworn to protect. With special guests.")


LEAGUES = [("football/nfl", "NFL Football"), ("football/college-football", "College Football"), ("basketball/nba", "NBA Basketball"),
           ("basketball/mens-college-basketball", "College Basketball"), ("basketball/womens-college-basketball", "Women's College Basketball"),
           ("basketball/wnba", "WNBA Basketball"), ("hockey/nhl", "NHL Hockey"), ("soccer/eng.1", "Premier League Soccer")]


def games():
    """What is on a few channels: (title, start) of games on now or within hours."""
    out = []
    for league, name in LEAGUES:
        try:
            url = f"https://site.api.espn.com/apis/site/v2/sports/{league}/scoreboard?limit=300" + ("&groups=50" if "college-basketball" in league else "")
            events = json.load(urllib.request.urlopen(url, timeout=20))["events"]
        except Exception as e:
            print("no games of", league, e, flush=True)
            continue
        states = [e["status"]["type"]["state"] for e in events]
        print("games", league, {s: states.count(s) for s in set(states)}, flush=True)
        for wanted, most in (("in", 5), ("pre", 3)):
            for e in [e for e in events if e["status"]["type"]["state"] == wanted][:most]:
                out.append((f"{name}: {e['name']}", datetime.datetime.strptime(e["date"], "%Y-%m-%dT%H:%MZ").replace(tzinfo=datetime.timezone.utc)))
    for n, (title, at) in enumerate(out):
        print(f"channel {n + 1}: {title} {at:%H:%M}", flush=True)
    return out


def files():
    os.makedirs(WHERE, exist_ok=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30", "-f", "lavfi", "-i", "sine=f=300",
                    "-t", "60", "-c:v", "libx264", "-preset", "veryfast", "-b:v", "3M", "-g", "60", "-pix_fmt", "yuv420p", "-c:a", "aac",
                    "-f", "mpegts", f"{WHERE}/show.ts"], check=True)
    with open(f"{WHERE}/list.m3u", "w") as out:
        out.write(f'#EXTM3U url-tvg="{ME}/guide.xml"\n')
        for n in range(CHANNELS):
            out.write(f'#EXTINF:-1 tvg-id="c{n}" tvg-chno="{n + 1}" tvg-logo="{ME}/logo{n}.png" group-title="{"Local" if n < 75 else "Cable"}",Channel {n + 1}\n{ME}/live/{n}.ts\n')
    start = datetime.datetime.now(datetime.timezone.utc).replace(minute=0, second=0, microsecond=0) - datetime.timedelta(hours=2)
    with open(f"{WHERE}/guide.xml", "w") as out:
        out.write("<?xml version='1.0' encoding='UTF-8'?>\n<tv>\n")
        for n in range(CHANNELS):
            out.write(f'<channel id="c{n}"><display-name>Channel {n + 1}</display-name></channel>\n')
        on = [(t.replace("&", "&amp;"), at) for t, at in (games() if "sports" in sys.argv else [])]
        for n, (title, at) in enumerate(on):
            out.write(f'<programme start="{at:%Y%m%d%H%M%S} +0000" stop="{at + datetime.timedelta(hours=4):%Y%m%d%H%M%S} +0000" channel="c{n}"><title>{title}</title><category>Sports</category></programme>\n')
        for n in range(len(on), CHANNELS):
            at = start
            for k in range(40):
                end = at + datetime.timedelta(minutes=[30, 60, 30, 90][(n + k) % 4])
                out.write(f'<programme start="{at:%Y%m%d%H%M%S} +0000" stop="{end:%Y%m%d%H%M%S} +0000" channel="c{n}"><title>{NAMES[(n * 5 + k) % len(NAMES)]}</title>'
                          f'<desc>{WORDS}</desc><icon src="{ME}/show{(n * 7 + k) % 60}.jpg"/></programme>\n')
                at = end
        out.write("</tv>\n")


def picture(seed, size, kind):
    image = Image.effect_noise((size[0] // 4, size[1] // 4), 60).resize(size).convert("RGB")
    draw = ImageDraw.Draw(image)
    draw.rectangle((size[0] // 8, size[1] // 8, size[0] * 5 // 8, size[1] * 3 // 4), fill=(seed * 37 % 256, seed * 91 % 256, seed * 53 % 256))
    data = io.BytesIO()
    image.save(data, kind)
    return data.getvalue()


class Provider(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass

    def do_GET(self):
        path = self.path.split("?")[0]
        if path.startswith("/live/"):
            return self.live()
        if path.startswith("/logo"):
            body, kind = picture(int(path[5:-4]), (400, 240), "PNG"), "image/png"
        elif path.startswith("/show"):
            body, kind = picture(int(path[5:-4]), (1280, 720), "JPEG"), "image/jpeg"
        elif path in ("/list.m3u", "/guide.xml"):
            body, kind = open(WHERE + path, "rb").read(), "text/plain"
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def live(self):
        print("plays", self.path, flush=True)
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.send_header("Connection", "close")
        self.end_headers()
        data = open(f"{WHERE}/show.ts", "rb").read()
        rate, sent, began = len(data) / 60, 0, time.time() - 6  # six seconds ahead
        try:
            while True:
                if sent > (time.time() - began) * rate:
                    time.sleep(0.05)
                    continue
                at = sent % len(data)
                sent += self.wfile.write(data[at:at + 188 * 200])
        except OSError:
            self.close_connection = True


files()
print("ready", flush=True)
http.server.ThreadingHTTPServer(("0.0.0.0", 8099), Provider).serve_forever()
