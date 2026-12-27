import pytest

from obd_engine.protocol.decoder import (
    ElmErrorCode,
    decode_mode03_frame,
    decode_pid_frame,
    encode_mode03_frame,
    encode_pid_frame,
)
from obd_engine.protocol.pids import PID_SPECS


@pytest.mark.parametrize(
    ("raw", "pid", "expected"),
    [
        ("41 0C 1A F8", "010C", 1726.0),
        ("SEARCHING...\r410582\r>", "0105", 90.0),
        ("010D\r7E8 03 41 0D 50\r>", "010D", 80.0),
        ("41 11 80", "0111", 128 * 100.0 / 255.0),
        ("41 10 04 B0", "0110", 12.0),
        ("41 0F 46", "010F", 30.0),
        ("41 06 90", "0106", 12.5),
        ("41 07 70", "0107", -12.5),
        ("41 42 37 14", "0142", 14.1),
    ],
)
def test_decode_valid_mode01(raw: str, pid: str, expected: float) -> None:
    res = decode_pid_frame(raw, pid)
    assert res.ok
    assert res.error is None
    assert res.value == pytest.approx(expected, abs=1e-4)


@pytest.mark.parametrize(
    ("raw", "pid", "expected_err"),
    [
        ("", "010C", ElmErrorCode.EMPTY_FRAME),
        ("   \r\n> ", "010C", ElmErrorCode.EMPTY_FRAME),
        ("NO DATA", "0110", ElmErrorCode.NO_DATA),
        ("UNABLE TO CONNECT", "0142", ElmErrorCode.UNABLE_TO_CONNECT),
        ("CAN ERROR", "010C", ElmErrorCode.CAN_ERROR),
        ("BUS INIT: ...ERROR", "010D", ElmErrorCode.BUS_ERROR),
        ("?", "010C", ElmErrorCode.UNKNOWN_COMMAND),
        ("7F 01 12", "0142", ElmErrorCode.NRC_ERROR),
        ("41 0C 1A", "010C", ElmErrorCode.TRUNCATED_FRAME),
        ("41 0D 50", "010C", ElmErrorCode.PID_MISMATCH),
        ("42 0C 1A F8", "010C", ElmErrorCode.MODE_MISMATCH),
        ("41 0C ZZ", "010C", ElmErrorCode.INVALID_HEX),
        ("41 99 00", "0199", ElmErrorCode.UNKNOWN_PID),
    ],
)
def test_decode_pid_errors(raw: str, pid: str, expected_err: ElmErrorCode) -> None:
    res = decode_pid_frame(raw, pid)
    assert not res.ok
    assert res.value is None
    assert res.error == expected_err


@pytest.mark.parametrize(
    ("pid", "value", "max_err"),
    [
        ("0105", 92.4, 0.5),
        ("0106", 14.3, 0.4),
        ("0107", -8.6, 0.4),
        ("010C", 2450.3, 0.125),
        ("010D", 88.4, 0.5),
        ("010F", 34.2, 0.5),
        ("0110", 19.84, 0.006),
        ("0111", 31.7, 0.2),
        ("0142", 13.842, 0.001),
    ],
)
def test_pid_roundtrip_quantization(pid: str, value: float, max_err: float) -> None:
    frame = encode_pid_frame(pid, value, spaced=False)
    decoded = decode_pid_frame(frame, pid)
    assert decoded.ok
    assert decoded.value is not None
    assert abs(decoded.value - value) <= max_err
    assert PID_SPECS[pid].min_val <= decoded.value <= PID_SPECS[pid].max_val


def test_mode03_single_and_multiframe() -> None:
    single = decode_mode03_frame("43 02 01 71 03 00")
    assert single.ok
    assert [d.code for d in single.dtcs] == ["P0171", "P0300"]

    multi_raw = encode_mode03_frame(["P0171", "P0300", "P0128"], can_format=True, spaced=True)
    multi = decode_mode03_frame(multi_raw)
    assert multi.ok
    assert [d.code for d in multi.dtcs] == ["P0171", "P0300", "P0128"]

    legacy = decode_mode03_frame("43 01 71 03 00 00 00")
    assert legacy.ok
    assert [d.code for d in legacy.dtcs] == ["P0171", "P0300"]

    dedup = decode_mode03_frame("43 03 01 71 01 71 05 62")
    assert dedup.ok
    assert [d.code for d in dedup.dtcs] == ["P0171", "P0562"]

    clean = decode_mode03_frame("43 00")
    assert clean.ok
    assert clean.dtcs == ()