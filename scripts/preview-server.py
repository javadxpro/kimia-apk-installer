#!/usr/bin/env python3
"""Static server for local browser preview of the compiled web assets.

Serves app/src/main/assets/web with `Access-Control-Allow-Origin: *` so the
page also boots inside sandboxed preview iframes (opaque origin), where
ES-module loads are treated as cross-origin and would otherwise be blocked,
leaving the splash screen spinning forever.

Usage: python3 scripts/preview-server.py [port]   (default 8080)
"""
import http.server
import os
import sys

ROOT = os.path.normpath(
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "web")
)


class Handler(http.server.SimpleHTTPRequestHandler):
    # HTTP/1.1 enables keep-alive: one connection reused for all assets
    # instead of a fresh TCP+TLS handshake per file through the proxy.
    protocol_version = "HTTP/1.1"
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=ROOT, **kwargs)

    def end_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cross-Origin-Resource-Policy", "cross-origin")
        super().end_headers()

    def log_message(self, *args):  # keep logs quiet
        pass


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8080
    print(f"KIMIA preview on http://0.0.0.0:{port} serving {ROOT}", flush=True)
    http.server.ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
