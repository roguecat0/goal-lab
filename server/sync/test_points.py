"""Run with python3 -m unittest discover -s server/sync."""
import json
import os
import threading
import unittest
from http.client import HTTPConnection
from unittest.mock import patch

with patch.dict(os.environ, DB_PATH=":memory:", REQUIRE_EXISTING_DB="false", ALLOW_SIGNUP="true"):
    import app


class DailyPointsTest(unittest.TestCase):
    def test_legacy_and_backdated_entries(self):
        server = app.ThreadingHTTPServer(("127.0.0.1", 0), app.Handler)
        self.addCleanup(server.server_close)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.shutdown)

        def request(method, path, data=None, status=200):
            conn = HTTPConnection(*server.server_address, timeout=5)
            try:
                conn.request(method, "/v1/" + path, json.dumps(data), {"Authorization": "Bearer " + token})
                response = conn.getresponse()
                body = json.loads(response.read())
                self.assertEqual(response.status, status, body)
                return body
            finally:
                conn.close()

        token = ""
        token = request("POST", "signup", {"username": "first", "password": "test-password"})["token"]
        today = (app.date.today() - app.EPOCH).days
        past = app.month_range(today)[0] - 1
        goal = "shared/talk-to-someone/"
        entries = goal + "entries"
        for n in range(1, 5):
            self.assertEqual(request("POST", entries, {"day": today})["today"], n)
        overview = request("GET", f"shared?day={today}&period=month")["goals"][0]
        self.assertEqual(overview["maxPerDay"], 3)
        self.assertTrue(overview["unlimited"])
        self.assertEqual(overview["today"], 4)
        request("POST", entries, {"day": today + 1, "today": today}, 400)
        request("POST", entries, {"day": today - 10}, 400)
        entry = request("POST", entries, {"day": past, "today": today})
        history = goal + f"history?day={today}&month={past}"
        month = request("GET", history)
        self.assertEqual((month["monthPoints"], month["allTimePoints"]), (1, 5))
        delete = entries + "/" + entry["id"]
        owner = token
        token = request("POST", "signup", {"username": "second", "password": "test-password"})["token"]
        request("DELETE", delete, status=404)
        token = owner
        self.assertEqual(request("DELETE", delete)["today"], 0)
        self.assertEqual(request("GET", history)["allTimePoints"], 4)
