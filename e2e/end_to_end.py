#!/usr/bin/env python3
"""End-to-end test of the finished app on an emulated phone, see "End-to-end test" in ARCHITECTURE.md.

    end_to_end.py OLD.apk NEW.apk [--model yamnet.tflite] [--serial emulator-5554] [--grpc localhost:8554]

1. Version 1.1.1 with some nights is updated. Everything must still be there.
2. Snoring is played into the microphone. An episode must appear that can be played, and the AI must have heard it.
3. A backup is saved. After all data of the app was deleted, it must bring everything back.

Both apps need the same signature and the emulator an image with root access (not one with the Play Store). It deletes
all data of the app on that phone, so it only runs on emulators.
"""
import argparse, array, math, os, random, re, shutil, sqlite3, subprocess, sys, tempfile, time, wave
import xml.etree.ElementTree as ET

APP = "com.aistudio.snoredetector.afkwd"
DATA = f"/data/data/{APP}"
DB = f"{DATA}/databases/snore_detector_database"
RATE = 44100
DAY = 86_400_000

parser = argparse.ArgumentParser()
parser.add_argument("old"), parser.add_argument("new")
parser.add_argument("--model"), parser.add_argument("--serial", default="emulator-5554")
parser.add_argument("--grpc", default="localhost:8554"), parser.add_argument("--out", default="e2e-result")
# For a computer without hardware acceleration
parser.add_argument("--patience", type=float, default=1)
args = parser.parse_args()
folder = tempfile.mkdtemp()
os.makedirs(args.out, exist_ok=True)


def adb(*command, check=True):
    done = subprocess.run(["adb", "-s", args.serial, *command], capture_output=True, text=True, timeout=300 * args.patience)
    if check and done.returncode:
        raise AssertionError(f"adb {' '.join(command)}: {done.stdout}{done.stderr}")
    return done.stdout.replace("\r", "")


def shell(command, check=True):
    return adb("shell", command, check=check)


def step(text):
    print(f"{time.strftime('%X')}  {text}", flush=True)


def expect(what, actual, wanted):
    assert actual == wanted, f"{what}: {actual!r} instead of {wanted!r}"
    print(f"          ok: {what}", flush=True)


def wait(what, condition, seconds=30):
    end = time.time() + seconds * args.patience
    while True:
        result = condition()
        if result:
            return result
        assert time.time() < end, f"Waited in vain for: {what}"
        time.sleep(1)


# --- Screen ---

def nodes():
    # It fails while something moves
    shell("rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml", check=False)
    try:
        return list(ET.fromstring(shell("cat /data/local/tmp/ui.xml", check=False)).iter("node"))
    except ET.ParseError:
        return []


def find(pattern):
    for node in nodes():
        if any(re.fullmatch(pattern, node.get(key, "").strip(), re.S) for key in ("text", "content-desc")):
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            if right > left and bottom > top:
                return (left + right) // 2, (top + bottom) // 2


def tap(pattern, scroll=False, seconds=60):
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])

    def look():
        place = find(pattern)
        if place is None and scroll:
            shell(f"input swipe {width // 2} {height * 6 // 10} {width // 2} {height * 3 // 10} 400")
        return place
    x, y = wait(pattern, look, seconds)
    shell(f"input tap {x} {y}")


def launch():
    shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {APP}/.MainActivity")


def crashes():
    return shell("logcat -d -b crash", check=False).count(f"Process: {APP}")


# --- Data ---

def pull_database():
    """What the app has stored, also what is still in the write-ahead log."""
    local = os.path.join(tempfile.mkdtemp(dir=folder), "db")
    for end in ("", "-wal"):
        adb("pull", DB + end, local + end, check=end == "")
    return local


def rows(query):
    database = sqlite3.connect(pull_database())
    try:
        return database.execute(query).fetchall()
    finally:
        database.close()


def files(place):
    return sorted(shell(f"cd {DATA} && find {place} -type f -size +0 2>/dev/null", check=False).split())


def content():
    """Everything a backup must bring back. The folder of old recordings may change, their names and sound may not."""
    sounds = shell(f"cd {DATA} && find files/snore_clips no_backup/session_recordings -type f -exec md5sum {{}} + 2>/dev/null", check=False)
    return {
        "episodes": [(*row[:-1], row[-1] and os.path.basename(row[-1])) for row in
                     rows("select timestamp, durationSeconds, maxDb, snoreCount, sessionId, audioFilePath from snore_events order by timestamp")],
        "sessions": rows("select id, startTime, endTime, monitoredMinutes, snoreEventCount, heard, isBackfilled from monitoring_sessions order by id"),
        "sounds": rows("select sessionId, hex(data) from session_traces order by sessionId"),
        "recordings": sorted(line.split()[0] + " " + os.path.basename(line.split()[1]) for line in sounds.splitlines()),
    }


def owner():
    return shell(f"stat -c %u:%g {DATA}").strip()


def push(local, remote):
    shell(f"mkdir -p {os.path.dirname(remote)}")
    adb("push", local, remote)
    shell(f"chown -R {owner()} {os.path.dirname(remote)} && restorecon -R {DATA}")


