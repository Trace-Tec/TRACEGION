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

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import tours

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


CLOCK = r"\d{1,2}:\d\d(.[AaPp][Mm])?"


def moves(box=None, colors=0.2):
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
    return changed > 0.01 and bright > colors, f"{changed:.0%} changed, {bright:.0%} in strong colors"


def close():
    """Back to Home from the cameras."""
    for _ in range(3):
        d.press("back")
        time.sleep(1)


def manage():
    """All the cameras, then the list with the ways to add one."""
    all_cameras()
    keys("down", "down", "center")
    return wait("Add a Camera", 10)


def in_front():
    """Monolith on screen again, when a Back too many left it (here it isn't the Home app)."""
    if APP not in sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'"):
        sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
        time.sleep(5)


def all_cameras():
    in_front()
    sh(f"am start -n {APP}/com.nuvio.tv.ui.screens.home.GearPanelActivity")
    time.sleep(4)
    keys("down", "right", "center")
    return wait("Manage Cameras", 10)


def cameras():
    """The gear panel's cameras: its second row, on the right. With none saved yet."""
    sh(f"am start -n {APP}/com.nuvio.tv.ui.screens.home.GearPanelActivity")
    time.sleep(4)
    keys("down", "right", "center")
    return wait("Add a Camera", 10)


# The stand-in answers at this many addresses (the workflow sends them all to it).
SAVED = 6
# A TV with 1.5 GB or less plays the highlighted camera, and shows a picture of every second of the others.
TIGHT = int(os.environ.get("RAM", "4096")) <= 1536
FORM = "Show Password"


def add_way(down):
    """From the list of cameras: Add a Camera under it, then the way [down] places from the top."""
    keys(*["down"] * (SAVED + d(text="Alerts").count), "center")
    wait("Find on Your Network")
    time.sleep(1)
    keys(*["down"] * down, "center")


row = 0


def go(to):
    """Moves between the form's four fields, Show Password and Add under them."""
    global row
    keys(*(["down"] * (to - row) if to > row else ["up"] * (row - to)))
    row = to


def fill(field, value):
    go(field)
    sh("input keyevent KEYCODE_MOVE_END " + "KEYCODE_DEL " * 24)
    # A few letters at a time: Android drops keys more than ten seconds old, and all of one "input text" are as old as
    # its first. This emulator draws without a graphics chip, so a long word took longer than that.
    began = time.time()
    for at in range(0, len(value), 3):
        sh(f"input text '{value[at:at + 3]}'")
    print(f"   typed {len(value)} letters in {time.time() - began:.1f} s", flush=True)
    time.sleep(1)


