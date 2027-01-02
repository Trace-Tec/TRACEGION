"""Presses Home from the places a person would, and counts how often the built app starts over. No add-ons, no account."""
import os
import re
import subprocess
import sys
import time

import uiautomator2

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import tours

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
    tours.remember(False, 99)  # No tour in the way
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


def icon():
    sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")
    time.sleep(12)


def link():
    sh(f"am start -a android.intent.action.VIEW -d stremio:///detail/movie/tt0111161 -n {MAIN}")
    time.sleep(10)


def tv_settings(seconds):
    sh("am start -a android.settings.SETTINGS")
    time.sleep(seconds)


def ours(what):
    """Monolith is what is on screen, and there is one of it."""
    top = sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'")
    left = sum("Hist" in line for line in tasks())
    good = APP in top and left == 1
    shot(what.replace(" ", "-"))
    print(("PASS  " if good else "FAIL  ") + f"{what}: Monolith in front, once  ({left}, {top.strip()[:120]})", flush=True)
    if not good:
        failed.append(what)


def strip():
    """What is where the side menu goes."""
    return d.screenshot().convert("L").crop((0, 200, 260, 900)).resize((52, 140))


def icons():
    """Where the strip of icons stands."""
    return d.screenshot().convert("L").crop((0, 200, 130, 900)).resize((26, 140))


def like(a, b):
    return sum(abs(x - y) < 20 for x, y in zip(a.tobytes(), b.tobytes())) / len(a.tobytes())


def menu():
    """The side menu stays a while after the highlight has left it, then it slides away."""
    for step in range(8):  # what the first start still asks
        now = words()
        print("   before the menu:", now[:200], flush=True)
        shot(f"first{step}")
        if "Choose your Nuvio experience" in now:
            keys("center")
        elif "| Skip" in now:
            keys("up", "up", "up", "down", "center")
        elif "Continue without account" in now:
            keys("right", "right", "center")
        else:
            break
        time.sleep(7)
    def page():
        """How bright the page beside the menu is: an open menu dims it."""
        return sum(d.screenshot().convert("L").crop((500, 200, 1900, 1000)).resize((70, 40)).tobytes())

    for _ in range(4):  # the first Backs can go up the page
        before = page()
        d.press("back")
        time.sleep(3)
        if page() < before * 0.7:
            break
    shot("menu-open")
    d.press("right")
    time.sleep(3)
    left = strip()
    shot("home-left")
    time.sleep(10)
    later = strip()
    beside = icons()
    shot("home-later")
    say("the menu stays on Home", like(left, later) > 0.9, f"{like(left, later):.0%} the same")
    # To the Library, by the menu.
    keys("left", "left", "down", "down", "down")
    up = strip()
    shot("menu-library")
    d.press("center")
    time.sleep(4)
    left, now = strip(), icons()
    shot("library-left")
    time.sleep(9)
    gone = icons()
    shot("library-later")
    stays, goes, whole = like(beside, now), like(now, gone), like(up, left)
    say("on another page it is Home's strip of icons after four seconds", stays > 0.7 and whole < 0.9, f"{stays:.0%} as Home's, {whole:.0%} as the open menu")
    say("and is gone after thirteen", goes < 0.85, f"{goes:.0%} the same")
    home("Home from the Library")
    time.sleep(4)
    shot("home-again")
    say("back on Home the menu is there", like(later, strip()) > 0.6, f"{like(later, strip()):.0%} the same")


def say(what, good, more):
    print(("PASS  " if good else "FAIL  ") + f"{what}  ({more})", flush=True)
    if not good:
        failed.append(what)



setup()
home("Home on Home")
tv_settings(130)
home("the first Home from elsewhere after it was made the Home app", may=1)
ours("after that")
tv_settings(130)
home("Home after two minutes in the TV's settings")
ours("after the TV's settings")
icon()
ours("opened by its icon while it is open as Home")
home("Home after its icon")
tv_settings(5)
icon()
ours("opened by its icon from another app")
home("Home after its icon from another app")
link()
ours("a link while it is open as Home")
tv_settings(5)
home("Home after a link and another app")
ours("after the link")
# As after an update: nothing runs, and the installer's Open starts it by its icon.
sh(f"am force-stop {APP}")
icon()
ours("opened by its icon after an update")
tv_settings(130)
home("the first Home from elsewhere after an update", may=1)
ours("after the update")
tv_settings(130)
home("the next Home after an update")
ours("after that too")
time.sleep(130)
home("Home after two minutes on Home")
ours("at the end")
menu()
for line in sh("logcat -d -b events").splitlines():
    if re.search(r"am_(crash|anr|kill|proc_died)|wm_destroy_activity|wm_on_create_called", line) and ("nuvio" in line or "tracegion" in line):
        print("   event:", line[:220])
print(sh(f"dumpsys activity exit-info {APP}")[:3000])
for line in sh("logcat -d").splitlines():
    if re.search(r"FATAL EXCEPTION|E AndroidRuntime|LiveTvCrashCatcher", line):
        print("   log:", line[:260])
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
