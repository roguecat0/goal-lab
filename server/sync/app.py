"""Little Often sync server: one journal per user account.

Stdlib only. Endpoints (JSON):
  GET  /healthz                 -> "ok"
  POST /v1/signup  {username, password} -> 200 {username, token}   (403 when ALLOW_SIGNUP=false, 409 if taken)
  POST /v1/login   {username, password} -> 200 {username, token}   (401 wrong credentials, 429 too many attempts)
  POST /v1/logout                       -> 200 {}                  (revokes the session token used)
  GET  /v1/journal                      -> {"revision": n, "data": {...} | null}
  PUT  /v1/journal {baseRevision, data} -> 200 {"revision": n+1} | 409 {"revision", "data"} when stale
  GET  /v1/shared?day=<epoch day>&period=month|all
                                        -> {"goals": [{id, title, description, pointsPerLog, maxPerDay, period, today, leaderboard: [{username, points, isMe}]}]}
  GET  /v1/shared/<goal>/history?day=<today>&month=<any day in the month>
                                        -> your per-day counts for that month, points, rank, streaks
  POST /v1/shared/<goal>/entries {day, today?} -> 200 {id, today} | 409 daily maximum reached
  DELETE /v1/shared/<goal>/entries/<id> -> 200 {today}          (only your own entries)
Authenticated endpoints need `Authorization: Bearer <token>` from signup/login.
`day` is the phone's local date as days since 1970-01-01; for corrections send the current local date as `today` and the selected date as `day`.

Passwords are stored as salted scrypt hashes; session tokens only as SHA-256 hashes.
The last KEEP_REVISIONS versions of each journal are kept as a safety net.

Admin CLI (inside the container: docker compose exec sync python app.py ...):
  users                 list accounts
  adduser <name>        create an account (prompts for a password)
  passwd <name>         set a new password and sign out all devices
  deluser <name>        delete an account and its journal
"""
import getpass
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
from datetime import date, timedelta
from urllib.parse import parse_qs, urlsplit
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB_PATH = os.environ.get("DB_PATH", "/data/little-often.db")
PORT = int(os.environ.get("PORT", "8080"))
ALLOW_SIGNUP = os.environ.get("ALLOW_SIGNUP", "true").lower() in ("1", "true", "yes")
# WAL is fastest on a local disk; use DELETE when /data is on a network share (NFS/SMB), where WAL's shared memory isn't safe.
DB_JOURNAL_MODE = os.environ.get("DB_JOURNAL_MODE", "WAL").upper()
if DB_JOURNAL_MODE not in ("WAL", "DELETE", "TRUNCATE", "PERSIST"):
    raise SystemExit(f"DB_JOURNAL_MODE must be WAL, DELETE, TRUNCATE or PERSIST, not {DB_JOURNAL_MODE!r}")
KEEP_REVISIONS = int(os.environ.get("KEEP_REVISIONS", "50"))
# Web origins (scheme://host[:port], comma-separated) whose pages may call this server from a browser,
# e.g. https://<user>.github.io for the web app. Empty: browsers may only call it from its own origin.
CORS_ORIGINS = {o.strip().rstrip("/") for o in os.environ.get("CORS_ORIGINS", "").split(",") if o.strip()}
MAX_BODY = 6_000_000
USERNAME = re.compile(r"^[a-z0-9._-]{3,32}$")

# With the database on a NAS: refuse to start (Docker retries) rather than create an empty database when the share isn't mounted.
if os.environ.get("REQUIRE_EXISTING_DB", "false").lower() in ("1", "true", "yes") and not os.path.exists(DB_PATH):
    raise SystemExit(f"{DB_PATH} does not exist. Is the share mounted? (REQUIRE_EXISTING_DB=true)")

lock = threading.Lock()
db = sqlite3.connect(DB_PATH, check_same_thread=False, isolation_level=None)
db.execute(f"PRAGMA journal_mode={DB_JOURNAL_MODE}")
db.execute("PRAGMA foreign_keys=ON")
db.executescript("""
CREATE TABLE IF NOT EXISTS users (id INTEGER PRIMARY KEY, username TEXT UNIQUE NOT NULL, password TEXT NOT NULL, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sessions (token_hash TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at INTEGER NOT NULL, last_used INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS journals (user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, revision INTEGER NOT NULL, data TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY (user_id, revision));
CREATE TABLE IF NOT EXISTS shared_entries (id TEXT PRIMARY KEY, goal TEXT NOT NULL, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, day INTEGER NOT NULL, created_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS shared_entries_goal_day ON shared_entries (goal, day);
""")


