"""
Offers the newest phone app to phones on the local network, over Tailscale or over USB (adb reverse).
Serves only the build in the phone-app folder, read-only, and only to private and Tailscale addresses.
"""

import os
import re
import sys
import json
import hashlib
import ipaddress
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import Log
import NetInfo

PORT = 8768
_APK_NAME = re.compile(r"PTT-(\d{1,9})\.apk")
_TAILSCALE = [ipaddress.ip_network("100.64.0.0/10"), ipaddress.ip_network("fd7a:115c:a1e0::/48")]


# region builds
def folder():
    """The phone-app folder next to PTT.exe, or in dist when run from source."""
    here = os.path.dirname(os.path.abspath(__file__))
    base = os.path.dirname(sys.executable) if getattr(sys, "frozen", False) else os.path.join(here, "dist")
    return os.path.join(base, "phone-app")


def newest(path):
    """Returns (version code, file path) of the newest PTT-<code>.apk in a folder, or None."""
    names = os.listdir(path) if os.path.isdir(path) else []
    found = [(int(m.group(1)), os.path.join(path, m.group(0))) for m in map(_APK_NAME.fullmatch, names) if m]
    return max(found, default=None)


def describe(path):
    """Returns what a phone needs to know about the newest build, and this PC's addresses, Tailscale included."""
    result = {"available": False, "hosts": [address for address, broadcast in NetInfo.ipv4_addresses()]}
    build = newest(path)
    if build is not None:
        with open(build[1], "rb") as file:
            data = file.read()
        result.update(available=True, version_code=build[0], size=len(data), sha256=hashlib.sha256(data).hexdigest())
    return result


def is_allowed(address):
    """True for loopback, private network and Tailscale clients."""
    client = ipaddress.ip_address(address.split("%")[0])
    client = getattr(client, "ipv4_mapped", None) or client
    return client.is_loopback or client.is_private or any(client in net for net in _TAILSCALE if net.version == client.version)
# endregion builds


class _Handler(BaseHTTPRequestHandler):
    """GET /api/phone/app and /api/phone/app.apk."""

    timeout = 30

    # region requests
    def do_GET(self):
        """Answers one request."""
        if not is_allowed(self.client_address[0]):
            self.send_error(403)
            return
        path = self.path.split("?")[0]
        try:
            if path == "/api/phone/app":
                self._send("application/json", json.dumps(describe(folder())).encode("utf-8"))
            elif path == "/api/phone/app.apk" and newest(folder()) is not None:
                with open(newest(folder())[1], "rb") as file:
                    self._send("application/vnd.android.package-archive", file.read())
            else:
                self.send_error(404)
        except OSError as e:
            Log.error("phone app", e)

    def log_message(self, format, *args):
        """Keeps the request log quiet; PTT.exe has no console."""
        return None

    def _send(self, kind, data):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    # endregion requests


def start():
    """Starts serving in the background; returns the server, or None when the port is taken."""
    try:
        server = ThreadingHTTPServer(("", PORT), _Handler)
    except OSError as e:
        Log.error("phone app server", e)
        return None
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server
