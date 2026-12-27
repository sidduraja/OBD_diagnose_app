from __future__ import annotations

import numpy as np
import pandas as pd

TELEMETRY_COLS: tuple[str, ...] = (
    "rpm",
    "speed_kmh",
    "coolant_c",
    "throttle_pct",
    "maf_gps",
    "intake_air_c",
    "stft_pct",
    "ltft_pct",
    "voltage_v",
)

MODEL_FEATURE_COLS: tuple[str, ...] = (
    "rpm_mean",
    "rpm_std",
    "speed_mean",
    "coolant_mean",
    "coolant_slope_cps",
    "coolant_rise_from_start",
    "throttle_mean",
    "maf_mean",
    "iat_mean",
    "stft_mean",
    "ltft_mean",
    "total_fuel_trim",
    "total_fuel_trim_mean",
    "total_fuel_trim_std",
    "voltage_mean",
    "voltage_std",
    "voltage_slope_vps",
    "idle_rpm_std",
)


def _rolling_slope(values: np.ndarray, times: np.ndarray, window: int) -> np.ndarray:
    out = np.zeros(len(values), dtype=np.float64)
    if len(values) < 2:
        return out
    for idx in range(len(values)):
        start = max(0, idx - window + 1)
        if idx - start < 2:
            continue
        t_win = times[start : idx + 1]
        y_win = values[start : idx + 1]
        t_centered = t_win - t_win.mean()
        denom = float(np.dot(t_centered, t_centered))
        if denom > 1e-9:
            out[idx] = float(np.dot(t_centered, y_win - y_win.mean()) / denom)
    return out


def build_features(df: pd.DataFrame, window_rows: int = 30) -> pd.DataFrame:
    if df.empty:
        return pd.DataFrame()

    frame = df.sort_values("timestamp_s").reset_index(drop=True).copy()
    for col in TELEMETRY_COLS:
        frame[col] = pd.to_numeric(frame[col], errors="coerce").ffill().bfill().fillna(0.0)

    times = pd.to_numeric(frame["timestamp_s"], errors="coerce").to_numpy(dtype=np.float64)
    min_p = max(3, window_rows // 3)

    frame["total_fuel_trim"] = frame["stft_pct"] + frame["ltft_pct"]
    frame["is_idle"] = (frame["speed_kmh"] < 2.0).astype(np.float64)

    frame["rpm_mean"] = frame["rpm"].rolling(window_rows, min_periods=min_p).mean()
    frame["rpm_std"] = frame["rpm"].rolling(window_rows, min_periods=min_p).std(ddof=0).fillna(0.0)
    frame["speed_mean"] = frame["speed_kmh"].rolling(window_rows, min_periods=min_p).mean()
    frame["coolant_mean"] = frame["coolant_c"].rolling(window_rows, min_periods=min_p).mean()
    frame["throttle_mean"] = frame["throttle_pct"].rolling(window_rows, min_periods=min_p).mean()
    frame["maf_mean"] = frame["maf_gps"].rolling(window_rows, min_periods=min_p).mean()
    frame["iat_mean"] = frame["intake_air_c"].rolling(window_rows, min_periods=min_p).mean()
    frame["stft_mean"] = frame["stft_pct"].rolling(window_rows, min_periods=min_p).mean()
    frame["ltft_mean"] = frame["ltft_pct"].rolling(window_rows, min_periods=min_p).mean()
    frame["total_fuel_trim_mean"] = frame["total_fuel_trim"].rolling(window_rows, min_periods=min_p).mean()
    frame["total_fuel_trim_std"] = frame["total_fuel_trim"].rolling(window_rows, min_periods=min_p).std(ddof=0).fillna(0.0)
    frame["voltage_mean"] = frame["voltage_v"].rolling(window_rows, min_periods=min_p).mean()
    frame["voltage_std"] = frame["voltage_v"].rolling(window_rows, min_periods=min_p).std(ddof=0).fillna(0.0)

    coolant_start = float(frame["coolant_c"].iloc[0])
    frame["coolant_rise_from_start"] = frame["coolant_c"] - coolant_start
    frame["coolant_slope_cps"] = _rolling_slope(frame["coolant_c"].to_numpy(dtype=np.float64), times, window_rows)
    frame["voltage_slope_vps"] = _rolling_slope(frame["voltage_v"].to_numpy(dtype=np.float64), times, window_rows)

    idle_rpm = frame["rpm"].where(frame["speed_kmh"] < 2.0, np.nan)
    frame["idle_rpm_std"] = idle_rpm.rolling(window_rows, min_periods=3).std(ddof=0).fillna(0.0)

    result = frame.dropna(subset=list(MODEL_FEATURE_COLS)).reset_index(drop=True)
    return result