# --- passwords and sessions -------------------------------------------------
def hash_password(password, salt=None):
    salt = salt or secrets.token_bytes(16)
    digest = hashlib.scrypt(password.encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)
    return f"scrypt${salt.hex()}${digest.hex()}"


def check_password(password, stored):
    _, salt, _ = stored.split("$")
    return hmac.compare_digest(hash_password(password, bytes.fromhex(salt)), stored)


DUMMY_HASH = hash_password(secrets.token_hex(8))  # equalises timing for unknown usernames


def token_hash(token):
    return hashlib.sha256(token.encode()).hexdigest()


def new_session(user_id):
    token = secrets.token_urlsafe(32)
    now = int(time.time())
    db.execute("INSERT INTO sessions VALUES (?, ?, ?, ?)", (token_hash(token), user_id, now, now))
    return token


def validate_credentials(username, password):
    if not isinstance(username, str) or not isinstance(password, str):
        return "Enter a username and password."
    if not USERNAME.match(username):
        return "Usernames are 3–32 characters: letters, numbers, dots, dashes or underscores."
    if not 8 <= len(password) <= 200:
        return "Use a password of at least 8 characters."
    return None


# --- brute-force protection: 10 failures per IP or username per 15 minutes ----
failures = {}
WINDOW, LIMIT = 900, 10


def blocked(*keys):
    now = time.time()
    with lock:
        return any(len([t for t in failures.get(k, []) if now - t < WINDOW]) >= LIMIT for k in keys)


def record_failure(*keys):
    now = time.time()
    with lock:
        for k in keys:
            failures[k] = [t for t in failures.get(k, []) if now - t < WINDOW] + [now]


# --- shared goals: one goal everyone takes part in, with a leaderboard -------
SHARED_GOALS = {
    # The id is permanent (entries refer to it); title, description and action text can change freely.
    "talk-to-someone": {
        "id": "talk-to-someone",
        "title": "Talked with a stranger",
        "description": "Start a conversation with someone you don't know: a neighbour, a shop assistant, someone at the bus stop.",
        "action": "I talked with a stranger",
        "unit": "conversation",
        "monthlyTarget": 30,  # points per month the Progress page measures your pace against
        "pointsPerLog": 1,
        "maxPerDay": 3,  # Legacy clients render this many dots.
        "unlimited": True,
    },
}
EPOCH = date(1970, 1, 1)


def check_day(value):
    """The phone's local date (days since 1970-01-01), allowed within a day of the server's UTC date."""
    today = (date.today() - EPOCH).days
    if not isinstance(value, int) or abs(value - today) > 1:
        return None
    return value


def month_range(day):
    d = EPOCH + timedelta(days=day)
    first = d.replace(day=1)
    following = (first + timedelta(days=32)).replace(day=1)
    return (first - EPOCH).days, (following - EPOCH).days - 1


def count_today(goal, user_id, day):
    return db.execute("SELECT COUNT(*) FROM shared_entries WHERE goal = ? AND user_id = ? AND day = ?", (goal, user_id, day)).fetchone()[0]


def shared_overview(user_id, day, period):
    goals = []
    for goal in SHARED_GOALS.values():
        start, end = month_range(day) if period == "month" else (-10**9, 10**9)
        rows = db.execute("""
            SELECT u.id, u.username, COUNT(e.id) FROM users u
            LEFT JOIN shared_entries e ON e.user_id = u.id AND e.goal = ? AND e.day BETWEEN ? AND ?
            GROUP BY u.id ORDER BY COUNT(e.id) DESC, u.username""", (goal["id"], start, end)).fetchall()
        goals.append({**goal, "period": period, "today": count_today(goal["id"], user_id, day),
                      "leaderboard": [{"username": name, "points": n * goal["pointsPerLog"], "isMe": uid == user_id} for uid, name, n in rows]})
    return {"day": day, "goals": goals}


