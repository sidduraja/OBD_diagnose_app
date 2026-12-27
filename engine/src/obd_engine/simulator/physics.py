from __future__ import annotations

import math
from dataclasses import dataclass
from enum import StrEnum

import numpy as np

from obd_engine.simulator.faults import FaultConfig, FaultSnapshot, evaluate_faults


class DrivePhase(StrEnum):
    IDLE = "idle"
    ACCEL = "acceleration"
    CRUISE = "highway_cruise"
    DECEL = "deceleration"
    HOT_IDLE = "hot_idle"


_GEAR_LIMITS = (
    (18.0, 135.0),
    (35.0, 78.0),
    (56.0, 51.0),
    (78.0, 36.0),
    (300.0, 27.5),
)


@dataclass(slots=True)
class VehicleState:
    rpm: float = 1020.0
    speed_kmh: float = 0.0
    throttle_pct: float = 12.2
    coolant_c: float = 30.0
    intake_air_c: float = 29.0
    maf_gps: float = 2.8
    stft_pct: float = 0.0
    ltft_pct: float = 0.4
    voltage_v: float = 14.15
    phase: DrivePhase = DrivePhase.IDLE


class VehicleSimulator:
    def __init__(self, duration_s: float, fault_cfg: FaultConfig, rng: np.random.Generator, ambient_c: float = 28.0) -> None:
        self.duration_s = duration_s
        self.fault_cfg = fault_cfg
        self.rng = rng
        self.ambient_c = ambient_c
        self.state = VehicleState(coolant_c=ambient_c + 2.0, intake_air_c=ambient_c + 1.0)
        self.last_fault = evaluate_faults(0.0, fault_cfg)

    def _schedule_targets(self, t_s: float) -> tuple[DrivePhase, float, float]:
        frac = t_s / self.duration_s
        if frac < 0.15:
            return DrivePhase.IDLE, 0.0, 11.8
        if frac < 0.27:
            progress = (frac - 0.15) / 0.12
            target_speed = 96.0 * progress
            throttle = 46.0 + 18.0 * math.sin(progress * math.pi)
            return DrivePhase.ACCEL, target_speed, throttle
        if frac < 0.70:
            wave = 4.5 * math.sin(t_s / 38.0)
            target_speed = 94.0 + wave
            throttle = 24.5 + 2.8 * math.cos(t_s / 38.0)
            return DrivePhase.CRUISE, target_speed, throttle
        if frac < 0.80:
            progress = (frac - 0.70) / 0.10
            return DrivePhase.DECEL, max(0.0, 94.0 * (1.0 - progress)), 10.2
        return DrivePhase.HOT_IDLE, 0.0, 11.6

    def _gear_ratio(self, speed_kmh: float) -> float:
        for limit, ratio in _GEAR_LIMITS:
            if speed_kmh < limit:
                return ratio
        return 27.5

    def step(self, t_s: float, dt_s: float) -> tuple[VehicleState, FaultSnapshot]:
        phase, target_speed, throttle_cmd = self._schedule_targets(t_s)
        fault = evaluate_faults(t_s, self.fault_cfg)
        self.last_fault = fault

        speed_tau = 4.5 if phase == DrivePhase.ACCEL else 3.2
        self.state.speed_kmh += (target_speed - self.state.speed_kmh) * min(1.0, dt_s / speed_tau)
        if phase in (DrivePhase.IDLE, DrivePhase.HOT_IDLE) or self.state.speed_kmh < 0.8:
            self.state.speed_kmh = 0.0

        throttle_jitter = float(self.rng.normal(0.0, 0.45))
        self.state.throttle_pct = max(9.5, min(92.0, throttle_cmd + throttle_jitter))

        if self.state.speed_kmh < 1.5:
            cold_bump = max(0.0, (55.0 - self.state.coolant_c) * 9.5)
            rpm = 780.0 + cold_bump + float(self.rng.normal(0.0, 12.0))
        else:
            base_rpm = self.state.speed_kmh * self._gear_ratio(self.state.speed_kmh)
            accel_boost = 420.0 if phase == DrivePhase.ACCEL else 0.0
            rpm = max(1100.0, base_rpm + accel_boost + float(self.rng.normal(0.0, 22.0)))
        self.state.rpm = max(650.0, min(6200.0, rpm))

        ve = 0.16 + 0.74 * max(0.0, min(1.0, (self.state.throttle_pct - 10.0) / 90.0))
        air_density = 1.184 * (298.15 / (self.state.intake_air_c + 273.15))
        maf = (self.state.rpm / 120.0) * 1.5 * ve * air_density
        self.state.maf_gps = max(1.4, maf + float(self.rng.normal(0.0, 0.12)))

        if fault.cooling_active:
            heat_in = (0.12 + 0.022 * self.state.maf_gps) * self.fault_cfg.cooling_gain_scale
            valve = max(0.0, (self.state.coolant_c - self.fault_cfg.cooling_target_c) / 4.0)
            loss_coeff = 0.0053 + 0.028 * valve
        else:
            heat_in = 0.12 + 0.022 * self.state.maf_gps
            valve = max(0.0, (self.state.coolant_c - 87.5) / 4.5)
            loss_coeff = 0.0022 + 0.034 * valve

        airflow = 1.0 + self.state.speed_kmh / 110.0
        heat_out = (self.state.coolant_c - self.ambient_c) * loss_coeff * airflow
        self.state.coolant_c += (heat_in - heat_out) * dt_s
        if not fault.cooling_active and self.state.coolant_c > 94.0:
            self.state.coolant_c -= 0.18 * dt_s
        self.state.coolant_c = max(self.ambient_c, min(118.0, self.state.coolant_c))

        heat_soak = 18.0 * max(0.0, self.state.coolant_c - self.ambient_c) / 62.0
        iat_target = self.ambient_c + heat_soak / (1.0 + self.state.speed_kmh / 35.0)
        self.state.intake_air_c += (iat_target - self.state.intake_air_c) * min(1.0, dt_s / 25.0)

        ltft_target = 0.4 + fault.lean_severity * self.fault_cfg.lean_ltft_bias_pct
        self.state.ltft_pct += (ltft_target - self.state.ltft_pct) * min(1.0, dt_s / 55.0)
        stft_target = fault.lean_severity * self.fault_cfg.lean_stft_bias_pct + 0.8 * math.sin(t_s / 11.0)
        self.state.stft_pct = max(-25.0, min(35.0, stft_target + float(self.rng.normal(0.0, 1.05))))

        idle_dip = -0.22 * fault.voltage_severity if self.state.speed_kmh < 1.5 else 0.0
        ripple_std = 0.04 + 0.08 * fault.voltage_severity
        nominal_v = 14.15 + 0.10 * math.sin(t_s / 17.0)
        self.state.voltage_v = max(
            9.5,
            min(15.2, nominal_v - fault.voltage_severity * self.fault_cfg.voltage_drop_v + idle_dip + float(self.rng.normal(0.0, ripple_std))),
        )
        self.state.phase = phase
        return self.state, fault

    def active_dtcs(self, t_s: float) -> list[str]:
        codes: list[str] = []
        if self.state.stft_pct + self.state.ltft_pct > 18.0:
            codes.append("P0171")
        if self.last_fault.cooling_active and t_s >= max(300.0, self.fault_cfg.cooling_start_s + 180.0) and self.state.coolant_c < 74.0:
            codes.append("P0128")
        if self.state.voltage_v < 12.2:
            codes.append("P0562")
        return codes