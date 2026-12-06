from __future__ import annotations

import io
import time
import zipfile
from datetime import date, datetime, timedelta
from typing import Any

import pandas as pd
import streamlit as st
from neo_api_client import NeoAPI


st.set_page_config(
    page_title="Prosperity | NIFTY Historical Levels",
    page_icon="📈",
    layout="wide",
)

st.markdown("""
<style>
.stApp {background: #0b1422; color: #edf4ff;}
[data-testid="stMetric"] {background:#142238;border:1px solid #263a54;padding:14px;border-radius:12px;}
[data-testid="stDataFrame"] {border:1px solid #263a54;border-radius:10px;}
h1,h2,h3 {color:#edf4ff;}
.small-note {color:#9fb0c6;font-size:0.9rem;}
</style>
""", unsafe_allow_html=True)

st.title("📈 PROSPERITY")
st.subheader("NIFTY CE / PE — Historical High & Low Dashboard")
st.caption("Kotak Neo historical candle API · Signal research only · No order execution")

with st.sidebar:
    st.header("Connection")
    consumer_key = st.text_input(
        "Kotak Neo Consumer Key",
        type="password",
        help="Entered locally in this Streamlit session. Do not share it in chat or commit it to GitHub.",
    )
    st.divider()
    st.header("Contract selection")
    st.caption("Expiry: nearest available NIFTY expiry returned by Kotak Neo.")
    chain_count = st.selectbox(
        "Option-chain strikes per side",
        [50, 60, 70, 80],
        index=1,
        help="Kotak requires a multiple of 10. 60 is requested to provide enough room for 20 strikes on each side of ATM.",
    )
    lookback_days = st.selectbox("Historical lookback", [14, 21, 30], index=0)
    st.caption("The requested 14-day view uses daily candles. Kotak documents a 180-day maximum for daily history.")

st.info(
    "Target: 20 strikes below ATM + ATM + 20 strikes above ATM, for both CE and PE "
    "(41 strikes × 2 sides = 82 option contracts)."
)


def get_first(obj: dict, *keys: str, default=None):
    for key in keys:
        value = obj.get(key)
        if value not in (None, ""):
            return value
    return default


def parse_chain(response: dict) -> tuple[list[dict], Any, float | None]:
    data = response.get("data", response) if isinstance(response, dict) else {}
    if not isinstance(data, dict):
        raise ValueError(f"Unexpected option-chain response type: {type(data).__name__}")

    common = data.get("common_data", {}) or {}
    expiry = get_first(common, "expiryDt", "expiry", default="Nearest available")

    contracts: list[dict] = []
    atm_candidates: list[float] = []
    spot_ltp = None

    spot = data.get("spot", {}) or {}
    if isinstance(spot, dict):
        raw_spot = get_first(spot, "ltp", "LTP", "lastTradedPrice")
        try:
            spot_ltp = float(raw_spot) if raw_spot is not None else None
        except (TypeError, ValueError):
            pass

    for side_key, side_default in (("call", "CE"), ("put", "PE")):
        for row in data.get(side_key, []) or []:
            if not isinstance(row, dict):
                continue
            # Current docs use instrument; some SDK responses expose inst.
            inst = row.get("instrument") or row.get("inst") or {}
            if not isinstance(inst, dict):
                continue

            neo_symbol = get_first(inst, "neoSymbol", "neo_symbol")
            symbol = get_first(inst, "symbol", "tradingSymbol", default=neo_symbol)
            option_type = str(get_first(inst, "optionType", "optType", default=side_default)).upper()
            strike_raw = get_first(inst, "strikePrice", "strkPrc", "strike")
            expiry_value = get_first(inst, "expiryDt", "exp", "expiry", default=expiry)
            moneyness = str(get_first(inst, "moneyness", default="")).lower()

            try:
                strike = float(strike_raw)
            except (TypeError, ValueError):
                continue

            if not neo_symbol or "|" not in str(neo_symbol):
                continue

            if moneyness == "atm":
                atm_candidates.append(strike)

            contracts.append({
                "neo_symbol": str(neo_symbol),
                "symbol": str(symbol or neo_symbol),
                "side": "CE" if option_type in ("CE", "CALL") else "PE",
                "strike": strike,
                "expiry": str(expiry_value),
                "moneyness": moneyness,
            })

    if not contracts:
        raise ValueError(
            "No contracts parsed. Expected call[]/put[] with instrument or inst objects. "
            f"Top-level keys: {list(data.keys())}"
        )

    atm = atm_candidates[0] if atm_candidates else None
    if atm is None and spot_ltp is not None:
        unique_strikes = sorted({c["strike"] for c in contracts})
        atm = min(unique_strikes, key=lambda x: abs(x - spot_ltp))

    if atm is None:
        raise ValueError(
            "Could not identify ATM: no moneyness='ATM' contract and no spot LTP in the response. "
            "Please share a redacted option-chain response."
        )

    return contracts, expiry, atm


