"""Check login CORS with the same handler used by the deployed API."""
import os
import runpy
import threading
import unittest
from http.client import HTTPConnection
from pathlib import Path
from unittest.mock import patch

PAGES = "https://roguecat0.github.io"


class CorsTest(unittest.TestCase):
    def test_login(self):
        for setting, allowed in [(None, PAGES), ("", PAGES), ("https://custom.example", "https://custom.example"), ("none", None)]:
            with self.subTest(setting=setting), patch.dict(os.environ, DB_PATH=":memory:", REQUIRE_EXISTING_DB="false"):
                if setting is None:
                    os.environ.pop("CORS_ORIGINS", None)
                else:
                    os.environ["CORS_ORIGINS"] = setting
                app = runpy.run_path(str(Path(__file__).with_name("app.py")))
                self.addCleanup(app["db"].close)
                with app["ThreadingHTTPServer"](("127.0.0.1", 0), app["Handler"]) as server:
                    threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()
                    try:
                        for origin in (PAGES, "https://custom.example", "https://roguecat0.github.io.example"):
                            self.check_login(server.server_address, origin, origin == allowed)
                    finally:
                        server.shutdown()

    def check_login(self, address, origin, allowed):
        for method in ("OPTIONS", "POST"):
            conn = HTTPConnection(*address, timeout=5)
            try:
                headers = {"Origin": origin, "Content-Type": "application/json"}
                if method == "OPTIONS":
                    headers.update({"Access-Control-Request-Method": "POST", "Access-Control-Request-Headers": "content-type"})
                conn.request(method, "/v1/login", "{}" if method == "POST" else None, headers)
                response = conn.getresponse()
                self.assertEqual(response.getheader("Access-Control-Allow-Origin"), origin if allowed else None)
                if method == "OPTIONS":
                    self.assertEqual(response.status, 204)
                    if allowed:
                        self.assertIn("POST", response.getheader("Access-Control-Allow-Methods"))
                        self.assertIn("Content-Type", response.getheader("Access-Control-Allow-Headers"))
                else:
                    self.assertGreaterEqual(response.status, 400)
            finally:
                conn.close()
