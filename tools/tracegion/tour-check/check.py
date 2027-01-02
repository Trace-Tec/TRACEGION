"""Someone new gets the Welcome Tour once Home is up; someone who updated gets the What's New Tour; both end on Home, and
come back from Settings."""
import os
import re
import sys
import time

import uiautomator2

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import tours
from tours import APP, sh

SHOTS = os.environ["SHOTS"]
d = uiautomator2.connect()
failed, taken = [], [0]


def shot(name):
    taken[0] += 1
    d.screenshot().convert("RGB").resize((960, 540)).save(f"{SHOTS}/{taken[0]:02d}-{name}.png")


def words():
    return " | ".join(dict.fromkeys(re.findall(r' (?:text|content-desc)="([^"]+)"', d.dump_hierarchy())))[:700]


def keys(*names):
    for name in names:
        d.press(name)
        time.sleep(0.5)
    time.sleep(1)


def say(what, good, more=""):
    print(("PASS  " if good else "FAIL  ") + f"{what}  ({more})", flush=True)
    if not good:
        failed.append(what)
        shot("fail")
        print("   on screen:", words()[:300])


def start():
    sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")


def at_home():
    time.sleep(3)
    now = words()
    return "Skip Tour" not in now and "Picked for You" in now


sh(f"settings put global window_animation_scale 0; pm grant {APP} android.permission.POST_NOTIFICATIONS")
start()
time.sleep(18)
for step in range(12):
    now = words()
    print("   start:", now[:140], flush=True)
    if "Skip Tour" in now:
        break
    if "Continue without account" in now:
        keys("right", "right", "center")
    elif "Update available" in now:
        keys("down", "down", "center")
    elif "Choose your Nuvio experience" in now:
        keys("center")
    elif "| Skip" in now:
        keys("up", "up", "up", "down", "center")
    elif "Getting Everything Ready" not in now and len(now) > 12:
        break
    time.sleep(7)
cards = tours.walk(d, shot, "welcome")
print("   cards:", cards)
say("someone new gets the Welcome Tour", bool(cards) and cards[0][0] == "Welcome to Monolith", str(len(cards)))
say("to its end", bool(cards) and cards[-1][0] == "You're All Set!")
say("and it ends on Home", at_home())
shot("home")
sh(f"cmd package set-home-activity {APP}/com.nuvio.tv.MainActivity; am force-stop {APP}")
start()
time.sleep(45)
say("the next start shows none", "Skip Tour" not in words())

sh(f"am force-stop {APP}")
time.sleep(1)
tours.remember(False, 0)
start()
cards = tours.walk(d, shot, "news")
print("   cards:", cards)
say("after an update there is the What's New Tour", bool(cards) and cards[0][0] == "What's New in Monolith", str(len(cards)))
say("and it ends on Home too", at_home())

# From Settings, skipped on the way.
keys("back")
shot("menu")
front = lambda: APP in sh("dumpsys activity activities | grep -m1 mResumedActivity")
say("Back on Home after a tour stays in the app", front(), words()[:200])
keys("left", "left")
for _ in range(14):
    d.press("down")
    time.sleep(0.25)
shot("menu-end")
keys("center")
time.sleep(5)
shot("settings")
print("   settings:", words()[:400], front())
for _ in range(20):
    if d(text="About").exists:
        break
    d.press("down")
    time.sleep(0.5)
for _ in range(25):
    if d(text="Welcome Tour").exists or not front():
        break
    d.press("down")
    time.sleep(0.7)
print("   then:", words()[:400], front())
shot("about")
say("Settings has both", d(text="Welcome Tour").exists and d(text="What's New Tour").exists)
keys("right")
for _ in range(12):
    if d(text="Welcome Tour").exists and d(focused=True).exists and (d(focused=True).child(text="Welcome Tour").exists or d(focused=True, text="Welcome Tour").exists):
        break
    d.press("down")
    time.sleep(0.6)
shot("about-row")
keys("center")
say("it starts again from there", d(text="Welcome to Monolith").wait(timeout=20))
keys("center")
time.sleep(4)
keys("left", "left", "left", "center")
say("Skip Tour goes to Home", at_home())
shot("skipped")
for line in sh("logcat -d").splitlines():
    if re.search(r"FATAL EXCEPTION|E AndroidRuntime", line):
        print("   log:", line[:260])
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
