"""End-to-end check of the installed app against a real sync server, driven through the UI with UIAutomator.

    python3 scripts/android_e2e.py https://goals.example.be [--allow-release]

Needs a booted emulator or phone (adb), the app installed with that server built in (sync.url), and sign-up
open on the server. It clears ONLY Little Often's data on the device, creates two throwaway accounts
(e2e-…), and prints the command to delete them afterwards. Screenshots go to screenshots/current/.
It refuses to clear a release install (it could be someone's real phone) unless --allow-release is given.
"""
import datetime, json, os, re, secrets, subprocess, sys, time, urllib.error, urllib.request
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SDK = os.environ.get("ANDROID_HOME") or str(ROOT / ".android-sdk")
ADB = str(Path(SDK) / "platform-tools/adb")
APP = "dev.littleoften.app"
SHOTS = ROOT / "screenshots/current"


def adb(*args): return subprocess.check_output([ADB, *args], stderr=subprocess.STDOUT)
def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/little-often-e2e.xml")
    return list(ET.fromstring(adb("shell", "cat", "/sdcard/little-often-e2e.xml")).iter("node"))
def texts(): return [n.get("text") for n in nodes() if n.get("text")]
def descs(): return [n.get("content-desc") for n in nodes() if n.get("content-desc")]
def click(n):
    x, y, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    adb("shell", "input", "tap", str((x + x2) // 2), str((y + y2) // 2)); time.sleep(.4)
def tap(text):
    for n in nodes():
        if n.get("text") == text or n.get("content-desc") == text: return click(n)
    raise AssertionError(f"not visible: {text}")
def wait_for(text, timeout=25):
    end = time.time() + timeout
    while time.time() < end:
        if text in texts() or text in descs(): return
        time.sleep(1)
    shot("FAILED"); raise AssertionError(f"timeout waiting for {text!r}; visible: {texts()[:14]}")
def field(label, value):
    n = next(n for n in nodes() if n.get("class") == "android.widget.EditText" and any(c.get("text") == label for c in n.iter("node")))
    click(n); adb("shell", "input", "keyevent", "123", *(["67"] * (len(n.get("text", "")) + 2)))
    adb("shell", "input", "text", value.replace(" ", "%s")); adb("shell", "input", "keyevent", "4"); time.sleep(.3)
def scroll_to(text):
    for _ in range(6):
        if text in texts(): return
        adb("shell", "input", "swipe", "540", "1700", "540", "800", "300"); time.sleep(.4)
    raise AssertionError(text)
def scroll_to_desc(desc):
    for _ in range(6):
        if desc in descs(): return
        adb("shell", "input", "swipe", "540", "1600", "540", "900", "300"); time.sleep(.5)
    raise AssertionError(f"not found: {desc}; visible: {descs()[:10]}")
def scroll_top():
    for _ in range(4): adb("shell", "input", "swipe", "540", "700", "540", "1700", "200")
    time.sleep(.5)
def shot(name): SHOTS.mkdir(parents=True, exist_ok=True); (SHOTS / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))
def launch(): adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity"); time.sleep(1)
def ok(message): print("PASS", message, flush=True)


def api(server, method, path, body=None, token=None):
    headers = {"Content-Type": "application/json", "User-Agent": "little-often-e2e"}
    if token: headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(server + path, method=method, data=None if body is None else json.dumps(body).encode(), headers=headers)
    try:
        with urllib.request.urlopen(request) as response: return json.load(response)
    except urllib.error.HTTPError as e: raise AssertionError(f"{method} {path}: {e.code} {e.read()[:200]}")


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    server = args[0].rstrip("/") if args else sys.exit(__doc__)
    tag = secrets.token_hex(3)
    me, other = f"e2e-{tag}", f"e2e-{tag}-b"
    today = (datetime.date.today() - datetime.date(1970, 1, 1)).days
    if "--allow-release" not in sys.argv:
        adb("shell", "run-as", APP, "id")  # fails on a non-debuggable (release) install: don't wipe a real phone
    adb("shell", "pm", "clear", APP)

    # Someone else is already on the leaderboard.
    other_token = api(server, "POST", "/v1/signup", {"username": other, "password": "e2e-password"})["token"]
    api(server, "POST", "/v1/shared/talk-to-someone/entries", {"day": today}, other_token)

    launch(); wait_for("Log in"); shot("login")
    assert "Continue without an account" not in texts(); ok("the app requires an account")
    tap("New here? Create an account"); field("Username", me); field("Password", "e2e-password"); field("Repeat password", "e2e-password")
    tap("Create account")
    goal = api(server, "GET", f"/v1/shared?day={today}&period=month", token=other_token)["goals"][0]
    wait_for(goal["title"]); wait_for(f"{goal['action']} · +1")
    tabs = [t for t in texts() if t in ("Together", "Progress", "Settings", "Runs")]
    assert tabs[-3:] == ["Together", "Progress", "Settings"] and "Runs" not in tabs, tabs
    ok("after sign-up the app opens on Together; tabs are Together, Progress, Settings")

    tap(f"{goal['action']} · +1"); wait_for("Nice! +1 · 1 of 3 today"); tap("Undo"); time.sleep(2)
    tap(f"{goal['action']} · +1"); time.sleep(2); tap(f"{goal['action']} · +1"); time.sleep(2)
    wait_for(f"{me} (you)"); shot("together")
    board = {r["username"]: r["points"] for r in api(server, "GET", f"/v1/shared?day={today}&period=month", token=other_token)["goals"][0]["leaderboard"]}
    assert board[me] == 2 and board[other] == 1, board; ok("logging, Undo and the leaderboard agree with the server (2 vs 1)")

    tap("Progress"); target = goal.get("monthlyTarget") or 30
    wait_for(f"2 points gathered. {target - 2} points to your target."); wait_for("Your pace")
    today_label = datetime.date.today().strftime("%b %-d, %Y")
    shot("progress"); scroll_to_desc(f"{today_label}: 2 points"); shot("progress-calendar")
    ok("Progress uses the original design: points toward the monthly target, pace, calendar with today's 2 points")
    tap(f"{today_label}: 2 points"); wait_for("Today, a little at a time."); wait_for("2 points · 2 entries")
    tap(f"Remove {goal['title']} entry"); time.sleep(2); scroll_top(); wait_for("1 point gathered. " + str(target - 1) + " points to your target.")
    tap(f"{goal['title']} · +1 pts"); wait_for(f"2 points gathered. {target - 2} points to your target.")
    ok("the day sheet removes an entry and the bottom button logs one; totals follow")
    tap("Settings"); wait_for("Account"); assert not {"Save a backup", "Export entries as CSV", "Delete all data"} & set(texts()), texts()
    shot("settings"); ok("Settings has no personal-journal options")
    adb("shell", "am", "force-stop", APP); launch(); wait_for(goal["title"]); ok("after a restart the app opens on Together")
    tap("Settings"); scroll_to("Account"); tap("Account"); time.sleep(.5); tap("Log out"); wait_for("Log in"); ok("logging out returns to the login screen")
    print(f"\nRemove the test accounts with:\n  docker compose exec sync python app.py deluser {me}\n  docker compose exec sync python app.py deluser {other}")


if __name__ == "__main__":
    main()
