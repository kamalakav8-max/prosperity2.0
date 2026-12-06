#!/usr/bin/env python3
"""Fetch previous completed NIFTY/SENSEX spot daily candles and calculate pivots."""
from __future__ import annotations

import json
import os
from datetime import date, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

IST = ZoneInfo("Asia/Kolkata")
DEFAULT_INSTRUMENTS = {
    "NIFTY": "nse_cm|Nifty 50",
    "SENSEX": "bse_cm|SENSEX",
}
ALLOWED = {"P", "R1", "R2", "R3", "R4", "R5", "S1", "S2", "S3", "S4", "S5"}


def classic_pivots(high: float, low: float, close: float) -> dict:
    h, l, c = float(high), float(low), float(close)
    if min(h, l, c) <= 0 or h < l:
        raise ValueError("Invalid spot OHLC: prices must be positive and high >= low.")
    p, d = (h + l + c) / 3.0, h - l
    # Keep Prosperity's agreed classic floor-pivot extensions through R5/S5.
    return {
        "P": p,
        "R1": 2 * p - l, "S1": 2 * p - h,
        "R2": p + d, "S2": p - d,
        "R3": h + 2 * (p - l), "S3": l - 2 * (h - p),
        "R4": p + 2 * d, "S4": p - 2 * d,
        "R5": p + 3 * d, "S5": p - 3 * d,
    }


def _instrument_map() -> dict:
    result = dict(DEFAULT_INSTRUMENTS)
    for key in result:
        env_key = f"PROSPERITY_{key}_HISTORICAL_NEOSYMBOL"
        result[key] = os.getenv(env_key, result[key]).strip()
    return result


def _extract_previous_candle(response: dict, today: date) -> dict:
    if not isinstance(response, dict):
        raise ValueError(f"Unexpected historical response type: {type(response).__name__}")
    if response.get("status") == "ERROR" or response.get("fault"):
        raise RuntimeError(str(response.get("fault") or response))
    candles = (response.get("data") or {}).get("candles", []) or []
    valid = []
    for row in candles:
        if not isinstance(row, (list, tuple)) or len(row) < 5:
            continue
        try:
            stamp = datetime.fromisoformat(str(row[0]).replace("Z", "+00:00"))
            session_day = stamp.date()
            o, h, l, c = map(float, row[1:5])
        except (TypeError, ValueError):
            continue
        if session_day < today and min(o, h, l, c) > 0 and h >= max(o, l, c) and l <= min(o, h, c):
            valid.append({
                "date": session_day,
                "open": o, "high": h, "low": l, "close": c,
            })
    if not valid:
        raise RuntimeError(
            "Kotak returned no valid daily index candle before today. "
            "Historical index-symbol support or the configured Neo symbol may be unavailable."
        )
    return max(valid, key=lambda item: item["date"])


def refresh_spot_pivots(client, levels_config: dict, levels_file: Path) -> dict:
    """Refresh both index pivots from the most recent completed daily spot candle."""
    today = datetime.now(IST).date()
    updated = dict(levels_config)
    underlyings = dict(updated.get("underlyings") or {})
    errors = {}
    for name, neo_symbol in _instrument_map().items():
        try:
            response = client.historical_data(
                neosymbol=neo_symbol,
                interval="D",
                from_date=(today - timedelta(days=10)).isoformat(),
                to_date=today.isoformat(),
            )
            candle = _extract_previous_candle(response, today)
            pivots = classic_pivots(candle["high"], candle["low"], candle["close"])
            existing = dict(underlyings.get(name) or {})
            existing.update({
                "pdh": candle["high"],
                "pdl": candle["low"],
                "pdc": candle["close"],
                "pivots": pivots,
                "spot_ohlc": {
                    "date": candle["date"].isoformat(),
                    "open": candle["open"],
                    "high": candle["high"],
                    "low": candle["low"],
                    "close": candle["close"],
                    "source": "Kotak Neo historical daily spot candle",
                    "neosymbol": neo_symbol,
                },
                "pivots_calculated_at": datetime.now(IST).isoformat(),
            })
            underlyings[name] = existing
            print(
                f"{name} spot pivot source: {candle['date']} "
                f"O={candle['open']} H={candle['high']} L={candle['low']} C={candle['close']}"
            )
        except Exception as exc:
            errors[name] = str(exc)
            print(f"WARNING: {name} spot pivots were not refreshed: {exc}")

    updated["underlyings"] = underlyings
    if underlyings != (levels_config.get("underlyings") or {}):
        levels_file.parent.mkdir(parents=True, exist_ok=True)
        temp_file = levels_file.with_suffix(".tmp")
        temp_file.write_text(json.dumps(updated, indent=2), encoding="utf-8")
        temp_file.replace(levels_file)
        print(f"Saved refreshed spot OHLC and pivots to {levels_file}")
    if errors:
        print("Spot pivot refresh incomplete. Existing verified levels were preserved.")
    return updated
