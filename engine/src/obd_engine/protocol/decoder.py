from __future__ import annotations

import re
from dataclasses import dataclass
from enum import StrEnum

from obd_engine.protocol.dtc import DtcInfo, decode_dtc_pair, encode_dtc, lookup_dtc
from obd_engine.protocol.pids import PID_SPECS


class ElmErrorCode(StrEnum):
    EMPTY_FRAME = "EMPTY_FRAME"
    NO_DATA = "NO_DATA"
    UNABLE_TO_CONNECT = "UNABLE_TO_CONNECT"
    BUS_ERROR = "BUS_ERROR"
    CAN_ERROR = "CAN_ERROR"
    DATA_ERROR = "DATA_ERROR"
    FB_ERROR = "FB_ERROR"
    BUFFER_FULL = "BUFFER_FULL"
    STOPPED = "STOPPED"
    UNKNOWN_COMMAND = "UNKNOWN_COMMAND"
    LV_RESET = "LV_RESET"
    NRC_ERROR = "NRC_ERROR"
    INVALID_HEX = "INVALID_HEX"
    UNKNOWN_PID = "UNKNOWN_PID"
    PID_MISMATCH = "PID_MISMATCH"
    MODE_MISMATCH = "MODE_MISMATCH"
    TRUNCATED_FRAME = "TRUNCATED_FRAME"


_ERROR_PATTERNS: tuple[tuple[str, ElmErrorCode], ...] = (
    ("UNABLE TO CONNECT", ElmErrorCode.UNABLE_TO_CONNECT),
    ("NO DATA", ElmErrorCode.NO_DATA),
    ("CAN ERROR", ElmErrorCode.CAN_ERROR),
    ("BUS INIT", ElmErrorCode.BUS_ERROR),
    ("BUS ERROR", ElmErrorCode.BUS_ERROR),
    ("FB ERROR", ElmErrorCode.FB_ERROR),
    ("DATA ERROR", ElmErrorCode.DATA_ERROR),
    ("BUFFER FULL", ElmErrorCode.BUFFER_FULL),
    ("STOPPED", ElmErrorCode.STOPPED),
    ("LV RESET", ElmErrorCode.LV_RESET),
)

_HEX_RE = re.compile(r"^[0-9A-F]+$")
_ISOTP_LEN_RE = re.compile(r"^[0-9A-F]{3}$")
_ISOTP_SEQ_RE = re.compile(r"^[0-9A-F]+:\s*(.+)$")
_CAN_HDR_RE = re.compile(r"^7E[8-9A-F]$")
_CAN_SF_LEN_RE = re.compile(r"^0[1-7]$")


@dataclass(frozen=True, slots=True)
class PidDecodeResult:
    pid: str
    ok: bool
    value: float | None
    unit: str
    error: ElmErrorCode | None
    detail: str
    raw: str


@dataclass(frozen=True, slots=True)
class DtcDecodeResult:
    ok: bool
    dtcs: tuple[DtcInfo, ...]
    error: ElmErrorCode | None
    detail: str
    raw: str


def _clean_lines(raw: str) -> list[str]:
    normalized = raw.replace("\r", "\n").replace(">", "\n").upper()
    lines: list[str] = []
    for part in normalized.split("\n"):
        cleaned = " ".join(part.strip().split())
        if not cleaned or cleaned.startswith("SEARCHING"):
            continue
        lines.append(cleaned)
    return lines


def _detect_error(lines: list[str]) -> tuple[ElmErrorCode, str] | None:
    for line in lines:
        for token, code in _ERROR_PATTERNS:
            if token in line:
                return code, line
        if line == "?":
            return ElmErrorCode.UNKNOWN_COMMAND, line
    return None


def _strip_can_header(line: str) -> str:
    tokens = line.split()
    if len(tokens) >= 4 and _CAN_HDR_RE.match(tokens[0]) and _CAN_SF_LEN_RE.match(tokens[1]):
        return " ".join(tokens[2:])
    return line


