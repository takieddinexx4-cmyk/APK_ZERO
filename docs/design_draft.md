# APK ZERO — System Design Draft (Gate 2b + Gate 3 Goldfish-Resolved v1.1)

**Status:** Approved after Stateless Goldfish Review (v1.1)  
**Target:** Native Android (Kotlin 2.0.21, AGP 8.7.3, Compose BOM 2024.12.01, Min SDK 26, Target SDK 35)

---

## 1. Multi-Module Architecture (Acyclic Dependency Graph)

```text
apk-zero/
├── core-model/    (Pure Kotlin JVM library — zero Android dependencies)
│   └── Models: ApkMetadata, SplitApkInfo, AdFinding, AdNetworkSignature,
│       SignatureDatabase, Confidence, RiskLevel, RecommendedAction,
│       DependencyNode, DependencyGraph, CleanupMode, CleanupPlan,
│       ProcessingStage, ProcessingState, CleanupReport, SigningConfig,
│       IntegrityWarning, AppSettings, StorageStats
├── engine-apk/    (Android Library — depends ONLY on core-model)
│   ├── importer/    ApkImporter, SplitArchiveDetector, ZipSecurityGuard, CertExtractor
│   ├── detector/    MultiSignalAdDetector, IntegrityGuardDetector, FalsePositiveFilter
│   ├── dependency/  DependencyGraphAnalyzer, RiskScorer
│   ├── modifier/    ManifestAdModifier (ARSCLib), DexAdStubber (smali-dexlib2), AssetStripper
│   ├── builder/     AlignedZipWriter, StreamingApkRebuilder
│   └── signer/      ApkZeroSigner (apksig), KeystoreManager (AES-GCM encrypted PKCS12)
├── core-data/     (Android Library — depends ONLY on core-model)
│   ├── db/          ApkZeroDatabase (Room), ScanHistoryDao, CleanupHistoryDao, Entities
│   ├── prefs/       SecureSettingsStore (DataStore + Android Keystore AES-GCM cipher)
│   ├── storage/     SafStorageManager, BackupManager, StorageGuard (StatFs)
│   └── signatures/  SignatureRepository, SignatureUpdater (versioned JSON + SHA-256 + rollback)
├── ui-design/     (Android Library — Jetpack Compose Material 3, depends on core-model)
│   ├── theme/       Color, Type, Theme (Dark Midnight Navy + Light Frost)
│   ├── components/  GlassCard, GlowingButton, RiskBadge, ConfidenceChip, StageStepper
│   └── brand/       ApkZeroLogo (Shield + Zero Prism Vector), AnimatedScannerRing
└── app/           (Android Application — wires all 4 modules via Hilt)
    ├── di/          Hilt modules (DatabaseModule, EngineModule, StorageModule)
    ├── service/     ApkProcessingWorker (WorkManager + ForegroundInfo specialUse)
    ├── install/     ApkSessionInstaller (PackageInstaller for single & split APKs)
    ├── navigation/  ApkZeroNavHost (9 screens)
    └── ui/          9 feature screens + ViewModels
```

---

## 2. End-to-End Data Flow (Goldfish-Hardened)

1. **Import (`ApkImporter` + `ZipSecurityGuard`):**
   - Receives SAF `Uri` (from file picker or `ACTION_SEND`/`ACTION_VIEW` share intent).
   - Runs `StorageGuard.requireFreeSpace(apkSizeBytes * 2.5)` via `StatFs` to prevent `ENOSPC`.
   - Streams directly on `Dispatchers.IO` into immutable backup `filesDir/backups/<sessionId>/original.apk` (single copy — no redundant `workspace/original.apk` duplication).
   - For `.apks`/`.xapk` bundles: extracts splits via `ZipSecurityGuard` (canonical Zip-Slip check, max 50,000 entries, 2 GB decompressed counting-stream cap, max 100:1 compression ratio, duplicate entry rejection, encrypted entry detection). Validates matching `packageName` and `versionCode` across all splits, and detects `Android/obb/*.obb` files to warn the user (Android 11+ Scoped Storage prohibits auto-writing OBBs; offers OBB export).
   - Parses `AndroidManifest.xml` via isolated `ARSCLib` `ResXmlDocument` stream (never loads full `resources.arsc` DOM into RAM). Enumerates DEX count, ABIs, native `.so` files, components, permissions, and extracts signing cert SHA-256 via `apksig`.

