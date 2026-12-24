"""A phone with Quick Share, written from the notes on the protocol and with nothing of the program in it."""

import base64
import hashlib
import hmac
import os
import random
import socket
import struct
import threading
import time

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes, padding, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

GROUP = "224.0.0.251"
TYPE = "_FC9F5ED42C8A._tcp.local"
NEXT = b"AES_256_CBC-HMAC_SHA256"
CURVE = ec.SECP256R1()


# --- protocol buffers ------------------------------------------------------------------------------------------

def varint(value):
    out = b""
    value &= (1 << 64) - 1
    while value > 127:
        out += bytes([value & 127 | 128])
        value >>= 7
    return out + bytes([value])


def pb(*fields):
    """Pairs of a number and a value: an int, or something that has bytes."""
    out = b""
    for number, value in fields:
        if isinstance(value, int):
            out += varint(number << 3) + varint(value)
        else:
            data = value.encode() if isinstance(value, str) else value
            out += varint(number << 3 | 2) + varint(len(data)) + data
    return out


class Read:
    def __init__(self, data):
        self.fields = {}
        at = 0

        def number():
            nonlocal at
            value = shift = 0
            while True:
                byte = data[at]
                at += 1
                value |= (byte & 127) << shift
                shift += 7
                if byte < 128:
                    return value

        while at < len(data):
            key = number()
            if key & 7 == 0:
                value = number()
            else:
                assert key & 7 == 2, f"wire type {key & 7}"
                size = number()
                value = data[at:at + size]
                assert len(value) == size
                at += size
            self.fields.setdefault(key >> 3, []).append(value)

    def __getitem__(self, number):
        return self.fields[number][-1]

    def get(self, number, other=None):
        return self.fields.get(number, [other])[-1]

    def all(self, number):
        return self.fields.get(number, [])

    def part(self, *numbers):
        found = self
        for number in numbers:
            found = Read(found.get(number, b""))
        return found


def offline(kind, field, body):
    return pb((1, 1), (2, pb((1, kind), (field, body))))


def derive(secret, salt, info, size=32):
    return HKDF(hashes.SHA256(), size, salt, info).derive(secret)


