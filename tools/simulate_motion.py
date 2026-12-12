#!/usr/bin/env python3
"""Drive the Motion TV app through calibration and a short chase round.

This uses a small standard-library WebSocket client so it can run without
installing Python dependencies:

    python3 tools/simulate_motion.py --host 192.168.1.20
"""

import argparse
import base64
import json
import math
import os
import socket
import struct
import time


class TinyWebSocket:
    def __init__(self, host, port=8080, timeout=5):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        key = base64.b64encode(os.urandom(16)).decode("ascii")
        request = (
            f"GET / HTTP/1.1\r\nHost: {host}:{port}\r\nUpgrade: websocket\r\n"
            f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n"
        )
        self.sock.sendall(request.encode("ascii"))
        response = b""
        while b"\r\n\r\n" not in response:
            response += self.sock.recv(4096)
        status = response.split(b"\r\n", 1)[0]
        if b"101" not in status:
            raise RuntimeError(f"WebSocket handshake failed: {status!r}")
        self.buffer = bytearray(response.split(b"\r\n\r\n", 1)[1])
        self.sock.settimeout(0.15)

    def send_json(self, payload):
        data = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        header = bytearray([0x81])
        length = len(data)
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack("!H", length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack("!Q", length))
        mask = os.urandom(4)
        header.extend(mask)
        masked = bytes(byte ^ mask[i % 4] for i, byte in enumerate(data))
        self.sock.sendall(bytes(header) + masked)

    def read_json(self):
        try:
            first = self._exact(2, allow_timeout=True)
        except socket.timeout:
            return None
        if not first:
            raise ConnectionError("WebSocket closed")
        opcode = first[0] & 0x0F
        length = first[1] & 0x7F
        if length == 126:
            length = struct.unpack("!H", self._exact(2))[0]
        elif length == 127:
            length = struct.unpack("!Q", self._exact(8))[0]
        if first[1] & 0x80:
            mask = self._exact(4)
        else:
            mask = None
        payload = self._exact(length)
        if mask:
            payload = bytes(byte ^ mask[i % 4] for i, byte in enumerate(payload))
        if opcode != 1:
            return None
        return json.loads(payload.decode("utf-8"))

    def _exact(self, length, allow_timeout=False):
        while len(self.buffer) < length:
            try:
                chunk = self.sock.recv(4096)
            except socket.timeout:
                if allow_timeout and not self.buffer:
                    raise
                if not self.buffer:
                    return b""
                raise
            if not chunk:
                raise ConnectionError("WebSocket closed")
            self.buffer.extend(chunk)
        data = bytes(self.buffer[:length])
        del self.buffer[:length]
        return data


def drain_phase(ws, current):
    while True:
        try:
            message = ws.read_json()
        except socket.timeout:
            return current
        if message is None:
            return current
        if message.get("type") == "phase":
            current = message.get("phase", current)
            print(f"TV phase: {current}")


def move_until_phase(ws, target_phase, forward, right, timeout=8):
    deadline = time.time() + timeout
    phase = ""
    print(f"Simulating move to forward={forward:+.1f} m right={right:+.1f} m; waiting for {target_phase}")
    while time.time() < deadline:
        ws.send_json({"type": "motion", "forward": forward, "right": right})
        phase = drain_phase(ws, phase)
        if phase == target_phase or phase == "READY" and target_phase == "VERIFY_BACK":
            return True
        time.sleep(0.1)
    return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", required=True, help="Fire TV IP address")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--width-ft", type=float, default=4.0)
    parser.add_argument("--depth-ft", type=float, default=6.0)
    parser.add_argument("--level", type=int, default=1)
    args = parser.parse_args()

    ws = TinyWebSocket(args.host, args.port)
    print(f"Connected to Motion TV at {args.host}:{args.port}")
    ws.send_json({"type": "config", "widthFt": args.width_ft, "depthFt": args.depth_ft, "level": args.level})
    ws.send_json({"type": "center"})
    time.sleep(0.3)
    drain_phase(ws, "")
    ws.send_json({"type": "calibrate", "heading": 0.0})

    steps = [
        ("VERIFY_LEFT", 1.2, 0.0),
        ("VERIFY_RIGHT", 1.2, -1.2),
        ("VERIFY_BACK", 1.2, 1.2),
        ("READY", -1.2, 1.2),
    ]
    for expected, forward, right in steps:
        if not move_until_phase(ws, expected, forward, right):
            raise SystemExit(f"Simulation failed while waiting for {expected}")

    print("Calibration reached READY; simulating 8 seconds of chase movement")
    deadline = time.time() + 8
    phase = "READY"
    while time.time() < deadline:
        t = time.time() * 0.9
        ws.send_json({"type": "motion", "forward": 0.9 * math.sin(t), "right": 0.7 * math.cos(t)})
        phase = drain_phase(ws, phase)
        time.sleep(0.1)
    print(f"Simulation completed successfully; final observed phase: {phase}")


if __name__ == "__main__":
    main()
