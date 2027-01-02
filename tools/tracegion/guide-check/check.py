"""Scrolls the guide while a channel plays beside it, and measures how much work every step is for the app.

Each app given is measured in turn on the same emulator, the first one again at the end: what differs between its two
turns is noise. The pictures a real TV would drop can't be counted here (there is no graphics chip); the time the app
needs for a step can, and that is what makes a slow stick miss them.
"""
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
    # One in the night, when the guide's page reaches to the next midnight.
    ahead = (1 - time.gmtime().tm_hour) % 24
    sh(f"setprop persist.sys.timezone Etc/GMT{'-' if ahead <= 12 else '+'}{ahead if ahead <= 12 else 24 - ahead}")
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


def open_guide():
    start()
    time.sleep(25)
    for _ in range(6):
        if not past(words()):
            break
        time.sleep(7)
    shot("home")
    # Live TV is the sixth page of the menu.
    keys("left", "left")
    shot("menu")
    keys("down", "down", "down", "down", "down")
    shot("menu-live-tv")
    keys("center")
    time.sleep(20)
    now = words()
    shot("guide")
    print("   guide:", now[:400], flush=True)
    if "Channel 1" not in now:
        sys.exit("the guide isn't there")


def screen(name):
    """A picture without the helper that reads the screen: with it on, the guide writes out every show for it."""
    taken[0] += 1
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    Image.open(io.BytesIO(data)).convert("RGB").resize((960, 540)).save(f"{SHOTS}/{taken[0]:02d}-{name}.png")


def play():
    """A channel in the preview: OK plays it there, or full screen first."""
    if "You're watching" not in words():  # it plays the last channel by itself
        keys("center")
        time.sleep(12)
    now = words()
    shot("playing")
    print("   playing:", now[:300], flush=True)
    if "You're watching" not in now:
        sys.exit("no channel plays in the guide")
    print("   video:", sh("dumpsys media.metrics | grep -c codec; dumpsys SurfaceFlinger --list | grep -i surfaceview | head -3").replace("\n", " "), flush=True)


def keyboard():
    for block in sh("getevent -p").split("add device")[1:]:
        if re.search(r"KEY \(0001\).*\b006c\b", block, re.S):
            return re.search(r"(/dev/input/event\d+)", block).group(1)


def threads(pid):
    """Time each thread has worked, in hundredths of a second."""
    out = {}
    for line in sh(f"cat /proc/{pid}/task/*/stat").splitlines():
        m = re.match(r"(\d+) \((.*)\) (.*)", line)
        if m:
            rest = m.group(3).split()
            out[m.group(1)] = (m.group(2), int(rest[11]) + int(rest[12]))
    return out


def scroll(key, times, gap, device):
    sh(f"i=0; while [ $i -lt {times} ]; do sendevent {device} 1 {key} 1; sendevent {device} 0 0 0; sleep 0.02; "
       f"sendevent {device} 1 {key} 0; sendevent {device} 0 0 0; sleep {gap}; i=$((i+1)); done")


def measure(name, device, steps):
    pid = sh(f"pidof {APP}").strip()
    sh(f"dumpsys gfxinfo {APP} reset")
    before, began = threads(pid), time.time()
    for key, times, gap in steps:
        scroll(key, times, gap, device)
    took, after = time.time() - began, threads(pid)
    stats = sh(f"dumpsys gfxinfo {APP} framestats")
    presses = sum(s[1] for s in steps)
    worked = sorted(((after[t][1] - before.get(t, (0, 0))[1], after[t][0]) for t in after), reverse=True)
    main = sum(n for n, who in worked if who == APP[-15:])
    draw = sum(n for n, who in worked if who == "RenderThread")
    # From the key reaching the page until what to draw is handed over: the app's own share of a picture.
    own, seen = [], set()
    for line in stats.splitlines():
        p = line.split(",")
        if len(p) > 14 and p[0].isdigit() and p[1] not in seen:
            seen.add(p[1])
            if p[0] == "0":
                own.append((int(p[9]) - int(p[5])) / 1e6)
    own.sort()
    at = lambda q: own[min(len(own) - 1, int(len(own) * q))] if own else 0
    frames = re.search(r"Total frames rendered: (\d+)", stats)
    print(f"RESULT {name}: {main * 10 / presses:.0f} ms of the page's own work a step, {draw * 10 / presses:.0f} ms drawing, "
          f"{sum(n for n, _ in worked) * 10 / presses:.0f} ms in all; pictures {frames and frames.group(1)}, the app's share of one "
          f"{at(.5):.0f} ms, one in ten over {at(.9):.0f}, one in fifty over {at(.98):.0f}, worst {at(1):.0f}  ({took:.0f} s)", flush=True)
    print("   busiest:", ", ".join(f"{who} {n * 10}" for n, who in worked[:9]), flush=True)


def profile(name, device):
    """Where the page's own thread spends a scroll."""
    pid = sh(f"pidof {APP}").strip()
    path = f"/data/local/tmp/{name}.trace"
    print(sh(f"am profile start --sampling 1000 {pid} {path}"), end="")
    scroll(108, 20, 0.15, device)
    sh(f"am profile stop {pid}")
    time.sleep(5)
    subprocess.run(["adb", "pull", path, f"{SHOTS}/{name}.trace"], capture_output=True)


DOWN, UP, LEFT, RIGHT = 108, 103, 105, 106
# How Android has the app's code ready: not at all, as right after it is installed by hand; what its own list of often-used
# code names, as after a night; and all of it.
READY = {"fresh": "verify", "listed": "speed-profile", "all": "speed"}
apps = sys.argv[1:]
device = None
for turn, app in enumerate(apps):
    label = os.path.basename(app)[:-4]
    if turn:
        print(subprocess.run(["adb", "install", "--abi", "arm64-v8a", "-g", "-r", "-d", app], capture_output=True, text=True).stdout.strip())
    else:
        setup()
        device = keyboard()
        print("keyboard", device)
    for how, filter in READY.items():
        name = f"{label} {how}"
        sh(f"am force-stop {APP}")
        if how == "fresh":
            sh(f"cmd package compile --reset {APP}")
        if how == "listed":
            sh(f"cmd package compile --reset {APP}")
            print("   list:", sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE {APP}/androidx.profileinstaller.ProfileInstallReceiver").strip()[-60:])
            time.sleep(3)
            sh(f"am force-stop {APP}")
        sh(f"cmd package compile -f -m {filter} {APP}")
        print("  ", sh(f"dumpsys package dexopt | grep -A4 '{APP}]' | head -6").strip().replace("\n", " "), flush=True)
        open_guide()
        play()
        d.stop_uiautomator()
        time.sleep(4)
        # The first turn is what someone sees who opens the guide after an update.
        for again in ("first", "second", "third"):
            measure(f"{name} up and down, {again}", device, [(DOWN, 25, 0.05), (UP, 25, 0.05)])
        measure(f"{name} one step at a time", device, [(DOWN, 12, 0.8), (UP, 12, 0.8)])
        measure(f"{name} along the times", device, [(RIGHT, 15, 0.2), (LEFT, 15, 0.2)])
        screen("after")
        if turn == len(apps) - 1 and how == "all":
            profile(label, device)
    sh(f"am force-stop {APP}")