def _parse_hex_bytes(line: str) -> bytes | None:
    compact = _strip_can_header(line).replace(" ", "")
    if not compact or len(compact) % 2 != 0 or not _HEX_RE.match(compact):
        return None
    return bytes.fromhex(compact)


def _select_response_bytes(lines: list[str], mode_resp: int) -> bytes | None:
    prefix = f"{mode_resp:02X}"
    candidates = [_strip_can_header(line) for line in lines]
    for candidate in candidates:
        compact = candidate.replace(" ", "")
        if compact.startswith(prefix):
            return _parse_hex_bytes(candidate)
    for candidate in candidates:
        if candidate.replace(" ", "").startswith("7F"):
            return _parse_hex_bytes(candidate)
    return _parse_hex_bytes(candidates[0])


def decode_pid_frame(raw: str, expected_pid: str) -> PidDecodeResult:
    pid_key = expected_pid.strip().upper().replace(" ", "")
    spec = PID_SPECS.get(pid_key)
    if spec is None:
        return PidDecodeResult(pid_key, False, None, "", ElmErrorCode.UNKNOWN_PID, f"Unsupported PID {pid_key}", raw)

    lines = _clean_lines(raw)
    if not lines:
        return PidDecodeResult(pid_key, False, None, spec.unit, ElmErrorCode.EMPTY_FRAME, "Empty response", raw)

    detected = _detect_error(lines)
    if detected is not None:
        code, detail = detected
        return PidDecodeResult(pid_key, False, None, spec.unit, code, detail, raw)

    data = _select_response_bytes(lines, spec.mode + 0x40)
    if data is None:
        return PidDecodeResult(pid_key, False, None, spec.unit, ElmErrorCode.INVALID_HEX, lines[0], raw)

    if data[0] == 0x7F:
        nrc = f"NRC 0x{data[2]:02X}" if len(data) >= 3 else "NRC unknown"
        return PidDecodeResult(pid_key, False, None, spec.unit, ElmErrorCode.NRC_ERROR, nrc, raw)

    if data[0] != spec.mode + 0x40:
        return PidDecodeResult(
            pid_key,
            False,
            None,
            spec.unit,
            ElmErrorCode.MODE_MISMATCH,
            f"Expected 0x{spec.mode + 0x40:02X}, got 0x{data[0]:02X}",
            raw,
        )

    if len(data) < 2:
        return PidDecodeResult(pid_key, False, None, spec.unit, ElmErrorCode.TRUNCATED_FRAME, "Missing PID byte", raw)

    if data[1] != spec.pid_byte:
        return PidDecodeResult(
            pid_key,
            False,
            None,
            spec.unit,
            ElmErrorCode.PID_MISMATCH,
            f"Expected PID 0x{spec.pid_byte:02X}, got 0x{data[1]:02X}",
            raw,
        )

    payload = data[2:]
    if len(payload) < spec.data_len:
        return PidDecodeResult(
            pid_key,
            False,
            None,
            spec.unit,
            ElmErrorCode.TRUNCATED_FRAME,
            f"Expected {spec.data_len} bytes, got {len(payload)}",
            raw,
        )

    value = spec.decode_fn(payload[: spec.data_len])
    return PidDecodeResult(pid_key, True, value, spec.unit, None, "", raw)


def _reassemble_mode03(lines: list[str]) -> tuple[bytes | None, bool, int | None]:
    seq_chunks: list[str] = []
    expected_len: int | None = None
    for line in lines:
        seq_match = _ISOTP_SEQ_RE.match(line)
        if seq_match:
            seq_chunks.append(seq_match.group(1).replace(" ", ""))
        elif expected_len is None and _ISOTP_LEN_RE.match(line):
            expected_len = int(line, 16)

    if seq_chunks:
        combined = "".join(seq_chunks)
        if not combined or len(combined) % 2 != 0 or not _HEX_RE.match(combined):
            return None, True, expected_len
        raw_bytes = bytes.fromhex(combined)
        if expected_len is not None and 0 < expected_len <= len(raw_bytes):
            raw_bytes = raw_bytes[:expected_len]
        return raw_bytes, True, expected_len

    return _select_response_bytes(lines, 0x43), False, None


