from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass


def _clamp(value: float, low: float, high: float) -> float:
    return max(low, min(high, value))


def _u16(value: float) -> tuple[int, int]:
    raw = int(_clamp(round(value), 0, 65535))
    return (raw >> 8) & 0xFF, raw & 0xFF


def _u8(value: float) -> tuple[int]:
    return (int(_clamp(round(value), 0, 255)),)


@dataclass(frozen=True, slots=True)
class PidSpec:
    pid: str
    name: str
    mode: int
    pid_byte: int
    data_len: int
    unit: str
    min_val: float
    max_val: float
    decode_fn: Callable[[bytes], float]
    encode_fn: Callable[[float], tuple[int, ...]]


PID_SPECS: dict[str, PidSpec] = {
    "0105": PidSpec(
        pid="0105",
        name="coolant_c",
        mode=0x01,
        pid_byte=0x05,
        data_len=1,
        unit="C",
        min_val=-40.0,
        max_val=215.0,
        decode_fn=lambda b: float(b[0] - 40),
        encode_fn=lambda v: _u8(_clamp(v, -40.0, 215.0) + 40.0),
    ),
    "0106": PidSpec(
        pid="0106",
        name="stft_pct",
        mode=0x01,
        pid_byte=0x06,
        data_len=1,
        unit="%",
        min_val=-100.0,
        max_val=99.21875,
        decode_fn=lambda b: (b[0] - 128) * 100.0 / 128.0,
        encode_fn=lambda v: _u8(_clamp(v, -100.0, 99.21875) * 128.0 / 100.0 + 128.0),
    ),
    "0107": PidSpec(
        pid="0107",
        name="ltft_pct",
        mode=0x01,
        pid_byte=0x07,
        data_len=1,
        unit="%",
        min_val=-100.0,
        max_val=99.21875,
        decode_fn=lambda b: (b[0] - 128) * 100.0 / 128.0,
        encode_fn=lambda v: _u8(_clamp(v, -100.0, 99.21875) * 128.0 / 100.0 + 128.0),
    ),
    "010C": PidSpec(
        pid="010C",
        name="rpm",
        mode=0x01,
        pid_byte=0x0C,
        data_len=2,
        unit="rpm",
        min_val=0.0,
        max_val=16383.75,
        decode_fn=lambda b: (256 * b[0] + b[1]) / 4.0,
        encode_fn=lambda v: _u16(_clamp(v, 0.0, 16383.75) * 4.0),
    ),
    "010D": PidSpec(
        pid="010D",
        name="speed_kmh",
        mode=0x01,
        pid_byte=0x0D,
        data_len=1,
        unit="km/h",
        min_val=0.0,
        max_val=255.0,
        decode_fn=lambda b: float(b[0]),
        encode_fn=lambda v: _u8(_clamp(v, 0.0, 255.0)),
    ),
    "010F": PidSpec(
        pid="010F",
        name="intake_air_c",
        mode=0x01,
        pid_byte=0x0F,
        data_len=1,
        unit="C",
        min_val=-40.0,
        max_val=215.0,
        decode_fn=lambda b: float(b[0] - 40),
        encode_fn=lambda v: _u8(_clamp(v, -40.0, 215.0) + 40.0),
    ),
    "0110": PidSpec(
        pid="0110",
        name="maf_gps",
        mode=0x01,
        pid_byte=0x10,
        data_len=2,
        unit="g/s",
        min_val=0.0,
        max_val=655.35,
        decode_fn=lambda b: (256 * b[0] + b[1]) / 100.0,
        encode_fn=lambda v: _u16(_clamp(v, 0.0, 655.35) * 100.0),
    ),
    "0111": PidSpec(
        pid="0111",
        name="throttle_pct",
        mode=0x01,
        pid_byte=0x11,
        data_len=1,
        unit="%",
        min_val=0.0,
        max_val=100.0,
        decode_fn=lambda b: b[0] * 100.0 / 255.0,
        encode_fn=lambda v: _u8(_clamp(v, 0.0, 100.0) * 255.0 / 100.0),
    ),
    "0142": PidSpec(
        pid="0142",
        name="voltage_v",
        mode=0x01,
        pid_byte=0x42,
        data_len=2,
        unit="V",
        min_val=0.0,
        max_val=65.535,
        decode_fn=lambda b: (256 * b[0] + b[1]) / 1000.0,
        encode_fn=lambda v: _u16(_clamp(v, 0.0, 65.535) * 1000.0),
    ),
}

PID_BY_NAME: dict[str, PidSpec] = {spec.name: spec for spec in PID_SPECS.values()}
CORE_PID_ORDER: tuple[str, ...] = tuple(PID_SPECS.keys())