# Prosperity Option Data Downloader (Android)

## Confirmed requirements
- Kotak Neo; NIFTY and SENSEX.
- Strike presets mean strikes on each side of ATM: 20 + ATM + 20 (41 total), 30 + ATM + 30 (61 total), or 40 + ATM + 40 (81 total).
- CE, PE or Both; expiry and date-range selection.
- Historical candles and live option data; CSV / Excel export.
- Data and alerts only. No order placement.

## Architecture
Selected architecture: direct phone-to-Kotak integration. The native Android app will use Kotlin for REST requests and WebSocket streaming. Credentials must be stored using Android Keystore-backed secure storage. Never hard-code credentials or commit them to GitHub.

## Current status
This is a UI scaffold only. Buttons do not call Kotak yet, and no market data is fabricated. Next milestones:
1. Verify current official Kotak Neo REST/WebSocket authentication and endpoint contracts.
2. Implement secure credential entry and session handling.
3. Resolve expiry/option contracts and tokens, then subscribe to live CE/PE quotes.
4. Implement historical candle requests with documented date/interval constraints.
5. Save downloads locally and export CSV/XLSX.
6. Build and test an APK on a physical Android phone.

## Build
Open the android folder in Android Studio. Use JDK 17 and install Android SDK Platform 35. Android Studio can generate the Gradle wrapper during project setup if it is not present.

Never enter API keys, MPIN, TOTP secrets or session tokens into source files, GitHub issues, screenshots or chat.
