# Prosperity Option Data Downloader (Android)

## Confirmed requirements
- Kotak Neo as the data source.
- NIFTY and SENSEX.
- Strike presets mean strikes on each side of ATM: 20 + ATM + 20 (41 strike prices), 30 + ATM + 30 (61), or 40 + ATM + 40 (81).
- CE, PE or Both.
- Expiry selection from Kotak's Expiries API.
- Historical candles and live option-price streaming.
- CSV export for option-chain snapshots, historical candles and captured live ticks.
- Data and alerts only. No order placement, modification or cancellation.

## Current implementation
- Native Android Kotlin + Jetpack Compose project under this directory.
- Kotak Neo TOTP login followed by MPIN validation.
- Expiry discovery and option-chain retrieval through the documented REST endpoints.
- Option-chain count is rounded up to the next multiple of 10, then filtered around the ATM contract to the selected strikes on each side.
- Live market-data WebSocket connection using Kotak's feedUrl, native_batch format and Mini Touch Line packet decoding for LTP.
- Historical candle requests for each selected option contract and CSV file export through Android's document picker.
- API access token, TOTP, MPIN and returned session data are kept in app memory only in this version. TOTP and MPIN are cleared after login. Sensitive fields are masked. No credentials or sessions are written to the repository or persistent app storage.

## Important Kotak API limitations
- Historical candles are returned only for active contracts with a valid Neo symbol. Expired/delisted option contracts may not be downloadable through this endpoint.
- Maximum date range depends on interval: 1/3/5-minute = 30 days; 10/15-minute = 60 days; 30/60-minute = 90 days; daily/weekly = 180 days.
- Candle rows are positional: timestamp, open, high, low, close, volume, open interest. Kotak documents the OI position as not yet populated in this phase.
- The app requests historical data contract-by-contract. Large 40-strike CE+PE downloads can take time and may be affected by API throttling or data permissions.
- Live streaming currently decodes Mini Touch Line LTP ticks. It does not yet save live ticks automatically to persistent storage; use the in-app CSV export while the session is running. Reconnection and background-service support remain future work.
- CSV files can be opened in Excel. Native XLSX workbook export is not yet implemented.

## Build and test
- Open this android directory in Android Studio.
- Use JDK 17, Android Gradle Plugin 8.9.1, Gradle 8.11.1 and Android SDK Platform 35.
- A GitHub Actions workflow is included at .github/workflows/android-build.yml to assemble a debug APK and upload it as a workflow artifact when Actions runs.
- This source has not yet been verified by a successful Android build or a live Kotak account test. Do not treat the APK as production-ready until it builds and passes login, option-chain, historical and live-feed tests on a real device.

## Security
- Never paste the API access token, MPIN, TOTP seed, live TOTP or session tokens into GitHub, issues, screenshots or chat.
- This first app version does not persist broker credentials. Closing the app clears the in-memory session.
- Keep the phone protected with its screen lock. Do not distribute a build containing another person's credentials.

## Official API references
- Authentication: https://github.com/Kotak-Neo/Kotak-Neo/blob/main/docs/authentication.md
- Expiries: https://github.com/Kotak-Neo/Kotak-Neo/blob/main/docs/market-data-apis/expiries.md
- Option chain: https://github.com/Kotak-Neo/Kotak-Neo/blob/main/docs/market-data-apis/option-chain.md
- Historical candles: https://github.com/Kotak-Neo/Kotak-Neo/blob/main/docs/market-data-apis/historical-data.md
- Market-data WebSocket: https://github.com/Kotak-Neo/Kotak-Neo/blob/main/docs/market-data-apis/websocket.md
