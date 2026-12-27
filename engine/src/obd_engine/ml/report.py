from __future__ import annotations

import json
from dataclasses import asdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd

from obd_engine.ml.anomaly import EvaluationMetrics
from obd_engine.ml.rules import RuleFinding
from obd_engine.protocol.dtc import lookup_dtc


def _collect_dtcs(df: pd.DataFrame) -> list[dict[str, str]]:
    if "active_dtcs" not in df.columns:
        return []
    codes = sorted({c.strip().upper() for raw in df["active_dtcs"].dropna() for c in str(raw).split("|") if c.strip()})
    out: list[dict[str, str]] = []
    for code in codes:
        info = lookup_dtc(code)
        out.append(
            {
                "code": info.code,
                "subsystem": info.subsystem,
                "severity": info.severity,
                "description": info.description,
            }
        )
    return out


def _health_status(findings: list[RuleFinding], dtcs: list[dict[str, str]], hybrid_ratio: float) -> str:
    if any(f.severity == "high" for f in findings) or any(d["severity"] == "high" for d in dtcs):
        return "CRITICAL"
    if findings or dtcs or hybrid_ratio >= 0.10:
        return "WARNING"
    return "HEALTHY"


def _top_anomaly_windows(scored_df: pd.DataFrame, top_k: int = 5) -> list[dict[str, Any]]:
    anoms = scored_df[scored_df["hybrid_anomaly"] == 1].sort_values("anomaly_score", ascending=False).head(top_k)
    windows: list[dict[str, Any]] = []
    for _, row in anoms.iterrows():
        windows.append(
            {
                "timestamp_s": round(float(row["timestamp_s"]), 2),
                "phase": str(row.get("phase", "")),
                "anomaly_score": round(float(row["anomaly_score"]), 4),
                "total_fuel_trim_pct": round(float(row["total_fuel_trim_mean"]), 2),
                "coolant_c": round(float(row["coolant_mean"]), 2),
                "voltage_v": round(float(row["voltage_mean"]), 2),
                "rpm": round(float(row["rpm_mean"]), 1),
            }
        )
    return windows


def build_diagnostic_report(
    source_csv: Path,
    train_csv: Path,
    raw_df: pd.DataFrame,
    scored_df: pd.DataFrame,
    findings: list[RuleFinding],
    ml_metrics: EvaluationMetrics | None,
    rule_metrics: EvaluationMetrics | None,
    hybrid_metrics: EvaluationMetrics | None,
) -> dict[str, Any]:
    total_rows = int(len(raw_df))
    ok_rows = int(pd.to_numeric(raw_df.get("decode_ok", 1), errors="coerce").fillna(0).sum()) if total_rows else 0
    error_counts: dict[str, int] = {}
    if "error_code" in raw_df.columns:
        error_counts = {
            str(k): int(v)
            for k, v in raw_df["error_code"].dropna().astype(str).value_counts().items()
            if str(k).strip()
        }

    hybrid_arr = scored_df["hybrid_anomaly"].to_numpy(dtype=int) if not scored_df.empty else np.zeros(0, dtype=int)
    hybrid_ratio = float(hybrid_arr.mean()) if len(hybrid_arr) else 0.0
    dtcs = _collect_dtcs(raw_df)

    report: dict[str, Any] = {
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "source_csv": str(source_csv),
        "baseline_train_csv": str(train_csv),
        "mode": str(raw_df["mode"].iloc[0]) if "mode" in raw_df.columns and not raw_df.empty else "unknown",
        "overall_status": _health_status(findings, dtcs, hybrid_ratio),
        "telemetry_summary": {
            "total_frames": total_rows,
            "decoded_ok_frames": ok_rows,
            "decode_ok_pct": round((ok_rows / total_rows) * 100.0, 2) if total_rows else 0.0,
            "bus_errors": error_counts,
            "duration_s": round(float(raw_df["timestamp_s"].max() - raw_df["timestamp_s"].min()), 2) if total_rows > 1 else 0.0,
            "windowed_samples": int(len(scored_df)),
            "hybrid_anomaly_ratio": round(hybrid_ratio, 4),
        },
        "active_dtcs": dtcs,
        "rule_findings": [asdict(item) for item in findings],
        "top_anomaly_windows": _top_anomaly_windows(scored_df) if not scored_df.empty else [],
        "evaluation": {
            "ml_only": asdict(ml_metrics) if ml_metrics is not None else None,
            "rules_only": asdict(rule_metrics) if rule_metrics is not None else None,
            "hybrid_union": asdict(hybrid_metrics) if hybrid_metrics is not None else None,
        },
    }
    return report


def write_report(report: dict[str, Any], out_path: Path) -> Path:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    return out_path