"""Uses the built app in an emulator as a person would, with the stand-in camera (native/reolink/testcam) on this computer.

The address and login here are made up for the stand-in: no real camera has any part in this.
"""
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import cv2
import numpy
import uiautomator2

APP = "com.tracegion.launcher"
SHOTS = os.environ["SHOTS"]
MEDIA = os.environ["MEDIA"]
HOST, PASSWORD = "10.0.2.2", "test-password"
d = uiautomator2.connect()
d.settings["wait_timeout"] = 5
failed = []
taken = [0]
camera = None


def sh(command):
    return subprocess.run(["adb", "shell", command], capture_output=True, text=True).stdout


def shot(name):
    taken[0] += 1
    path = f"{SHOTS}/{taken[0]:02d}-{name}.png"
    d.screenshot().convert("RGB").resize((960, 540)).save(path)


def check(what, good, more=""):
    print(("PASS  " if good else "FAIL  ") + what + (f"  ({more})" if more else ""), flush=True)
    if not good:
        failed.append(what)
        shot("fail")
        print("   on screen:", words(), flush=True)


def words():
    found = re.findall(r' (?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
    return " | ".join(dict.fromkeys(found))[:900]


def wait(text, seconds=15):
    return d(textMatches=text).wait(timeout=seconds)


def keys(*names):
    """The remote's keys, one after the other. (Android isn't told which row has the highlight, so the ways are fixed.)"""
    for name in names:
        d.press(name)
        time.sleep(0.5)
    time.sleep(1)


class Stop(Exception):
    pass


def testcam(*args):
    global camera
    if camera:
        camera.kill()
        camera.wait()
    camera = subprocess.Popen([os.environ["TESTCAM"], "-dir", MEDIA, *args], stderr=open(f"{SHOTS}/testcam.txt", "a"))
    time.sleep(1)


def heard():
    return open(f"{SHOTS}/testcam.txt").read()


def helpers():
    return [line for line in sh("ps -A -o PID,ARGS").splitlines() if "libnuvio_reolink" in line]


def moves(box=None):
    """Whether the picture changes, and has the test card's colors."""
    def look():
        image = d.screenshot().convert("RGB")
        return image.crop(box) if box else image
    a = look()
    time.sleep(1.5)
    b = look()
    small_a, small_b = a.resize((64, 36)).tobytes(), b.resize((64, 36)).tobytes()
    changed = sum(abs(x - y) > 24 for x, y in zip(small_a, small_b)) / len(small_a)
    bright = sum(max(p) > 200 and min(p) < 60 for p in a.resize((64, 36)).getdata()) / (64 * 36)
    return changed > 0.01 and bright > 0.2, f"{changed:.0%} changed, {bright:.0%} in strong colors"


def cameras():
    """The gear panel's cameras: its second row, on the right."""
    sh(f"am start -n {APP}/com.nuvio.tv.ui.screens.home.GearPanelActivity")
    time.sleep(4)
    keys("down", "right", "center")
    return wait("Add a Camera", 10)


row = 0


def go(to):
    """Moves between the form's four fields and Add under them."""
    global row
    keys(*(["down"] * (to - row) if to > row else ["up"] * (row - to)))
    row = to


def fill(field, value):
    go(field)
    sh("input keyevent KEYCODE_MOVE_END " + "KEYCODE_DEL " * 24)
    sh(f"input text '{value}'")
    time.sleep(1)


def add():
    go(4)
    keys("center")


def app_pid():
    return sh(f"pidof {APP}").split()


def setup():
    sh("settings put global window_animation_scale 0; settings put secure show_ime_with_hard_keyboard 0")
    sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    # The first start asks a few things: each is skipped.
    time.sleep(12)
    for step in range(10):
        shot(f"start{step}")
        now = words()
        print("   start:", now[:600], flush=True)
        if "Continue without account" in now:
            keys("right", "right", "center")
            time.sleep(8)
            continue
        if "| Skip" not in now:
            break
        keys("up", "up", "up", "down", "center")
        time.sleep(3)


def helper_alone():
    """The helper from the installed app, started from a shell: tells a problem of its own from one of the app's."""
    where = sh(f"pm path {APP}").split("package:")[1].strip().rsplit("/", 1)[0]
    program = sh(f"find {where}/lib -name libnuvio_reolink.so").strip()
    print("   ", sh(f"ls -lZ {program}; ls /proc/sys/fs/binfmt_misc").replace("\n", " "), flush=True)
    ask = '{"Host":"%s","User":"admin","Password":"%s","High":true}' % (HOST, PASSWORD)
    print("   helper says:", sh(f"(echo '{ask}'; sleep 6) | timeout 10 {program} > /data/local/tmp/out 2> /data/local/tmp/err; echo ended $?; ls -l /data/local/tmp/out; xxd /data/local/tmp/out | head -5; head -c 1500 /data/local/tmp/err"), flush=True)


def phone_page():
    """The page a phone opens to add a camera."""
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    time.sleep(6)
    d.press("back")
    time.sleep(2)
    cameras()
    keys("down", "down", "down", "down", "center")
    time.sleep(3)
    shot("phone")
    # The page's code is only in the QR code, as a phone would read it.
    link = cv2.QRCodeDetector().detectAndDecode(numpy.array(d.screenshot().convert("RGB")))[0]
    where = re.match(r"http://[\d.]+:(\d+)/\?t=(\w+)", link)
    check("the phone page is up and its QR code reads", where is not None, re.sub(r"t=.*", "t=...", link))
    if not where:
        return
    port, code = where.groups()
    subprocess.run(["adb", "forward", "tcp:8199", f"tcp:{port}"], check=True, capture_output=True)

    def ask(path, **form):
        data = urllib.parse.urlencode(form).encode() if form else None
        try:
            return urllib.request.urlopen(f"http://127.0.0.1:8199{path}", data, timeout=40).read().decode()
        except urllib.error.HTTPError as e:
            return str(e.code)

    page = ask(f"/?t={code}")
    check("the phone page has the Reolink form, all of it filled in", "/reolink?t=" + code in page and "{{" not in page)
    check("without its code the page is refused", ask("/?t=nope") == "403")
    told = lambda page: (re.search(r'class="message">([^<]*)', page) or [None, ""])[1]
    said = told(ask(f"/reolink?t={code}", name="From Phone", ip=HOST, user="admin", password="wrong"))
    check("phone: a wrong password is told", "accept" in said, said)
    page = ask(f"/reolink?t={code}", name="From Phone", ip=HOST, user="admin", password=PASSWORD)
    check("phone: the camera is added", "Added" in told(page) and PASSWORD not in page, told(page))


def main():
    testcam()
    helper_alone()
    setup()
    first = app_pid()
    check("the app runs", bool(first))
    check("the cameras page opens", cameras())
    shot("cameras")
    check("Reolink by Address opens", (keys("down", "center"), wait("admin"))[1])
    if "Reolink by Address opens" in failed:
        raise Stop("no form")
    shot("form")

    fill(0, "8.8.8.8")
    add()
    check("an address outside the home network is refused", wait("Enter the camera's address on your home network.*"))
    shot("outside")

    fill(0, HOST)
    fill(1, "Test Camera")
    fill(3, "wrong")
    add()
    check("a wrong password is told", wait("The camera didn.t accept.*", 25))
    shot("wrong")
    if not heard().count("wrong login"):
        print("   the stand-in camera never heard from the app", flush=True)
    check("the helper program starts in the app", "wrong login" in heard())

    fill(3, PASSWORD)
    add()
    check("the camera is added", d(text="admin").wait_gone(timeout=30) and wait("Test Camera"))
    if "the camera is added" in failed:
        raise Stop("not added")
    shot("added")

    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")  # closes the panel
    time.sleep(3)
    shot("home")
    check("the saved camera is listed", cameras() and wait("Test Camera"))
    keys("center")
    time.sleep(8)
    shot("full")
    good, more = moves()
    check("full screen: the picture plays", good, more)
    size = d.window_size()
    players = [line for line in sh("dumpsys audio").splitlines() if "state:started" in line and "USAGE_MEDIA" in line]
    check("full screen: sound plays", bool(players), players[0].strip()[:120] if players else "")
    check("one helper runs", len(helpers()) == 1, str(len(helpers())))
    args = " ".join(helpers())
    check("no address or password on its command line", HOST not in args and PASSWORD not in args)

    plays = heard().count("plays stream")
    for turn in range(3):
        time.sleep(6)  # the buttons are gone
        keys("center")
        shot(f"buttons{turn}")
        keys("center")
        time.sleep(3)
        shot(f"window{turn}")
        # The window sits in a corner: find where it changes.
        a = d.screenshot().convert("L").resize((192, 108)); time.sleep(1.5); b = d.screenshot().convert("L").resize((192, 108))
        spots = [(i % 192, i // 192) for i, (x, y) in enumerate(zip(a.tobytes(), b.tobytes())) if abs(x - y) > 24]
        wide = (min(x for x, _ in spots), min(y for _, y in spots), max(x for x, _ in spots), max(y for _, y in spots)) if spots else None
        check(f"small window plays ({turn + 1})", wide is not None and wide[2] - wide[0] < 130, str(wide))
        silent = not any("state:started" in line and "USAGE_MEDIA" in line for line in sh("dumpsys audio").splitlines())
        check(f"small window is silent ({turn + 1})", silent)
        cameras(); keys("center"); time.sleep(4)
        shot(f"back{turn}")
        good, more = moves()
        check(f"full screen again plays ({turn + 1})", good, more)
    print("   connections while going to and fro:", heard().count("plays stream") - plays, flush=True)

    testcam("-hevc")
    time.sleep(14)
    shot("hevc")
    good, more = moves()
    check("connects again after the camera restarts, with H.265", good, more)
    testcam("-full")
    time.sleep(16)
    shot("low")
    good, more = moves()
    check("a camera whose high-resolution places are taken plays in low", good and "plays stream 1" in heard(), more)

    sh("am start -a android.settings.SETTINGS")
    time.sleep(10)
    check("leaving the app lets go of the camera", not helpers(), str(len(helpers())))
    testcam()
    phone_page()
    check("the app never stopped", app_pid() == first, f"{first} {app_pid()}")

    log = sh("logcat -d")
    check("no address or password in the log", PASSWORD not in log and f"{HOST}:9000" not in log and "wrong\"" not in log)
    prefs = sh(f"cat /data/data/{APP}/shared_prefs/*.xml")
    check("the password isn't readable in the app's files", PASSWORD not in prefs)
    for line in log.splitlines():
        if re.search(r" Cameras *:| CameraPlayer *:|libnuvio_reolink|FATAL EXCEPTION| E AndroidRuntime", line):
            print("   log:", line[:300])


try:
    main()
except Exception as e:  # say where it was
    print("STOPPED", repr(e)); shot("stopped"); print(words()); failed.append("stopped")
    for line in sh("logcat -d").splitlines():
        if re.search(r" Cameras *:| CameraPlayer *:|reolink|avc: +denied.*tracegion|FATAL EXCEPTION| E AndroidRuntime", line):
            print("   log:", line.replace(PASSWORD, "(password)")[:300])
finally:
    if camera:
        camera.kill()
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
