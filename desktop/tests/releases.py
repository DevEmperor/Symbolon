"""A stand-in for the releases at GitHub, with a key of its own."""

import base64
import hashlib
import http.server
import json
import threading

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa


class Releases:
    def __init__(self, folder):
        self.key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.public = folder + "/release-key.pem"
        with open(self.public, "wb") as file:
            file.write(self.key.public_key().public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo))
        self.pages = {}
        self.asked = []
        self.slow = threading.Event()  # set: a download stops in the middle
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                outer.asked.append((self.path, dict(self.headers)))
                data = outer.pages.get(self.path)
                self.send_response(404 if data is None else 200)
                self.send_header("Content-Length", str(len(data or b"")))
                self.end_headers()
                try:
                    if data and self.path.startswith("/download/") and outer.slow.is_set():
                        self.wfile.write(data[:len(data) // 2])
                        self.wfile.flush()
                        while outer.slow.is_set():
                            outer.slow.wait(0.05)
                            threading.Event().wait(0.05)
                        return
                    self.wfile.write(data or b"")
                except OSError:
                    pass

            def log_message(self, *_):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.address = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def signed(self, text, prefix="Symbolon release\n"):
        signature = self.key.sign((prefix + text).encode(), padding.PKCS1v15(), hashes.SHA256())
        return json.dumps({"signed": text, "signature": base64.b64encode(signature).decode()}).encode()

    def publish(self, version, data, name="Symbolon.AppImage", system="linux-x86_64", sha256=None, notes=("Something new",), **more):
        news = {"version": version, "notes": list(notes), "files": {system: {"name": name, "size": len(data), "sha256": sha256 or hashlib.sha256(data).hexdigest()} | more}}
        self.pages["/latest/download/release.json"] = self.signed(json.dumps(news))
        self.pages[f"/download/v{version}/{name}"] = data
        return news

    def close(self):
        self.slow.clear()
        self.server.shutdown()
        self.server.server_close()