def seed_old_version(now):
    """Two nights as 1.1.1 stored them: with the database that it has created itself."""
    launch()
    # Only there it opens its database
    tap("(?i)(sleep )?(history|log|logs)")
    wait("database of 1.1.1", lambda: shell(f"ls {DB}", check=False).strip())
    time.sleep(5 * args.patience)
    shell(f"am force-stop {APP}")
    local = pull_database()
    database = sqlite3.connect(local)
    expect("1.1.1 has database version 2", database.execute("pragma user_version").fetchone(), (2,))
    clips = os.path.join(folder, "snore_clips")
    os.makedirs(clips)
    times = [now - days * DAY + minutes * 60_000 for days in (20, 1) for minutes in (0, 25, 90)]
    for number, start in enumerate(times):
        path = f"/data/user/0/{APP}/files/snore_clips/snore_{start}.wav"
        with wave.open(f"{clips}/snore_{start}.wav", "wb") as file:
            file.setnchannels(1), file.setsampwidth(2), file.setframerate(16000)
            file.writeframes(array.array("h", (int(3000 * math.sin(i * (number + 3) / 100)) for i in range(48000))).tobytes())
        database.execute(
            "insert into snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, meanBandEnergy, meanLowFreqRatio, audioFilePath) "
            "values (?, 3.0, ?, 0.1, 0.05, 0.02, 0.8, ?)", (start, 60.0 + number, path))
    database.commit()
    database.execute("pragma wal_checkpoint(truncate)")
    database.close()
    shell(f"rm -f {DB}-wal {DB}-shm")
    push(local, DB)
    for name in os.listdir(clips):
        push(f"{clips}/{name}", f"{DATA}/files/snore_clips/{name}")
    preferences = os.path.join(folder, "preferences.xml")
    with open(preferences, "w") as file:
        file.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map><string name=\"themeMode\">DARK</string>"
                   "<boolean name=\"useRms\" value=\"true\" /><float name=\"rmsDbThreshold\" value=\"55.0\" /></map>")
    push(preferences, f"{DATA}/shared_prefs/snore_detector_preferences.xml")
    return times


# --- Sound ---

def snoring(seconds):
    """A quiet bedroom, and after ten seconds a snore every four seconds, as in TestSounds.kt."""
    chance = random.Random(1)
    level = lambda db: 32768 * 10 ** ((db - 112.35) / 20)
    sound = [chance.gauss(0, level(36)) for _ in range(int(seconds * RATE))]
    snores = []
    for _ in range(4):
        length = int((1.2 + chance.random() * 0.3) * RATE)
        snore = [0.0] * length
        for _ in range(40):
            turn = 2 * math.pi * (90 + chance.random() ** 1.5 * 800) / RATE
            factor, phase = 2 * math.cos(turn), chance.random() * 2 * math.pi
            before, current = math.sin(phase - turn), math.sin(phase)
            for i in range(length):
                snore[i] += current
                before, current = current, factor * current - before
        loud = level(66) / math.sqrt(20)
        snores.append([x * loud * math.sqrt(math.sin(math.pi * i / length)) for i, x in enumerate(snore)])
    at, number = 10.0, 0
    while at < seconds - 3:
        for i, x in enumerate(snores[number % 4], int(at * RATE)):
            sound[i] += x
        at, number = at + 4 + chance.random() * 0.4, number + 1
    return array.array("h", (max(-32768, min(32767, round(x))) for x in sound)).tobytes()


def play_into_microphone(raw):
    """Through the interface of the emulator. It takes the sound as fast as the phone records it."""
    from grpc_tools import protoc
    import grpc
    emulator = os.path.dirname(os.path.realpath(shutil.which("emulator") or os.path.join(os.environ["ANDROID_HOME"], "emulator", "emulator")))
    protoc.main(["", f"-I{emulator}/lib", f"-I{os.path.dirname(protoc.__file__)}/_proto", f"--python_out={folder}", f"--grpc_python_out={folder}",
                 f"{emulator}/lib/emulator_controller.proto"])
    sys.path.insert(0, folder)
    import emulator_controller_pb2 as pb, emulator_controller_pb2_grpc as service
    kind = pb.AudioFormat(samplingRate=RATE, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)
    size = RATE * 2 // 50
    packets = (pb.AudioPacket(format=kind, timestamp=int(time.time() * 1e6), audio=raw[i:i + size]) for i in range(0, len(raw) - size, size))
    service.EmulatorControllerStub(grpc.insecure_channel(args.grpc)).injectAudio(packets)


# --- The test ---

