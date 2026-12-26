#!/usr/bin/env python3
"""Lightweight end-to-end tester for the remote ASR server.

Uses only the Python 3 standard library (including a minimal RFC6455 client),
so no third-party packages are required.

Examples:
    python3 scripts/test_remote_asr.py --base-url http://192.168.1.10:16482 --token secret --mode health
    python3 scripts/test_remote_asr.py --base-url http://192.168.1.10:16482 --token secret \
        --mode openai --file sample.wav
    python3 scripts/test_remote_asr.py --base-url http://192.168.1.10:16482 --token secret \
        --mode ws --file sample.wav
"""

import argparse
import base64
import hashlib
import json
import mimetypes
import os
import socket
import ssl
import struct
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import wave

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


class WsClosed(Exception):
    pass


class WsProtocolError(Exception):
    pass


def http_request(url, method="GET", headers=None, data=None, timeout=30.0):
    request = urllib.request.Request(
        url,
        data=data,
        headers=headers or {},
        method=method,
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, dict(response.headers), response.read()
    except urllib.error.HTTPError as exc:
        return exc.code, dict(exc.headers), exc.read()


def parse_json_body(body, context):
    try:
        return json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise RuntimeError(f"{context}: response is not valid JSON: {exc}") from exc


def build_multipart(audio_bytes, filename, fields):
    boundary = "----bibi" + uuid.uuid4().hex
    chunks = []

    def append_text(value):
        chunks.append(value.encode("utf-8"))

    for key, value in fields.items():
        append_text(f"--{boundary}\r\n")
        append_text(f'Content-Disposition: form-data; name="{key}"\r\n\r\n')
        append_text(str(value))
        append_text("\r\n")

    safe_filename = filename.replace('"', "_")
    content_type = mimetypes.guess_type(filename)[0] or "application/octet-stream"
    append_text(f"--{boundary}\r\n")
    append_text(
        f'Content-Disposition: form-data; name="file"; filename="{safe_filename}"\r\n'
    )
    append_text(f"Content-Type: {content_type}\r\n\r\n")
    chunks.append(audio_bytes)
    append_text("\r\n")
    append_text(f"--{boundary}--\r\n")

    return boundary, b"".join(chunks)


def run_health(args):
    base_url = args.base_url.rstrip("/")
    timeout = max(args.timeout, 5.0)

    status, _, body = http_request(base_url + "/health", timeout=timeout)
    if status != 200:
        raise RuntimeError(f"/health returned HTTP {status}: {body[:300]!r}")
    health = parse_json_body(body, "/health")
    if health.get("status") != "ok":
        raise RuntimeError(f"/health unexpected payload: {health}")
    if health.get("protocolVersion") != 1:
        raise RuntimeError(f"/health missing protocolVersion=1: {health}")
    capabilities = health.get("capabilities")
    if (
        not isinstance(capabilities, list)
        or "post_process_control" not in capabilities
        or "context_text" not in capabilities
    ):
        raise RuntimeError(f"/health missing required capabilities: {health}")
    allowed_capabilities = {"post_process_control", "context_text", "edit_feedback"}
    if any(cap not in allowed_capabilities for cap in capabilities):
        raise RuntimeError(f"/health reported unknown capabilities: {capabilities}")
    print(f"[health] ok: {health}", flush=True)

    auth_headers = {}
    if args.token:
        auth_headers["Authorization"] = f"Bearer {args.token}"
    status, _, body = http_request(
        base_url + "/v1/models", headers=auth_headers, timeout=timeout
    )
    if status != 200:
        raise RuntimeError(f"/v1/models returned HTTP {status}: {body[:300]!r}")
    models = parse_json_body(body, "/v1/models")
    if models.get("object") != "list":
        raise RuntimeError(f"/v1/models unexpected payload: {models}")
    model_ids = {
        item.get("id") for item in models.get("data", []) if isinstance(item, dict)
    }
    if "bibi-default" not in model_ids or "whisper-1" not in model_ids:
        raise RuntimeError(f"/v1/models missing default models: {sorted(model_ids)}")
    print(f"[models] ok: {sorted(model_ids)}", flush=True)

    wrong_token = f"{args.token}-invalid" if args.token else "invalid-token"
    status, _, body = http_request(
        base_url + "/v1/models",
        headers={"Authorization": f"Bearer {wrong_token}"},
        timeout=timeout,
    )
    if status != 401:
        raise RuntimeError(f"invalid token expected HTTP 401, got {status}: {body[:300]!r}")
    try:
        error_payload = json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        error_payload = None
    if not isinstance(error_payload, dict) or "error" not in error_payload:
        raise RuntimeError(f"401 response is not OpenAI error JSON: {body[:300]!r}")
    print("[auth] invalid token -> 401 ok", flush=True)

    feedback_payload = {
        "version": 1,
        "sessionId": "sess_test_feedback",
        "event": "user_edit",
        "originalText": "测试原文",
        "editedText": "测试修改",
        "app": {"id": "com.example.test", "name": "Test App"},
        "timestampMs": 1700000000000,
        "unknownField": {"ignored": True},
    }
    feedback_headers = dict(auth_headers)
    feedback_headers["Content-Type"] = "application/json; charset=utf-8"
    status, _, body = http_request(
        base_url + "/v1/bibi/feedback",
        method="POST",
        headers=feedback_headers,
        data=json.dumps(feedback_payload, ensure_ascii=False).encode("utf-8"),
        timeout=timeout,
    )
    if status != 202:
        raise RuntimeError(f"/v1/bibi/feedback returned HTTP {status}: {body[:300]!r}")
    feedback_response = parse_json_body(body, "/v1/bibi/feedback")
    if feedback_response.get("accepted") is not True:
        raise RuntimeError(f"/v1/bibi/feedback unexpected payload: {feedback_response}")
    print("[feedback] user_edit -> 202 accepted ok", flush=True)

    status, _, body = http_request(
        base_url + "/v1/bibi/feedback",
        method="POST",
        headers={
            "Authorization": f"Bearer {wrong_token}",
            "Content-Type": "application/json; charset=utf-8",
        },
        data=json.dumps(feedback_payload, ensure_ascii=False).encode("utf-8"),
        timeout=timeout,
    )
    if status != 401:
        raise RuntimeError(
            f"/v1/bibi/feedback invalid token expected HTTP 401, got {status}: {body[:300]!r}"
        )

    missing_edited = dict(feedback_payload)
    missing_edited.pop("editedText", None)
    status, _, body = http_request(
        base_url + "/v1/bibi/feedback",
        method="POST",
        headers=feedback_headers,
        data=json.dumps(missing_edited, ensure_ascii=False).encode("utf-8"),
        timeout=timeout,
    )
    if status != 400:
        raise RuntimeError(
            f"/v1/bibi/feedback missing editedText expected HTTP 400, got {status}: {body[:300]!r}"
        )

    invalid_event = dict(feedback_payload)
    invalid_event["event"] = "not_a_feedback_event"
    status, _, body = http_request(
        base_url + "/v1/bibi/feedback",
        method="POST",
        headers=feedback_headers,
        data=json.dumps(invalid_event, ensure_ascii=False).encode("utf-8"),
        timeout=timeout,
    )
    if status != 400:
        raise RuntimeError(
            f"/v1/bibi/feedback invalid event expected HTTP 400, got {status}: {body[:300]!r}"
        )
    print("[feedback] auth/validation -> 401/400 ok", flush=True)
    return 0


def run_openai(args):
    if not args.file:
        raise RuntimeError("--file is required for --mode openai")
    if not os.path.isfile(args.file):
        raise RuntimeError(f"Audio file not found: {args.file}")

    base_url = args.base_url.rstrip("/")
    with open(args.file, "rb") as handle:
        audio_bytes = handle.read()
    filename = os.path.basename(args.file)
    timeout = max(args.timeout, 180.0)
    headers_base = {}
    if args.token:
        headers_base["Authorization"] = f"Bearer {args.token}"

    for response_format in ("json", "text"):
        boundary, body = build_multipart(
            audio_bytes,
            filename,
            {
                "response_format": response_format,
                "model": "whisper-1",
            },
        )
        headers = dict(headers_base)
        headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
        status, response_headers, response_body = http_request(
            base_url + "/v1/audio/transcriptions",
            method="POST",
            headers=headers,
            data=body,
            timeout=timeout,
        )
        if status != 200:
            raise RuntimeError(
                f"transcriptions ({response_format}) returned HTTP {status}: "
                f"{response_body[:500]!r}"
            )
        if response_format == "json":
            payload = parse_json_body(response_body, "transcriptions json")
            if "text" not in payload or not isinstance(payload["text"], str):
                raise RuntimeError(f"invalid json response: {payload}")
            print(f"[openai] json ok: {payload['text']}", flush=True)
        else:
            text = response_body.decode("utf-8")
            content_type = ""
            for key, value in response_headers.items():
                if key.lower() == "content-type":
                    content_type = value
                    break
            if "text/plain" not in content_type.lower():
                raise RuntimeError(f"text response content-type is {content_type!r}")
            print(f"[openai] text ok: {text}", flush=True)
    return 0


def load_wav_pcm16(path):
    with wave.open(path, "rb") as wav_file:
        if wav_file.getcomptype() != "NONE":
            raise RuntimeError("Only uncompressed PCM WAV files are supported")
        channels = wav_file.getnchannels()
        sample_rate = wav_file.getframerate()
        sample_width = wav_file.getsampwidth()
        frame_count = wav_file.getnframes()
        raw = wav_file.readframes(frame_count)

    if channels < 1:
        raise RuntimeError("WAV file has no channels")
    if channels <= 2 and sample_width == 2:
        frame_bytes = channels * 2
        usable = len(raw) - (len(raw) % frame_bytes)
        return sample_rate, channels, raw[:usable]

    bytes_per_frame = channels * sample_width
    frame_count = len(raw) // bytes_per_frame
    out_channels = channels if channels <= 2 else 1
    output = bytearray()

    for frame_index in range(frame_count):
        base = frame_index * bytes_per_frame
        values = []
        for channel in range(channels):
            offset = base + channel * sample_width
            if sample_width == 1:
                value = (raw[offset] - 128) << 8
            elif sample_width == 2:
                value = int.from_bytes(raw[offset : offset + 2], "little", signed=True)
            elif sample_width == 3:
                value = int.from_bytes(raw[offset : offset + 3], "little", signed=True) >> 8
            elif sample_width == 4:
                value = int.from_bytes(raw[offset : offset + 4], "little", signed=True) >> 16
            else:
                raise RuntimeError(f"Unsupported WAV sample width: {sample_width} bytes")
            values.append(value)
        if channels > 2:
            average = sum(values) // channels
            values = [average]
        for value in values:
            value = max(-32768, min(32767, value))
            output += struct.pack("<h", value)

    return sample_rate, out_channels, bytes(output)


class SimpleWsClient:
    def __init__(self, base_url, token, timeout=10.0):
        parts = urllib.parse.urlsplit(base_url)
        if parts.scheme not in ("http", "https"):
            raise RuntimeError(f"Unsupported base URL scheme: {parts.scheme}")
        use_tls = parts.scheme == "https"
        host = parts.hostname or "127.0.0.1"
        port = parts.port or (443 if use_tls else 80)
        base_path = parts.path.rstrip("/")
        self.host = host
        self.port = port
        self.path = base_path + "/v1/bibi/ws"
        self.token = token
        self._send_lock = threading.Lock()
        self._recv_buf = bytearray()
        self._closed = threading.Event()

        sock = socket.create_connection((host, port), timeout=timeout)
        if use_tls:
            context = ssl.create_default_context()
            sock = context.wrap_socket(sock, server_hostname=host)
        self.sock = sock
        self._handshake(timeout)
        self.sock.settimeout(1.0)

    def _handshake(self, timeout):
        key = base64.b64encode(os.urandom(16)).decode("ascii")
        host_value = self.host
        if ":" in host_value and not host_value.startswith("["):
            host_value = f"[{host_value}]"
        if self.port not in (80, 443):
            host_value = f"{host_value}:{self.port}"
        lines = [
            f"GET {self.path} HTTP/1.1",
            f"Host: {host_value}",
            "Upgrade: websocket",
            "Connection: Upgrade",
            f"Sec-WebSocket-Key: {key}",
            "Sec-WebSocket-Version: 13",
        ]
        if self.token:
            lines.append(f"Authorization: Bearer {self.token}")
        request = ("\r\n".join(lines) + "\r\n\r\n").encode("ascii")
        self.sock.settimeout(timeout)
        self.sock.sendall(request)

        data = b""
        while b"\r\n\r\n" not in data:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise WsProtocolError("Connection closed during WebSocket handshake")
            data += chunk
            if len(data) > 65536:
                raise WsProtocolError("WebSocket handshake response too large")

        header_block, _, extra = data.partition(b"\r\n\r\n")
        if extra:
            self._recv_buf.extend(extra)
        header_lines = header_block.split(b"\r\n")
        status_line = header_lines[0].decode("latin1")
        status_parts = status_line.split(" ", 2)
        if len(status_parts) < 2 or status_parts[1] != "101":
            raise WsProtocolError(f"WebSocket handshake failed: {status_line}")

        headers = {}
        for line in header_lines[1:]:
            if b":" in line:
                name, value = line.split(b":", 1)
                headers[name.decode("latin1").strip().lower()] = value.decode("latin1").strip()
        expected = base64.b64encode(
            hashlib.sha1((key + WS_GUID).encode("ascii")).digest()
        ).decode("ascii")
        if headers.get("sec-websocket-accept") != expected:
            raise WsProtocolError("Invalid Sec-WebSocket-Accept header")

    def _recv_exact(self, size):
        while len(self._recv_buf) < size:
            try:
                chunk = self.sock.recv(4096)
            except socket.timeout:
                if self._closed.is_set():
                    raise WsClosed()
                continue
            except OSError as exc:
                raise WsClosed(str(exc)) from exc
            if not chunk:
                raise WsClosed()
            self._recv_buf.extend(chunk)
        result = bytes(self._recv_buf[:size])
        del self._recv_buf[:size]
        return result

    def recv_frame(self):
        first_two = self._recv_exact(2)
        first, second = first_two[0], first_two[1]
        fin = bool(first & 0x80)
        opcode = first & 0x0F
        masked = bool(second & 0x80)
        length = second & 0x7F
        if length == 126:
            length = struct.unpack(">H", self._recv_exact(2))[0]
        elif length == 127:
            length = struct.unpack(">Q", self._recv_exact(8))[0]
        if length > 16 * 1024 * 1024:
            raise WsProtocolError(f"WebSocket frame too large: {length}")
        mask = self._recv_exact(4) if masked else None
        payload = self._recv_exact(length) if length else b""
        if mask is not None:
            payload = bytes(byte ^ mask[index & 3] for index, byte in enumerate(payload))
        return fin, opcode, payload

    def send_frame(self, opcode, payload=b""):
        if isinstance(payload, str):
            payload = payload.encode("utf-8")
        header = bytearray([0x80 | opcode])
        length = len(payload)
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack(">H", length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack(">Q", length))
        mask = os.urandom(4)
        header.extend(mask)
        masked = bytes(byte ^ mask[index & 3] for index, byte in enumerate(payload))
        with self._send_lock:
            try:
                self.sock.sendall(bytes(header) + masked)
            except OSError as exc:
                raise WsClosed(str(exc)) from exc

    def send_json(self, payload):
        self.send_frame(0x1, json.dumps(payload, ensure_ascii=False).encode("utf-8"))

    def close(self):
        if self._closed.is_set():
            return
        try:
            self.send_frame(0x8, struct.pack(">H", 1000))
        except Exception:
            pass
        self._closed.set()
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        try:
            self.sock.close()
        except OSError:
            pass


def ws_receiver_loop(client, ready_event, terminal_event, state):
    fragment_opcode = None
    fragment_payload = bytearray()

    def handle_text(text):
        try:
            message = json.loads(text)
        except json.JSONDecodeError:
            print(f"[ws] raw: {text}", flush=True)
            return
        message_type = message.get("type")
        if message_type == "ready":
            session_id = message.get("sessionId")
            capabilities = message.get("capabilities")
            effective_options = message.get("effectiveOptions")
            if not isinstance(session_id, str) or not session_id.startswith("sess_"):
                state["protocol_error"] = f"ready.sessionId invalid: {session_id!r}"
            if not isinstance(capabilities, list) or "post_process_control" not in capabilities:
                state["protocol_error"] = f"ready.capabilities invalid: {capabilities!r}"
            if not isinstance(effective_options, dict) or effective_options.get("postProcess") not in (
                "full",
                "none",
            ):
                state["protocol_error"] = (
                    f"ready.effectiveOptions invalid: {effective_options!r}"
                )
            state["effective_post_process"] = (
                effective_options.get("postProcess")
                if isinstance(effective_options, dict)
                else None
            )
            state["session_id"] = session_id
            print(
                f"[ws] ready: sessionId={session_id} vendor={message.get('vendor')} "
                f"capabilities={capabilities} effectiveOptions={effective_options}",
                flush=True,
            )
            ready_event.set()
        elif message_type == "state":
            suffix = message.get("message")
            if suffix:
                print(f"[ws] state: {message.get('state')} ({suffix})", flush=True)
            else:
                print(f"[ws] state: {message.get('state')}", flush=True)
        elif message_type == "amplitude":
            print(f"[ws] amplitude: {message.get('value')}", flush=True)
        elif message_type == "partial":
            stage = message.get("stage")
            if not isinstance(stage, str) or stage not in ("asr", "post_process"):
                state["protocol_error"] = f"partial.stage invalid: {stage!r}"
            print(f"[ws] partial[{stage}]: {message.get('text', '')}", flush=True)
        elif message_type == "final":
            final_text = message.get("text", "")
            final_session_id = message.get("sessionId")
            raw_text = message.get("rawText")
            polished = message.get("polished")
            duration_ms = message.get("durationMs")
            if not isinstance(final_session_id, str) or not final_session_id:
                state["protocol_error"] = f"final.sessionId invalid: {final_session_id!r}"
            if not isinstance(raw_text, str):
                state["protocol_error"] = f"final.rawText invalid: {raw_text!r}"
            if not isinstance(polished, bool):
                state["protocol_error"] = f"final.polished invalid: {polished!r}"
            if (
                not isinstance(duration_ms, (int, float))
                or isinstance(duration_ms, bool)
                or duration_ms < 0
            ):
                state["protocol_error"] = f"final.durationMs invalid: {duration_ms!r}"
            print(
                f"[ws] final: {final_text} sessionId={final_session_id} "
                f"polished={polished} durationMs={duration_ms}",
                flush=True,
            )
            state["final"] = final_text
            state["final_raw_text"] = raw_text
            state["final_polished"] = polished
            state["final_duration_ms"] = duration_ms
            terminal_event.set()
        elif message_type == "error":
            print(
                f"[ws] error: code={message.get('code')} "
                f"message={message.get('message')}",
                flush=True,
            )
            state["error"] = message
            ready_event.set()
            terminal_event.set()
        else:
            print(f"[ws] event: {message}", flush=True)

    while not terminal_event.is_set():
        try:
            fin, opcode, payload = client.recv_frame()
        except WsClosed:
            print("[ws] connection closed", flush=True)
            ready_event.set()
            terminal_event.set()
            break
        except WsProtocolError as exc:
            print(f"[ws] protocol error: {exc}", flush=True)
            state["error"] = {"code": 0, "message": str(exc)}
            ready_event.set()
            terminal_event.set()
            break
        except Exception as exc:
            print(f"[ws] receive error: {exc}", flush=True)
            state["error"] = {"code": 0, "message": str(exc)}
            ready_event.set()
            terminal_event.set()
            break

        if opcode == 0x9:
            try:
                client.send_frame(0xA, payload)
            except Exception:
                pass
            continue
        if opcode == 0xA:
            continue
        if opcode == 0x8:
            close_code = struct.unpack(">H", payload[:2])[0] if len(payload) >= 2 else None
            close_reason = payload[2:].decode("utf-8", errors="replace") if len(payload) > 2 else ""
            print(
                f"[ws] closed by server: code={close_code} reason={close_reason}",
                flush=True,
            )
            ready_event.set()
            terminal_event.set()
            break

        if opcode in (0x1, 0x2):
            if not fin:
                fragment_opcode = opcode
                fragment_payload = bytearray(payload)
                continue
            data = payload
        elif opcode == 0x0:
            fragment_payload.extend(payload)
            if not fin:
                continue
            data = bytes(fragment_payload)
            opcode = fragment_opcode if fragment_opcode is not None else 0x1
            fragment_opcode = None
            fragment_payload = bytearray()
        else:
            continue

        if opcode == 0x1:
            handle_text(data.decode("utf-8", errors="replace"))
        elif opcode == 0x2:
            print(f"[ws] binary frame: {len(data)} bytes", flush=True)


def run_ws(args):
    if not args.file:
        raise RuntimeError("--file is required for --mode ws")
    if not os.path.isfile(args.file):
        raise RuntimeError(f"WAV file not found: {args.file}")

    sample_rate, channels, pcm = load_wav_pcm16(args.file)
    if not pcm:
        raise RuntimeError("WAV file contains no audio frames")
    print(
        f"[ws] loaded wav: {sample_rate} Hz, {channels} channel(s), {len(pcm)} bytes",
        flush=True,
    )

    client = SimpleWsClient(args.base_url, args.token, timeout=max(args.timeout, 10.0))
    ready_event = threading.Event()
    terminal_event = threading.Event()
    state = {}
    receiver = threading.Thread(
        target=ws_receiver_loop,
        args=(client, ready_event, terminal_event, state),
        daemon=True,
    )
    receiver.start()

    try:
        client.send_json(
            {
                "type": "start",
                "version": 1,
                "sampleRate": sample_rate,
                "channels": channels,
                "format": "pcm_s16le",
                "client": {
                    "name": "test_remote_asr",
                    "version": "1.0",
                    "platform": "python",
                },
                "options": {"postProcess": "none"},
                "context": {
                    "app": {"id": "com.example.test", "name": "Test App"},
                    "text": {
                        "before": "before context",
                        "after": "after context",
                        "selected": "selected context",
                    },
                },
                "unknownExtension": {"ignored": True},
            }
        )
        ready_wait = max(args.timeout, 15.0)
        wait_until = time.monotonic() + ready_wait
        while time.monotonic() < wait_until:
            if ready_event.wait(timeout=0.1):
                break
            if terminal_event.is_set():
                break

        if state.get("error") is not None:
            raise RuntimeError(f"Server rejected WebSocket session: {state['error']}")
        if state.get("protocol_error") is not None:
            raise RuntimeError(
                f"WebSocket protocol validation failed: {state['protocol_error']}"
            )
        if not ready_event.is_set():
            raise RuntimeError("Timed out waiting for WebSocket ready message")
        if state.get("effective_post_process") != "none":
            raise RuntimeError(
                "WebSocket effectiveOptions.postProcess expected 'none', got "
                f"{state.get('effective_post_process')!r}"
            )
        if terminal_event.is_set() and state.get("error") is None and "final" not in state:
            raise RuntimeError("WebSocket closed before audio streaming started")

        bytes_per_frame = channels * 2
        frames_per_100ms = max(1, int(round(sample_rate * 0.1)))
        chunk_size = frames_per_100ms * bytes_per_frame
        next_send_at = time.monotonic()
        for offset in range(0, len(pcm), chunk_size):
            if terminal_event.is_set():
                break
            chunk = pcm[offset : offset + chunk_size]
            client.send_frame(0x2, chunk)
            next_send_at += 0.1
            delay = next_send_at - time.monotonic()
            if delay > 0:
                time.sleep(delay)

        if not terminal_event.is_set():
            client.send_json({"type": "stop"})

        terminal_wait = max(args.timeout, 120.0)
        deadline = time.monotonic() + terminal_wait
        while time.monotonic() < deadline and not terminal_event.is_set():
            terminal_event.wait(timeout=0.1)

        time.sleep(0.2)
    finally:
        client.close()
        receiver.join(timeout=1.0)

    if not terminal_event.is_set():
        raise RuntimeError("Timed out waiting for WebSocket final/error")
    if state.get("error") is not None:
        raise RuntimeError(f"WebSocket error: {state['error']}")
    if state.get("protocol_error") is not None:
        raise RuntimeError(f"WebSocket protocol validation failed: {state['protocol_error']}")
    if "final" not in state:
        raise RuntimeError("WebSocket session ended without a final result")
    print(f"[ws] ok: {state['final']}", flush=True)
    return 0


def main():
    parser = argparse.ArgumentParser(
        description="End-to-end tester for the BiBi remote ASR server"
    )
    parser.add_argument(
        "--base-url",
        default="http://127.0.0.1:16482",
        help="Server base URL, e.g. http://192.168.1.10:16482",
    )
    parser.add_argument("--token", default="", help="Bearer/query token")
    parser.add_argument(
        "--mode",
        required=True,
        choices=("health", "openai", "ws"),
        help="Test mode",
    )
    parser.add_argument("--file", default=None, help="Audio file for openai/ws modes")
    parser.add_argument(
        "--timeout",
        type=float,
        default=30.0,
        help="Network/operation timeout in seconds",
    )
    args = parser.parse_args()

    try:
        if args.mode == "health":
            return run_health(args)
        if args.mode == "openai":
            return run_openai(args)
        if args.mode == "ws":
            return run_ws(args)
        raise RuntimeError(f"Unsupported mode: {args.mode}")
    except KeyboardInterrupt:
        print("\n[aborted]", file=sys.stderr)
        return 130
    except Exception as exc:
        print(f"[FAIL] {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
