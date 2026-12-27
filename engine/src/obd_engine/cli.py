from __future__ import annotations

import argparse
from pathlib import Path

import pandas as pd

from obd_engine.ml.anomaly import AnomalyDetector, compute_metrics
from obd_engine.ml.features import build_features
from obd_engine.ml.report import build_diagnostic_report, write_report
from obd_engine.ml.rules import evaluate_rules


def run_diagnostics(
    train_csv: Path,
    target_csv: Path,
    out_json: Path,
    window_rows: int = 30,
    contamination: float = 0.03,
) -> dict[str, object]:
    train_raw = pd.read_csv(train_csv)
    target_raw = pd.read_csv(target_csv)

    train_feat = build_features(train_raw, window_rows=window_rows)
    target_feat = build_features(target_raw, window_rows=window_rows)

    detector = AnomalyDetector(contamination=contamination).fit(train_feat)
    ml_out = detector.score(target_feat)
    rule_out, findings = evaluate_rules(target_feat)

    scored = pd.concat([target_feat, ml_out, rule_out], axis=1)
    scored["hybrid_anomaly"] = ((scored["ml_anomaly"] == 1) | (scored["rule_any"] == 1)).astype(int)

    ml_metrics = None
    rule_metrics = None
    hybrid_metrics = None
    if "fault_label" in scored.columns:
        y_true = scored["fault_label"].to_numpy(dtype=int)
        ml_metrics = compute_metrics(y_true, scored["ml_anomaly"].to_numpy(dtype=int), scored["anomaly_score"].to_numpy(dtype=float))
        rule_metrics = compute_metrics(y_true, scored["rule_any"].to_numpy(dtype=int))
        hybrid_metrics = compute_metrics(y_true, scored["hybrid_anomaly"].to_numpy(dtype=int), scored["anomaly_score"].to_numpy(dtype=float))

    report = build_diagnostic_report(
        source_csv=target_csv,
        train_csv=train_csv,
        raw_df=target_raw,
        scored_df=scored,
        findings=findings,
        ml_metrics=ml_metrics,
        rule_metrics=rule_metrics,
        hybrid_metrics=hybrid_metrics,
    )
    write_report(report, out_json)
    return report


def main() -> None:
    parser = argparse.ArgumentParser(prog="obd-diagnose")
    parser.add_argument("--train", type=Path, required=True)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=Path("data/reports/report.json"))
    parser.add_argument("--window", type=int, default=30)
    parser.add_argument("--contamination", type=float, default=0.03)
    args = parser.parse_args()

    report = run_diagnostics(
        train_csv=args.train,
        target_csv=args.input,
        out_json=args.out,
        window_rows=args.window,
        contamination=args.contamination,
    )
    print(f"status={report['overall_status']} | out={args.out}")
    ev = report["evaluation"]
    if isinstance(ev, dict) and ev.get("hybrid_union") is not None:
        print("ml_only:", ev["ml_only"])
        print("rules_only:", ev["rules_only"])
        print("hybrid_union:", ev["hybrid_union"])


if __name__ == "__main__":
    main()