def update():
    step("1. Update from 1.1.1")
    adb("uninstall", APP, check=False)
    adb("install", "-g", args.old)
    times = seed_old_version(int(time.time() * 1000) // 1000 * 1000 - 8 * 3_600_000)
    old = files("files/snore_clips")
    expect("recordings of 1.1.1", len(old), 6)
    adb("install", "-r", "-g", args.new)
    launch()
    wait("history of the new version", lambda: find("History"), 60)
    wait("nights of the new version", lambda: rows("pragma user_version")[0][0] > 2 and len(rows("select id from monitoring_sessions")) == 2)
    # Its first tidying up must not take anything away
    time.sleep(10 * args.patience)
    events = rows("select timestamp, maxDb, audioFilePath from snore_events order by timestamp")
    expect("episodes", [event[:2] for event in events], [(start, 60.0 + i) for i, start in enumerate(times)])
    expect("recordings", files("files/snore_clips"), old)
    expect("episodes know their recordings", [os.path.basename(event[2]) for event in events], [f"snore_{start}.wav" for start in times])
    settings = shell(f"cat {DATA}/shared_prefs/snore_detector_preferences.xml")
    expect("settings", ("DARK" in settings, 'name="keepRecordings">ALWAYS' in settings), (True, True))
    wait("the note about the update", lambda: find("Updated to 2.0"))
    tap("OK")
    wait("the note is closed", lambda: find("(?i)start monitoring") and not find("Updated to 2.0"))
    shell(f"am force-stop {APP}")
    launch()
    wait("the dashboard", lambda: find("(?i)start monitoring"))
    expect("the note does not come back", find("Updated to 2.0"), None)


def night():
    step("2. A night with snoring")
    if args.model:
        push(args.model, f"{DATA}/no_backup/model/yamnet.tflite")
    raw = snoring(50)
    shell(f"am force-stop {APP}")
    launch()
    tap("START MONITORING")
    wait("monitoring", lambda: "isForeground=true" in shell(f"dumpsys activity services {APP}"))
    play_into_microphone(raw)
    tap("STOP")
    query = "select s.id, s.heard, e.snoreCount, e.timestamp from monitoring_sessions s join snore_events e on e.sessionId = s.id where s.isBackfilled = 0"
    found = wait("an episode", lambda: rows(query))
    expect("one episode", len(found), 1)
    assert 5 <= found[0][2] <= 11, f"{found[0][2]} snores instead of about 9"
    wait("its recording", lambda: files("no_backup/session_recordings"))
    time.sleep(5 * args.patience)
    if args.model:
        expect("the AI has heard it", rows(f"select isHeardByNetwork from monitoring_sessions where id = {found[0][0]}"), [(1,)])
    tap("History")
    tap("List", seconds=30)
    tap("Play.*", scroll=True)
    uid = owner().split(":")[0]
    wait("sound", lambda: re.search(rf"u/pid:{uid}/\d+.*state:started", shell("dumpsys audio")))
    print("          ok: it can be played", flush=True)


def backup():
    step("3. Backup and restore")
    shell(f"am force-stop {APP}")
    launch()
    tap("Settings")
    tap("Backup", scroll=True)
    before = content()
    expect("the backup has something to prove", [len(before[what]) for what in ("episodes", "sessions", "sounds", "recordings")], [7, 3, 1, 7])
    tap("Save a backup", scroll=True)
    tap("(?i)save")
    zips = lambda: shell("ls /sdcard/Download/SnoreDetector_Backup_*.zip /sdcard/SnoreDetector_Backup_*.zip 2>/dev/null", check=False).split()
    wait("the file", zips)
    time.sleep(8 * args.patience)
    name = os.path.basename(zips()[0])
    shell(f"pm clear {APP}")
    for permission in ("RECORD_AUDIO", "POST_NOTIFICATIONS"):
        shell(f"pm grant {APP} android.permission.{permission}")
    launch()
    tap("Settings")
    expect("nothing is left", rows("select count(*) from snore_events"), [(0,)])
    tap("Backup", scroll=True)
    tap("Restore a backup", scroll=True)
    tap("Choose a file")
    tap(re.escape(name))
    wait("the history", lambda: rows("select count(*) from snore_events")[0][0])
    time.sleep(8 * args.patience)
    after = content()
    for what in before:
        expect(f"{what} are the same", after[what], before[what])
    expect("settings", "DARK" in shell(f"cat {DATA}/shared_prefs/snore_detector_preferences.xml"), True)


def main():
    assert args.serial.startswith("emulator-"), "This deletes all data of the app, so it only runs on emulators"
    adb("root")
    adb("wait-for-device")
    shell("svc power stayon true; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; logcat -b all -c", check=False)
    shell("rm -f /sdcard/Download/SnoreDetector_Backup_*.zip")
    try:
        for part in (update, night, backup):
            part()
            expect("no crash", crashes(), 0)
        step("All good")
    except BaseException:
        # What it looked like
        with open(f"{args.out}/screen.png", "wb") as file:
            subprocess.run(["adb", "-s", args.serial, "exec-out", "screencap", "-p"], stdout=file, timeout=120)
        with open(f"{args.out}/log.txt", "w") as file:
            file.write(adb("logcat", "-d", check=False))
        with open(f"{args.out}/texts.txt", "w") as file:
            file.writelines(f"{node.get('bounds')} {node.get('text')} | {node.get('content-desc')}\n" for node in nodes())
        raise
    finally:
        shutil.rmtree(folder)


main()
