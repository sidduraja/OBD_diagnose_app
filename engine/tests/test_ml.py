from pathlib import Path

from obd_engine.cli import run_diagnostics
from obd_engine.simulator.drive_cycle import run_simulation
from obd_engine.simulator.faults import FaultProfile


def test_ml_pipeline_detects_combined_faults(tmp_path: Path) -> None:
    healthy_csv = tmp_path / "healthy.csv"
    combined_csv = tmp_path / "combined.csv"
    report_json = tmp_path / "combined_report.json"

    run_simulation(healthy_csv, profile=FaultProfile.HEALTHY, duration_s=600.0, seed=10)
    run_simulation(combined_csv, profile=FaultProfile.COMBINED, duration_s=600.0, seed=42)

    report = run_diagnostics(healthy_csv, combined_csv, report_json, window_rows=30, contamination=0.03)
    assert report_json.exists()
    assert report["overall_status"] == "CRITICAL"

    rule_ids = {item["rule_id"] for item in report["rule_findings"]}
    assert {"LEAN_FUEL_TRIM", "COOLING_WARMUP_LAG", "VOLTAGE_SAG"}.issubset(rule_ids)

    dtc_codes = {item["code"] for item in report["active_dtcs"]}
    assert {"P0171", "P0128", "P0562"}.issubset(dtc_codes)

    hybrid = report["evaluation"]["hybrid_union"]
    assert hybrid is not None
    assert hybrid["recall"] >= 0.75
    assert hybrid["f1"] >= 0.80


def test_ml_pipeline_low_false_positives_on_healthy(tmp_path: Path) -> None:
    train_csv = tmp_path / "train_healthy.csv"
    test_csv = tmp_path / "test_healthy.csv"
    report_json = tmp_path / "healthy_report.json"

    run_simulation(train_csv, profile=FaultProfile.HEALTHY, duration_s=600.0, seed=10)
    run_simulation(test_csv, profile=FaultProfile.HEALTHY, duration_s=600.0, seed=99)

    report = run_diagnostics(train_csv, test_csv, report_json, window_rows=30, contamination=0.02)
    assert report["overall_status"] == "HEALTHY"
    assert report["rule_findings"] == []
    assert report["evaluation"]["hybrid_union"]["false_positive_rate"] <= 0.08