def get_daily_candles(client: NeoAPI, neo_symbol: str, start: str, end: str) -> tuple[list, str]:
    last_error = None
    for attempt in range(4):
        try:
            response = client.historical_data(
                neosymbol=neo_symbol,
                interval="D",
                from_date=start,
                to_date=end,
            )
            if not isinstance(response, dict):
                raise ValueError(f"Unexpected historical response: {type(response).__name__}")
            fault = response.get("fault", {})
            if response.get("status") == "ERROR" or fault:
                raise RuntimeError(str(fault or response))
            candles = (response.get("data") or {}).get("candles", []) or []
            api_status = str(response.get("status", "STATUS NOT PROVIDED"))
            return candles, api_status
        except Exception as exc:
            last_error = exc
            message = str(exc).lower()
            if "429" in message or "rate" in message or "too many" in message:
                time.sleep(min(15, 3 * (attempt + 1)))
            else:
                time.sleep(1.0 + attempt)
    raise RuntimeError(str(last_error))


def levels_for_contract(candles: list, today: date, week_start: date, week_end: date) -> dict:
    parsed = []
    for candle in candles:
        if not isinstance(candle, (list, tuple)) or len(candle) < 5:
            continue
        try:
            candle_day = date.fromisoformat(str(candle[0])[:10])
            high = float(candle[2])
            low = float(candle[3])
        except (TypeError, ValueError):
            continue
        parsed.append({"date": candle_day, "high": high, "low": low})

    # Ignore today's still-forming daily candle; use the latest earlier trading session.
    prior_sessions = [row for row in parsed if row["date"] < today]
    if prior_sessions:
        latest_day = max(row["date"] for row in prior_sessions)
        day_rows = [row for row in prior_sessions if row["date"] == latest_day]
        pdh = max(row["high"] for row in day_rows)
        pdl = min(row["low"] for row in day_rows)
    else:
        latest_day, pdh, pdl = None, None, None

    week_rows = [
        row for row in parsed
        if week_start <= row["date"] <= week_end
    ]
    pwh = max((row["high"] for row in week_rows), default=None)
    pwl = min((row["low"] for row in week_rows), default=None)

    return {
        "Previous trading day": latest_day.isoformat() if latest_day else None,
        "PDH": pdh,
        "PDL": pdl,
        "PWH": pwh,
        "PWL": pwl,
        "Candles": len(parsed),
        "Status": "OK" if parsed else "NO DATA",
    }


