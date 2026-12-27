from __future__ import annotations

import argparse
import csv
import math
from pathlib import Path

import numpy as np

from obd_engine.protocol.decoder import decode_mode03_frame, decode_pid_frame, encode_mode03_frame, encode_pid_frame
from obd_engine.protocol.pids import PID_SPECS
from obd_engine.simulator.faults import FaultProfile, build_fault_config
from obd_engine.simulator.physics import VehicleSimulator

POLL_SCHEDULE: tuple[str, ...] = (
    "010C",
    "010D",
    "0111",
    "0106",
    "0110",
    "010C",
    "010D",
    "0105",
    "0107",
    "0142",
    "010F",
    "010C",
)

CSV_COLUMNS: tuple[str, ...] = (
    "timestamp_s",
    "phase",
    "polled_pid",
    "raw_hex",
    "decode_ok",
    "error_code",
    "polled_value",
    "rpm",
    "speed_kmh",
    "coolant_c",
    "throttle_pct",
    "maf_gps",
    "intake_air_c",
    "stft_pct",
    "ltft_pct",
    "voltage_v",
    "dtc_hex",
    "active_dtcs",
    "fault_label",
    "fault_type",
    "mode",
)


def _fmt(val: float) -> str | float:
    return "" if math.isnan(val) else round(val, 3)


def _pick_disconnect_windows(duration_s: float, count: int, rng: np.random.Generator) -> list[tuple[float, int]]:
    if count <= 0:
        return []
    starts = np.linspace(duration_s * 0.25, duration_s * 0.85, count)
    windows: list[tuple[float, int]] = []
    for base in starts:
        jitter = float(rng.uniform(-12.0, 12.0))
        burst_len = int(rng.integers(2, 4))
        windows.append((max(15.0, min(duration_s - 10.0, float(base) + jitter)), burst_len))
    return windows


def run_simulation(
    out_path: Path,
    profile: FaultProfile = FaultProfile.COMBINED,
    duration_s: float = 600.0,
    poll_rate_hz: float = 3.0,
    seed: int = 42,
    drop_rate: float = 0.02,
    disconnect_events: int = 1,
    fault_start_s: float | None = None,
) -> dict[str, int | float | str]:
    rng = np.random.default_rng(seed)
    fault_cfg = build_fault_config(profile, fault_start_s)
    sim = VehicleSimulator(duration_s=duration_s, fault_cfg=fault_cfg, rng=rng)
    mean_dt = 1.0 / max(1.0, min(6.0, poll_rate_hz))
    disconnects = _pick_disconnect_windows(duration_s, disconnect_events, rng)
    next_disconnect_idx = 0
    disconnect_remaining = 0

    decoded_cache: dict[str, float] = {spec.name: float("nan") for spec in PID_SPECS.values()}
    next_dtc_poll_s = 0.0
    last_dtc_hex = ""
    last_dtc_codes = ""

    out_path.parent.mkdir(parents=True, exist_ok=True)
    t_s = 0.0
    step_idx = 0
    ok_frames = 0
    err_frames = 0

    with out_path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=CSV_COLUMNS)
        writer.writeheader()

        while t_s <= duration_s:
            dt_s = float(np.clip(rng.normal(mean_dt, mean_dt * 0.14), mean_dt * 0.65, mean_dt * 1.45))
            state, fault = sim.step(t_s, dt_s)
            pid = POLL_SCHEDULE[step_idx % len(POLL_SCHEDULE)]
            spec = PID_SPECS[pid]

            if disconnect_remaining == 0 and next_disconnect_idx < len(disconnects):
                if t_s >= disconnects[next_disconnect_idx][0]:
                    disconnect_remaining = disconnects[next_disconnect_idx][1]
                    next_disconnect_idx += 1

            if disconnect_remaining > 0:
                raw_hex = "UNABLE TO CONNECT"
                disconnect_remaining -= 1
            elif float(rng.random()) < drop_rate:
                raw_hex = "NO DATA"
            else:
                true_val = float(getattr(state, spec.name))
                raw_hex = encode_pid_frame(pid, true_val, spaced=False)

            result = decode_pid_frame(raw_hex, pid)
            if result.ok and result.value is not None:
                decoded_cache[spec.name] = result.value
                polled_val = result.value
                ok_frames += 1
                err_code = ""
            else:
                polled_val = float("nan")
                err_frames += 1
                err_code = result.error.value if result.error is not None else "UNKNOWN"

            if t_s >= next_dtc_poll_s:
                codes = sim.active_dtcs(t_s)
                last_dtc_hex = encode_mode03_frame(codes, can_format=True, spaced=True)
                dtc_res = decode_mode03_frame(last_dtc_hex)
                if dtc_res.ok:
                    last_dtc_codes = "|".join(item.code for item in dtc_res.dtcs)
                next_dtc_poll_s = t_s + 30.0

            writer.writerow(
                {
                    "timestamp_s": round(t_s, 3),
                    "phase": state.phase.value,
                    "polled_pid": pid,
                    "raw_hex": raw_hex.replace("\r", " / "),
                    "decode_ok": int(result.ok),
                    "error_code": err_code,
                    "polled_value": _fmt(polled_val),
                    "rpm": _fmt(decoded_cache["rpm"]),
                    "speed_kmh": _fmt(decoded_cache["speed_kmh"]),
                    "coolant_c": _fmt(decoded_cache["coolant_c"]),
                    "throttle_pct": _fmt(decoded_cache["throttle_pct"]),
                    "maf_gps": _fmt(decoded_cache["maf_gps"]),
                    "intake_air_c": _fmt(decoded_cache["intake_air_c"]),
                    "stft_pct": _fmt(decoded_cache["stft_pct"]),
                    "ltft_pct": _fmt(decoded_cache["ltft_pct"]),
                    "voltage_v": _fmt(decoded_cache["voltage_v"]),
                    "dtc_hex": last_dtc_hex.replace("\r", " / "),
                    "active_dtcs": last_dtc_codes,
                    "fault_label": fault.fault_label,
                    "fault_type": fault.fault_type,
                    "mode": "simulator",
                }
            )

            t_s += dt_s
            step_idx += 1

    return {
        "output": str(out_path),
        "profile": profile.value,
        "rows": step_idx,
        "ok_frames": ok_frames,
        "error_frames": err_frames,
        "avg_poll_hz": round(step_idx / max(t_s, 1e-6), 2),
    }


def main() -> None:
    parser = argparse.ArgumentParser(prog="drive-cycle-sim")
    parser.add_argument("--fault", type=FaultProfile, default=FaultProfile.COMBINED, choices=list(FaultProfile))
    parser.add_argument("--duration", type=float, default=600.0)
    parser.add_argument("--poll-rate", type=float, default=3.0)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--drop-rate", type=float, default=0.02)
    parser.add_argument("--disconnects", type=int, default=1)
    parser.add_argument("--fault-start", type=float, default=None)
    parser.add_argument("--out", type=Path, default=Path("data/raw/combined.csv"))
    args = parser.parse_args()

    stats = run_simulation(
        out_path=args.out,
        profile=args.fault,
        duration_s=args.duration,
        poll_rate_hz=args.poll_rate,
        seed=args.seed,
        drop_rate=args.drop_rate,
        disconnect_events=args.disconnects,
        fault_start_s=args.fault_start,
    )
    print(stats)


if __name__ == "__main__":
    main()