2. **Detect (`MultiSignalAdDetector` + `IntegrityGuardDetector`):**
   - Accepts `SignatureDatabase` (`core-model`) injected from `SignatureRepository`.
   - Runs 4 streaming passes:
     1. Manifest pass (`ResXmlDocument` stream): activities, services, receivers, providers, `<meta-data>`, `<uses-permission>`.
     2. Archive entry pass (`ZipFile`): `lib/*/*.so`, `assets/*`, `res/*`.
     3. Per-DEX sequential pass (`com.android.tools.smali:smali-dexlib2:3.0.9`): opens one `classesN.dex` at a time via temp file, scans class descriptors, method/field references, SDK init hooks, and string pool for known ad domains, then releases the DEX before reading the next.
     4. Integrity & Re-signing Impact pass: flags Play Integrity, Google Play Licensing (LVL), SafetyNet, Google Play Billing, Huawei IAP as **PROTECTED — DO NOT MODIFY**, and warns on SHA-1 certificate-bound SDKs (Google Sign-In, Google Maps, Firebase App Check) that may break purely from re-signing.
   - `FalsePositiveFilter`: excludes analytics (`firebase.analytics`, `amplitude`), crash reporters (`crashlytics`, `sentry`), auth (`firebase.auth`, `google.android.gms.auth`), billing (`billingclient`), and core HTTP (`okhttp3`, `retrofit2`) unless explicit multi-signal ad evidence (≥2 independent signal categories) confirms an ad-specific sub-component.

3. **Ad-Scoped Dependency Analysis (`DependencyGraphAnalyzer`):**
   - Rather than holding a global 150k-class DEX graph in RAM, collects candidate ad symbols first, then performs a single streaming pass over each DEX recording **only** edges `(caller -> adCallee)` where `adCallee` belongs to a detected ad SDK.
   - Scores risk:
     - `SAFE`: Manifest ad components with `inDegree == 0` (excluding `APPLICATION_ID` meta-data unless init provider is also neutralized), or unreferenced ad assets.
     - `MODERATE`: Ad SDK classes referenced only through standard lifecycle/init hooks (`inDegree` 1–2).
     - `HIGH`: Native `.so` libraries or DEX classes with deep app-code references (`inDegree >= 3` or non-void return types).

4. **Modify & Rebuild (`StreamingApkRebuilder` + `AlignedZipWriter`):**
   - **Consent Gate:** Enforces `CleanupPlan.userConsentConfirmed == true`.
   - **Safe Mode (default):** Applies only `HIGH` confidence + `SAFE` risk + zero unresolved external dependents. Does not delete `res/*` files referenced in `resources.arsc` or `APPLICATION_ID` `<meta-data>` without neutralizing its init provider.
   - **Advanced Mode:** Applies user-selected findings; requires explicit secondary confirmation for `HIGH`-risk items (`.so` removal or DEX method stubbing via `DexRewriter` returning safe defaults by return type).
   - **Cooperative Cancellation:** Checks `coroutineContext.ensureActive()` between every ZIP entry and DEX file, deleting `*.tmp` files in `finally` on cancellation or error.
   - **Aligned Streaming ZIP (`AlignedZipWriter`):**
     - Strips old `META-INF/*.SF`, `META-INF/*.RSA`, `META-INF/*.DSA`, `META-INF/*.EC`, `META-INF/MANIFEST.MF`.
     - Copies unmodified `STORED` entries directly using `ZipFile` CRC32/size (zero RAM buffering); computes CRC32 via temp file + 64 KB buffer for modified `STORED` entries.
     - Aligns `resources.arsc` (`STORED`, 4-byte aligned) and uncompressed `.so` files (`STORED`, 16KB / `16384`-byte aligned, satisfying both 4KB and Android 15 16KB page sizes; keeps compressed `.so` files `DEFLATED` if `extractNativeLibs="true"`).
     - Uses valid ZIP extra-field padding (`0xD935` Android alignment tag or valid zero-length padding field) tracked by a `CountingOutputStream` before signing.