def java(number):
    """As a BigInteger writes it."""
    return number.to_bytes(number.bit_length() // 8 + 1, "big")


def key_message(key):
    point = key.public_key().public_numbers()
    return pb((1, 1), (2, pb((1, java(point.x)), (2, java(point.y)))))


def short_key():
    """One of whose coordinates needs less than 32 bytes."""
    while True:
        key = ec.generate_private_key(CURVE)
        point = key.public_key().public_numbers()
        if point.x < 1 << 247 or point.y < 1 << 247:
            return key


class Refused(Exception):
    pass


class Line:
    """One connection after the exchange of keys."""

    def __init__(self, sock):
        self.sock = sock
        self.sock.settimeout(15)
        self.sent = self.received = 0
        self.parts = {}
        self.acks = 0
        self.payloads = {}       # what has come whole: id: bytes
        self.log = []            # kinds of frames, as they come

    def put(self, frame):
        self.sock.sendall(struct.pack(">I", len(frame)) + frame)

    def get(self):
        def exactly(n):
            data = b""
            while len(data) < n:
                piece = self.sock.recv(n - len(data))
                if not piece:
                    raise EOFError
                data += piece
            return data
        return exactly(struct.unpack(">I", exactly(4))[0])

    def agree(self, own, theirs, first, second, server):
        point = Read(theirs).part(2)
        x, y = (int.from_bytes(point[n], "big", signed=True) for n in (1, 2))
        assert x > 0 and y > 0, "a coordinate is negative"
        common = own.exchange(ec.ECDH(), ec.EllipticCurvePublicNumbers(x, y, CURVE).public_key())
        secret = hashlib.sha256(common).digest()
        self.auth = derive(secret, b"UKEY2 v1 auth", first + second)
        master = derive(secret, b"UKEY2 v1 next", first + second)
        keys = [derive(master, hashlib.sha256(b"D2D").digest(), who) for who in (b"client", b"server")]
        salt = hashlib.sha256(b"SecureMessage").digest()
        (self.open_key, self.check_key), (self.seal_key, self.sign_key) = (
            [derive(key, salt, b"ENC:2"), derive(key, salt, b"SIG:1")] for key in (keys if server else reversed(keys)))
        total, factor = 0, 1
        for byte in struct.unpack("32b", self.auth):
            total = int(total + byte * factor)
            total = total % 9973 if total >= 0 else -(-total % 9973)
            factor = factor * 31 % 9973
        self.pin = f"{abs(total):04d}"

    def send(self, frame, damage=False, skip=False):
        self.sent += 2 if skip else 1
        pad = padding.PKCS7(128).padder()
        plain = pb((1, frame), (2, self.sent))
        start = os.urandom(16)
        cipher = Cipher(algorithms.AES(self.seal_key), modes.CBC(start)).encryptor()
        inside = pb((1, pb((1, 1), (2, 2), (5, start), (6, pb((1, 13), (2, 1))))), (2, cipher.update(pad.update(plain) + pad.finalize()) + cipher.finalize()))
        signature = hmac.digest(self.sign_key, inside, "sha256")
        self.put(pb((1, inside), (2, bytes(32) if damage else signature)))

    def receive(self):
        message = Read(self.get())
        assert hmac.digest(self.check_key, message[1], "sha256") == message[2], "signature"
        inside = Read(message[1])
        head = inside.part(1)
        assert (head[1], head[2]) == (1, 2) and Read(head[6]).fields == {1: [13], 2: [1]}, "header"
        cipher = Cipher(algorithms.AES(self.open_key), modes.CBC(head[5])).decryptor()
        unpad = padding.PKCS7(128).unpadder()
        plain = Read(unpad.update(cipher.update(inside[2]) + cipher.finalize()) + unpad.finalize())
        self.received += 1
        assert plain[2] == self.received, "sequence"
        frame = Read(plain[1])
        assert frame[1] == 1
        return frame.part(2)

    def next(self):
        """The next thing that matters: ("setup", type, frame), ("piece", id, offset, data, last), ("bytes", id, data), ("cancel",) or ("bye",)"""
        while True:
            frame = self.receive()
            self.log.append(frame[1])
            if frame[1] == 5:
                if frame.part(6).get(1):
                    self.acks += 1
                else:
                    self.send(offline(5, 6, pb((1, 1))))
            elif frame[1] == 6:
                return ("bye",)
            elif frame[1] == 3:
                transfer = frame.part(4)
                if transfer[1] == 2:
                    return ("cancel",)
                head, chunk = transfer.part(2), transfer.part(3)
                number, data, last = head[1], chunk.get(3, b""), chunk.get(1, 0) & 1
                if head[2] == 2:
                    return ("piece", number, chunk.get(2, 0), data, last, head[3])
                whole = self.parts.setdefault(number, b"")
                assert chunk.get(2, 0) == len(whole)
                self.parts[number] = whole + data
                if last:
                    data = self.parts.pop(number)
                    assert len(data) == head[3]
                    if number in self.payloads:
                        self.payloads[number] = data
                        return ("bytes", number, data)
                    body = Read(data)
                    return ("setup", body.part(2)[1], body.part(2))

    def until(self, kind):
        while True:
            got = self.next()
            if got[0] == "setup" and got[1] == kind:
                return got[2]
            if got[0] in ("bye", "cancel") or got[:2] == ("setup", 6):
                raise Refused(got)

    def payload(self, kind, number, total, at, data, last):
        head = pb((1, number), (2, kind), (3, total), (4, 0))
        self.send(offline(3, 4, pb((1, 1), (2, head), (3, pb((1, int(last)), (2, at), (3, data))))))

    def bytes(self, number, data):
        self.payload(1, number, len(data), 0, data, False)
        self.payload(1, number, len(data), len(data), b"", True)

    def setup(self, kind, field=0, body=b""):
        self.bytes(random.getrandbits(62), pb((1, 1), (2, pb((1, kind), *([(field, body)] if field else [])))))

    def file(self, number, data, size=200_000, together=False):
        """`together`: the last piece still has something in it"""
        for at in range(0, len(data), size):
            piece = data[at:at + size]
            self.payload(2, number, len(data), at, piece, together and at + len(piece) == len(data))
        if not together or not data:
            self.payload(2, number, len(data), len(data), b"", True)

    def bye(self):
        self.send(offline(6, 7, b""))
        self.sock.shutdown(socket.SHUT_WR)
        try:
            while self.sock.recv(65536):
                pass
        except OSError:
            pass
        self.sock.close()

    def gone(self, seconds=5):
        """Whether the other side hangs up."""
        self.sock.settimeout(seconds)
        try:
            while self.sock.recv(65536):
                pass
            return True
        except (ConnectionResetError, BrokenPipeError):
            return True
        except TimeoutError:
            return False


class Device:
    def __init__(self, port, name="Miriam", kind=1, tlv=b"", key=None):
        """`port` is the one of the search; its own is another one."""
        self.port = port
        self.name = name
        self.kind = kind
        self.tlv = tlv
        self.make_key = key or (lambda: ec.generate_private_key(CURVE))
        self.endpoint = "".join(random.choices("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789", k=4)).encode()
        self.instance = base64.urlsafe_b64encode(b"\x23" + self.endpoint + b"\xfc\x9f\x5e\0\0").decode().rstrip("=")
        # as somebody who gets something
        self.answer = 1
        self.pins = []
        self.asked = []          # introductions
        self.who = []            # what the others say about themselves
        self.signatures = []     # (signature, auth)
        self.received = {}
        self.ended = []          # how it was over
        self.hold = threading.Event()
        self.hold.set()
        self.hang_up_after = None
        self.wrong = None
        self.listener = socket.create_server(("127.0.0.1", 0))
        self.own_port = self.listener.getsockname()[1]
        threading.Thread(target=self.accept, daemon=True).start()
        # for the search
        self.radio = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.radio.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.radio.bind(("", port))
        self.radio.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, socket.inet_aton(GROUP) + socket.inet_aton("127.0.0.1"))
        self.radio.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton("127.0.0.1"))
        self.radio.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_LOOP, 1)
        self.found = {}          # name: (port, about)
        self.gone = set()
        self.questions = 0
        self.shown = False
        threading.Thread(target=self.listen, daemon=True).start()

    def about(self):
        hidden = self.name is None
        name = b"" if hidden else self.name.encode()
        return bytes([self.kind << 1 | (0x10 if hidden else 0)]) + os.urandom(16) + (b"" if hidden else bytes([len(name)]) + name) + self.tlv

    # --- the search ----------------------------------------------------------------------------------------------

    def shout(self, packet):
        self.radio.sendto(packet, (GROUP, self.port))

    def search(self):
        self.shout(struct.pack(">6H", 0, 0, 1, 0, 0, 0) + labels(TYPE) + struct.pack(">2H", 12, 1))

    def show(self, on=True, address="127.0.0.1", only_pointer=False):
        """An answer as Android writes it: names that come again point to where they have been."""
        self.shown = on
        head = struct.pack(">6H", 0, 0x8400, 0, 1 if only_pointer else 4, 0, 0)
        kind = len(head)
        packet = head + labels(TYPE)
        record = lambda name, what, seconds, data: name + struct.pack(">2HIH", what, 1 if what == 12 else 0x8001, seconds if on else 0, len(data)) + data
        short = struct.pack(">H", 0xc000 | kind)
        packet += record(b"", 12, 4500, bytes([len(self.instance)]) + self.instance.encode() + short)
        if not only_pointer:
            own = struct.pack(">H", 0xc000 | len(head) + len(labels(TYPE)) + 10)
            host = b"\x0dAndroid_ABC12" + struct.pack(">H", 0xc000 | kind + len(labels("_FC9F5ED42C8A._tcp")) - 1)
            packet += record(own, 33, 120, struct.pack(">3H", 0, 0, self.own_port) + host)
            text = b"n=" + base64.urlsafe_b64encode(self.about()).rstrip(b"=")
            packet += record(own, 16, 4500, b"\x03x=1" + bytes([len(text)]) + text)
            packet += record(host, 1, 120, socket.inet_aton(address))
        self.shout(packet)

    def listen(self):
        while True:
            try:
                packet, sender = self.radio.recvfrom(9000)
            except OSError:
                return
            try:
                self.heard(packet)
            except (IndexError, struct.error, ValueError):
                pass

    def heard(self, packet):
        _, flags, questions, *counts = struct.unpack(">6H", packet[:12])
        at = 12

        def name():
            nonlocal at
            out, back = [], None
            while packet[at]:
                if packet[at] >= 0xc0:
                    back = back or at + 2
                    here, at = at, (packet[at] & 0x3f) << 8 | packet[at + 1]
                    if at >= here:
                        raise ValueError("a name that never ends")
                    continue
                out.append(packet[at + 1:at + 1 + packet[at]].decode())
                at += 1 + packet[at]
            at = back or at + 1
            return ".".join(out)

        if not flags & 0x8000:
            wanted = [(name(), struct.unpack(">2H", packet[at:(at := at + 4)])[0]) for _ in range(questions)]
            self.questions += (TYPE, 12) in wanted
            if self.shown and ((TYPE, 12) in wanted or (f"{self.instance}.{TYPE}", 33) in wanted):
                self.show()
            return
        if questions:
            raise ValueError("an answer that asks")
        for _ in range(sum(counts)):
            owner = name()
            kind, _, seconds, size = struct.unpack(">2HIH", packet[at:at + 10])
            at += 10
            end = at + size
            if owner.endswith("." + TYPE):
                key = owner.removesuffix("." + TYPE)
                port, about = self.found.get(key, (0, None))
                if seconds == 0:
                    self.gone.add(key)
                    self.found.pop(key, None)
                elif kind == 33:
                    self.found[key] = (struct.unpack(">3H", packet[at:at + 6])[2], about)
                elif kind == 16:
                    while at < end:
                        text = packet[at + 1:at + 1 + packet[at]]
                        if text.startswith(b"n="):
                            self.found[key] = (port, base64.urlsafe_b64decode(text[2:] + b"=="))
                        at += 1 + len(text)
            at = end

    # --- sending -------------------------------------------------------------------------------------------------

    def connect(self, port, wrong=None):
        """Up to where the other side has said who it is. `wrong`: what to do wrong."""
        line = Line(socket.create_connection(("127.0.0.1", port), 5))
        request = pb((1, self.endpoint), (2, self.name or ""), (3, 1), (4, 5), (5, 5), (6, self.about()))
        line.put(offline(1, 2, request))
        key = self.make_key()
        finish = pb((1, 4), (2, pb((1, key_message(key)))))
        promise = hashlib.sha512(b"something else" if wrong == "promise" else finish).digest()
        first = pb((1, 2), (2, pb((1, 2 if wrong == "version" else 1), (2, os.urandom(31 if wrong == "random" else 32)),
                                  (3, pb((1, 200 if wrong == "cipher" else 100), (2, promise))), (4, b"AES" if wrong == "next" else NEXT))))
        line.put(first)
        second = line.get()
        message = Read(second)
        if message[1] == 1:
            line.alert = message.part(2)[1]
            return line
        assert message[1] == 3
        init = message.part(2)
        assert init[1] == 1 and len(init[2]) == 32 and init[3] == 100
        line.agree(key, init[4], first, second, False)
        line.put(finish)
        if wrong == "promise":
            return line
        line.put(offline(2, 3, pb((1, 0), (3, 2 if wrong == "no" else 1), (4, pb((1, 1))))))
        if wrong == "no":
            return line
        answer = Read(line.get()).part(2)
        assert answer[1] == 2 and answer.part(3)[3] == 1 and answer.part(3).get(1, 0) == 0
        line.until(3)
        line.setup(3, 4, pb((1, os.urandom(72)), (2, os.urandom(6))))
        assert line.until(4).part(5)[1] == 3
        line.setup(4, 5, pb((1, 3)))
        return line

    def offer(self, line, files=None, texts=(), wifi=None, app=None):
        """Says what there is, and gives back the numbers by name."""
        ids, fields = {}, []
        for name, data in (files or {}).items():
            ids[name] = random.getrandbits(62)
            folder, _, last = name.rpartition("/")
            fields.append((1, pb((1, last), (2, 1), (3, ids[name]), (4, data if isinstance(data, int) else len(data)), (5, "image/jpeg"), (6, random.getrandbits(62)), *([(7, folder)] if folder else []))))
        for text, kind in texts:
            ids[text] = random.getrandbits(62)
            fields.append((2, pb((2, text[:20]), (3, kind), (4, ids[text]), (5, len(text.encode())))))
        if wifi:
            ids[wifi] = random.getrandbits(62)
            fields.append((4, pb((2, wifi), (3, 1), (4, ids[wifi]))))
        if app:
            title, parts = app
            numbers = [random.getrandbits(62) for _ in parts]
            ids |= dict(zip(parts, numbers))
            sizes = [len(data) for data in parts.values()]
            fields.append((5, pb((1, title), (2, sum(sizes)), (3, b"".join(map(varint, numbers))), *((5, name) for name in parts), (6, b"".join(map(varint, sizes))), (7, "org.example"))))
        line.setup(1, 2, pb(*fields))
        return ids

    # --- getting something ---------------------------------------------------------------------------------------

    def accept(self):
        while True:
            try:
                sock, _ = self.listener.accept()
            except OSError:
                return
            threading.Thread(target=self.serve, args=(sock,), daemon=True).start()

    def serve(self, sock):
        line = Line(sock)
        try:
            self.talk(line)
        except (EOFError, OSError):
            self.ended.append("lost")
        except Refused as why:
            self.ended.append(why.args[0][0] if why.args[0][0] != "setup" else "cancel")

    def talk(self, line):
        request = Read(line.get()).part(2)
        assert request[1] == 1
        self.who.append((request.part(2)[1], request.part(2)[2].decode(), request.part(2)[6]))
        first = line.get()
        message = Read(first)
        assert message[1] == 2
        init = message.part(2)
        promise = next(Read(c) for c in init.all(3))
        assert init[1] == 1 and len(init[2]) == 32 and promise[1] == 100 and init[4] == NEXT
        if self.wrong == "alert":
            line.put(pb((1, 1), (2, pb((1, 102)))))
            return line.sock.close()
        key = self.make_key()
        second = pb((1, 3), (2, pb((1, 1), (2, os.urandom(32)), (3, 100), (4, key_message(key)))))
        line.put(second)
        finish = line.get()
        assert hashlib.sha512(finish).digest() == promise[2], "the promise"
        line.agree(key, Read(finish).part(2)[1], first, second, True)
        answer = Read(line.get()).part(2)
        assert answer[1] == 2 and answer.part(3)[3] == 1
        line.put(offline(2, 3, pb((1, 0), (3, 1), (4, pb((1, 1))))))
        self.pins.append(line.pin)
        line.setup(3, 4, pb((1, os.urandom(72)), (2, os.urandom(6))))
        pairing = line.until(3).part(4)
        assert len(pairing[1]) == 72 and len(pairing[2]) == 6
        self.signatures.append((pairing.get(4), line.auth))
        line.setup(4, 5, pb((1, 3)))
        assert line.until(4).part(5)[1] == 3
        introduction = line.until(1).part(2)
        self.asked.append(introduction)
        line.send(offline(5, 6, pb((1, 0))))
        self.hold.wait(20)
        if self.wrong == "quiet":
            return line.bye()
        line.setup(2, 3, pb((1, self.answer)))
        if self.answer != 1:
            return line.bye()
        files = {}
        for one in introduction.all(1):
            one = Read(one)
            files[one[3]] = [(one[7].decode() + "/" if 7 in one.fields else "") + one[1].decode(), one[4], b""]
        for one in introduction.all(2):
            one = Read(one)
            line.payloads[one[4]] = None
            files[one[4]] = [None, one[5], b""]
        left = set(files)
        while left:
            got = line.next()
            if got[0] == "bye" or got[0] == "cancel" or got[:2] == ("setup", 6):
                raise Refused(got)
            if got[0] == "bytes":
                assert len(got[2]) == files[got[1]][1]
                self.received["text"] = got[2].decode()
                left.discard(got[1])
            if got[0] == "piece":
                _, number, at, data, last, total = got
                entry = files[number]
                assert at == len(entry[2]) and total == entry[1] and not (last and data)
                entry[2] += data
                if self.hang_up_after is not None and len(entry[2]) >= self.hang_up_after:
                    self.ended.append("hung up")
                    return line.sock.close()
                if self.wrong == "cancel" and entry[2]:
                    line.setup(6)
                    self.ended.append("cancelled")
                    return line.bye()
                if last:
                    assert len(entry[2]) == entry[1]
                    self.received[entry[0]] = entry[2]
                    left.discard(number)
        assert line.next() == ("bye",)
        self.ended.append("done" + (" acked" if line.acks else ""))
        line.bye()

    def close(self):
        self.show(False)
        self.radio.close()
        self.listener.close()


