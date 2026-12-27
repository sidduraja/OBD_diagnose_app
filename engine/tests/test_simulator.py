from pathlib import Path

import pandas as pd

from obd_engine.simulator.drive_cycle import run_simulation
from obd_engine.simulator.faults import FaultProfile


def test_simulator_is_deterministic(tmp_path: Path) -> None:
    a = tmp_path / "run_a.csv"
    b = tmp_path / "run_b.csv"
    stats_a = run_simulation(a, profile=FaultProfile.COMBINED, duration_s=120.0, seed=123)
    stats_b = run_simulation(b, profile=FaultProfile.COMBINED, duration_s=120.0, seed=123)
    assert stats_a["rows"] == stats_b["rows"]
    assert a.read_bytes() == b.read_bytes()


def test_healthy_profile_has_no_faults_or_dtcs(tmp_path: Path) -> None:
    out = tmp_path / "healthy.csv"
    run_simulation(out, profile=FaultProfile.HEALTHY, duration_s=600.0, seed=42, drop_rate=0.0, disconnect_events=0)
    df = pd.read_csv(out)
    assert df["decode_ok"].min() == 1
    assert df["fault_label"].sum() == 0
    assert df["active_dtcs"].dropna().eq("").all()
    assert df["coolant_c"].max() >= 84.0
    assert df["voltage_v"].min() >= 13.5


def test_combined_fault_profile_triggers_all_expected_dtcs(tmp_path: Path) -> None:
    out = tmp_path / "combined.csv"
    run_simulation(out, profile=FaultProfile.COMBINED, duration_s=600.0, seed=42, drop_rate=0.02, disconnect_events=2)
    df = pd.read_csv(out)
    dtcs = {c for s in df["active_dtcs"].dropna() for c in str(s).split("|") if c}
    assert {"P0171", "P0128", "P0562"}.issubset(dtcs)
    assert "NO DATA" in set(df["raw_hex"])
    assert "UNABLE TO CONNECT" in set(df["raw_hex"])