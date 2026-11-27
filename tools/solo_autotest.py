"""Dev smoke test: one client plays a map in autoplay and takes screenshots (like ./gradlew runAutotest, but for any map).

    ./gradlew printClientLaunch
    python tools/solo_autotest.py <map id | song file in run/blockbeat> [seconds] [good|average]

Outputs: run/screenshots/bb_*.png and run/solo-autotest.log
"""
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main():
    key = sys.argv[1] if len(sys.argv) > 1 else "run-away-with-me.mp3"
    seconds = sys.argv[2] if len(sys.argv) > 2 else "45"
    human = sys.argv[3] if len(sys.argv) > 3 else None  # good | average: human-like bot instead of perfect autoplay
    lines = open(os.path.join(ROOT, "build", "client-launch.txt"), encoding="utf-8").read().split("\n")
    exe, rest = lines[0], lines[1:]
    if exe in ("null", ""):
        exe = "java"
    cp_i = rest.index("-cp")
    jvm, cp, main_class, args = rest[:cp_i], rest[cp_i + 1], rest[cp_i + 2], rest[cp_i + 3:]
    jvm += [
        "-Dfabric.dli.config=" + os.path.join(ROOT, ".gradle", "loom-cache", "launch.cfg"),
        "-Dfabric.dli.env=client",
        "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient",
        f"-Dblockbeat.autotest={key}",
        f"-Dblockbeat.autotest.seconds={seconds}",
    ] + ([f"-Dblockbeat.human={human}"] if human else []) + [
        "-Xmx2G",
    ]
    run = os.path.join(ROOT, "run")
    argfile = os.path.join(run, "solo-autotest.args")
    with open(argfile, "w", encoding="utf-8") as f:
        for a in jvm + ["-cp", cp, main_class] + args + ["--width", "854", "--height", "480"]:
            f.write('"' + a.replace("\\", "\\\\").replace('"', '\\"') + '"\n')
    with open(os.path.join(run, "solo-autotest.log"), "w", encoding="utf-8") as log:
        code = subprocess.call([exe, "@" + argfile], cwd=run, stdout=log, stderr=subprocess.STDOUT, timeout=600)
    print("exit", code)


if __name__ == "__main__":
    main()
