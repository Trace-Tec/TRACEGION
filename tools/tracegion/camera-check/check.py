"""Uses the built app in an emulator as a person would, with the stand-in camera (native/reolink/testcam) on this computer.

The address and login here are made up for the stand-in: no real camera has any part in this.
"""
import os
import re
import subprocess
import sys
import time
from xml.etree import ElementTree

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


def nodes():
    return list(ElementTree.fromstring(d.dump_hierarchy()).iter("node"))


def box(node):
    return [int(n) for n in re.findall(r"-?\d+", node.get("bounds"))]


def step_to(find, most=40):
    """Moves the highlight with the remote's arrows until it is on what [find] gives; whether it got there."""
    stuck, before = 0, None
    for _ in range(most):
        now = nodes()
        target = find(now)
        on = [n for n in now if n.get("focused") == "true" and n.get("package") == APP]
        if not target:
            d.press("down"); time.sleep(0.4)
            continue
        x0, y0, x1, y1 = box(target)
        x, y = (x0 + x1) / 2, (y0 + y1) / 2
        if not on:
            d.press("down"); time.sleep(0.4)
            continue
        fx0, fy0, fx1, fy1 = min((box(n) for n in on), key=lambda b: (b[2] - b[0]) * (b[3] - b[1]))
        if fx0 <= x <= fx1 and fy0 <= y <= fy1:
            return True
        key = "down" if y > fy1 else "up" if y < fy0 else "right" if x > fx1 else "left"
        stuck = stuck + 1 if (fx0, fy0) == before else 0
        before = (fx0, fy0)
        if stuck in (2, 3):
            key = "right" if x > fx1 else "left" if x < fx0 else "down"
        d.press(key)
        time.sleep(0.4)
    return False


def tap(text, seconds=15):
    """OK on the row with [text]."""
    pattern = re.compile(text)
    end = time.time() + seconds
    find = lambda now: next((n for n in now if pattern.fullmatch(n.get("text") or "") or pattern.fullmatch(n.get("content-desc") or "")), None)
    while not find(nodes()) and time.time() < end:
        time.sleep(0.5)
    if not step_to(find):
        print(f"   could not get to '{text}': {words()}", flush=True)
        return False
    d.press("center")
    time.sleep(1.5)
    return True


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
    """The gear panel's cameras."""
    sh(f"am start -n {APP}/com.nuvio.tv.ui.screens.home.GearPanelActivity")
    time.sleep(4)
    if not wait("Add a Camera", 3):
        tap("Cameras")
    return wait("Add a Camera", 10)


def fill(index, value):
    """Types into the form's field number [index]."""
    def field(now):
        fields = [n for n in now if n.get("class") == "android.widget.EditText"]
        return fields[index] if index < len(fields) else None
    if not step_to(field):
        print(f"   could not get to field {index}: {words()}", flush=True)
    d.press("center")
    time.sleep(1)
    typing = next((n for n in nodes() if n.get("focused") == "true" and n.get("class") == "android.widget.EditText"), None)
    old = len(typing.get("text") or "") if typing is not None else 0
    sh("input keyevent KEYCODE_MOVE_END " + "KEYCODE_DEL " * max(old, 24))
    sh(f"input text '{value}'")
    time.sleep(1)
    shot(f"typed{index}")
    d.press("back") if "mInputShown=true" in sh("dumpsys input_method") else None
    time.sleep(1)


def app_pid():
    return sh(f"pidof {APP}").split()


def setup():
    sh("settings put global window_animation_scale 0; settings put secure show_ime_with_hard_keyboard 0")
    sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    # The first start asks a few things.
    for step in range(12):
        time.sleep(5)
        shot(f"start{step}")
        now = words()
        print("   start:", now[:160], flush=True)
        for answer in ("Continue without.*", "Skip.*", "Not now", "No thanks", "Later", "Maybe later", "Get started", "Continue", "Next", "Done", "Allow", "OK", "Profile 1"):
            if d(textMatches=answer).exists:
                print("   presses", answer, flush=True)
                tap(answer)
                break
        else:
            if step > 3:
                break


def main():
    testcam()
    setup()
    first = app_pid()
    check("the app runs", bool(first))
    check("the cameras page opens", cameras())
    shot("cameras")
    check("Reolink by Address opens", tap("Reolink by Address") and wait("Password"))
    shot("form")

    fill(0, "8.8.8.8")
    tap("Add")
    check("an address outside the home network is refused", wait("Enter the camera's address on your home network.*"))
    shot("outside")

    fill(0, HOST)
    fill(1, "Test Camera")
    fill(3, "wrong")
    tap("Add")
    check("a wrong password is told", wait("The camera didn.t accept.*", 25))
    shot("wrong")
    check("the helper program starts in the app", "wrong login" in heard())

    fill(3, PASSWORD)
    tap("Add")
    check("the camera is added", d(text="Password").wait_gone(timeout=30) and wait("Test Camera"))
    shot("added")

    tap("Test Camera")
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
        d.press("center"); time.sleep(1)
        tap("Picture-in-Picture", 4) or (d.press("center"), time.sleep(1), tap("Picture-in-Picture", 4))
        time.sleep(3)
        shot(f"window{turn}")
        # The window sits in a corner: find where it changes.
        a = d.screenshot().convert("L").resize((192, 108)); time.sleep(1.5); b = d.screenshot().convert("L").resize((192, 108))
        spots = [(i % 192, i // 192) for i, (x, y) in enumerate(zip(a.tobytes(), b.tobytes())) if abs(x - y) > 24]
        wide = (min(x for x, _ in spots), min(y for _, y in spots), max(x for x, _ in spots), max(y for _, y in spots)) if spots else None
        check(f"small window plays ({turn + 1})", wide is not None and wide[2] - wide[0] < 130, str(wide))
        silent = not any("state:started" in line and "USAGE_MEDIA" in line for line in sh("dumpsys audio").splitlines())
        check(f"small window is silent ({turn + 1})", silent)
        cameras(); tap("Test Camera"); time.sleep(4)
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

    sh("input keyevent KEYCODE_HOME"); time.sleep(5)
    check("leaving the app lets go of the camera", not helpers(), str(len(helpers())))
    check("the app never stopped", app_pid() == first, f"{first} {app_pid()}")

    log = sh("logcat -d")
    check("no address or password in the log", PASSWORD not in log and f"{HOST}:9000" not in log and "wrong\"" not in log)
    prefs = sh(f"cat /data/data/{APP}/shared_prefs/*.xml")
    check("the password isn't readable in the app's files", PASSWORD not in prefs)
    for line in log.splitlines():
        if re.search(r"Cameras |CameraPlayer|libnuvio_reolink|FATAL EXCEPTION|AndroidRuntime: ", line):
            print("   log:", line[:300])


try:
    main()
except Exception as e:  # say where it was
    print("STOPPED", repr(e)); shot("stopped"); print(words()); failed.append("stopped")
finally:
    if camera:
        camera.kill()
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
