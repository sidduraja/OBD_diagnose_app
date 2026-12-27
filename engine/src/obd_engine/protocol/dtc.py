from __future__ import annotations

from dataclasses import dataclass

_CATEGORY_CHARS = ("P", "C", "B", "U")
_CATEGORY_BITS = {char: idx for idx, char in enumerate(_CATEGORY_CHARS)}


@dataclass(frozen=True, slots=True)
class DtcInfo:
    code: str
    subsystem: str
    description: str
    severity: str


DTC_CATALOG: dict[str, DtcInfo] = {
    "P0101": DtcInfo("P0101", "Air Metering", "MAF sensor range or performance issue", "medium"),
    "P0102": DtcInfo("P0102", "Air Metering", "MAF sensor circuit low input", "medium"),
    "P0113": DtcInfo("P0113", "Air Metering", "Intake air temperature sensor circuit high", "low"),
    "P0115": DtcInfo("P0115", "Cooling", "Engine coolant temperature sensor circuit fault", "medium"),
    "P0116": DtcInfo("P0116", "Cooling", "Engine coolant temperature sensor range/performance", "medium"),
    "P0118": DtcInfo("P0118", "Cooling", "Engine coolant temperature sensor circuit high", "high"),
    "P0120": DtcInfo("P0120", "Throttle", "Throttle position sensor A circuit fault", "medium"),
    "P0122": DtcInfo("P0122", "Throttle", "Throttle position sensor A circuit low input", "medium"),
    "P0128": DtcInfo("P0128", "Cooling", "Coolant thermostat below regulating temperature", "medium"),
    "P0171": DtcInfo("P0171", "Fuel Trim", "System too lean on Bank 1 (vacuum leak, MAF drift, or fuel delivery)", "high"),
    "P0172": DtcInfo("P0172", "Fuel Trim", "System too rich on Bank 1 (leaking injector, MAF bias, or O2 fault)", "medium"),
    "P0174": DtcInfo("P0174", "Fuel Trim", "System too lean on Bank 2", "high"),
    "P0175": DtcInfo("P0175", "Fuel Trim", "System too rich on Bank 2", "medium"),
    "P0300": DtcInfo("P0300", "Ignition", "Random or multiple cylinder misfire detected", "high"),
    "P0301": DtcInfo("P0301", "Ignition", "Cylinder 1 misfire detected", "high"),
    "P0302": DtcInfo("P0302", "Ignition", "Cylinder 2 misfire detected", "high"),
    "P0303": DtcInfo("P0303", "Ignition", "Cylinder 3 misfire detected", "high"),
    "P0304": DtcInfo("P0304", "Ignition", "Cylinder 4 misfire detected", "high"),
    "P0420": DtcInfo("P0420", "Emissions", "Catalyst system efficiency below threshold on Bank 1", "medium"),
    "P0505": DtcInfo("P0505", "Idle Control", "Idle air control system fault", "low"),
    "P0507": DtcInfo("P0507", "Idle Control", "Idle control system RPM higher than expected", "low"),
    "P0562": DtcInfo("P0562", "Electrical", "System voltage low (alternator output, belt, or battery sag)", "high"),
    "P0563": DtcInfo("P0563", "Electrical", "System voltage high (voltage regulator fault)", "high"),
    "U0100": DtcInfo("U0100", "Network", "Lost communication with ECM/PCM", "high"),
    "U0101": DtcInfo("U0101", "Network", "Lost communication with TCM", "high"),
}

_FALLBACK_SUBSYSTEM = {
    "P01": "Fuel & Air Metering",
    "P02": "Fuel Injection",
    "P03": "Ignition / Misfire",
    "P04": "Auxiliary Emissions",
    "P05": "Speed, Idle & Electrical",
    "P06": "ECU / Auxiliary Outputs",
    "P07": "Transmission",
}

_CATEGORY_SUBSYSTEM = {
    "P": "Powertrain",
    "C": "Chassis",
    "B": "Body",
    "U": "Network Communication",
}


def lookup_dtc(code: str) -> DtcInfo:
    norm = code.strip().upper()
    if norm in DTC_CATALOG:
        return DTC_CATALOG[norm]
    subsystem = _FALLBACK_SUBSYSTEM.get(norm[:3], _CATEGORY_SUBSYSTEM.get(norm[:1], "Unknown"))
    return DtcInfo(norm, subsystem, f"Standard OBD-II code {norm}", "unknown")


def decode_dtc_pair(b1: int, b2: int) -> str | None:
    if b1 == 0 and b2 == 0:
        return None
    cat = _CATEGORY_CHARS[(b1 >> 6) & 0x03]
    d1 = (b1 >> 4) & 0x03
    d2 = b1 & 0x0F
    d3 = (b2 >> 4) & 0x0F
    d4 = b2 & 0x0F
    return f"{cat}{d1:X}{d2:X}{d3:X}{d4:X}"


def encode_dtc(code: str) -> tuple[int, int]:
    norm = code.strip().upper()
    if len(norm) != 5 or norm[0] not in _CATEGORY_BITS:
        raise ValueError(f"Invalid DTC format: {code}")
    d1 = int(norm[1], 16)
    if d1 > 3:
        raise ValueError(f"Invalid DTC second digit: {code}")
    b1 = (_CATEGORY_BITS[norm[0]] << 6) | (d1 << 4) | int(norm[2], 16)
    b2 = int(norm[3:5], 16)
    return b1, b2