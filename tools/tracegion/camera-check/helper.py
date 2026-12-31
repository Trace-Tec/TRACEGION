"""Runs the app's own Reolink helper, taken out of the APK, with Android's system libraries: helper.py <apk> <testcam> <media>"""
import json
import os
import platform
import struct
import subprocess
import sys
import threading
import time
import zipfile

apk, testcam, media = sys.argv[1:4]
failed = 0


def run(abi, password, high, seconds):
    image, system = {"arm64-v8a": ("aarch64", "linux/arm64"), "armeabi-v7a": ("arm", "linux/arm/v7")}[abi]
    program = subprocess.Popen(
        ["docker", "run", "--rm", "-i", "--network", "host", "--security-opt", "seccomp=unconfined", "--platform", system, "-v", f"{os.getcwd()}/{abi}:/helper",
         "--entrypoint", "/helper", f"termux/termux-docker:{image}"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    giveup = threading.Timer(90, lambda: subprocess.run("docker kill $(docker ps -q)", shell=True))
    giveup.start()
    program.stdin.write((json.dumps({"Host": "127.0.0.1", "User": "admin", "Password": password, "High": high}) + "\n").encode())
    program.stdin.flush()
    kinds, size, end, start = {}, None, b"", None
    while start is None or time.time() - start < seconds:
        head = program.stdout.read(64)
        if len(head) < 64:
            break
        start = start or time.time()
        facts = struct.unpack(">8q", head)
        data = program.stdout.read(facts[7])
        if facts[0] == 5:
            end = data
            break
        if facts[7]:
            kinds[facts[0]] = kinds.get(facts[0], 0) + 1
        if facts[0] == 1:
            size = facts[2:5]
    program.stdin.close()  # tells it to stop
    while program.stdout.read(1 << 16):
        pass
    code = program.wait(20)
    giveup.cancel()
    return kinds, size, end, code


def check(what, good, found):
    global failed
    failed += not good
    print(("PASS  " if good else "FAIL  ") + what, found, flush=True)


for abi in sys.argv[4:]:
    with open(abi, "wb") as out:
        out.write(zipfile.ZipFile(apk).read(f"lib/{abi}/libnuvio_reolink.so"))
    os.chmod(abi, 0o755)
    subprocess.run(["docker", "pull", "-q", "--platform", "linux/arm64" if abi == "arm64-v8a" else "linux/arm/v7",
                    "termux/termux-docker:" + ("aarch64" if abi == "arm64-v8a" else "arm")], check=True)
    print("==", abi, "on", platform.machine(), flush=True)
    for name, args in (("H.264", []), ("H.265", ["-hevc"])):
        camera = subprocess.Popen([testcam, "-dir", media, *args], stderr=subprocess.DEVNULL)
        time.sleep(1)
        got = run(abi, "test-password", True, 6)
        check(f"{abi}: high resolution, {name}", got[0].get(2, 0) > 60 and got[0].get(3, 0) > 60 and got[1] and got[1][0] == 1920 and got[3] == 0, got)
        if not args:
            got = run(abi, "test-password", False, 4)
            check(f"{abi}: low resolution", got[0].get(2, 0) > 40 and got[1] and got[1][0] == 640 and got[3] == 0, got)
            got = run(abi, "wrong", True, 4)
            check(f"{abi}: wrong password", got[2] == b"LOGIN", got)
        camera.kill()
        camera.wait()
sys.exit(failed > 0)
