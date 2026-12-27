from __future__ import annotations

import pytest

fastapi = pytest.importorskip("fastapi")
pytest.importorskip("httpx")
from fastapi.testclient import TestClient

from api.server import app

client = TestClient(app)


def _healthy_rows(count: int = 20) -> list[dict[str, object]]:
    return [
        {
            "timestamp_s": i * 0.5,
            "rpm": 820.0 + (i % 3) * 4.0,
            "speed_kmh": 0.0,
            "coolant_c": 86.0,
            "throttle_pct": 12.0,
            "maf_gps": 2.4,
            "intake_air_c": 31.0,
            "stft_pct": 0.5,
            "ltft_pct": 0.4,
            "voltage_v": 14.05,
            "active_dtcs": "",
            "mode": "simulator",
        }
        for i in range(count)
    ]


def _faulty_rows(count: int = 20) -> list[dict[str, object]]:
    return [
        {
            "timestamp_s": i * 0.5,
            "rpm": 820.0 + (150.0 if i % 2 == 0 else -150.0),
            "speed_kmh": 0.0,
            "coolant_c": 114.0,
            "throttle_pct": 15.0,
            "maf_gps": 3.8,
            "intake_air_c": 42.0,
            "stft_pct": 16.0,
            "ltft_pct": 12.0,
            "voltage_v": 10.7,
            "active_dtcs": "P0171|P0562",
            "mode": "simulator",
        }
        for i in range(count)
    ]


def test_health_endpoint() -> None:
    res = client.get("/health")
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "ok"
    assert body["model_version"] == "0.1.0"


def test_thresholds_endpoint() -> None:
    res = client.get("/thresholds")
    assert res.status_code == 200
    body = res.json()
    assert "coolant_overheat_c" in body
    assert "voltage_min_v" in body
    assert "voltage_max_v" in body
    assert "fuel_trim_max_pct" in body
    assert "idle_rpm_std_warn" in body


def test_analyze_batch_healthy_vs_faulty() -> None:
    healthy_res = client.post("/analyze-batch", json={"vehicle_label": "Demo", "rows": _healthy_rows()})
    assert healthy_res.status_code == 200
    healthy_body = healthy_res.json()
    assert healthy_body["model_version"] == "0.1.0"
    assert healthy_body["vehicle_health_score"] >= 60

    faulty_res = client.post("/analyze-batch", json={"vehicle_label": "Demo", "rows": _faulty_rows()})
    assert faulty_res.status_code == 200
    faulty_body = faulty_res.json()
    assert faulty_body["anomaly_count"] > 0
    assert faulty_body["vehicle_health_score"] < healthy_body["vehicle_health_score"]
    rule_ids = {f["rule_id"] for f in faulty_body["summary"]["rule_findings"]}
    assert "COOLANT_OVERHEAT" in rule_ids
    assert "VOLTAGE_SAG" in rule_ids
    assert "LEAN_FUEL_TRIM" in rule_ids
