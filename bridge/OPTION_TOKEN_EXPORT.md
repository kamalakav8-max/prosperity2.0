# Export NIFTY CE/PE instrument tokens

Run this from PowerShell in the `bridge` folder after installing the project requirements:

```powershell
$env:KOTAK_CHAIN_COUNT = "20"
python .\export_option_tokens.py
```

The script uses the existing Kotak Neo SDK authentication flow and the official option-chain API. It extracts the exchange segment and instrument token from each contract's `neoSymbol` (the API format is `segment|token`) and writes the result to the local `option_tokens.json` file.

The output includes CE/PE side, strike, expiry, trading symbol, exchange segment, token and complete `neo_symbol`. It does not place orders. The output file is intentionally local and should not be committed to GitHub.

To request historical candles later, the SDK method is:

```python
client.historical_data(
    neosymbol="nse_fo|INSTRUMENT_TOKEN",
    interval="5min",
    from_date="YYYY-MM-DD",
    to_date="YYYY-MM-DD",
)
```

Use the exact `neo_symbol` from the export. Kotak's current historical-data documentation supports `1min`, `3min`, `5min`, `10min`, `15min`, `30min`, `60min`, `D` and `W`. Historical access is limited to active contracts; expired or delisted contracts may not return candles.
