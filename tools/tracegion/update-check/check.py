"""After an update Monolith asks whether to finish it. Here the built app is told it was just updated; the answer is Finish
Now, and then Android has to have compiled it, with Monolith back on screen."""
import os
import re
import subprocess
import sys
import time

import uiautomator2

APP = "com.tracegion.launcher"
MAIN = f"{APP}/com.nuvio.tv.MainActivity"
SHOTS, STORE = os.environ["SHOTS"], os.environ["STORE"]
d = uiautomator2.connect()
failed, taken = [], [0]


def sh(command):
    return subprocess.run(["adb", "shell", command], capture_output=True, text=True).stdout


def shot(name):
    taken[0] += 1
    try:
        d.screenshot().convert("RGB").resize((960, 540)).save(f"{SHOTS}/{taken[0]:02d}-{name}.png")
    except Exception as e:
        print("   no picture:", repr(e)[:100])


def words():
    found = re.findall(r' (?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
    return " | ".join(dict.fromkeys(found))[:400]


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


def compiled():
    return " ".join(sh(f"dumpsys package dexopt | grep -A6 '\\[{APP}\\]'").split())[:300]


def start():
    sh(f"monkey -p {APP} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p {APP} -c android.intent.category.LAUNCHER 1")


sh(f"settings put global window_animation_scale 0; pm grant {APP} android.permission.POST_NOTIFICATIONS; appops set {APP} REQUEST_INSTALL_PACKAGES allow")
start()
time.sleep(20)
for step in range(12):
    now = words()
    print("   start:", now[:160], flush=True)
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
sh(f"cmd package set-home-activity {MAIN}")
say("without an update it asks nothing", "Finish the Update" not in words())
sh(f"am force-stop {APP}")
time.sleep(2)
version = re.search(r"versionName=(\S+)", sh(f"dumpsys package {APP}")).group(1)
varint = lambda n: bytes([n]) if n < 128 else bytes([n & 127 | 128]) + varint(n >> 7)
field = lambda number, data: varint(number << 3 | 2) + varint(len(data)) + data
open("/tmp/entry", "wb").write(field(1, field(1, b"optimize_later_release_tag") + field(2, field(5, b"v" + version.encode()))))
subprocess.run(["adb", "push", "/tmp/entry", "/data/local/tmp/entry"], capture_output=True)
home = f"/data/data/{APP}/files/datastore"
print(sh(f"ls {home} | tr '\\n' ' '; cat /data/local/tmp/entry >> {home}/{STORE}; chown $(stat -c %u:%g {home}) {home}/{STORE}; restorecon {home}/{STORE}; ls -l {home}/{STORE}"))
sh(f"cmd package compile --reset {APP}; cmd package compile -f -m verify {APP}")
print("   before:", compiled(), flush=True)
start()
say("after an update it asks", d(text="Finish the Update?").wait(timeout=60), words()[:120])
shot("asks")
pid, began = sh(f"pidof {APP}").strip(), time.time()
keys("center")
shot("working")
say("it says what is going on", d(text="Finishing the Update").exists)
gone = back = None
while time.time() - began < 420:
    now = sh(f"pidof {APP}").strip()
    if gone is None and now != pid:
        gone = time.time() - began
    if gone is not None and now and now != pid and APP in sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'"):
        back = time.time() - began
        break
    if gone is None and d(textMatches="(?i)(update|install)").exists:
        print("   Android asks:", words()[:200]); shot("android-asks"); d(textMatches="(?i)(update|install)").click()
    time.sleep(1)
say("Android closes it and it comes back by itself", back is not None, f"closed after {gone and round(gone)} s, back after {back and round(back)} s")
after = compiled()
say("and it is compiled", "speed-profile" in after, after)
if back is None:
    d.press("home")
time.sleep(25)
shot("home")
say("it doesn't ask again", "Finish the Update" not in words(), words()[:120])
for line in sh("logcat -d").splitlines():
    if re.search(r"FATAL EXCEPTION|E AndroidRuntime|UpdateInstall|PackageInstallerSession.*(tracegion|dm)|Dexopt.*tracegion", line):
        print("   log:", line[:240])
print(f"{len(failed)} failed: {failed}")
sys.exit(1 if failed else 0)