def labels(name):
    return b"".join(bytes([len(part)]) + part.encode() for part in name.split(".")) + b"\0"


class Code:
    """What a phone makes of the QR code."""

    def __init__(self, link):
        start = "https://quickshare.google/qrcode#key="
        assert link.startswith(start) and "=" not in link[len(start):]
        self.data = base64.urlsafe_b64decode(link[len(start):] + "==")
        assert len(self.data) == 35 and self.data[:2] == b"\0\0"
        self.key = ec.EllipticCurvePublicKey.from_encoded_point(CURVE, self.data[2:])
        self.token = HKDF(hashes.SHA256(), 16, None, b"advertisingContext").derive(self.data)
        self.names = HKDF(hashes.SHA256(), 16, None, b"encryptionKey").derive(self.data)

    def visible(self):
        return b"\x01\x10" + self.token

    def hidden(self, name):
        start = os.urandom(12)
        data = start + AESGCM(self.names).encrypt(start, name.encode(), self.token)
        return b"\x02\x01\x07\x01" + bytes([len(data)]) + data

    def signed(self, signature, text):
        assert len(signature) == 64
        self.key.verify(encode_dss_signature(int.from_bytes(signature[:32], "big"), int.from_bytes(signature[32:], "big")), text, ec.ECDSA(hashes.SHA256()))
        return True
