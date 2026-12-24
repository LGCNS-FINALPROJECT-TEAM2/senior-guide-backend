"""Check the public route status codes for an explicitly supplied test origin."""

import argparse
import http.client
import ipaddress
import re
import ssl
from urllib.parse import urlsplit


ROUTES = (
    ("GET", "/v1/health", 200),
    ("POST", "/v1/guide/intent", 401),
    ("POST", "/v1/guide/next", 401),
    ("POST", "/v1/guide/end", 401),
    ("POST", "/ai/v1/pick", 404),
)
TIMEOUT_SECONDS = 5


class ArgumentParser(argparse.ArgumentParser):
    def error(self, message):
        # Argument values may contain private addresses or credentials.
        self.exit(2, "Invalid arguments. Run with --help for usage.\n")


def parse_origin(value):
    if any(char.isspace() or not char.isprintable() for char in value) or any(
        char in value for char in "@?#\\%"
    ):
        raise ValueError

    origin = urlsplit(value)
    host, port = origin.hostname, origin.port
    if (
        origin.scheme not in ("http", "https")
        or not host
        or origin.path not in ("", "/")
        or not re.fullmatch(r"(?:\[[^\]]+\]|[^:\[\]]+)(?::[0-9]+)?", origin.netloc)
        or port == 0
    ):
        raise ValueError

    if origin.scheme == "http":
        if host == "localhost":
            host = "127.0.0.1"
        if not ipaddress.ip_address(host).is_loopback:
            raise ValueError
    return origin.scheme, host, port


def request_status(scheme, host, port, method, path):
    # Direct HTTP connections do not follow redirects or use proxy settings.
    if scheme == "https":
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.load_default_certs()
        connection = http.client.HTTPSConnection(host, port, timeout=TIMEOUT_SECONDS, context=context)
    else:
        connection = http.client.HTTPConnection(host, port, timeout=TIMEOUT_SECONDS)

    try:
        if method == "POST":
            connection.request(method, path, body=b"{}", headers={"Content-Type": "application/json"})
        else:
            connection.request(method, path)
        with connection.getresponse() as response:
            return response.status
    finally:
        connection.close()


def main(argv=None):
    parser = ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--origin", required=True, help="Test HTTPS origin or loopback HTTP origin")
    args = parser.parse_args(argv)
    try:
        scheme, host, port = parse_origin(args.origin)
    except ValueError:
        parser.exit(2, "Use an HTTPS origin or loopback HTTP origin with an optional port.\n")

    failed = False
    for method, path, expected in ROUTES:
        try:
            actual = request_status(scheme, host, port, method, path)
        except (OSError, http.client.HTTPException, ValueError) as exc:
            actual = f"ERROR ({type(exc).__name__})"
        passed = actual == expected
        failed |= not passed
        print(f"{'PASS' if passed else 'FAIL'} {method} {path} expected={expected} actual={actual}")
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
