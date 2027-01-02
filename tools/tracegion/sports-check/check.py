"""Opens Sports with a stand-in provider that has the games really on now: its first page, its order, and one press to play."""
import io
import json
import os
import re
import subprocess
import sys
import time

import uiautomator2
from PIL import Image

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import tours

APP = "com.tracegion.launcher"
SHOTS = os.environ["SHOTS"]
d = uiautomator2.connect()
taken = [0]


def sh(command):
    return subprocess.run(["adb", "shell", command], capture_output=True, text=True).stdout


def shot(name):
    taken[0] += 1
    d.screenshot().convert("RGB").resize((960, 540)).save(f"{SHOTS}/{taken[0]:02d}-{name}.png")


def words():
    found = re.findall(r' (?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
    return " | ".join(dict.fromkeys(found))[:600]


def keys(*names):
    for name in names:
        d.press(name)
        time.sleep(0.6)
    time.sleep(1)


def varint(n):
    out = b""
    while True:
        out += bytes([n & 127 | (128 if n > 127 else 0)])
        n >>= 7
        if not n:
            return out


def field(number, data):
    return varint(number << 3 | 2) + varint(len(data)) + data


def provider():
    """Puts the stand-in provider in the app's settings. Two maps of settings one after the other are one map."""
    playlist = json.dumps([{"id": "check", "name": "Check", "url": "http://10.0.2.2:8099/list.m3u", "enabled": True, "useEmbeddedEpg": True}])
    entry = field(1, field(1, b"playlists") + field(2, field(5, playlist.encode())))
    open("/tmp/entry", "wb").write(entry)
    subprocess.run(["adb", "push", "/tmp/entry", "/data/local/tmp/entry"], capture_output=True)
    home = f"/data/data/{APP}/files/datastore"
    print(sh(f"ls {home} | head -50 | tr '\\n' ' '; cat /data/local/tmp/entry >> {home}/live_tv.preferences_pb; "
             f"chown $(stat -c %u:%g {home}) {home}/live_tv.preferences_pb; restorecon {home}/live_tv.preferences_pb; ls -l {home}/live_tv.preferences_pb"))


def start():
    sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")


def past(now):
    """Answers what the app asks at a first start. False when it asks nothing."""
    print("   asks:", now[:200].replace("\n", " "), flush=True)
    if "Update available" in now:
        keys("down", "down", "center")
    elif "Continue without account" in now:
        keys("right", "right", "center")
    elif "| Skip" in now:
        keys("up", "up", "up", "down", "center")
    elif "Choose your Nuvio experience" in now:
        keys("center")
    elif "Getting Everything Ready" not in now and len(now) > 12:
        return False
    return True


def setup():
    start()
    time.sleep(3)
    sh(f"am force-stop {APP}")
    tours.remember(False, 99)
    sh("settings put global window_animation_scale 0; settings put secure show_ime_with_hard_keyboard 0")
    start()
    time.sleep(16)
    for step in range(12):
        if not past(words()):
            break
        time.sleep(7)
    sh(f"cmd package set-home-activity {APP}/com.nuvio.tv.MainActivity")
    shot("home")
    sh(f"am force-stop {APP}")
    provider()


def check(what, good, more=""):
    print(("PASS  " if good else "FAIL  ") + f"{what}  ({more})", flush=True)
    if not good:
        failed.append(what)
        shot("fail")
        print("   on screen:", words()[:500])


def front():
    return APP in sh("dumpsys activity activities | grep -m1 mResumedActivity")


def video():
    return sh("dumpsys media.metrics | grep -c codec").strip(), sh("dumpsys SurfaceFlinger --list | grep -ic surfaceview").strip()


def on_game():
    """What the highlighted card is about, as the page writes it."""
    return re.findall(r'focused="true"[^>]*', d.dump_hierarchy())[-1:]


MAIN = ["NFL", "College Football", "NBA", "Men's College Basketball", "Women's College Basketball", "WNBA"]
failed = []
setup()
start()
time.sleep(25)
for _ in range(6):
    if not past(words()):
        break
    time.sleep(7)
# Sports is the seventh page of the menu.
keys("left", "left")
keys(*["down"] * 6)
shot("menu")
keys("center")
time.sleep(4)
shot("sports-first")
for _ in range(12):
    now = words()
    if any(f"| {name} |" in now for name in MAIN + ["Coming Up", "More Live Sports"]):
        break
    time.sleep(10)
time.sleep(20)
now = words()
shot("sports")
print("   page:", now)
check("Sports opens on Live Now, with nothing over it", "Live Now" in now and "Pick" not in now)
rows = []
for node in re.findall(r"<node [^>]*>", d.dump_hierarchy()):
    text, box = re.search(r' text="([^"]*)"', node).group(1).replace("&apos;", "'").replace("&#39;", "'"), re.search(r'bounds="\[(\d+),(\d+)\]', node)
    if text in MAIN + ["Coming Up", "More Live Sports"] and int(box.group(1)) < 300:
        rows.append((int(box.group(2)), text))
rows = [text for _, text in sorted(rows)]
wanted = MAIN + ["Coming Up", "More Live Sports"]
check("its rows are in order", bool(rows) and rows == sorted(rows, key=wanted.index), str(rows))
while rows and rows[0] == "Coming Up" and "More Live Sports" in rows:  # none of these leagues plays now
    keys("down")
    rows = []
shot("first-live")
on = d(focused=True).info if d(focused=True).exists else {}
print("   highlight:", on.get("bounds"), on.get("text"))
keys("center")
time.sleep(18)
now = words()
shot("one-press")
print("   after OK:", now[:400], video())
live = "LIVE" in now or int(video()[1] or 0) > 0
check("one press of OK plays the game", int(video()[1] or 0) > 0, str(video()))
keys("back")
time.sleep(4)
shot("back")
check("Back returns to Sports", front() and "Live Now" in words(), words()[:160])
sh("input keyevent --longpress KEYCODE_DPAD_CENTER")
time.sleep(5)
shot("held")
print("   after holding OK:", words()[:400])
keys("back")
time.sleep(2)
for _ in range(4):
    keys("down")
    shot("further-down")
# Scores come in meanwhile: the games stay.
gone = 0
for _ in range(20):
    time.sleep(6)
    gone += "Nothing on right now" in words()
check("the games stay while scores come in", not gone, str(gone))
shot("later")
for line in sh("logcat -d").splitlines():
    if re.search(r"FATAL EXCEPTION|E AndroidRuntime|ANR in", line):
        print("   log:", line[:260])
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
