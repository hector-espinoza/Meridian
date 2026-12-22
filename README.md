# Meridian — Android Personal Finance Tracker & Security Lab

[![Android CI & Security Lint](https://github.com/hector-espinoza/Meridian/actions/workflows/android-ci.yml/badge.svg)](https://github.com/hector-espinoza/Meridian/actions/workflows/android-ci.yml)
[![CodeQL SAST](https://github.com/hector-espinoza/Meridian/actions/workflows/codeql.yml/badge.svg)](https://github.com/hector-espinoza/Meridian/actions/workflows/codeql.yml)

**Meridian** is a modern, native **Android** personal finance application built with **Kotlin** and **Jetpack Compose (Material 3)**. Beyond tracking portfolio performance and long-term forecasts, this project serves as a hands-on engineering lab for exploring and testing modern Android **data encryption, PIN-based key derivation, hardware-backed biometric AuthN/AuthZ, and privacy-first storage architectures**.

---

## Target Platform

- **Platform:** Android Native (`minSdk 26` / Android 8.0 Oreo → `compileSdk/targetSdk 37`)
- **Language & UI:** Kotlin 2.4, AGP 9.5 (built-in Kotlin), Jetpack Compose, Material 3 (Dark-first Obsidian Emerald + Light/System + 5 palettes including Material You on Android 12+)
- **Hardware Security Targets:**
  - **Android Keystore TEE** (API 26+) and **StrongBox** (API 28+, opportunistic with automatic TEE fallback)
  - **Class 3 Strong Biometrics** (`BiometricManager.Authenticators.BIOMETRIC_STRONG` — fingerprint / Class 3 3D face)

---

## What the App Does

- **Dashboard:** Interactive, touch-scrubbable spline area chart across 10 timeframes (`Live`, `1D`, `5D`, `1M`, `3M`, `6M`, `YTD`, `1Y`, `5Y`, `MAX`), portfolio statistics, asset-class allocation bar, and a filterable holdings breakdown table (Stocks/ETFs, Crypto, Cash/HYSA, Bonds/Custom).
- **Live Currency Conversion:** One-tap `USD ⇄ Target Currency` switch (defaulting to `MXN`, configurable in Profile across 9 target currencies) with live exchange rates pulled from public endpoints (`open.er-api.com` + `api.frankfurter.dev/v1`).
- **Forecast:** Compound growth projections across `1Y`–`30Y` horizons with conservative/base/optimistic confidence bands, an interactive monthly contribution slider, doubling time, and per-asset future breakdown.
- **Profile & Live Projections:** Add/edit/remove holdings with public Yahoo Finance ticker autocomplete and live 5-year historical CAGR lookup (no API keys or brokerage logins required).
- **Ephemeral Live Data + Daily Closed-Market DB:** Intraday/live quotes stay strictly in RAM (`LiveMarketMemoryStore`) and are never written to disk; official daily closing prices sync into Room once per day after 4:15 PM ET via `WorkManager` (with automatic multi-day catch-up backfill when unlocked after long absences).

---

## Security Capabilities Explored & Tested

Meridian is designed around **zero sensitive credential storage** (no brokerage passwords, bank tokens, PII, or cloud backups) while letting users opt into full hardware-backed local encryption. See [SECURITY.md](SECURITY.md) for the full threat model, in-scope guarantees, and private vulnerability reporting process.

| Capability | Implementation in Meridian | Why / What It Tests |
| :--- | :--- | :--- |
| **Envelope Encryption** | [`EnvelopeCryptoEngine.kt`](app/src/main/java/com/meridian/finance/security/EnvelopeCryptoEngine.kt) | A random 256-bit **DEK** encrypts the database; the DEK is independently wrapped in a **PIN slot** and an optional **Biometric slot**. Rotating a PIN only re-wraps the DEK without re-encrypting the database. |
| **PIN Key Derivation (KDF) + Hardware Pepper** | [`HardwarePepperManager.kt`](app/src/main/java/com/meridian/finance/security/HardwarePepperManager.kt) + `PBKDF2WithHmacSHA256` (210,000 rounds + 128-bit salt) + `AES/GCM/NoPadding` | Mixes a non-exportable `AndroidKeyStore` `HmacSHA256` hardware pepper into the 6-digit PIN before PBKDF2 so stolen files cannot be brute-forced offline on GPUs. Wrong PINs fail GCM auth (`AEADBadTagException`) with progressive lockout backoff; lock screen uses a zeroizable `CharArray` buffer instead of immutable `String`s. |
| **Crypto-Bound Biometrics (AuthN + Encryption)** | [`BiometricKeystoreManager.kt`](app/src/main/java/com/meridian/finance/security/BiometricKeystoreManager.kt) | Binds an `AndroidKeyStore` AES-256-GCM key to `BiometricPrompt.CryptoObject` with `AUTH_BIOMETRIC_STRONG`, per-use authentication (`timeout = 0`), and `setInvalidatedByBiometricEnrollment(true)`. Hardware enforces decryption rather than a bypassable UI boolean. |
| **Action Authorization (AuthZ)** | [`SecurityDialogs.kt`](app/src/main/java/com/meridian/finance/ui/components/SecurityDialogs.kt) | Requires fresh PIN verification before high-impact actions (decrypting the database, rotating the vault PIN, or wiping encrypted holdings). |
| **Database Encryption at Rest & Live Migration** | [`MeridianDatabase.kt`](app/src/main/java/com/meridian/finance/data/local/MeridianDatabase.kt) & [`SqlCipherMigrator.kt`](app/src/main/java/com/meridian/finance/security/SqlCipherMigrator.kt) | Uses **SQLCipher (`net.zetetic:sqlcipher-android`)** for full AES-256 SQLite encryption, with `PRAGMA wal_checkpoint(TRUNCATE)`, lossless atomic opt-in/opt-out migration (`sqlcipher_export`), and guaranteed temp-file cleanup on error. |
| **Session Lifecycle & RAM Zeroization** | [`VaultSessionManager.kt`](app/src/main/java/com/meridian/finance/security/VaultSessionManager.kt) | Keeps the unwrapped DEK strictly in RAM while unlocked; locking or exceeding the background auto-lock timeout (`ProcessLifecycleOwner`) closes the SQLCipher DB, zeroes DEK bytes in memory, and clears volatile live market quotes. |
| **Vault-Aware Sync & 30+ Day Catch-Up** | [`MarketCloseSyncWorker.kt`](app/src/main/java/com/meridian/finance/data/worker/MarketCloseSyncWorker.kt) & [`PortfolioRepository.kt`](app/src/main/java/com/meridian/finance/data/repository/PortfolioRepository.kt) | Background sync never attempts to bypass a locked vault; unlocking after 1 day, 30 days, or months away automatically backfills every missed closed trading day. |
| **Network, Screen & Backup Hardening** | [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml), [`network_security_config.xml`](app/src/main/res/xml/network_security_config.xml), [`data_extraction_rules.xml`](app/src/main/res/xml/data_extraction_rules.xml) | Enforces `usesCleartextTraffic="false"` (HTTPS + system CAs only), `FLAG_SECURE` (blocks screenshots & recents thumbnails), `allowBackup="false"`, and Android 12+ `dataExtractionRules` blocking cloud and device-to-device transfers. |

---

## Project Structure

```text
app/src/main/java/com/meridian/finance/
├── data/
│   ├── local/        # Room entities, DAO, SQLCipher-capable MeridianDatabase, DataStore preferences
│   ├── remote/       # Public Yahoo Finance & live FX API client
│   ├── repository/   # LiveMarketMemoryStore (RAM-only) & PortfolioRepository (EOD catch-up)
│   └── worker/       # Vault-aware daily post-market-close WorkManager sync
├── domain/
│   ├── model/        # Holdings, timeframes, FX, forecast models
│   └── calculator/   # Market-close boundary math, CAGR, valuations, compound forecasts
├── security/
│   ├── EnvelopeCryptoEngine.kt      # Hardware-peppered PBKDF2 + AES-256-GCM DEK wrapping & zeroization
│   ├── HardwarePepperManager.kt     # Non-exportable AndroidKeyStore HMAC-SHA256 PIN pepper
│   ├── BiometricKeystoreManager.kt  # AndroidKeyStore StrongBox/TEE + BiometricPrompt.CryptoObject
│   ├── SqlCipherMigrator.kt         # WAL-checkpointed lossless plaintext <-> SQLCipher migration
│   ├── VaultMetadataStore.kt        # Non-secret wrapped key slots & lockout metadata
│   └── VaultSessionManager.kt       # DEK session lifecycle, AuthN/AuthZ, auto-lock
└── ui/
    ├── components/   # Animated spline chart, currency switch bar, security dialogs
    ├── screens/      # Dashboard, Forecast, Profile, VaultLockScreen
    └── theme/        # Material 3 dark-first obsidian theme & 5 palettes
```

---

## Building & Testing

### Prerequisites
- Android Studio (or JDK 21 and Android SDK Platform 37.2)
- Android 8.0+ (API 26+) device or emulator (with fingerprint enrolled in emulator/device settings to test hardware `CryptoObject` unlock)

### Build Debug APK & Run Unit Tests
```bash
./gradlew testDebugUnitTest assembleDebug
```

Unit tests verify:
- [`EnvelopeCryptoEngineTest.kt`](app/src/test/java/com/meridian/finance/EnvelopeCryptoEngineTest.kt): PBKDF2 + AES-GCM round-trips, wrong-PIN & tamper rejection (`AEADBadTagException`), hardware cipher wrapping, PIN rotation, RAM zeroization, lockout cooldowns, and 30-day/multi-month backfill range selection.
- [`PortfolioCalculatorTest.kt`](app/src/test/java/com/meridian/finance/PortfolioCalculatorTest.kt): Market-close EOD boundaries, CAGR calculations, FX valuations, all 10 time ranges, multi-horizon forecasts, and WorkManager scheduling.

### Install on a Connected Device / Emulator
```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

---

## Releases & Build Provenance Verification

Pushing a SemVer tag (e.g., `v0.1.0` or `v1.0.0`) automatically runs [`.github/workflows/release.yml`](.github/workflows/release.yml), which:
1. Runs unit tests and Android Lint.
2. Builds the APK (R8-minified signed release APK if repository signing secrets are configured, or an installable debug-signed APK while still verifying R8 compilation).
3. Publishes the APK and `SHA256SUMS.txt` on the [GitHub Releases](https://github.com/hector-espinoza/Meridian/releases) page with an auto-generated changelog.
4. Signs a **SLSA Build Provenance Attestation** linking the APK back to its exact commit and workflow run.

Verify any downloaded release APK locally:
```bash
sha256sum -c SHA256SUMS.txt
gh attestation verify meridian-v0.1.0-debug.apk --repo hector-espinoza/Meridian
```

To enable signed release APKs later, add these four encrypted **GitHub Actions Repository Secrets** (never commit keystores to Git):
- `MERIDIAN_KEYSTORE_BASE64` — Base64-encoded `.jks` / `.keystore` file
- `MERIDIAN_KEYSTORE_PASSWORD` — Keystore password
- `MERIDIAN_KEY_ALIAS` — Signing key alias
- `MERIDIAN_KEY_PASSWORD` — Key password

