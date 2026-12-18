#!/usr/bin/env python3
"""Exercise the packaged Java development server over its loopback TCP interface."""
import argparse
import io
import json
import os
from pathlib import Path
import re
import socket
import struct
import subprocess
import tempfile
import time


HOST = "127.0.0.1"
VERSION = 779
TICKS = 80


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def vi(n):
    b = bytearray()
    while n >= 128:
        b.append((n & 127) | 128)
        n >>= 7
    b.append(n)
    return bytes(b)


def exact(stream, n):
    b = stream.read(n)
    check(len(b) == n, "truncated packet")
    return b


def read_vi(stream):
    value = 0
    for i in range(5):
        b = exact(stream, 1)[0]
        value |= (b & 127) << (7 * i)
        if b < 128:
            return value
    raise ValueError("overlong VarInt")


def frame(data):
    return vi(len(data)) + data


def receive(stream):
    n = read_vi(stream)
    check(n <= 131072, "incorrect frame length")
    return exact(stream, n)


def handshake(port, intent, version=VERSION):
    return frame(b"\0" + vi(version) + vi(len(HOST)) + HOST.encode() + struct.pack(">H", port) + vi(intent))


def component(data):
    stream = io.BytesIO(data)
    check(read_vi(stream) == 0, "wrong response packet ID")
    value = json.loads(exact(stream, read_vi(stream)))
    check(stream.read() == b"", "trailing response data")
    return value


def verify_wire(port):
    with socket.create_connection((HOST, port), timeout=2) as conn, conn.makefile("rb") as read:
        conn.sendall(handshake(port, 1) + frame(b"\0"))
        status = (b'{"description":"Calcite Java development server (status/ping only; login closed)",'
                  b'"players":{"max":0,"online":0},"version":{"name":"26.4.1","protocol":779}}')
        check(receive(read) == b"\0" + vi(len(status)) + status, "wrong status reply or codec defaults")
        nonce = struct.pack(">q", 0x0102030405060708)
        conn.sendall(frame(b"\1" + nonce))
        check(receive(read) == b"\1" + nonce, "pong must preserve every nonce byte")
    with socket.create_connection((HOST, port), timeout=2) as conn, conn.makefile("rb") as read:
        conn.sendall(b"\xfe\x01")
        message = "\0".join(("§1", "127", "26.4.1",
                              "Calcite Java development server (status/ping only; login closed)", "0", "0"))
        legacy = message.encode("utf-16-be")
        check(exact(read, 3) == b"\xff" + struct.pack(">H", len(legacy) // 2), "legacy reply header")
        check(exact(read, len(legacy)) == legacy and read.read(1) == b"", "exact legacy reply and close")
    with socket.create_connection((HOST, port), timeout=2) as conn, conn.makefile("rb") as read:
        player = b"SmokeTest"
        login = frame(b"\0" + vi(len(player)) + player + bytes(16))
        conn.sendall(handshake(port, 2) + login)
        why = component(receive(read))
        check("playable login is not implemented" in why["text"], "login must fail closed")
        check(read.read(1) == b"", "login connection must close after refusal")


def run(java, jar):
    with tempfile.TemporaryDirectory(prefix="calcite-java-smoke-") as temp:
        root = Path(temp)
        log = root / "server.log"
        with log.open("wb") as output, subprocess.Popen([java, "-jar", str(jar.resolve()), "--host", HOST,
                "--port", "0", "--data", str(root / "data"), "--ticks", str(TICKS)],
                cwd=root, stdout=output, stderr=subprocess.STDOUT) as proc:
            try:
                for _ in range(200):
                    text = log.read_text(encoding="utf-8")
                    match = re.search(r"Listening on /?127\.0\.0\.1:(\d+) ", text)
                    if match:
                        break
                    if proc.poll() is not None:
                        raise ValueError("server exited before listening")
                    time.sleep(0.05)
                else:
                    raise ValueError("server did not announce its loopback port")
                verify_wire(int(match.group(1)))
                check(proc.wait(timeout=15) == 0, "server returned a nonzero status")
                check(f"Stopped after {TICKS} completed ticks." in log.read_text(encoding="utf-8"),
                      "server did not report the expected shutdown tick")
            except Exception:
                print(log.read_text(encoding="utf-8"), end="")
                raise
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait()
    print(f"Runnable JAR smoke: modern and legacy status, exact pong, login refusal, and {TICKS}-tick shutdown passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    java_home = os.environ.get("JAVA_HOME")
    parser.add_argument("--java", default=str(Path(java_home) / "bin" / "java") if java_home else "java")
    args = parser.parse_args()
    run(args.java, args.jar)
