# Security Policy

## Supported Versions

Meridian is an active native Android personal finance tracker and mobile security lab. Security fixes are applied to the `main` branch for the current release line:

| Version | Android API Support | Supported |
| :--- | :--- | :--- |
| `1.x` (`main`) | Android 8.0 (API 26) – API 37 | Yes |

---

## Reporting a Vulnerability

**Please do not report security vulnerabilities in public GitHub issues.**

Private Vulnerability Reporting is enabled on this repository. To report a potential security issue privately:

1. Open a private security advisory at:
   https://github.com/hector-espinoza/Meridian/security/advisories/new
2. Include as much detail as possible:
   - Affected file, class, or component (for example, `EnvelopeCryptoEngine`, `BiometricKeystoreManager`, `SqlCipherMigrator`, `MarketApiClient`)
   - Android version / API level, device or emulator model, and whether StrongBox or TEE was active
   - Clear reproduction steps or a proof-of-concept test case
   - Potential security impact and any suggested remediation

### Response Expectations
- **Acknowledgement:** Best-effort acknowledgement within **72 hours**.
- **Triage & Fix:** Confirmed vulnerabilities are patched on a private branch and released on `main` following coordinated disclosure.

---

## Threat Model & Scope

Meridian is designed to store **zero sensitive credentials** (no brokerage passwords, bank tokens, OAuth secrets, account numbers, or PII). Users can optionally enable full hardware-backed local encryption (**Vault Mode**) to protect their holdings and local EOD history.

### In Scope
We welcome reports covering:
- **Cryptographic weaknesses** in [`EnvelopeCryptoEngine`](app/src/main/java/com/meridian/finance/security/EnvelopeCryptoEngine.kt) or [`HardwarePepperManager`](app/src/main/java/com/meridian/finance/security/HardwarePepperManager.kt) (key derivation, IV/salt handling, AES-GCM authentication, hardware HMAC peppering, or key zeroization flaws).
- **Biometric & AuthZ bypasses** in [`BiometricKeystoreManager`](app/src/main/java/com/meridian/finance/security/BiometricKeystoreManager.kt), [`VaultSessionManager`](app/src/main/java/com/meridian/finance/security/VaultSessionManager.kt), or [`VaultLockScreen`](app/src/main/java/com/meridian/finance/ui/screens/VaultLockScreen.kt) (bypassing `BiometricPrompt.CryptoObject`, lock screen state, lockout cooldowns, or AuthZ re-verification gates).
- **Storage & migration leaks** in [`SqlCipherMigrator`](app/src/main/java/com/meridian/finance/security/SqlCipherMigrator.kt) or [`MeridianDatabase`](app/src/main/java/com/meridian/finance/data/local/MeridianDatabase.kt) (plaintext temp-file persistence, WAL data leakage, SQL injection, or backup/D2D extraction bypasses).
- **Ephemeral live data persistence** — any bug that writes volatile intraday quotes from [`LiveMarketMemoryStore`](app/src/main/java/com/meridian/finance/data/repository/LiveMarketMemoryStore.kt) to disk prior to market close.
- **Network & manifest hardening issues** — cleartext traffic regressions, TLS trust-anchor bypasses, or unintended exported Android components.

### Out of Scope
- **Unencrypted Standard Mode:** When a user has explicitly left optional Vault Encryption disabled, local Room files rely on standard Android OS sandboxing and File-Based Encryption (FBE).
- **Compromised / Rooted Runtime Attacks While Unlocked:** Once a user unlocks the vault on a rooted device, an attacker with live root memory introspection can read active UI/RAM state during the unlocked session.
- **Forgotten PIN Recovery:** Vault PINs are never stored and cannot be recovered by design (zero-knowledge local vault).
- **Third-Party Public Market Data:** Availability or pricing inaccuracies from upstream public market/FX endpoints (Yahoo Finance, ExchangeRate-API, Frankfurter).

### Accepted Risks & Design Trade-offs
- **TLS Certificate Pinning (`java/android/missing-certificate-pinning`):** Meridian intentionally does **not** pin TLS certificates for its outbound HTTPS requests in [`MarketApiClient`](app/src/main/java/com/meridian/finance/data/remote/MarketApiClient.kt) (`query1/query2.finance.yahoo.com`, `open.er-api.com`, `api.frankfurter.dev`, `nominatim.openstreetmap.org`, `api.census.gov`).
  - **Why:** These are third-party public APIs whose TLS certificates rotate on schedules outside Meridian's control; pinning them introduces brittle availability outages without meaningful security gain, because Meridian transmits **zero credentials, API keys, tokens, or PII** over the network.
  - **Mitigations in place:** [`network_security_config.xml`](app/src/main/res/xml/network_security_config.xml) and [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) strictly enforce HTTPS-only transport (`cleartextTrafficPermitted="false"`, `usesCleartextTraffic="false"`) and trust **system root CAs only** (blocking user-installed MitM CAs). All public HTTP requests also flow through a single `https://`-checked helper in `MarketApiClient`.
  - **SAST Tracking:** This single query is explicitly filtered in [`.github/codeql/codeql-config.yml`](.github/codeql/codeql-config.yml) while keeping the full `security-extended` CodeQL suite active.

---

## Automated Security Controls

This repository enforces the following automated security gates on `main`:
- **Branch Protection:** Direct pushes, force pushes, and branch deletions are blocked; PRs require green CI and SAST checks.
- **CodeQL SAST (`security-extended`):** Static dataflow and security analysis for Kotlin/Java on every push, PR, and weekly schedule.
- **Android Lint:** Automated manifest, backup, TLS, and Android API security checks on every build.
- **Secret Scanning & Push Protection:** GitHub Secret Scanning with Push Protection plus GitGuardian checks.
- **Dependabot:** Automated weekly dependency audits for Gradle and GitHub Actions.