def shared_history(goal, user_id, today, month_day):
    """One person's progress on a shared goal: per-day counts for a month, plus totals and streaks."""
    start, end = month_range(month_day)
    counts = dict(db.execute("SELECT day, COUNT(*) FROM shared_entries WHERE goal = ? AND user_id = ? GROUP BY day", (goal["id"], user_id)).fetchall())
    # Current streak: consecutive days with at least one entry, ending today (or yesterday, if today is still open).
    streak, d = 0, today if counts.get(today) else today - 1
    while counts.get(d):
        streak, d = streak + 1, d - 1
    best = run = 0
    previous = None
    for day in sorted(counts):
        run = run + 1 if previous == day - 1 else 1
        best, previous = max(best, run), day
    ranking = db.execute("""
        SELECT u.id, COUNT(e.id) FROM users u
        LEFT JOIN shared_entries e ON e.user_id = u.id AND e.goal = ? AND e.day BETWEEN ? AND ?
        GROUP BY u.id""", (goal["id"], start, end)).fetchall()
    mine = next((n for uid, n in ranking if uid == user_id), 0)
    entries = db.execute("SELECT id, day, created_at FROM shared_entries WHERE goal = ? AND user_id = ? AND day BETWEEN ? AND ? ORDER BY created_at, rowid",
                         (goal["id"], user_id, start, end)).fetchall()
    return {
        "goal": goal, "today": today, "monthStart": start, "monthEnd": end,
        "entries": [{"id": entry_id, "day": day, "createdAt": created * 1000} for entry_id, day, created in entries],
        "days": [{"day": day, "count": n} for day, n in sorted(counts.items()) if start <= day <= end],
        "monthPoints": mine * goal["pointsPerLog"],
        "rank": 1 + sum(1 for _, n in ranking if n > mine), "members": len(ranking),
        "allTimePoints": sum(counts.values()) * goal["pointsPerLog"],
        "activeDays": sum(1 for day in counts if start <= day <= end),
        "streak": streak, "bestStreak": best,
    }


# --- journals -----------------------------------------------------------------
def current(user_id):
    row = db.execute("SELECT revision, data FROM journals WHERE user_id = ? ORDER BY revision DESC LIMIT 1", (user_id,)).fetchone()
    return (row[0], json.loads(row[1])) if row else (0, None)


