from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum


class FaultProfile(StrEnum):
    HEALTHY = "healthy"
    LEAN_DRIFT = "lean_drift"
    COOLING_LAG = "cooling_lag"
    VOLTAGE_SAG = "voltage_sag"
    COMBINED = "combined"


@dataclass(frozen=True, slots=True)
class FaultConfig:
    profile: FaultProfile = FaultProfile.HEALTHY
    lean_start_s: float = 180.0
    lean_ramp_s: float = 60.0
    lean_stft_bias_pct: float = 11.0
    lean_ltft_bias_pct: float = 12.0
    cooling_start_s: float = 0.0
    cooling_gain_scale: float = 0.30
    cooling_target_c: float = 63.0
    voltage_start_s: float = 180.0
    voltage_ramp_s: float = 40.0
    voltage_drop_v: float = 2.45


@dataclass(frozen=True, slots=True)
class FaultSnapshot:
    lean_severity: float
    cooling_active: bool
    voltage_severity: float
    fault_label: int
    fault_type: str


def _ramp(t_s: float, start_s: float, ramp_s: float) -> float:
    if t_s < start_s:
        return 0.0
    if ramp_s <= 0.0:
        return 1.0
    return min(1.0, (t_s - start_s) / ramp_s)


def build_fault_config(profile: FaultProfile, start_override_s: float | None = None) -> FaultConfig:
    if profile == FaultProfile.COMBINED:
        return FaultConfig(
            profile=profile,
            lean_start_s=180.0 if start_override_s is None else start_override_s,
            cooling_start_s=0.0,
            voltage_start_s=310.0 if start_override_s is None else start_override_s + 130.0,
        )
    if start_override_s is None:
        return FaultConfig(profile=profile)
    return FaultConfig(
        profile=profile,
        lean_start_s=start_override_s,
        cooling_start_s=start_override_s,
        voltage_start_s=start_override_s,
    )


def evaluate_faults(t_s: float, cfg: FaultConfig) -> FaultSnapshot:
    lean_on = cfg.profile in (FaultProfile.LEAN_DRIFT, FaultProfile.COMBINED)
    cool_on = cfg.profile in (FaultProfile.COOLING_LAG, FaultProfile.COMBINED)
    volt_on = cfg.profile in (FaultProfile.VOLTAGE_SAG, FaultProfile.COMBINED)

    lean_sev = _ramp(t_s, cfg.lean_start_s, cfg.lean_ramp_s) if lean_on else 0.0
    cool_active = cool_on and t_s >= cfg.cooling_start_s
    volt_sev = _ramp(t_s, cfg.voltage_start_s, cfg.voltage_ramp_s) if volt_on else 0.0

    active_names: list[str] = []
    if lean_sev > 0.1:
        active_names.append("lean_drift")
    if cool_active:
        active_names.append("cooling_lag")
    if volt_sev > 0.1:
        active_names.append("voltage_sag")

    return FaultSnapshot(
        lean_severity=lean_sev,
        cooling_active=cool_active,
        voltage_severity=volt_sev,
        fault_label=1 if active_names else 0,
        fault_type="+".join(active_names) if active_names else "healthy",
    )