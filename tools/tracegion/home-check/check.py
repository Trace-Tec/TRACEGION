"""Presses Home from the places a person would, and counts how often the built app starts over. No add-ons, no account."""
import os
import re
import subprocess
import sys
import time

import uiautomator2

APP = "com.tracegion.launcher"
MAIN = f"{APP}/com.nuvio.tv.MainActivity"
SHOTS = os.environ["SHOTS"]
d = uiautomator2.connect()
failed = []
taken = [0]


def sh(command):
    return subprocess.run(["adb", "shell", command], capture_output=True, text=True).stdout


def shot(name):
    taken[0] += 1
    d.screenshot().convert("RGB").resize((960, 540)).save(f"{SHOTS}/{taken[0]:02d}-{name}.png")


def words():
    found = re.findall(r' (?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
    return " | ".join(dict.fromkeys(found))[:500]


def keys(*names):
    for name in names:
        d.press(name)
        time.sleep(0.5)
    time.sleep(1)


def starts():
    return [line for line in sh("logcat -d -b events").splitlines() if "wm_on_create_called" in line and "nuvio" in line]


def tasks():
    return [line.strip()[:170] for line in sh("dumpsys activity activities").splitlines()
            if re.search(r"\* (Task|Hist)|type=home", line) and ("nuvio" in line or "tracegion" in line)]


def home(what, wait=8, may=0):
    before, pid = len(starts()), sh(f"pidof {APP}").strip()
    d.press("home")
    time.sleep(0.8)
    shot(what.replace(" ", "-") + "-1")
    time.sleep(wait)
    shot(what.replace(" ", "-") + "-2")
    again, now = len(starts()) - before, sh(f"pidof {APP}").strip()
    # A second one that hands over at once has no screen of its own: [may] of them.
    good = again <= may and pid == now
    print(("PASS  " if good else "FAIL  ") + f"{what}: started over {again} times, process {pid} -> {now}", flush=True)
    for line in tasks():
        print("     ", line, flush=True)
    if not good:
        failed.append(what)


def setup():
    sh("settings put global window_animation_scale 0; settings put secure show_ime_with_hard_keyboard 0")
    sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    # As a person does: installed, opened by its icon, made the Home app during the setup.
    sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")
    time.sleep(14)
    for step in range(10):
        now = words()
        print("   start:", now[:300], flush=True)
        if "Continue without account" in now:
            keys("right", "right", "center")
            time.sleep(8)
            continue
        if "| Skip" not in now:
            break
        keys("up", "up", "up", "down", "center")
        time.sleep(3)
    print(sh(f"cmd package set-home-activity {MAIN}"), sh("cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN"))


setup()
# Made the Home app only now, so Android opens it once more as Home: one start, and one launcher left.
d.press("home")
time.sleep(12)
shot("first-home")
print("   launchers open after the first Home:", sum("Hist" in line for line in tasks()), flush=True)
home("Home on Home")
sh(f"am start -a android.intent.action.VIEW -d stremio:///detail/movie/tt0111161 -n {MAIN}")
time.sleep(8)
shot("link")
print("   a link:", words()[:200])
home("Home after a link")
sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")
time.sleep(8)
print("   opened by its icon again:", len(starts()), "starts")
home("Home after its icon again")
sh("am start -a android.settings.SETTINGS")
time.sleep(130)
home("Home after two minutes in the TV's settings", may=1)
print("   on screen after it:", words()[:200])
keys("left", "left")
keys(*["down"] * 12, "center")
time.sleep(4)
print("   Monolith's settings:", words()[:300])
shot("settings")
time.sleep(130)
home("Home after two minutes in Monolith's settings")
time.sleep(400)
home("Home after seven minutes on Home")
for line in sh("logcat -d -b events").splitlines():
    if re.search(r"am_(crash|anr|kill|proc_died)|wm_destroy_activity|wm_on_create_called", line) and ("nuvio" in line or "tracegion" in line):
        print("   event:", line[:220])
print(sh(f"dumpsys activity exit-info {APP}")[:3000])
for line in sh("logcat -d").splitlines():
    if re.search(r"FATAL EXCEPTION|E AndroidRuntime|LiveTvCrashCatcher", line):
        print("   log:", line[:260])
left = sum("Hist" in line and "nuvio" in line for line in tasks())
if left != 1:
    failed.append(f"{left} launchers open at the end")
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