def decode_mode03_frame(raw: str, has_count_byte: bool | None = None) -> DtcDecodeResult:
    lines = _clean_lines(raw)
    if not lines:
        return DtcDecodeResult(False, (), ElmErrorCode.EMPTY_FRAME, "Empty response", raw)

    detected = _detect_error(lines)
    if detected is not None:
        code, detail = detected
        return DtcDecodeResult(False, (), code, detail, raw)

    data, multi_frame, expected_len = _reassemble_mode03(lines)
    if data is None:
        return DtcDecodeResult(False, (), ElmErrorCode.INVALID_HEX, lines[0], raw)

    if data[0] == 0x7F:
        nrc = f"NRC 0x{data[2]:02X}" if len(data) >= 3 else "NRC unknown"
        return DtcDecodeResult(False, (), ElmErrorCode.NRC_ERROR, nrc, raw)

    if data[0] != 0x43:
        return DtcDecodeResult(
            False,
            (),
            ElmErrorCode.MODE_MISMATCH,
            f"Expected 0x43, got 0x{data[0]:02X}",
            raw,
        )

    tail = data[1:]
    if not tail:
        return DtcDecodeResult(True, (), None, "", raw)

    if has_count_byte is None:
        if len(tail) % 2 == 1:
            use_count = True
        elif expected_len is None and multi_frame and len(tail) >= 4:
            use_count = (
                tail[0] > 0
                and 1 + tail[0] * 2 <= len(tail)
                and all(b == 0 for b in tail[1 + tail[0] * 2 :])
            )
        else:
            use_count = False
    else:
        use_count = has_count_byte

    if use_count:
        dtc_count = tail[0]
        body = tail[1:]
        pair_limit = min(dtc_count, len(body) // 2)
    else:
        body = tail
        pair_limit = len(body) // 2

    decoded: list[DtcInfo] = []
    seen: set[str] = set()
    for idx in range(pair_limit):
        code = decode_dtc_pair(body[idx * 2], body[idx * 2 + 1])
        if code is not None and code not in seen:
            seen.add(code)
            decoded.append(lookup_dtc(code))

    return DtcDecodeResult(True, tuple(decoded), None, "", raw)


def encode_pid_frame(pid: str, value: float, spaced: bool = False) -> str:
    pid_key = pid.strip().upper().replace(" ", "")
    spec = PID_SPECS[pid_key]
    frame = (spec.mode + 0x40, spec.pid_byte, *spec.encode_fn(value))
    sep = " " if spaced else ""
    return sep.join(f"{b:02X}" for b in frame)


def encode_mode03_frame(codes: list[str], can_format: bool = True, spaced: bool = False) -> str:
    payload = [0x43]
    if can_format:
        payload.append(len(codes))
    for code in codes:
        b1, b2 = encode_dtc(code)
        payload.extend((b1, b2))
    if not can_format:
        while (len(payload) - 1) % 6 != 0:
            payload.extend((0, 0))
    sep = " " if spaced else ""
    if not can_format or len(payload) <= 7:
        return sep.join(f"{b:02X}" for b in payload)
    total_len = len(payload)
    lines = [f"{total_len:03X}"]
    first = payload[:6]
    lines.append(f"0: {sep.join(f'{b:02X}' for b in first)}")
    offset = 6
    seq = 1
    while offset < total_len:
        chunk = payload[offset : offset + 7]
        chunk.extend([0] * (7 - len(chunk)))
        lines.append(f"{seq:X}: {sep.join(f'{b:02X}' for b in chunk)}")
        offset += 7
        seq += 1
    return "\r".join(lines)