#!/usr/bin/env python3
"""Export active NIFTY option instrument tokens from Kotak Neo option-chain data.

This utility only reads market-data metadata. It never places or modifies orders.
"""
from __future__ import annotations

import getpass
import json
import os
from datetime import datetime, timezone
from pathlib import Path

from neo_api_client import NeoAPI

from kotak_neo_adapter import chain_rows, prompt_value

ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT / "option_tokens.json"
CHAIN_COUNT = int(os.getenv("KOTAK_CHAIN_COUNT", "20"))


def main() -> None:
    if CHAIN_COUNT <= 0 or CHAIN_COUNT % 10:
        raise SystemExit("KOTAK_CHAIN_COUNT must be a positive multiple of 10.")

    consumer_key = prompt_value("NEO_CONSUMER_KEY", "Kotak Consumer Key", True)
    mobile = prompt_value("NEO_MOBILE_NUMBER", "Registered mobile (+91...)")
    ucc = prompt_value("NEO_UCC", "Kotak UCC")
    totp = prompt_value("NEO_TOTP", "Current 6-digit TOTP", True)
    mpin = prompt_value("NEO_MPIN", "Kotak MPIN", True)

    client = NeoAPI(consumer_key=consumer_key, environment="prod")
    print("Authenticating with Kotak Neo...")
    client.totp_login(mobile_number=mobile, ucc=ucc, totp=totp)
    client.totp_validate(mpin=mpin)

    rows = chain_rows(client, "NIFTY", "nse_fo")
    # Keep only the nearest expiry returned by the option-chain response.
    nearest_expiry = rows[0].get("expiry")
    rows = [row for row in rows if row.get("expiry") == nearest_expiry]

    output_rows = []
    for row in rows:
        output_rows.append({
            "underlying": row["underlying"],
            "expiry": row.get("expiry"),
            "strike": row.get("strike"),
            "option_type": row["side"],
            "exchange_segment": row["segment"],
            "instrument_token": row["token"],
            "neo_symbol": f'{row["segment"]}|{row["token"]}',
            "trading_symbol": row["symbol"],
        })

    payload = {
        "source": "Kotak Neo option_chain API",
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "underlying": "NIFTY",
        "expiry": nearest_expiry,
        "requested_chain_count": CHAIN_COUNT,
        "contract_count": len(output_rows),
        "contracts": output_rows,
    }
    OUTPUT.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    print(f"Saved {len(output_rows)} contracts to {OUTPUT}")
    for item in output_rows:
        print(
            f'{item["option_type"]:2} {item["strike"]} | '
            f'{item["trading_symbol"]} | {item["neo_symbol"]}'
        )
    print("This is a local metadata file. Do not upload it if it contains private strategy/watchlist data.")


if __name__ == "__main__":
    main()
