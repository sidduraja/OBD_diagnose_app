from __future__ import annotations

import io
from dataclasses import asdict
from pathlib import Path
from typing import Any

import pandas as pd
from fastapi import FastAPI, File, HTTPException, UploadFile
from pydantic import BaseModel, Field

from obd_engine.ml.anomaly import AnomalyDetector
from obd_engine.ml.features import build_features
from obd_engine.ml.rules import RuleThresholds, evaluate_rules

MODEL_VERSION = "0.1.0"
ENGINE_ROOT = Path(__file__).resolve().parents[1]
BASELINE_TRAIN_CSV = ENGINE_ROOT / "data" / "raw" / "healthy_train.csv"
DEFAULT_THRESHOLDS = RuleThresholds()

app = FastAPI(title="OBD Telemetry Cloud ML API", version=MODEL_VERSION)

_cached_detector: AnomalyDetector | None = None
_detector_loaded = False


def _get_detector(window_rows: int = 12) -> AnomalyDetector | None:
    global _cached_detector, _detector_loaded
    if _detector_loaded:
        return _cached_detector
    _detector_loaded = True
    if not BASELINE_TRAIN_CSV.exists():
        return None
    train_raw = pd.read_csv(BASELINE_TRAIN_CSV)
    train_feat = build_features(train_raw, window_rows=window_rows)
    if len(train_feat) < 10:
        return None
    _cached_detector = AnomalyDetector(contamination=0.03).fit(train_feat)
    return _cached_detector


class TelemetryRow(BaseModel):
    timestamp_s: float = 0.0
    rpm: float = 0.0
    speed_kmh: float = 0.0
    coolant_c: float = 0.0
    throttle_pct: float = 0.0
    maf_gps: float = 0.0
    intake_air_c: float = 0.0
    stft_pct: float = 0.0
    ltft_pct: float = 0.0
    voltage_v: float = 0.0
    active_dtcs: str = ""
    mode: str = "unknown"


class AnalyzeBatchRequest(BaseModel):
    vehicle_label: str = ""
    window_rows: int = Field(default=12, ge=3, le=120)
    rows: list[TelemetryRow]