def run_download(key: str, count: int, days: int) -> tuple[pd.DataFrame, dict, dict]:
    client = NeoAPI(consumer_key=key, environment="prod")

    # Option-chain endpoint defaults to nearest expiry when expiry is omitted.
    response = client.option_chain(
        exchange="nse_fo",
        underlying="NIFTY",
        instrument_type="option",
        count=count,
    )
    contracts, expiry, atm = parse_chain(response)

    unique_strikes = sorted({c["strike"] for c in contracts})
    lower = sorted((s for s in unique_strikes if s < atm), reverse=True)[:20]
    higher = sorted(s for s in unique_strikes if s > atm)[:20]
    selected = set(lower + [atm] + higher)

    if len(selected) != 41:
        raise ValueError(
            f"Only {len(selected)} distinct strikes available around ATM {atm}; "
            "41 are required. Increase the chain count or inspect the returned chain."
        )

    # Build a lookup by side and strike. Keep only the chain expiry selected by Kotak.
    selected_contracts = {}
    for contract in contracts:
        if contract["strike"] not in selected:
            continue
        key_pair = (contract["side"], contract["strike"])
        selected_contracts[key_pair] = contract

    expected = {(side, strike) for side in ("CE", "PE") for strike in selected}
    missing = expected - set(selected_contracts)
    if missing:
        preview = ", ".join(f"{side} {strike:g}" for side, strike in sorted(missing)[:8])
        raise ValueError(
            f"Option chain is missing {len(missing)} CE/PE contracts in the selected strikes. "
            f"Examples: {preview}"
        )

    today = date.today()
    start_date = today - timedelta(days=days)
    # On weekends, the just-finished trading week is the previous completed week.
    if today.weekday() >= 5:
        week_end = today
        week_start = today - timedelta(days=today.weekday())
    else:
        week_end = today - timedelta(days=today.weekday() + 1)
        week_start = week_end - timedelta(days=6)

    output_rows = []
    history_map = {}
    progress = st.progress(0, text="Preparing contract list...")
    status = st.empty()
    contracts_to_fetch = [
        selected_contracts[(side, strike)]
        for strike in sorted(selected)
        for side in ("CE", "PE")
    ]

    for index, contract in enumerate(contracts_to_fetch, start=1):
        status.write(f"Downloading {index}/{len(contracts_to_fetch)} · {contract['symbol']}")
        try:
            candles, api_status = get_daily_candles(
                client,
                contract["neo_symbol"],
                start_date.isoformat(),
                today.isoformat(),
            )
            history_map[(contract["side"], contract["strike"])] = candles
            values = levels_for_contract(candles, today, week_start, week_end)
            if candles:
                error_text = ""
            else:
                error_text = (
                    "Kotak returned an empty candles array (no historical rows for this contract "
                    "and date range); this was not a Python/API exception. Check Kotak history "
                    "availability and whether this option had recorded trades."
                )
        except Exception as exc:
            candles = []
            history_map[(contract["side"], contract["strike"])] = []
            api_status = "EXCEPTION"
            values = {
                "Previous trading day": None, "PDH": None, "PDL": None,
                "PWH": None, "PWL": None, "Candles": 0, "Status": "API ERROR",
            }
            error_text = str(exc)

        output_rows.append({
            "Expiry": contract["expiry"],
            "Symbol": contract["symbol"],
            "Neo Symbol": contract["neo_symbol"],
            "API Response": api_status,
            "Side": contract["side"],
            "Strike": contract["strike"],
            "ATM": atm,
            **values,
            "Error": error_text,
        })
        progress.progress(index / len(contracts_to_fetch), text=f"Fetched {index}/{len(contracts_to_fetch)} contracts")
        # Be gentle with the historical endpoint; it is rate-limited.
        time.sleep(0.35)

    progress.empty()
    status.empty()
    frame = pd.DataFrame(output_rows)
    meta = {
        "expiry": expiry,
        "atm": atm,
        "selected_strikes": sorted(selected),
        "from_date": start_date.isoformat(),
        "to_date": today.isoformat(),
        "week_start": week_start.isoformat(),
        "week_end": week_end.isoformat(),
    }
    return frame, meta, history_map


