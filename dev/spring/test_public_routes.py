import http.server
import io
import ssl
import subprocess
import sys
import threading
import unittest
from contextlib import redirect_stderr, redirect_stdout
from unittest.mock import patch

import check_public_routes as checker


EXPECTED = {
    ("GET", "/v1/health"): 200,
    ("POST", "/v1/guide/intent"): 401,
    ("POST", "/v1/guide/next"): 401,
    ("POST", "/v1/guide/end"): 401,
    ("POST", "/ai/v1/pick"): 404,
}
BODY = b"hidden-response-body"
REDIRECT = "/redirect-must-not-be-requested"


class LoopbackRoutes(unittest.TestCase):
    def setUp(self):
        self.statuses = EXPECTED.copy()
        self.requests = []
        fixture = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
                route = (self.command, self.path)
                fixture.requests.append((route, body, self.headers))
                status = fixture.statuses.get(route, 200)
                self.send_response(status)
                if 300 <= status < 400:
                    self.send_header("Location", REDIRECT)
                self.send_header("Content-Length", str(len(BODY)))
                self.end_headers()
                try:
                    self.wfile.write(BODY)
                except (BrokenPipeError, ConnectionResetError):
                    pass

            do_POST = do_GET

            def log_message(self, *args):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        self.origin = f"http://127.0.0.1:{server.server_port}"
        thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(thread.join, 2)
        self.addCleanup(server.shutdown)

    def run_checker(self):
        result = subprocess.run(
            [sys.executable, "-B", checker.__file__, "--origin", self.origin],
            capture_output=True,
            text=True,
            timeout=10,
        )
        self.assertEqual(result.stderr, "")
        self.assertNotIn(self.origin, result.stdout)
        self.assertNotIn(BODY.decode(), result.stdout)
        self.assertNotIn(REDIRECT, result.stdout)
        self.assertEqual([route for route, _, _ in self.requests], list(EXPECTED))
        return result

    def test_expected_statuses_and_unauthenticated_requests(self):
        result = self.run_checker()
        self.assertEqual(result.returncode, 0)
        self.assertEqual(result.stdout.splitlines(), [
            f"PASS {method} {path} expected={status} actual={status}"
            for (method, path), status in EXPECTED.items()
        ])
        for (method, _), body, headers in self.requests:
            self.assertNotIn("Authorization", headers)
            self.assertNotIn("Proxy-Authorization", headers)
            self.assertNotIn("Cookie", headers)
            self.assertEqual(body, b"{}" if method == "POST" else b"")
            if method == "POST":
                self.assertEqual(headers["Content-Type"], "application/json")

    def test_unexpected_status_leaves_a_failure_exit_code(self):
        self.statuses[("GET", "/v1/health")] = 503
        self.statuses[("POST", "/ai/v1/pick")] = 200
        result = self.run_checker()
        self.assertEqual(result.returncode, 1)
        self.assertIn("FAIL GET /v1/health expected=200 actual=503", result.stdout)
        self.assertIn("FAIL POST /ai/v1/pick expected=404 actual=200", result.stdout)

    def test_get_and_post_redirects_are_rejected(self):
        self.statuses[("GET", "/v1/health")] = 302
        self.statuses[("POST", "/v1/guide/intent")] = 307
        result = self.run_checker()
        self.assertEqual(result.returncode, 1)
        self.assertIn("FAIL GET /v1/health expected=200 actual=302", result.stdout)
        self.assertIn("FAIL POST /v1/guide/intent expected=401 actual=307", result.stdout)


class InputAndTransport(unittest.TestCase):
    def test_invalid_origins_never_make_a_request_or_echo_the_argument(self):
        for origin in (
            "http://outside.invalid", "http://192.0.2.1", "https://user:secret@outside.invalid",
            "https://outside.invalid/private", "https://outside.invalid?", "https://outside.invalid#x",
            "https://outside.invalid:0", "https://outside.invalid:65536", "https://outside.invalid:",
            "https://[::1]outside.invalid", "https://outside.invalid\n", "outside.invalid",
        ):
            with self.subTest(origin=origin), patch.object(checker, "request_status") as request:
                output = io.StringIO()
                with redirect_stderr(output), self.assertRaises(SystemExit) as error:
                    checker.main(["--origin", origin])
                self.assertEqual(error.exception.code, 2)
                self.assertNotIn("outside.invalid", output.getvalue())
                self.assertNotIn("secret", output.getvalue())
                request.assert_not_called()

    def test_origin_accepts_localhost_ipv6_and_https(self):
        self.assertEqual(checker.parse_origin("http://localhost:8080/"), ("http", "127.0.0.1", 8080))
        self.assertEqual(checker.parse_origin("http://[::1]"), ("http", "::1", None))
        self.assertEqual(checker.parse_origin("https://test.invalid:8443"), ("https", "test.invalid", 8443))

    def test_https_verifies_the_server_certificate_and_hostname(self):
        with patch.object(checker.http.client, "HTTPSConnection") as connect:
            response = connect.return_value.getresponse.return_value.__enter__.return_value
            response.status = 200
            self.assertEqual(checker.request_status("https", "test.invalid", None, "GET", "/v1/health"), 200)
        context = connect.call_args.kwargs["context"]
        self.assertTrue(context.check_hostname)
        self.assertEqual(context.verify_mode, ssl.CERT_REQUIRED)
        response.read.assert_not_called()
        connect.return_value.close.assert_called_once()

    def test_timeout_produces_only_a_failure_type_and_checks_every_route(self):
        output = io.StringIO()
        with patch.object(checker.http.client, "HTTPConnection") as connect, redirect_stdout(output):
            connect.return_value.getresponse.side_effect = TimeoutError("private connection detail")
            result = checker.main(["--origin", "http://127.0.0.1"])
        self.assertEqual(result, 1)
        self.assertEqual(connect.call_count, len(EXPECTED))
        self.assertTrue(all(call.kwargs["timeout"] == 5 for call in connect.call_args_list))
        self.assertEqual(connect.return_value.close.call_count, len(EXPECTED))
        self.assertEqual(output.getvalue().count("actual=ERROR (TimeoutError)"), len(EXPECTED))
        self.assertNotIn("private connection detail", output.getvalue())


if __name__ == "__main__":
    unittest.main()
