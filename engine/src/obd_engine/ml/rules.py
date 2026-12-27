from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import pandas as pd


@dataclass(frozen=True, slots=True)
class RuleThresholds:
    lean_trim_warn_pct: float = 12.0
    rich_trim_warn_pct: float = -12.0
    coolant_warmup_time_s: float = 210.0
    coolant_min_warm_c: float = 74.0
    coolant_overheat_c: float = 104.0
    voltage_sag_warn_v: float = 12.6
    voltage_high_warn_v: float = 15.0
    idle_rpm_std_warn: float = 45.0


@dataclass(frozen=True, slots=True)
class RuleFinding:
    rule_id: str
    subsystem: str
    severity: str
    message: str
    first_timestamp_s: float
    last_timestamp_s: float
    trigger_count: int
    peak_value: float


def evaluate_rules(feat_df: pd.DataFrame, thresholds: RuleThresholds | None = None) -> tuple[pd.DataFrame, list[RuleFinding]]:
    cfg = thresholds or RuleThresholds()
    if feat_df.empty:
        return feat_df.copy(), []

    t_s = feat_df["timestamp_s"].to_numpy(dtype=np.float64)
    total_trim = feat_df["total_fuel_trim_mean"].to_numpy(dtype=np.float64)
    coolant = feat_df["coolant_mean"].to_numpy(dtype=np.float64)
    voltage = feat_df["voltage_mean"].to_numpy(dtype=np.float64)
    idle_std = feat_df["idle_rpm_std"].to_numpy(dtype=np.float64)
    is_idle = feat_df["is_idle"].to_numpy(dtype=np.float64) > 0.5

    lean_flag = total_trim > cfg.lean_trim_warn_pct
    rich_flag = total_trim < cfg.rich_trim_warn_pct
    cool_lag_flag = (t_s >= cfg.coolant_warmup_time_s) & (coolant < cfg.coolant_min_warm_c)
    overheat_flag = coolant > cfg.coolant_overheat_c
    volt_sag_flag = voltage < cfg.voltage_sag_warn_v
    volt_high_flag = voltage > cfg.voltage_high_warn_v
    idle_instab_flag = is_idle & (idle_std > cfg.idle_rpm_std_warn)

    rule_flags = pd.DataFrame(
        {
            "rule_lean_trim": lean_flag.astype(int),
            "rule_rich_trim": rich_flag.astype(int),
            "rule_cooling_lag": cool_lag_flag.astype(int),
            "rule_overheat": overheat_flag.astype(int),
            "rule_voltage_sag": volt_sag_flag.astype(int),
            "rule_voltage_high": volt_high_flag.astype(int),
            "rule_idle_instability": idle_instab_flag.astype(int),
        },
        index=feat_df.index,
    )
    rule_flags["rule_any"] = (rule_flags.sum(axis=1) > 0).astype(int)

    specs = (
        ("LEAN_FUEL_TRIM", "Fuel Trim", "high", lean_flag, total_trim, max, "Combined STFT+LTFT exceeded lean threshold"),
        ("RICH_FUEL_TRIM", "Fuel Trim", "medium", rich_flag, total_trim, min, "Combined STFT+LTFT exceeded rich threshold"),
        ("COOLING_WARMUP_LAG", "Cooling", "medium", cool_lag_flag, coolant, min, "Coolant remained below operating temperature after warm-up window"),
        ("COOLANT_OVERHEAT", "Cooling", "high", overheat_flag, coolant, max, "Coolant exceeded safe thermal ceiling"),
        ("VOLTAGE_SAG", "Electrical", "high", volt_sag_flag, voltage, min, "Control module voltage dropped below charging threshold"),
        ("VOLTAGE_HIGH", "Electrical", "high", volt_high_flag, voltage, max, "Control module voltage exceeded regulator limit"),
        ("IDLE_RPM_INSTABILITY", "Idle Control", "low", idle_instab_flag, idle_std, max, "Idle RPM variance exceeded stability threshold"),
    )

    findings: list[RuleFinding] = []
    for rule_id, subsystem, severity, mask, values, agg_fn, message in specs:
        count = int(mask.sum())
        if count == 0:
            continue
        masked_t = t_s[mask]
        masked_v = values[mask]
        findings.append(
            RuleFinding(
                rule_id=rule_id,
                subsystem=subsystem,
                severity=severity,
                message=message,
                first_timestamp_s=round(float(masked_t[0]), 2),
                last_timestamp_s=round(float(masked_t[-1]), 2),
                trigger_count=count,
                peak_value=round(float(agg_fn(masked_v)), 3),
            )
        )

    return rule_flags, findings