def parse_bhavcopy_upload(uploaded_files: list) -> tuple[pd.DataFrame, int]:
    """Read one or more NSE F&O UDiFF CSV/ZIP files and retain traded NIFTY options."""
    required = {
        "TradDt", "TckrSymb", "XpryDt", "StrkPric", "OptnTp",
        "OpnPric", "HghPric", "LwPric", "ClsPric", "TtlTradgVol",
    }
    frames = []
    for uploaded in uploaded_files:
        raw = uploaded.getvalue()
        if uploaded.name.lower().endswith(".zip"):
            with zipfile.ZipFile(io.BytesIO(raw)) as archive:
                csv_names = [name for name in archive.namelist() if name.lower().endswith(".csv")]
                for name in csv_names:
                    frames.append(pd.read_csv(archive.open(name)))
        else:
            frames.append(pd.read_csv(io.BytesIO(raw)))

    if not frames:
        return pd.DataFrame(), 0

    source = pd.concat(frames, ignore_index=True)
    missing_columns = required - set(source.columns)
    if missing_columns:
        raise ValueError("This does not look like an NSE F&O UDiFF Bhavcopy. Missing columns: " + ", ".join(sorted(missing_columns)))

    data = source[source["TckrSymb"].astype(str).str.upper().eq("NIFTY")].copy()
    data["Side"] = data["OptnTp"].astype(str).str.upper()
    data = data[data["Side"].isin(["CE", "PE"])].copy()
    data["Expiry"] = pd.to_datetime(data["XpryDt"], errors="coerce").dt.date.astype("string")
    data["Trade date"] = pd.to_datetime(data["TradDt"], errors="coerce").dt.date.astype("string")
    data["Strike"] = pd.to_numeric(data["StrkPric"], errors="coerce")
    for col in ["OpnPric", "HghPric", "LwPric", "ClsPric", "TtlTradgVol"]:
        data[col] = pd.to_numeric(data[col], errors="coerce").fillna(0)

    # Ignore records with no traded volume or unusable high/low values.
    rejected = int(((data["TtlTradgVol"] <= 0) | (data["HghPric"] <= 0) | (data["LwPric"] <= 0)).sum())
    data = data[
        (data["TtlTradgVol"] > 0)
        & (data["HghPric"] > 0)
        & (data["LwPric"] > 0)
        & data["Strike"].notna()
        & data["Expiry"].notna()
        & data["Trade date"].notna()
    ].copy()

    result = data.rename(columns={
        "OpnPric": "NSE Open", "HghPric": "NSE High",
        "LwPric": "NSE Low", "ClsPric": "NSE Close",
        "TtlTradgVol": "NSE Volume", "FinInstrmNm": "NSE Symbol",
    })
    keep = ["Trade date", "Expiry", "Side", "Strike", "NSE Open", "NSE High", "NSE Low", "NSE Close", "NSE Volume"]
    if "NSE Symbol" in result.columns:
        keep.append("NSE Symbol")
    result = result[keep].drop_duplicates(["Trade date", "Expiry", "Side", "Strike"], keep="last")
    return result, rejected