5. **Sign, Verify & Install (`ApkZeroSigner` + `ApkSessionInstaller`):**
   - **Keystore Strategy:** Default in-app RSA-2048 key stored as an encrypted **PKCS#12** file in `filesDir/keystore/` (encrypted via Android Keystore AES-256-GCM master key; excluded from Auto-Backup in `data_extraction_rules.xml`), ensuring 100% `apksig` v1+v2+v3 compatibility and user exportability. Supports user-imported `.p12`/`.bks` keystores natively and surfaces clear conversion guidance for desktop `.jks` files (since Android lacks a built-in JKS provider).
   - **Signing:** Passes `RandomAccessFile`-backed `File` to `ApkSigner.Builder` with `setV1SigningEnabled(true)`, `setV2SigningEnabled(true)`, `setV3SigningEnabled(true)`, and `setMinSdkVersion(parsedMinSdk)`. Signs **all** splits in a split-APK set with the exact same key and re-packages cleaned splits into `.apks` for Export/Share.
   - **Verification:** Always runs `ApkVerifier.Builder(outputFile).build().verify()` and computes SHA-256 digest before renaming `*.tmp` to final output.
   - **Install:** `ApkSessionInstaller` checks `canRequestPackageInstalls()`, streams single or multiple split APKs via `PackageInstaller.Session.openWrite()` + `fsync()`, and commits with an **explicit** `Intent` + `PendingIntent.FLAG_MUTABLE` (API 34+ compliant) and `RECEIVER_NOT_EXPORTED`.
   - **FileProvider:** Scoped strictly to `filesDir/exports/` via `res/xml/file_paths.xml`.

6. **Background Processing (`ApkProcessingWorker`):**
   - Uses `WorkManager` with unique work name `"apk_clean_$sessionId"` (surviving process death; `CleanupPlan` persisted in Room rather than WorkManager's 10 KB `Data` limit).
   - Runs as Foreground Service with `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`) for Android 14/15 compliance without hitting `dataSync` 6-hour limits, plus `POST_NOTIFICATIONS` on API 33+.

---

## 3. Gate 3 Goldfish Review Resolution Summary

| Finding | Severity | Resolution Applied in v1.1 |
| :--- | :--- | :--- |
| Full-APK DEX graph & `resources.arsc` DOM OOM on 200 MB+ APKs | CRITICAL | Replaced with ad-scoped reverse-reference index, isolated `ResXmlDocument` manifest stream, sequential per-DEX scanning, and temp-file streaming CRC32. |
| Android 15 `dataSync` FGS timeout & API 34 `PackageInstaller` implicit `PendingIntent` crash | CRITICAL | Switched to `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` + explicit `Intent` with `FLAG_MUTABLE` + `RECEIVER_NOT_EXPORTED` + `canRequestPackageInstalls()` gate. |
| Android lacks native `JKS` provider & `EncryptedSharedPreferences` deprecation | CRITICAL | Default in-app key stored as AES-GCM-encrypted PKCS#12 (exportable + `apksig` v1/v2/v3 compatible); DataStore + Android Keystore AES-GCM replaces `EncryptedSharedPreferences`; excluded from Auto-Backup. |
| Split-APK OBB handling & multi-split validation | CRITICAL | Added split `packageName`/`versionCode` consistency check, OBB detection warning + export, and `.apks` re-packaging. |
| Zip-bomb, duplicate entries & invalid ZIP extra-field padding | CRITICAL | Upgraded `ZipSlipGuard` to `ZipSecurityGuard` (entry cap, counting-stream byte cap, ratio check, duplicate rejection, encrypted detection) and valid ZIP extra-field alignment headers. |
| Circular `core-data` → `engine-apk` dependency | MEDIUM | Made both `core-data` and `engine-apk` depend strictly on `core-model`; wired via Hilt in `app`. |
| 4× storage amplification & `FileProvider` exposure | MEDIUM | Single backup copy (`backups/<sessionId>/original.apk`), `StatFs` 2.5× pre-flight check, `FileProvider` scoped strictly to `filesDir/exports/`. |
| SHA-1-bound SDK warnings & `APPLICATION_ID` crash guard | MEDIUM | Added Google Sign-In / Maps / App Check re-signing warnings in `IntegrityGuardDetector` and Safe Mode guard for `APPLICATION_ID`. |
