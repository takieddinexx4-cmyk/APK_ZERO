# APK ZERO — Evidence Ledger & Android Runtime Feasibility Matrix (Gate 1: REA Reconstruction Loop)

> **Methodology:** [Awesome REA](https://awesomerea.com/) / [REA](https://github.com/morluto/rea) Reconstruction Loop (*Understand Before You Rebuild → Follow the Evidence → Build, Test, Compare*).  
> **Scope:** Clean-room, local, on-device Android APK ad-SDK auditor and cleaner (Min SDK 26 / Target SDK 35).

---

## 1. Reference Archive Audit

The project brief references two desktop-oriented archives (`APK-Purifier-main.zip` and `Remove-Android-app-ads--master.zip`) for algorithm and signature-pattern inspiration.

| Reference Source | Availability Status | Audit Outcome | Evidence Tag |
| :--- | :--- | :--- | :--- |
| `APK-Purifier-main.zip` (`ad_classes.txt`, `ad_domains.txt`, manifest/permission/res/assets rules) | Not attached in workspace filesystem and not indexed as a public GitHub mirror during audit. | Clean-room signature schema and multi-signal detection algorithms designed from primary Android SDK documentation and standard AOSP/smali conventions. Desktop shell/Python scripts are **not** ported. | `unresolved` (local archive absent; logged in `docs/assumptions.md`) |
| `Remove-Android-app-ads--master.zip` (`ad_patterns.json`, `smali_classes`, `smali_urls`, `pattern_updater.py`) | Not attached in workspace filesystem and not indexed as a public GitHub mirror during audit. | Replaced desktop `pattern_updater.py` with an Android-native JSON signature database (`ad_signatures_v1.json`) plus a versioned Room/SAF updater with SHA-256 checksum verification and atomic rollback. | `unresolved` (local archive absent; logged in `docs/assumptions.md`) |

---

## 2. Capability Evidence Ledger

| Capability / Component | Primary Source / Verification | Desktop-Only vs. Android ART Reusable | Status |
| :--- | :--- | :--- | :--- |
| Binary `AndroidManifest.xml` & `resources.arsc` parsing and editing | [REAndroid/ARSCLib](https://github.com/REAndroid/ARSCLib) (`io.github.reandroid:ARSCLib:1.4.0` on [Maven Central](https://mvnrepository.com/artifact/io.github.reandroid/ARSCLib/versions)) | **ART-compatible** pure Java library based on AOSP `ResourceTypes.h`. Replaces desktop `aapt`/`aapt2` and `apktool`. | `answered` |
| DEX bytecode inspection & targeted method stubbing | [Google Smali / dexlib2](https://mvnrepository.com/artifact/com.android.tools.smali/smali-dexlib2) (`com.android.tools.smali:smali-dexlib2:3.0.9` on Google Maven) | **ART-compatible** Java library (`com.android.tools.smali.dexlib2.*`). Replaces desktop `jadx-cli` and `baksmali` CLI invocations. Requires streaming per-DEX loading and heap guards on mobile. | `answered` |
| APK signing (v1 JAR + v2 + v3) and signature verification | `com.android.tools.build:apksig:8.7.3` (Google Maven) | **ART-compatible** pure Java library. Replaces desktop `apksigner` CLI and `jarsigner`. | `answered` |
| ZIP streaming, entry alignment (4-byte `resources.arsc`, 4KB/16KB `.so`), Zip-Slip guard | Pure-Kotlin streaming ZIP engine (`ZipFile` / custom aligned `ZipOutputStream` extra-field padding) | **ART-compatible**. Replaces desktop native `zipalign` binary which cannot be executed reliably across Android SELinux/W^X restrictions. | `answered` |
| Split-APK container handling (`.apks`, `.xapk`) | Standard ZIP container parsing + Android `PackageInstaller.Session` multi-APK commit API | **ART-compatible**; all splits must be signed with the exact same signing key before installation. | `answered` |
| Signature DB (`ad_signatures_v1.json`, 20+ ad networks) | Publicly documented SDK package prefixes, manifest components, permissions, native `.so` names, and ad endpoints (AdMob, Meta Audience Network, Unity Ads, AppLovin, Pangle, Mintegral, ironSource, Vungle/Liftoff, Chartboost, InMobi, Tapjoy, Yandex, Tencent GDT, Kuaishou, Baidu, Xiaomi, Huawei, OPPO, Fyber/DT, Start.io, Mediation adapters) | **Reusable data**: Stored as versioned JSON asset + Room/SAF-backed updateable store with rollback. | `answered` |
| Integrity / Licensing / DRM protection guard | Detection of Play Integrity (`com.google.android.play.core.integrity`), Google Play Licensing / LVL (`com.android.vending.licensing`), SafetyNet, Google Play Billing (`com.android.billingclient`), and Huawei IAP | **Mandatory safeguard**: Detected and explicitly flagged as **PROTECTED — DO NOT MODIFY**; excluded from all Safe and Advanced mutation pipelines. | `answered` |
| On-device `apktool` / `jadx-cli` / `zipalign` subprocess execution | Android 10+ W^X (`noexec` on app data directories) & SELinux constraints | **Desktop-only — NOT ported**. Explicitly avoided; replaced by in-process ART libraries above. | `answered` |

---

## 3. Android Runtime Feasibility Matrix (ART, API 26–35)

| Operation | Desktop Tool (Avoided) | Android ART Solution | Memory / Perf Strategy | Risk & Mitigation |
| :--- | :--- | :--- | :--- | :--- |
| Decode/modify `AndroidManifest.xml` | `apktool` | `ARSCLib` (`AndroidManifestBlock`) | Load only `AndroidManifest.xml` bytes (~50 KB–2 MB) into memory, not entire APK | Malformed chunks caught via `try/catch`; abort cleanly and keep backup intact. |
| Inspect `resources.arsc` & `res/` | `aapt2` / `apktool` | `ARSCLib` (`TableBlock`) | Read-only index pass; strip only unreferenced ad assets/raw resources | Never mutate shared resource IDs in Safe mode to prevent `Resources.NotFoundException`. |
| Scan & stub DEX classes/methods | `jadx-cli`, `baksmali` CLI | `smali-dexlib2` (`DexBackedDexFile`, `DexRewriter`) | Process one `classesN.dex` at a time via temp file; enforce heap-headroom guard (`Runtime.getRuntime()`) before rewriting | Large multi-DEX APKs (200 MB+) can OOM if all DEX files are loaded simultaneously → strict sequential streaming per DEX + `android:largeHeap="true"`. |
| Repack & align APK | `zipalign` binary | Pure-Kotlin `AlignedZipWriter` | Stream 64 KB buffers directly from input `ZipFile` to output `FileOutputStream`; pad ZIP local header `extra` field for 4-byte (`resources.arsc`) and 16KB (`.so`, Android 15 16KB page-size ready) alignment | Verify offset modulo alignment (`4` or `16384`) in unit tests and post-write check. |
| Sign & verify APK | `apksigner` CLI | `com.android.tools.build:apksig` (`ApkSigner`, `ApkVerifier`) | Stream via `DataSources.asDataSource(RandomAccessFile)` — constant memory regardless of APK size | Always run `ApkVerifier.verify()` and compute SHA-256 before reporting success. |
| Install single or split APK | `adb install-multiple` | `PackageInstaller.Session` + `REQUEST_INSTALL_PACKAGES` | Stream each split APK into `session.openWrite()` sequentially | Check `canRequestPackageInstalls()` first; guide user to Settings if disabled. |