def apply_bhavcopy_fallback(frame: pd.DataFrame, meta: dict, history_map: dict, bhavcopy: pd.DataFrame) -> pd.DataFrame:
    """Merge NSE daily OHLC behind Kotak data; Kotak wins when both have the same contract/date."""
    if frame.empty or bhavcopy.empty:
        return frame

    merged = frame.copy()
    today = date.fromisoformat(meta["to_date"])
    week_start = date.fromisoformat(meta["week_start"])
    week_end = date.fromisoformat(meta["week_end"])

    for idx, row in merged.iterrows():
        expiry = str(row["Expiry"])[:10]
        matched = bhavcopy[
            (bhavcopy["Expiry"].astype(str) == expiry)
            & (bhavcopy["Side"] == row["Side"])
            & (pd.to_numeric(bhavcopy["Strike"], errors="coerce") == float(row["Strike"]))
        ]
        kotak_rows = []
        for candle in history_map.get((row["Side"], float(row["Strike"])), []):
            if not isinstance(candle, (list, tuple)) or len(candle) < 5:
                continue
            try:
                day = date.fromisoformat(str(candle[0])[:10])
                kotak_rows.append([day.isoformat(), float(candle[1]), float(candle[2]), float(candle[3]), float(candle[4]), 0])
            except (TypeError, ValueError):
                continue

        kotak_dates = {item[0] for item in kotak_rows}
        nse_rows = []
        for _, item in matched.iterrows():
            day = str(item["Trade date"])[:10]
            if day in kotak_dates:
                continue
            nse_rows.append([
                day, float(item["NSE Open"]), float(item["NSE High"]),
                float(item["NSE Low"]), float(item["NSE Close"]), float(item["NSE Volume"]),
            ])

        combined_by_date = {item[0]: item for item in kotak_rows}
        for item in nse_rows:
            combined_by_date.setdefault(item[0], item)
        combined = [combined_by_date[key] for key in sorted(combined_by_date)]

        values = levels_for_contract(combined, today, week_start, week_end)
        merged.at[idx, "Previous trading day"] = values["Previous trading day"]
        for col in ["PDH", "PDL", "PWH", "PWL", "Candles", "Status"]:
            merged.at[idx, col] = values[col]
        merged.at[idx, "Kotak Candles"] = len(kotak_rows)
        merged.at[idx, "NSE Candles"] = len(nse_rows)
        if nse_rows and kotak_rows:
            merged.at[idx, "Data Source"] = "Kotak Neo + NSE fallback"
        elif nse_rows:
            merged.at[idx, "Data Source"] = "NSE Bhavcopy"
        elif kotak_rows:
            merged.at[idx, "Data Source"] = "Kotak Neo"
        else:
            merged.at[idx, "Data Source"] = "No data"

        if values["Status"] == "OK":
            merged.at[idx, "Error"] = ""
        elif not matched.empty:
            merged.at[idx, "Error"] = "No traded NSE OHLC row for this contract/date range; Kotak also returned no usable candles."
    return merged


if "levels_df" not in st.session_state:
    st.session_state.levels_df = None
if "levels_meta" not in st.session_state:
    st.session_state.levels_meta = None
if "history_map" not in st.session_state:
    st.session_state.history_map = {}

st.divider()
st.subheader("Manual NSE Bhavcopy upload")
st.caption("Upload one or more NSE F&O UDiFF Bhavcopy ZIP or CSV files. Matching NIFTY expiry/strike/CE-PE daily OHLC rows will fill dates missing from Kotak. Kotak values are kept when both sources contain the same contract/date.")
uploaded_bhavcopies = st.file_uploader(
    "Upload NSE F&O Bhavcopy files",
    type=["zip", "csv"],
    accept_multiple_files=True,
    help="You can select several daily ZIP/CSV files together to build the two-week history.",
)
if uploaded_bhavcopies:
    try:
        uploaded_df, rejected_rows = parse_bhavcopy_upload(uploaded_bhavcopies)
        st.session_state.bhavcopy_df = uploaded_df
        st.success(f"Read {len(uploaded_df):,} traded NIFTY option contract-days from {len(uploaded_bhavcopies)} file(s). Ignored {rejected_rows:,} zero-volume or unusable OHLC rows.")
    except Exception as exc:
        st.session_state.bhavcopy_df = pd.DataFrame()
        st.error(f"Bhavcopy could not be read: {exc}")
elif "bhavcopy_df" not in st.session_state:
    st.session_state.bhavcopy_df = pd.DataFrame()

col_a, col_b = st.columns([1, 2])
with col_a:
    run_button = st.button("⬇️ Fetch 82 contracts", type="primary", use_container_width=True)
with col_b:
    st.markdown(
        '<p class="small-note">Uses Kotak Neo option-chain + daily historical-candle APIs. '
        'Historical requests are sent sequentially to reduce rate-limit errors.</p>',
        unsafe_allow_html=True,
    )

