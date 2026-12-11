#!/usr/bin/env python3
"""LanCast probe receiver.

Listens on UDP 47820 (discovery) and TCP 47821 (stream), answers discovery, performs
the HELLO/WELCOME handshake, and writes the received Annex-B H.264 stream to a file.
Useful for verifying the Android/iOS sender without an Android 4.2 device.

Usage:
    python tools/probe_receiver.py --out capture.h264
    ffplay -f h264 capture.h264
"""

import argparse
import base64
import json
import signal
import socket
import struct
import sys
import threading
import time

DISCOVERY_PORT = 47820
STREAM_PORT = 47821
DISCOVER_QUERY = b"LANCAST/1 DISCOVER"
OFFER_PREFIX = b"LANCAST/1 OFFER "
TYPE_HELLO = 1
TYPE_WELCOME = 2
TYPE_VIDEO_CONFIG = 3
TYPE_VIDEO = 4
TYPE_BYE = 5
TYPE_AUDIO_CONFIG = 16
TYPE_AUDIO = 17
MAX_PAYLOAD = 8 * 1024 * 1024

stop_event = threading.Event()


def recv_exact(conn, n):
    buf = bytearray()
    while len(buf) < n:
        chunk = conn.recv(n - len(buf))
        if not chunk:
            raise EOFError("connection closed")
        buf.extend(chunk)
    return bytes(buf)


def read_frame(conn):
    header = recv_exact(conn, 4)
    length = struct.unpack(">I", header)[0]
    if length > MAX_PAYLOAD:
        raise ValueError("frame too large: %d" % length)
    frame_type = recv_exact(conn, 1)[0]
    payload = recv_exact(conn, length) if length else b""
    return frame_type, payload


def write_frame(conn, frame_type, payload):
    conn.sendall(struct.pack(">I", len(payload)) + bytes([frame_type]) + payload)


def discovery_loop(args):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("", args.discovery_port))
    sock.settimeout(0.5)
    name = base64.urlsafe_b64encode(b"LanCast Probe").decode("ascii").rstrip("=")
    while not stop_event.is_set():
        try:
            data, addr = sock.recvfrom(512)
        except socket.timeout:
            continue
        except OSError:
            break
        if data.strip().startswith(DISCOVER_QUERY):
            offer = "%s%s %d %d %d" % (
                OFFER_PREFIX.decode("ascii"), name, args.port, 1280, 720)
            try:
                sock.sendto(offer.encode("ascii"), addr)
                print("[discovery] offer to %s:%d" % addr, flush=True)
            except OSError as exc:
                print("[discovery] send failed: %s" % exc, flush=True)
    sock.close()


def handle_client(conn, addr, args, output, audio_output):
    conn.settimeout(30)
    frame_type, payload = read_frame(conn)
    if frame_type != TYPE_HELLO:
        raise ValueError("expected HELLO, got %d" % frame_type)
    hello = json.loads(payload.decode("utf-8"))
    print("[tcp] HELLO from %s: %s" % (addr, hello), flush=True)

    welcome = {
        "v": 1,
        "name": "LanCast Probe",
        "screenW": 1280,
        "screenH": 720,
        "maxDim": 1280,
        "maxPixels": 921600,
        "fps": 30,
    }
    write_frame(conn, TYPE_WELCOME, json.dumps(welcome).encode("utf-8"))

    frames = 0
    keyframes = 0
    audio_frames = 0
    audio_bytes = 0
    started = time.time()
    while not stop_event.is_set():
        frame_type, payload = read_frame(conn)
        if frame_type == TYPE_VIDEO_CONFIG:
            if len(payload) < 16:
                raise ValueError("short config")
            w, h, a_len = struct.unpack(">III", payload[:12])
            a = payload[12:12 + a_len]
            off = 12 + a_len
            b_len = struct.unpack(">I", payload[off:off + 4])[0]
            b = payload[off + 4:off + 4 + b_len]
            output.write(a + b)
            output.flush()
            print("[config] %dx%d SPS=%d PPS=%d" % (w, h, len(a), len(b)), flush=True)
        elif frame_type == TYPE_VIDEO:
            if len(payload) < 9:
                raise ValueError("short video")
            pts = struct.unpack(">q", payload[:8])[0]
            flags = payload[8]
            data = payload[9:]
            output.write(data)
            frames += 1
            if flags & 1:
                keyframes += 1
                print("[video] key pts=%d bytes=%d" % (pts, len(data)), flush=True)
            elif frames % 30 == 0:
                elapsed = max(0.001, time.time() - started)
                print("[video] frames=%d key=%d fps=%.1f bytes=%d" % (
                    frames, keyframes, frames / elapsed, len(data)), flush=True)
        elif frame_type == TYPE_AUDIO_CONFIG:
            if len(payload) < 12:
                raise ValueError("short audio config")
            rate, channels, encoding = struct.unpack(">III", payload[:12])
            print("[audio] config %dHz %dch encoding=%d" % (rate, channels, encoding),
                  flush=True)
        elif frame_type == TYPE_AUDIO:
            if len(payload) < 8:
                raise ValueError("short audio")
            pts = struct.unpack(">q", payload[:8])[0]
            pcm = payload[8:]
            audio_output.write(pcm)
            audio_frames += 1
            audio_bytes += len(pcm)
            if audio_frames == 1 or audio_frames % 50 == 0:
                print("[audio] frames=%d bytes=%d pts=%d" % (audio_frames, audio_bytes, pts),
                      flush=True)
        elif frame_type == TYPE_BYE:
            print("[tcp] BYE", flush=True)
            break
        else:
            print("[tcp] unknown frame type %d len=%d" % (frame_type, len(payload)),
                  flush=True)


def tcp_loop(args, output, audio_output):
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("", args.port))
    server.listen(2)
    server.settimeout(0.5)
    print("[tcp] listening on 0.0.0.0:%d" % args.port, flush=True)
    while not stop_event.is_set():
        try:
            conn, addr = server.accept()
        except socket.timeout:
            continue
        except OSError:
            break
        print("[tcp] client %s:%d" % addr, flush=True)
        try:
            conn.settimeout(30)
            handle_client(conn, addr, args, output, audio_output)
        except Exception as exc:
            print("[tcp] client ended: %s" % exc, flush=True)
        finally:
            conn.close()
    server.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="capture.h264")
    parser.add_argument("--audio-out", default="capture.pcm")
    parser.add_argument("--port", type=int, default=STREAM_PORT)
    parser.add_argument("--discovery-port", type=int, default=DISCOVERY_PORT)
    parser.add_argument("--seconds", type=float, default=0,
                        help="stop after N seconds (0 = forever)")
    args = parser.parse_args()

    def stop(_signum, _frame):
        stop_event.set()

    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)

    output = open(args.out, "wb")
    audio_output = open(args.audio_out, "wb")
    udp = threading.Thread(target=discovery_loop, args=(args,), daemon=True)
    udp.start()
    tcp = threading.Thread(target=tcp_loop, args=(args, output, audio_output), daemon=True)
    tcp.start()

    if args.seconds > 0:
        stop_event.wait(args.seconds)
        stop_event.set()
    else:
        try:
            while not stop_event.is_set():
                time.sleep(0.5)
        except KeyboardInterrupt:
            stop_event.set()

    output.flush()
    output.close()
    audio_output.flush()
    audio_output.close()
    print("[done] wrote %s" % args.out, flush=True)


if __name__ == "__main__":
    main()
