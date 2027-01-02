"""The tours (launcher/tour) in a practice TV: put off for the checks of other things, or walked through."""
import re
import subprocess
import time

APP = "com.tracegion.launcher"


def sh(command):
    return subprocess.run(["adb", "shell", command], capture_output=True, text=True).stdout


def remember(welcome, seen):
    """What the app remembers of its tours. It must not run."""
    with open("/tmp/tours.xml", "w") as f:
        f.write(f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="welcome_due" value="{str(welcome).lower()}" /><int name="news_seen" value="{seen}" /></map>\n')
    subprocess.run(["adb", "push", "/tmp/tours.xml", "/data/local/tmp/tours.xml"], capture_output=True)
    data = f"/data/data/{APP}"
    sh(f"mkdir -p {data}/shared_prefs; cp /data/local/tmp/tours.xml {data}/shared_prefs/tours.xml; chown -R $(stat -c %u:%g {data}) {data}/shared_prefs; chmod 771 {data}/shared_prefs; chmod 660 {data}/shared_prefs/tours.xml; restorecon -R {data}/shared_prefs")


def walk(d, shot, name, wait=90):
    """From its first card to Go to Home. Each card's title, and how long it took to come."""
    if not d(text="Skip Tour").wait(timeout=wait):
        return []
    sh(f"dumpsys gfxinfo {APP} reset")
    cards, began = [], time.time()
    for _ in range(20):
        time.sleep(1.5)
        shot(f"{name}-{len(cards) + 1}")
        found = re.findall(r' text="([^"]+)"', d.dump_hierarchy())
        end = "Go to Home" in found
        at = found.index("Skip Tour") if "Skip Tour" in found else found.index("Go to Home") if end else 0
        words = [w for w in found[:at] if w != "Back"]
        cards.append((words[-2] if len(words) > 1 else "?", round(time.time() - began, 1)))
        d.press("center")
        if end:
            break
        began = time.time()
        last = cards[-1][0]
        # The next card: another title, with its button.
        while time.time() - began < 15 and (d(text=last).exists or not d(textMatches="Next|Go to Home").exists):
            time.sleep(0.1)
    frames = sh(f"dumpsys gfxinfo {APP}")
    for line in re.findall(r"(Total frames rendered: \d+|Janky frames: .*|\d+th percentile: \d+ms)", frames)[:7]:
        print("   drawn:", line)
    return cards