if run_button:
    if not consumer_key:
        st.error("Enter your Kotak Neo Consumer Key in the sidebar.")
    else:
        try:
            with st.spinner("Connecting to Kotak Neo and fetching historical candles..."):
                frame, meta, history_map = run_download(consumer_key, chain_count, lookback_days)
            st.session_state.levels_df = frame
            st.session_state.levels_meta = meta
            st.session_state.history_map = history_map
            st.success("Download completed. Review the contract status column for any missing history.")
        except Exception as exc:
            st.error(f"Download could not be completed: {exc}")

frame = st.session_state.levels_df
meta = st.session_state.levels_meta
if frame is not None and meta is not None and not st.session_state.bhavcopy_df.empty:
    frame = apply_bhavcopy_fallback(frame, meta, st.session_state.history_map, st.session_state.bhavcopy_df)
    st.session_state.levels_df = frame

if frame is not None and meta is not None:
    st.divider()
    st.subheader("Market snapshot")
    c1, c2, c3, c4 = st.columns(4)
    c1.metric("NIFTY ATM", f"{meta['atm']:g}")
    c2.metric("Selected strikes", len(meta["selected_strikes"]))
    c3.metric("Contracts", len(frame))
    ok_count = int((frame["Status"] == "OK").sum())
    c4.metric("Contracts with history", f"{ok_count}/{len(frame)}")
    if "NSE Candles" in frame.columns:
        nse_filled = int((pd.to_numeric(frame["NSE Candles"], errors="coerce").fillna(0) > 0).sum())
        st.metric("Contracts supplemented by NSE", f"{nse_filled}/{len(frame)}")

    st.caption(
        f"Expiry: {meta['expiry']} · Historical window: {meta['from_date']} to {meta['to_date']} · "
        f"Previous week window: {meta['week_start']} to {meta['week_end']}"
    )

    tab_all, tab_ce, tab_pe, tab_missing = st.tabs(["All contracts", "CE only", "PE only", "Missing / errors"])
    with tab_all:
        st.dataframe(frame, use_container_width=True, hide_index=True)
    with tab_ce:
        st.dataframe(frame[frame["Side"] == "CE"], use_container_width=True, hide_index=True)
    with tab_pe:
        st.dataframe(frame[frame["Side"] == "PE"], use_container_width=True, hide_index=True)
    with tab_missing:
        st.dataframe(frame[frame["Status"] != "OK"], use_container_width=True, hide_index=True)

    csv_bytes = frame.to_csv(index=False).encode("utf-8-sig")
    st.download_button(
        "📄 Download CSV",
        data=csv_bytes,
        file_name="NIFTY_2WEEK_OPTION_LEVELS.csv",
        mime="text/csv",
    )
    st.caption("PDH/PDL = previous trading session high/low. PWH/PWL = previous completed trading week's high/low. NSE Bhavcopy fills only missing contract-days; same-date Kotak candles take priority. Upload multiple daily Bhavcopies to build a fuller two-week history.")
else:
    st.divider()
    st.subheader("Dashboard preview")
    preview = pd.DataFrame([
        {"Side": "CE", "Strike": "ATM - 20", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
        {"Side": "CE", "Strike": "ATM", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
        {"Side": "CE", "Strike": "ATM + 20", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
        {"Side": "PE", "Strike": "ATM - 20", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
        {"Side": "PE", "Strike": "ATM", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
        {"Side": "PE", "Strike": "ATM + 20", "PDH": "—", "PDL": "—", "PWH": "—", "PWL": "—"},
    ])
    st.dataframe(preview, use_container_width=True, hide_index=True)
    st.info("Enter your Consumer Key and click Fetch 82 contracts to populate the dashboard.")

st.warning(
    "Kotak historical data is available only for active contracts with valid Neo symbols. "
    "This dashboard cannot backfill expired contracts if Kotak does not return their history. "
    "The option-chain parser supports both documented instrument fields and the inst/abbreviated "
    "field names visible in your response. It does not place, modify or cancel orders."
)
st.caption("Keep your Consumer Key private. It is entered locally and is not stored in this source file.")
