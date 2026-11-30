# APK ZERO

**CLEAN APK. PURE EXPERIENCE.**

APK ZERO is a local, offline-first native Android developer and privacy auditing tool (Kotlin 2.0, Jetpack Compose, Material 3, Min SDK 26 / Target SDK 35). It analyzes APK, APKS, and XAPK packages on-device to identify embedded advertising SDKs, permissions, native libraries, assets, and endpoints—and, strictly for packages the user owns or has authorization to modify, produces a cleanly rebuilt, aligned, and re-signed build.

---

## Intended Use & Built-In Safeguards

- **Intended Use:** Developers auditing or removing ad SDKs from first-party or authorized client apps, open-source app maintenance, and offline privacy education.
- **Strictly Out of Scope:** APK ZERO never bypasses DRM, Google Play Licensing (LVL), Play Integrity, SafetyNet, Google Play Billing, authentication, or anti-cheat mechanisms.
- **Built-In Safeguards:**
  - Mandatory ownership/permission confirmation dialog before every cleanup.
  - `IntegrityGuardDetector` flags licensing, integrity, billing, and SHA-1 certificate-pinned SDKs as `PROTECTED` and leaves them untouched.
  - Original APK is never overwritten; an immutable backup copy is preserved for one-tap restore.
  - Results screen explicitly notes that a rebuilt APK carries a new cryptographic signature and may require uninstalling the original app first.

---

## Architecture (5 Gradle Modules)

```text
apk-zero/
├── .github/workflows/   # android-build.yml, unpack-zip.yml
├── docs/                # EGM + Awesome REA Gate 1–3 specs (evidence_ledger, concepts_brief, design_draft, assumptions)
├── core-model/          # Pure Kotlin JVM models (zero Android deps)
├── engine-apk/          # Importer, ZipSecurityGuard, MultiSignalAdDetector, DependencyGraphAnalyzer,
│                        # ManifestAdModifier (ARSCLib), DexAdStubber (smali-dexlib2),
│                        # AlignedZipWriter (4B arsc / 16KB .so), ApkZeroSigner (apksig v1+v2+v3)
├── core-data/           # Room DB, DataStore + Android Keystore AES-GCM, SAF/BackupManager, SignatureRepository + rollback
├── ui-design/           # Midnight Navy Glassmorphism design system, Shield+Zero vector logo, RenderEffect blur + fallback
└── app/                 # Hilt DI, WorkManager + specialUse Foreground Service, PackageInstaller, Navigation, 9 screens (EN/AR RTL)
```

---

## Build & CI/CD

### Local Build (Android Studio / CLI)
Requires **JDK 17** and Android SDK Platform 35.
```bash
gradle testDebugUnitTest lintDebug assembleDebug
```

### GitHub Actions CI/CD
- **`.github/workflows/android-build.yml`**: Runs JDK 17 + Gradle 8.10.2 with caching, executes `testDebugUnitTest`, `lintDebug`, `assembleDebug`, and `assembleRelease`, signs the release APK automatically if `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` secrets are configured (otherwise uploads unsigned release + signed debug), and attaches APKs to GitHub Releases on `v*` tags.
- **`.github/workflows/unpack-zip.yml`**: Safely extracts an uploaded `.zip` in the repo root (blocking Zip-Slip path traversal and flattening a single wrapper folder), commits the unpacked tree, deletes the `.zip`, and triggers `android-build.yml`.

---

## Known Limitations

1. **Android ART JKS Provider:** Android does not ship a native `JKS` keystore provider. Default signing uses an Android-Keystore AES-GCM encrypted PKCS#12 (`.p12`) keystore. Users importing desktop `.jks` files should convert them via `keytool -importkeystore -srckeystore app.jks -destkeystore app.p12 -deststoretype PKCS12`.
2. **XAPK OBB Files on Android 11+:** Due to Scoped Storage, apps cannot automatically write to `/sdcard/Android/obb/`. APK ZERO detects OBB files inside `.xapk` bundles and warns the user rather than silently dropping them.
3. **SHA-1 Certificate-Pinned SDKs:** Re-signing any APK with a new key changes its SHA-1 fingerprint, which can affect Google Sign-In, Google Maps, or Firebase App Check in third-party builds. `IntegrityGuardDetector` warns proactively when these SDKs are present.
4. **Reference Archives:** See `docs/evidence_ledger.md` and `docs/assumptions.md` for details on the clean-room signature database reconstruction (`ad_signatures_v1.json`, 22 ad networks).
