from __future__ import annotations

import statistics
import tempfile
import time
import tracemalloc
from pathlib import Path

from obd_engine.protocol.decoder import decode_mode03_frame, decode_pid_frame, encode_pid_frame
from obd_engine.protocol.pids import PID_SPECS
from obd_engine.simulator.drive_cycle import run_simulation
from obd_engine.simulator.faults import FaultProfile


def _percentile(sorted_vals: list[float], pct: float) -> float:
    idx = min(len(sorted_vals) - 1, int(round((pct / 100.0) * (len(sorted_vals) - 1))))
    return sorted_vals[idx]


def bench_pid_decoder(iterations: int = 50_000) -> None:
    samples = [
        ("410C1AF8", "010C"),
        ("SEARCHING...\r410582\r>", "0105"),
        ("010D\r7E8 03 41 0D 50\r>", "010D"),
        ("41 11 80", "0111"),
        ("41 10 04 B0", "0110"),
        ("41 06 90", "0106"),
        ("41 07 70", "0107"),
        ("41 42 37 14", "0142"),
        ("NO DATA", "0110"),
        ("UNABLE TO CONNECT", "0142"),
    ]
    n_samples = len(samples)
    latencies_us: list[float] = []

    tracemalloc.start()
    t0 = time.perf_counter_ns()
    for i in range(iterations):
        raw, pid = samples[i % n_samples]
        s0 = time.perf_counter_ns()
        decode_pid_frame(raw, pid)
        latencies_us.append((time.perf_counter_ns() - s0) / 1_000.0)
    elapsed_s = (time.perf_counter_ns() - t0) / 1e9
    _, peak_bytes = tracemalloc.get_traced_memory()
    tracemalloc.stop()

    latencies_us.sort()
    print(
        f"PID decoder ({iterations:,} frames): "
        f"{iterations / elapsed_s:,.0f} frames/s | "
        f"mean={statistics.fmean(latencies_us):.2f}us | "
        f"p50={_percentile(latencies_us, 50):.2f}us | "
        f"p95={_percentile(latencies_us, 95):.2f}us | "
        f"p99={_percentile(latencies_us, 99):.2f}us | "
        f"peak_mem={peak_bytes / 1024:.1f} KiB"
    )


def bench_mode03_decoder(iterations: int = 20_000) -> None:
    frames = [
        "43 02 01 71 03 00",
        "008\r0: 43 03 01 71 03 00\r1: 01 28 00 00 00 00 00\r>",
        "NO DATA",
    ]
    n_frames = len(frames)
    t0 = time.perf_counter_ns()
    for i in range(iterations):
        decode_mode03_frame(frames[i % n_frames])
    elapsed_s = (time.perf_counter_ns() - t0) / 1e9
    print(f"Mode 03 decoder ({iterations:,} frames): {iterations / elapsed_s:,.0f} frames/s")


def bench_quantization_error() -> None:
    test_values = {
        "0105": [28.3, 63.7, 91.4],
        "0106": [-12.3, 0.4, 15.6],
        "0107": [-9.1, 0.4, 12.2],
        "010C": [782.3, 1850.6, 3421.9],
        "010D": [0.0, 54.4, 96.6],
        "010F": [29.2, 41.8, 55.3],
        "0110": [2.813, 14.276, 38.449],
        "0111": [11.8, 25.3, 64.9],
        "0142": [11.642, 13.871, 14.219],
    }
    print("Round-trip max quantization error:")
    for pid, values in test_values.items():
        errs = []
        for v in values:
            res = decode_pid_frame(encode_pid_frame(pid, v), pid)
            if res.value is not None:
                errs.append(abs(res.value - v))
        print(f"  {pid} ({PID_SPECS[pid].name}, {PID_SPECS[pid].unit}): max_err={max(errs):.4f}")


def bench_simulator(duration_s: float = 3600.0, poll_rate_hz: float = 3.0) -> None:
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "bench.csv"
        t0 = time.perf_counter_ns()
        stats = run_simulation(out, profile=FaultProfile.COMBINED, duration_s=duration_s, poll_rate_hz=poll_rate_hz)
        elapsed_s = (time.perf_counter_ns() - t0) / 1e9
        size_mb = out.stat().st_size / (1024 * 1024)
        print(
            f"Simulator ({duration_s:.0f}s @ {poll_rate_hz:.1f}Hz -> {stats['rows']:,} rows): "
            f"{elapsed_s:.3f}s wall | {duration_s / elapsed_s:,.0f}x realtime | "
            f"{stats['rows'] / elapsed_s:,.0f} rows/s | {size_mb:.2f} MiB CSV"
        )


if __name__ == "__main__":
    bench_pid_decoder()
    bench_mode03_decoder()
    bench_quantization_error()
    bench_simulator()