"""Dev smoke test for duels: launches 3 dev clients (Host opens a LAN world, Guest + Spectator join),
Host challenges Guest, both play in autoplay, everyone takes screenshots and quits.

Usage (from the project root):
    ./gradlew printClientLaunch
    python tools/duel_autotest.py path/to/song.mp3

Outputs: run-duel/<role>/screenshots/*.png and run-duel/<role>.log
"""
import os
import shutil
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RUN = os.path.join(ROOT, "run-duel")
SHARED = os.path.join(RUN, "shared", "blockbeat")


def main():
    # --fetch <map.bbmap>: the map is on the site; Host has it, Guest starts with an empty maps folder and
    # must download it through the challenge flow (needs blockbeat-web running on the server's apiUrl)
    argv_ = sys.argv[1:]
    fetch_pkg = None
    shared_pkg = None  # --map <map.bbmap>: both duelists already have this map (no export)
    # --human: duelists play like people (Host "good", Guest "average") instead of perfect autoplay
    # --record: the spectator saves 20 fps frames to run-duel/frames (1280x720) for a trailer
    human = "--human" in argv_
    record = "--record" in argv_
    argv_ = [a for a in argv_ if a not in ("--human", "--record")]
    if argv_[:1] == ["--fetch"]:
        fetch_pkg, argv_ = argv_[1], argv_[2:]
    elif argv_[:1] == ["--map"]:
        shared_pkg, argv_ = argv_[1], argv_[2:]
    song = argv_[0] if argv_ else os.path.join(ROOT, "run", "blockbeat", "run-away-with-me.mp3")
    lines = open(os.path.join(ROOT, "build", "client-launch.txt"), encoding="utf-8").read().split("\n")
    exe, rest = lines[0], lines[1:]
    if exe in ("null", ""):
        exe = shutil.which("java") or "java"
    cp_i = rest.index("-cp")
    jvm, cp, main_class, args = rest[:cp_i], rest[cp_i + 1], rest[cp_i + 2], rest[cp_i + 3:]
    # what Loom's run task adds at exec time (DevLaunchInjector)
    jvm += [
        "-Dfabric.dli.config=" + os.path.join(ROOT, ".gradle", "loom-cache", "launch.cfg"),
        "-Dfabric.dli.env=client",
        "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient",
    ]

    os.makedirs(os.path.join(SHARED, "maps"), exist_ok=True)
    shutil.copy(song, os.path.join(SHARED, os.path.basename(song)))
    guest_dir = SHARED
    site_map = None
    if shared_pkg:
        site_map = os.path.basename(shared_pkg).rsplit(".", 1)[0]
        shutil.copy(shared_pkg, os.path.join(SHARED, "maps", os.path.basename(shared_pkg)))
    if fetch_pkg:
        site_map = os.path.basename(fetch_pkg).rsplit(".", 1)[0]
        shutil.copy(fetch_pkg, os.path.join(SHARED, "maps", os.path.basename(fetch_pkg)))
        guest_dir = os.path.join(RUN, "guest-only", "blockbeat")
        shutil.rmtree(guest_dir, ignore_errors=True)
        os.makedirs(os.path.join(guest_dir, "maps"))

    procs = []
    for role, name in (("host", "Host"), ("guest", "Guest"), ("spec", "Spectator")):
        cwd = os.path.join(RUN, role)
        shutil.rmtree(os.path.join(cwd, "screenshots"), ignore_errors=True)
        os.makedirs(cwd, exist_ok=True)
        extra = [
            f"-Dblockbeat.duel={role}",
            f"-Dblockbeat.duel.song={os.path.basename(song)}",
            f"-Dblockbeat.dir={guest_dir if role == 'guest' else SHARED}",
            f"-Dblockbeat.duel.maxSeconds={75 if record else 50}",
            "-Xmx2G",
        ]
        if role != "spec":
            extra.append("-Dblockbeat.duelauto=true")
            if human:
                extra.append("-Dblockbeat.human=" + ("good" if role == "host" else "average"))
        size = ["--width", "854", "--height", "480"]
        if role == "spec" and record:
            frames = os.path.join(RUN, "frames")
            shutil.rmtree(frames, ignore_errors=True)
            extra.append("-Dblockbeat.record=" + frames)
            size = ["--width", "1280", "--height", "720"]
        if role == "host" and site_map:
            extra.append(f"-Dblockbeat.duel.map={site_map}")
        argv = jvm + extra + ["-cp", cp, main_class] + args + ["--username", name] + size
        argfile = os.path.join(RUN, f"{role}.args")
        with open(argfile, "w", encoding="utf-8") as f:
            for a in argv:
                f.write('"' + a.replace("\\", "\\\\").replace('"', '\\"') + '"\n')
        log = open(os.path.join(RUN, f"{role}.log"), "w", encoding="utf-8")
        procs.append((role, subprocess.Popen([exe, "@" + argfile], cwd=cwd, stdout=log, stderr=subprocess.STDOUT)))
        time.sleep(20 if role == "host" else 5)  # the host must have its world open first

    deadline = time.time() + 15 * 60
    for role, p in procs:
        try:
            p.wait(timeout=max(1, deadline - time.time()))
            print(f"{role}: exit {p.returncode}")
        except subprocess.TimeoutExpired:
            p.kill()
            print(f"{role}: killed (timeout)")


if __name__ == "__main__":
    main()
