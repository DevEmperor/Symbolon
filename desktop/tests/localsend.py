"""A device with LocalSend, written from the description of the protocol and with nothing of the program in it."""

import datetime
import hashlib
import http.client
import http.server
import json
import os
import socket
import ssl
import struct
import tempfile
import threading
import urllib.parse

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa

GROUP = "224.0.0.167"
API = "/api/localsend/v2/"


class Device:
    def __init__(self, port, name="Miriam", kind="mobile", encrypted=True):
        """`port` is the one of the group; its own is another one."""
        self.group_port = port
        self.folder = tempfile.mkdtemp(prefix="localsend-")
        key = rsa.generate_private_key(65537, 2048)
        subject = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "LocalSend User")])
        now = datetime.datetime.now(datetime.timezone.utc)
        certificate = (x509.CertificateBuilder().subject_name(subject).issuer_name(subject).public_key(key.public_key()).serial_number(1)
                       .not_valid_before(now - datetime.timedelta(days=1)).not_valid_after(now + datetime.timedelta(days=3650)).sign(key, hashes.SHA256()))
        self.pem = os.path.join(self.folder, "pem")
        with open(self.pem, "wb") as file:
            file.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()) + certificate.public_bytes(serialization.Encoding.PEM))
        # the app writes it in capital letters
        self.fingerprint = hashlib.sha256(certificate.public_bytes(serialization.Encoding.DER)).hexdigest().upper()
        self.registered = []     # what others have said about themselves
        self.heard = []          # the same through the group
        self.asked = []          # bodies of prepare-upload
        self.received = {}       # name: bytes
        self.cancelled = []
        self.answer = 200        # to prepare-upload
        self.leave_out = set()   # names it does not want
        self.broken = False      # hangs up in the middle of a file
        self.hold = threading.Event()
        self.hold.set()
        self.tokens = {}
        device = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *_):
                pass

            def say(self, status, body=None):
                data = json.dumps(body).encode() if body is not None else b""
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_POST(self):
                place = urllib.parse.urlparse(self.path)
                query = dict(urllib.parse.parse_qsl(place.query))
                length = int(self.headers.get("Content-Length", 0))
                what = place.path.removeprefix(API)
                if what == "upload":
                    name = device.tokens.get((query["sessionId"], query["fileId"], query["token"]))
                    if name is None:
                        return self.say(403)
                    if device.broken:
                        self.rfile.read(length // 2)
                        return self.connection.close()
                    data = b""
                    while len(data) < length:
                        piece = self.rfile.read(min(65536, length - len(data)))
                        if not piece:
                            return None
                        data += piece
                        device.hold.wait(20)
                    device.received[name] = data
                    return self.say(200)
                body = json.loads(self.rfile.read(length) or b"{}")
                if what == "register":
                    device.registered.append(body)
                    return self.say(200, {k: v for k, v in device.info().items() if k not in ("port", "protocol")})
                if what == "prepare-upload":
                    device.asked.append(body)
                    device.hold.wait(20)
                    if device.answer != 200:
                        return self.say(device.answer, None if device.answer == 204 else {"message": "no"})
                    wanted = {k: f for k, f in body["files"].items() if f["fileName"] not in device.leave_out}
                    device.tokens = {("a b&c", k, f"tök {k}"): f["fileName"] for k, f in wanted.items()}
                    return self.say(200, {"sessionId": "a b&c", "files": {k: f"tök {k}" for k in wanted}})
                if what == "cancel":
                    device.cancelled.append(query.get("sessionId"))
                    return self.say(200)
                self.say(404)

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.daemon_threads = True
        self.server.handle_error = lambda *_: None
        if encrypted:
            context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.load_cert_chain(self.pem)
            self.server.socket = context.wrap_socket(self.server.socket, server_side=True, do_handshake_on_connect=False)
        self.port = self.server.server_port
        self.about = {"alias": name, "version": "2.0", "deviceModel": "Pixel", "deviceType": kind, "fingerprint": self.fingerprint,
                      "port": self.port, "protocol": "https" if encrypted else "http", "download": False}
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.radio = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.radio.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.radio.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        self.radio.bind(("0.0.0.0", port))
        self.radio.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, struct.pack("4s4s", socket.inet_aton(GROUP), socket.inet_aton("127.0.0.1")))
        self.radio.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton("127.0.0.1"))
        threading.Thread(target=self.listen, daemon=True).start()

    def info(self):
        return dict(self.about)

    def listen(self):
        while True:
            try:
                data, _ = self.radio.recvfrom(16384)
            except OSError:
                return
            try:
                body = json.loads(data)
            except ValueError:
                continue
            if isinstance(body, dict) and body.get("fingerprint") != self.fingerprint:
                self.heard.append(body)

    def announce(self, question=True, **changes):
        self.radio.sendto(json.dumps({**self.info(), "announce": question, **changes}).encode(), (GROUP, self.group_port))

    def shout(self, data):
        self.radio.sendto(data, (GROUP, self.group_port))

    def ask(self, port, path, body=None, timeout=20, verb="POST", raw=False, **headers):
        """Status, body and the hash of the other certificate."""
        line = http.client.HTTPSConnection("127.0.0.1", port, timeout=timeout, context=ssl._create_unverified_context())
        line.connect()
        theirs = hashlib.sha256(line.sock.getpeercert(True)).hexdigest()
        line.request(verb, API + path, body if raw or body is None else json.dumps(body), headers)
        answer = line.getresponse()
        data = answer.read()
        line.close()
        return answer.status, json.loads(data) if data[:1] == b"{" else data, theirs

    def offer(self, port, files, **kwargs):
        """`files`: name: bytes, or a map with more about it."""
        self.files = {}
        for i, (name, what) in enumerate(files.items()):
            more = what if isinstance(what, dict) else {}
            data = more.pop("data", b"") if more else what
            self.files[f"f{i}"] = data
            entry = {"id": f"f{i}", "fileName": name, "size": len(data), "fileType": "application/octet-stream", "sha256": None, "preview": None, "metadata": None, **more}
            files = {**files, name: entry}
        return self.ask(port, "prepare-upload", {"info": self.info(), "files": {f["id"]: f for f in files.values()}}, **kwargs)

    def upload(self, port, session, file, data=None, token=None, **kwargs):
        query = urllib.parse.urlencode({"sessionId": session["sessionId"], "fileId": file, "token": token or session["files"].get(file, "")})
        return self.ask(port, "upload?" + query, self.files[file] if data is None else data, raw=True, **kwargs)

    def close(self):
        self.radio.close()
        self.server.shutdown()