def frames(where):
    """How much a page draws while nothing happens: next to nothing, or it would slow everything down."""
    sh(f"dumpsys gfxinfo {APP} reset")
    time.sleep(4)
    drawn = [int(n) for n in re.findall(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {APP}"))]
    print(f"   {where} at rest: {sum(drawn)} frames in 4 s", flush=True)


def add():
    go(5)
    keys("center")


def app_pid():
    return sh(f"pidof {APP}").split()


def setup():
    tours.remember(False, 99)  # No tour in the way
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


def find_reolinks():
    """Find My Reolinks: no address typed, the right password second."""
    global row
    check("the ways to add show while there are no cameras", bool(wait("Find on Your Network")))
    keys("center")
    check("Find My Reolinks opens", wait(FORM))
    shot("find")
    frames("Find My Reolinks")
    row = 1
    fill(1, "wrong")
    go(4)
    keys("center")
    check("find: a camera that takes no password is told", wait("(?s)These didn.t accept.*", 60))
    shot("refused")
    fill(2, PASSWORD)
    go(4)
    keys("center")
    check("find: the camera is added by its own name", d(text=FORM).wait_gone(timeout=60) and wait("Front Door .*"))
    check(f"find: all {SAVED} are added", len(d(textMatches="Front Door .*")) == SAVED or words().count("Front Door") >= SAVED - 1, words())
    shot("found")
    check("with a camera, only one row is left to add more", not d(text="Find on Your Network").exists and d(text="Add a Camera").exists)
    row = 0


def helper_alone():
    """The helper from the installed app, started from a shell: tells a problem of its own from one of the app's."""
    where = sh(f"pm path {APP}").split("package:")[1].strip().rsplit("/", 1)[0]
    program = sh(f"find {where}/lib -name libnuvio_reolink.so").strip()
    print("   ", sh(f"ls -lZ {program}; ls /proc/sys/fs/binfmt_misc").replace("\n", " "), flush=True)
    ask = '{"Host":"%s","User":"admin","Password":"%s","High":true}' % (HOST, PASSWORD)
    print("   helper says:", sh(f"(echo '{ask}'; sleep 6) | timeout 10 {program} > /data/local/tmp/out 2> /data/local/tmp/err; echo ended $?; ls -l /data/local/tmp/out; xxd /data/local/tmp/out | head -5; head -c 1500 /data/local/tmp/err"), flush=True)


def alerts():
    """A bubble when a camera sees a person, and holding Back opens it."""
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    time.sleep(6)
    close()
    testcam()
    manage()
    keys(*["down"] * SAVED, "center")
    check("the alerts open", wait("Quiet from 10 PM to 7 AM"))
    check("no camera tells anything until asked to", "is listened to" not in heard())
    keys("center")
    check("OK turns on people for a camera", wait("People"))
    check("it says that it listens", wait("Connected.*", 20))
    shot("alerts")
    keys(*["down"] * SAVED, "center")
    check("the test alert shows, without the cameras", wait("Person at .*", 8))
    shot("test-alert")
    box = d(textMatches="Person at .*").bounds()
    w, h = d.window_size()
    check("small, in the top right corner", box[0] > w * 0.6 and box[3] < h * 0.25, str(box))
    time.sleep(13)
    close()
    # One that refuses to be listened to, and tells all the same in the old way.
    testcam("-old", "-person", "9s")
    in_front()
    check("only motion shows nothing", not d(textMatches="(Activity|Person) at .*").wait(timeout=4))
    check("a person shows the bubble", wait("Person at .*", 25))
    shot("bubble")
    check("one helper listens", len(helpers()) == 1, str(len(helpers())))
    sh("input keyevent --longpress KEYCODE_BACK")
    check("holding Back offers to watch or mute", wait("For 8 Hours"))
    shot("bubble-asks")
    keys("center")
    time.sleep(6)
    shot("bubble-opened")
    good, more = moves()
    check("Watch opens that camera", good, more)
    close()
    manage()
    keys(*["down"] * SAVED, "center")
    keys(*["down"] * (SAVED + 1), "center")
    check("alerts can be muted from their page", wait("For 8 Hours"))
    keys("center")
    check("they say until when", wait("Until .*"))
    shot("muted")
    keys("center")
    check("and are turned back on there", d(textMatches="Until .*").wait_gone(timeout=5))
    close()
    sh("am start -a android.settings.SETTINGS")
    time.sleep(8)
    check("it stops listening behind another app", not helpers(), str(len(helpers())))


def phone_page():
    """The page a phone opens to add a camera."""
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    time.sleep(6)
    close()
    manage()
    add_way(1)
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
    check("phone: a wrong password is told", "wrong" in said, said)
    page = ask(f"/reolink?t={code}", name="From Phone", ip=HOST, user="admin", password=PASSWORD)
    check("phone: the camera is added", "Added" in told(page) and PASSWORD not in page, told(page))
    page = ask(f"/reolinks?t={code}", user="admin", password="wrong", second=PASSWORD)
    check("phone: Find My Reolinks adds it", "From Phone" in told(page) and PASSWORD not in page, told(page))


def opening(home):
    """OK on a camera: a film of what is on screen from the press on. Nothing else may show before the camera does."""
    film = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 8 --size 960x540 /sdcard/open.mp4"])
    time.sleep(2)
    d.press("center")
    film.wait()
    subprocess.run(["adb", "pull", "/sdcard/open.mp4", "/tmp/open.mp4"], capture_output=True)
    small = lambda image: cv2.resize(cv2.cvtColor(image, cv2.COLOR_BGR2RGB), (64, 36)).astype(int)
    home = cv2.resize(numpy.array(home), (64, 36)).astype(int)
    video, seen, first = cv2.VideoCapture("/tmp/open.mp4"), [], None
    while True:
        good, image = video.read()
        if not good:
            break
        now, at = small(image), video.get(cv2.CAP_PROP_POS_MSEC) / 1000
        first = now if first is None else first
        # The grid, until it changes for good; then Home, darkness, or the camera.
        like = lambda other: float((abs(now - other).max(axis=2) < 30).mean())
        middle = now[8:24, 8:56]
        seen.append((at, "home" if like(home) > 0.85 else "dark" if middle.max() < 40 else "grid" if like(first) > 0.6 else "camera"))
    runs = []
    for at, what in seen:
        if not runs or runs[-1][1] != what:
            runs.append([at, what])
    told = ", ".join(f"{what} from {at:.2f} s" for at, what in runs) + f"; {len(seen)} pictures"
    check("opening a camera never shows Home or a dark screen", bool(seen) and not any(what in ("home", "dark") for _, what in runs) and runs[-1][1] == "camera", told)


def recordings():
    """Alerts: who was there, and what the camera recorded of it."""
    keys("center", "right", "right", "right", "right", "right")
    shot("buttons-alerts")
    keys("center")
    check("the alerts of this camera show", wait("Person Detected", 10))
    shot("alerts-list")
    check("only people are in it", not d(textMatches="(Motion|Vehicle).*").exists and d(text="Person Detected").count >= 1, str(d(text="Person Detected").count))
    keys("center")
    check("OK plays what the camera recorded", wait(".*Person Detected", 10) and "plays what it kept" in heard(), heard()[-200:].replace("\n", " | "))
    time.sleep(2)
    shot("recording")
    good, more = moves()
    check("the recording moves", good, more)
    check("the live picture rests meanwhile", len(helpers()) == 1, str(len(helpers())))
    time.sleep(32)
    shot("recording-over")
    check("at its end it can be played again", d(text="Play Again").exists)
    before = heard().count("plays what it kept")
    keys("right", "center")
    time.sleep(4)
    shot("recording-earlier")
    check("an earlier one plays too", heard().count("plays what it kept") > before and moves()[0])
    d.press("back")
    time.sleep(6)
    shot("live-again")
    good, more = moves()
    check("Back goes back to live", good and not d(text="Play Again").exists, more)
    time.sleep(6)


def speak():
    """Sound Alarm, and something said through the camera."""
    time.sleep(6)
    keys("center", "right", "right", "right", "right")
    shot("buttons")
    keys("center")
    check("Sound Alarm asks first", wait("Sound the Alarm.") and "alarm mode" not in heard())
    shot("alarm-asks")
    keys("center")
    check("the alarm sounds", wait("The alarm is sounding.*") and "alarm mode" in heard(), heard()[-200:].replace("\n", " | "))
    shot("alarm")
    # The highlight is on Stop Alarm, or comes there with the buttons.
    d.press("center")
    time.sleep(1.2)
    shot("stop-alarm")
    if "alarm mode=2 on=0" not in heard():
        d.press("center")
        time.sleep(1.2)
    check("and is stopped", "alarm mode=2 on=0" in heard(), heard()[-200:].replace("\n", " | "))
    time.sleep(7)
    keys("center", "right", "right", "right", "center")
    check("Speak has things to say", wait("Hello, can I help you."))
    shot("speak")
    first = "Talk into the Remote" in words()
    print("   the remote can be talked into:", first, "voices:", sh("settings get secure tts_default_synth; pm list packages tts").replace("\n", " "), flush=True)
    keys(*["down"] * first, "center")
    said = wait("(Said.|This TV has no voice.*)", 40)
    shot("said")
    check("the camera says it", said and re.search(r"heard [1-9]", heard()) and "noise" not in heard(), words()[:200] + " | " + heard()[-200:].replace("\n", " | "))
    time.sleep(6)


def main():
    testcam()
    helper_alone()
    setup()
    first = app_pid()
    check("the app runs", bool(first))
    check("the cameras page opens", cameras())
    shot("cameras")
    find_reolinks()
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    time.sleep(3)
    check("Manage Cameras opens the list", manage())
    check("Reolink by Address opens", (add_way(3), wait(FORM))[1])
    if "Reolink by Address opens" in failed:
        raise Stop("no form")
    shot("form")
    frames("Reolink by Address over all the cameras")

    fill(0, "8.8.8.8")
    add()
    check("an address outside the home network is refused", wait("Enter the camera's address on your home network.*"))
    shot("outside")

    fill(0, HOST)
    fill(1, "Test Camera")
    check("everything typed is there", d(text=HOST).exists and d(text="Test Camera").exists)  # with six videos behind it, letters got lost
    fill(3, "wrong")
    add()
    check("a wrong password is told", wait("The camera says the name or password is wrong.*", 25))
    shot("wrong")
    if not heard().count("wrong login"):
        print("   the stand-in camera never heard from the app", flush=True)
    check("the helper program starts in the app", "wrong login" in heard())

    fill(3, PASSWORD)
    check("the password is dots at first", not d(text=PASSWORD).exists)
    go(4)
    keys("center")
    check("Show Password shows it", d(text=PASSWORD).exists and d(text="Hide Password").exists)
    keys("center")
    testcam("-refuse", "406")
    add()
    check("a camera of a Reolink account is told", wait("This camera is set up as an Account Device.*", 25))
    testcam("-refuse", "403")
    keys("center")
    check("another refusal is told with its number", wait("The camera is turning logins away.*403.", 25))
    shot("refusals")
    testcam()
    add()
    check("the camera is added", d(text=FORM).wait_gone(timeout=30) and wait("Test Camera"))
    if "the camera is added" in failed:
        raise Stop("not added")
    shot("added")

    close()
    shot("home")
    home = d.screenshot().convert("RGB")
    before = heard().count("plays stream 1")
    check("the camera button shows all of them", all_cameras() and wait("Test Camera"))
    most = 0
    for second in range(6):
        time.sleep(1)
        most = max(most, len(helpers()))
        if second == 3:
            shot("grid-soon")
    shot("grid")
    check("the time shows over all the cameras", d(textMatches=CLOCK).exists)
    good, more = moves(colors=0.03 if TIGHT else 0.2)  # the stand-in's single pictures are plain
    check("grid: the pictures play", good, more)
    played = heard().count("plays stream 1") - before
    if TIGHT:
        check(f"grid: all {SAVED} give pictures, and only the highlighted one plays", heard().count("gives pictures") >= SAVED and played == 1 and most <= 2, f"{heard().count('gives pictures')} pictures, {played} played, {most} at once")
        keys("right")
        time.sleep(3)
        check("grid: the highlight takes the playing with it", heard().count("plays stream 1") - before == 2 and len(helpers()) == 2)
        keys("left")
    else:
        check(f"grid: all {SAVED} connect", played >= SAVED and len(helpers()) == SAVED, f"{played} played, {len(helpers())} at once")
    camera.kill()
    check("grid: cameras that are gone say so", wait("Can.t reach the camera.*", 120 if TIGHT else 60))
    shot("gone")
    testcam()
    time.sleep(60 if TIGHT else 25)
    good, more = moves(colors=0.03 if TIGHT else 0.2)  # the stand-in's single pictures are plain
    check("grid: and come back by themselves", good, more)
    if TIGHT:
        # Cameras that give no single pictures play in turns.
        testcam("-blind")
        before = heard().count("plays stream 1")
        time.sleep(75)
        shot("turns")
        played = heard().count("plays stream 1") - before
        check("grid: without pictures they play in turns", played >= SAVED and len(helpers()) <= 3, f"{played} played, {len(helpers())} at once")
        testcam()
        time.sleep(30)
    keys("right", "right", "down", "center")
    time.sleep(8)
    shot("full")
    check("the time shows over a camera", d(textMatches=CLOCK).exists)
    good, more = moves()
    check("full screen: the picture plays", good, more)
    size = d.window_size()
    players = [line for line in sh("dumpsys audio").splitlines() if "state:started" in line and "USAGE_MEDIA" in line]
    check("full screen: sound plays", bool(players), players[0].strip()[:120] if players else "")
    check("one helper runs", len(helpers()) == 1, str(len(helpers())))
    args = " ".join(helpers())
    check("no address or password on its command line", HOST not in args and PASSWORD not in args)

    time.sleep(6)  # the buttons are gone
    keys("center", "right", "right", "center")
    shot("move")
    check("Move Camera says how", wait("Hold an arrow.*"))
    keys("left", "up")
    said = heard()
    check("the arrows move the camera, and it stops", all(w in said for w in ("moves left", "moves up")) and said.rstrip().rsplit("moves ", 1)[-1].startswith("stop"), said[-200:].replace("\n", " | "))
    d.press("back")
    time.sleep(1)
    check("Back ends moving, still full screen", not d(textMatches="Hold an arrow.*").exists and moves()[0])
    speak()
    recordings()
    d.press("back")
    time.sleep(3)
    if not d(text="Manage Cameras").exists:  # the first Back can take only the buttons away
        d.press("back")
        time.sleep(3)
    check("Back goes to all the cameras", wait("Manage Cameras"))
    shot("grid-again")
    testcam("-slow", "1500ms")
    time.sleep(40 if TIGHT else 20)
    opening(home)
    testcam()
    time.sleep(20)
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
        all_cameras(); keys("center"); time.sleep(4)
        shot(f"back{turn}")
        good, more = moves()
        check(f"full screen again plays ({turn + 1})", good, more)
    print("   connections while going to and fro:", heard().count("plays stream") - plays, flush=True)

    testcam("-hevc", "-slow", "1500ms")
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
    alerts()
    testcam()
    phone_page()
    check("the app never stopped", app_pid() == first, f"{first} {app_pid()}")

    # The tour of what is new goes through the cameras.
    sh(f"am force-stop {APP}")
    time.sleep(2)
    tours.remember(False, 0)
    sh(f"am start -n {APP}/com.nuvio.tv.MainActivity")
    # Home's first questions, if they are still to come.
    for _ in range(10):
        time.sleep(6)
        if d(text="Skip Tour").exists:
            break
        if d(text="Choose your Nuvio experience").exists:
            d.press("center")
        elif d(text="Continue without account").exists:
            keys("right", "right", "center")
        elif d(text="Skip").exists:
            keys("up", "up", "up", "down", "center")
    cards = tours.walk(d, shot, "tour", 120)
    titles = [title for title, _ in cards]
    print("   cards:", cards, flush=True)
    check("the What's New Tour shows the cameras", "The Time on Your Cameras" in titles and "See Who Was There" in titles and titles[-1] == "You're All Set!", str(len(titles)))
    time.sleep(4)
    # The one helper left listens for the alerts.
    check("and leaves them, for Home", len(helpers()) <= 1 and not d(text="Skip Tour").exists and not d(text="Manage Cameras").exists, str(len(helpers())))
    shot("tour-over")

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