class Handler(BaseHTTPRequestHandler):
    server_version = "LittleOftenSync/2"
    sys_version = ""

    def log_message(self, fmt, *args):  # no bodies, passwords or tokens in logs
        print(f"{self.command} {self.path.split('?')[0]} {args[1] if len(args) > 1 else ''}", flush=True)

    def send(self, status, payload):
        body = payload.encode() if isinstance(payload, str) else json.dumps(payload, separators=(",", ":")).encode()
        self.send_response(status)
        self.send_header("Content-Type", "text/plain" if isinstance(payload, str) else "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.cors_headers()
        self.end_headers()
        self.wfile.write(body)

    def cors_headers(self):
        """Lets the web app (an allowed origin) read responses. Auth is a bearer token, never cookies."""
        origin = self.headers.get("Origin", "")
        if origin and origin in CORS_ORIGINS:
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Vary", "Origin")

    def do_OPTIONS(self):
        """CORS preflight for the web app."""
        self.send_response(204)
        self.cors_headers()
        if self.headers.get("Origin", "") in CORS_ORIGINS:
            self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE")
            self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type, Accept")
            self.send_header("Access-Control-Max-Age", "86400")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def client_ip(self):
        return self.headers.get("CF-Connecting-IP") or self.client_address[0]

    def body(self, limit=MAX_BODY):
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > limit:
            return None
        try:
            value = json.loads(self.rfile.read(length))
            return value if isinstance(value, dict) else None
        except ValueError:
            return None

    def user(self):
        """Returns (user_id, token_hash) for a valid session, or sends 401 and returns None."""
        header = self.headers.get("Authorization", "")
        if header.startswith("Bearer "):
            hashed = token_hash(header[7:])
            row = db.execute("SELECT user_id FROM sessions WHERE token_hash = ?", (hashed,)).fetchone()
            if row:
                db.execute("UPDATE sessions SET last_used = ? WHERE token_hash = ?", (int(time.time()), hashed))
                return row[0], hashed
        self.send(401, {"error": "Please log in again."})
        return None

    def do_GET(self):
        if self.path == "/healthz":
            return self.send(200, "ok")
        url = urlsplit(self.path)
        parts = url.path.strip("/").split("/")
        if len(parts) == 4 and parts[:2] == ["v1", "shared"] and parts[3] == "history":
            goal = SHARED_GOALS.get(parts[2])
            if goal is None:
                return self.send(404, {"error": "not found"})
            auth = self.user()
            if not auth:
                return
            query = parse_qs(url.query)
            try:
                today = check_day(int(query.get("day", [""])[0]))
                month_day = int(query.get("month", [str(today)])[0])
            except (ValueError, TypeError):
                today = None
            if today is None:
                return self.send(400, {"error": "Check your phone's date and time."})
            with lock:
                return self.send(200, shared_history(goal, auth[0], today, month_day))
        if url.path == "/v1/shared":
            auth = self.user()
            if not auth:
                return
            query = parse_qs(url.query)
            try:
                day = check_day(int(query.get("day", [""])[0]))
            except ValueError:
                day = None
            period = query.get("period", ["month"])[0]
            if day is None or period not in ("month", "all"):
                return self.send(400, {"error": "Check your phone's date and time."})
            with lock:
                return self.send(200, shared_overview(auth[0], day, period))
        if self.path != "/v1/journal":
            return self.send(404, {"error": "not found"})
        auth = self.user()
        if not auth:
            return
        with lock:
            revision, data = current(auth[0])
        self.send(200, {"revision": revision, "data": data})

    def shared_goal(self, parts):
        goal = SHARED_GOALS.get(parts[2]) if len(parts) >= 4 and parts[:2] == ["v1", "shared"] and parts[3] == "entries" else None
        if goal is None:
            self.send(404, {"error": "not found"})
        return goal

    def do_DELETE(self):
        parts = urlsplit(self.path).path.strip("/").split("/")
        goal = self.shared_goal(parts)
        if not goal:
            return
        if len(parts) != 5:
            return self.send(404, {"error": "not found"})
        auth = self.user()
        if not auth:
            return
        with lock:
            row = db.execute("SELECT day FROM shared_entries WHERE id = ? AND goal = ? AND user_id = ?", (parts[4], goal["id"], auth[0])).fetchone()
            if not row:
                return self.send(404, {"error": "That entry was already removed."})
            db.execute("DELETE FROM shared_entries WHERE id = ?", (parts[4],))
            self.send(200, {"today": count_today(goal["id"], auth[0], row[0])})

    def do_POST(self):
        if self.path.startswith("/v1/shared/"):
            parts = urlsplit(self.path).path.strip("/").split("/")
            goal = self.shared_goal(parts)
            if not goal:
                return
            if len(parts) != 4:
                return self.send(404, {"error": "not found"})
            auth = self.user()
            if not auth:
                return
            body = self.body(limit=1_000)
            if body is None:
                return self.send(400, {"error": "Expected a date."})
            day = body.get("day")
            # Legacy requests contain only day. Corrections also send the device's current date.
            today = check_day(body.get("today", day))
            if today is None or type(day) is not int or not 0 <= day <= today:
                return self.send(400, {"error": "Check your phone's date and time."})
            with lock:
                count = count_today(goal["id"], auth[0], day)
                if not goal.get("unlimited") and count >= goal["maxPerDay"]:
                    return self.send(409, {"error": f"That's {goal['maxPerDay']} today, the daily maximum. Come back tomorrow!", "today": count})
                entry_id = secrets.token_hex(12)
                db.execute("INSERT INTO shared_entries VALUES (?, ?, ?, ?, ?)", (entry_id, goal["id"], auth[0], day, int(time.time())))
            return self.send(200, {"id": entry_id, "today": count + 1})
        if self.path == "/v1/logout":
            auth = self.user()
            if auth:
                db.execute("DELETE FROM sessions WHERE token_hash = ?", (auth[1],))
                self.send(200, {})
            return
        if self.path not in ("/v1/login", "/v1/signup"):
            return self.send(404, {"error": "not found"})
        body = self.body(limit=10_000)
        if body is None:
            return self.send(400, {"error": "Enter a username and password."})
        username = str(body.get("username", "")).strip().lower()
        password = body.get("password", "")
        ip = "ip:" + self.client_ip()
        if self.path == "/v1/signup":
            if not ALLOW_SIGNUP:
                return self.send(403, {"error": "New accounts can't be created on this server. Ask its owner for an account."})
            if blocked("signup:" + ip):
                return self.send(429, {"error": "Too many attempts. Try again in 15 minutes."})
            problem = validate_credentials(username, password)
            if problem:
                return self.send(400, {"error": problem})
            record_failure("signup:" + ip)  # counts every attempt: at most 10 sign-ups per IP per 15 minutes
            with lock:
                if db.execute("SELECT 1 FROM users WHERE username = ?", (username,)).fetchone():
                    return self.send(409, {"error": "That username is taken."})
                cur = db.execute("INSERT INTO users (username, password, created_at) VALUES (?, ?, ?)", (username, hash_password(password), int(time.time())))
                token = new_session(cur.lastrowid)
            print(f"signup {username}", flush=True)
            return self.send(200, {"username": username, "token": token})
        # login
        if blocked(ip, "user:" + username):
            return self.send(429, {"error": "Too many attempts. Try again in 15 minutes."})
        row = db.execute("SELECT id, password FROM users WHERE username = ?", (username,)).fetchone()
        ok = check_password(str(password), row[1] if row else DUMMY_HASH) and row is not None
        if not ok:
            record_failure(ip, "user:" + username)
            return self.send(401, {"error": "Wrong username or password."})
        with lock:
            token = new_session(row[0])
        self.send(200, {"username": username, "token": token})

    def do_PUT(self):
        if self.path != "/v1/journal":
            return self.send(404, {"error": "not found"})
        auth = self.user()
        if not auth:
            return
        body = self.body()
        if body is None:
            return self.send(400, {"error": "expected {baseRevision, data}"})
        base, data = body.get("baseRevision"), body.get("data")
        if not isinstance(base, int) or not isinstance(data, dict) or data.get("format") != "little-often-journal":
            return self.send(400, {"error": "expected {baseRevision, data: little-often-journal}"})
        user_id = auth[0]
        with lock:
            revision, existing = current(user_id)
            if base != revision:
                return self.send(409, {"revision": revision, "data": existing})
            if data == existing:
                return self.send(200, {"revision": revision})
            db.execute("BEGIN IMMEDIATE")
            db.execute("INSERT INTO journals VALUES (?, ?, ?, ?)", (user_id, revision + 1, json.dumps(data, separators=(",", ":")), int(time.time())))
            db.execute("DELETE FROM journals WHERE user_id = ? AND revision <= ?", (user_id, revision + 1 - KEEP_REVISIONS))
            db.execute("COMMIT")
        self.send(200, {"revision": revision + 1})


def cli(args):
    def ask_password():
        password = getpass.getpass("Password: ")
        if getpass.getpass("Repeat: ") != password:
            sys.exit("Passwords don't match.")
        return password
    command, name = args[0], (args[1].strip().lower() if len(args) > 1 else None)
    if command == "users":
        for username, created in db.execute("SELECT username, created_at FROM users ORDER BY username"):
            print(username, time.strftime("%Y-%m-%d", time.localtime(created)))
    elif command == "adduser" and name:
        password = ask_password()
        problem = validate_credentials(name, password)
        if problem:
            sys.exit(problem)
        db.execute("INSERT INTO users (username, password, created_at) VALUES (?, ?, ?)", (name, hash_password(password), int(time.time())))
        print(f"Created {name}.")
    elif command == "passwd" and name:
        row = db.execute("SELECT id FROM users WHERE username = ?", (name,)).fetchone() or sys.exit("No such user.")
        password = ask_password()
        problem = validate_credentials(name, password)
        if problem:
            sys.exit(problem)
        db.execute("UPDATE users SET password = ? WHERE id = ?", (hash_password(password), row[0]))
        db.execute("DELETE FROM sessions WHERE user_id = ?", (row[0],))
        print(f"Password changed for {name}; all their devices must log in again.")
    elif command == "deluser" and name:
        if input(f"Delete {name} and their journal permanently? Type the username to confirm: ").strip().lower() != name:
            sys.exit("Cancelled.")
        db.execute("DELETE FROM users WHERE username = ?", (name,))
        print(f"Deleted {name}.")
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    if len(sys.argv) > 1:
        cli(sys.argv[1:])
    else:
        print(f"Little Often sync listening on :{PORT} (sign-up {'open' if ALLOW_SIGNUP else 'closed'})", flush=True)
        ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