def _run_hybrid_analysis(raw_df: pd.DataFrame, window_rows: int = 12, vehicle_label: str = "") -> dict[str, Any]:
    if raw_df.empty:
        return {
            "model_version": MODEL_VERSION,
            "vehicle_health_score": 100,
            "anomaly_count": 0,
            "anomalies": [],
            "summary": {
                "vehicle_label": vehicle_label,
                "total_rows": 0,
                "windowed_samples": 0,
                "overall_status": "HEALTHY",
                "ml_model_active": False,
                "rule_findings": [],
            },
        }

    eff_window = min(window_rows, max(3, len(raw_df)))
    feat_df = build_features(raw_df, window_rows=eff_window)
    if feat_df.empty:
        padded = pd.concat([raw_df] * 4, ignore_index=True)
        if "timestamp_s" in padded.columns:
            padded["timestamp_s"] = [float(i) * 0.5 for i in range(len(padded))]
        feat_df = build_features(padded, window_rows=3)

    rule_out, findings = evaluate_rules(feat_df, thresholds=DEFAULT_THRESHOLDS)
    detector = _get_detector(window_rows=12)
    if detector is not None and not feat_df.empty:
        ml_out = detector.score(feat_df)
        ml_active = True
    else:
        ml_out = pd.DataFrame(
            {"ml_anomaly": [0] * len(feat_df), "anomaly_score": [0.0] * len(feat_df)},
            index=feat_df.index,
        )
        ml_active = False

    scored = pd.concat([feat_df, ml_out, rule_out], axis=1)
    scored["hybrid_anomaly"] = ((scored["ml_anomaly"] == 1) | (scored["rule_any"] == 1)).astype(int)

    anomalies_df = scored[scored["hybrid_anomaly"] == 1].sort_values("anomaly_score", ascending=False)
    anomalies: list[dict[str, Any]] = []
    for _, row in anomalies_df.head(25).iterrows():
        anomalies.append(
            {
                "timestamp_s": round(float(row["timestamp_s"]), 2),
                "anomaly_score": round(float(row["anomaly_score"]), 4),
                "ml_flagged": bool(int(row["ml_anomaly"]) == 1),
                "rule_flagged": bool(int(row["rule_any"]) == 1),
                "rpm": round(float(row["rpm_mean"]), 1),
                "coolant_c": round(float(row["coolant_mean"]), 2),
                "voltage_v": round(float(row["voltage_mean"]), 2),
                "total_fuel_trim_pct": round(float(row["total_fuel_trim_mean"]), 2),
            }
        )

    rule_penalty = 0
    for f in findings:
        if f.severity == "high":
            rule_penalty += 22
        elif f.severity == "medium":
            rule_penalty += 12
        else:
            rule_penalty += 6

    hybrid_ratio = float(scored["hybrid_anomaly"].mean()) if len(scored) else 0.0
    ml_penalty = int(round(min(30.0, hybrid_ratio * 40.0)))
    score = max(0, min(100, 100 - rule_penalty - ml_penalty))
    status = "CRITICAL" if any(f.severity == "high" for f in findings) else ("WARNING" if findings or hybrid_ratio >= 0.15 else "HEALTHY")

    return {
        "model_version": MODEL_VERSION,
        "vehicle_health_score": score,
        "anomaly_count": int(scored["hybrid_anomaly"].sum()),
        "anomalies": anomalies,
        "summary": {
            "vehicle_label": vehicle_label,
            "total_rows": int(len(raw_df)),
            "windowed_samples": int(len(scored)),
            "hybrid_anomaly_ratio": round(hybrid_ratio, 4),
            "overall_status": status,
            "ml_model_active": ml_active,
            "rule_findings": [asdict(item) for item in findings],
        },
    }


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok", "model_version": MODEL_VERSION}


@app.get("/thresholds")
def thresholds() -> dict[str, Any]:
    return {
        "model_version": MODEL_VERSION,
        "coolant_overheat_c": DEFAULT_THRESHOLDS.coolant_overheat_c,
        "coolant_min_warm_c": DEFAULT_THRESHOLDS.coolant_min_warm_c,
        "coolant_warmup_time_s": DEFAULT_THRESHOLDS.coolant_warmup_time_s,
        "voltage_min_v": DEFAULT_THRESHOLDS.voltage_sag_warn_v,
        "voltage_max_v": DEFAULT_THRESHOLDS.voltage_high_warn_v,
        "fuel_trim_max_pct": DEFAULT_THRESHOLDS.lean_trim_warn_pct,
        "fuel_trim_min_pct": DEFAULT_THRESHOLDS.rich_trim_warn_pct,
        "idle_rpm_std_warn": DEFAULT_THRESHOLDS.idle_rpm_std_warn,
    }


@app.post("/analyze-batch")
def analyze_batch(payload: AnalyzeBatchRequest) -> dict[str, Any]:
    if not payload.rows:
        raise HTTPException(status_code=400, detail="rows must not be empty")
    raw_df = pd.DataFrame([row.model_dump() for row in payload.rows])
    return _run_hybrid_analysis(raw_df, window_rows=payload.window_rows, vehicle_label=payload.vehicle_label)


@app.post("/analyze-csv")
async def analyze_csv(file: UploadFile = File(...)) -> dict[str, Any]:
    content = await file.read()
    if not content:
        raise HTTPException(status_code=400, detail="Uploaded CSV is empty")
    try:
        raw_df = pd.read_csv(io.BytesIO(content))
    except Exception as exc:
        raise HTTPException(status_code=400, detail=f"Invalid CSV file: {exc}") from exc
    return _run_hybrid_analysis(raw_df, window_rows=12, vehicle_label=file.filename or "")
