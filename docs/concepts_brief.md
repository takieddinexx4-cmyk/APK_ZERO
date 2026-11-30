# APK ZERO — Concepts Brief (Gate 2a: EGM Elephant)

**Tagline:** CLEAN APK. PURE EXPERIENCE.  
**Platform:** Native Android — Kotlin 2.x, Jetpack Compose, Material 3 (Min SDK 26 / Target SDK 35)

---

## 1. Mission & Boundaries

APK ZERO is an offline-first, on-device Android developer and privacy auditing tool. It inspects APK, APKS, and XAPK packages locally to reveal embedded advertising SDKs, permissions, native libraries, assets, and endpoints—and, strictly for packages the user owns or has authorization to modify, produces a cleanly rebuilt, aligned, and re-signed APK.

### Intended Use Cases
1. **Developer Auditing & Cleanup:** Auditing and removing legacy or unwanted ad SDKs from first-party apps or authorized client builds.
2. **Open-Source App Maintenance:** Inspecting and producing ad-free builds of permissively licensed open-source Android apps.
3. **Privacy Education & Analysis:** Read-only inspection of SDK footprints, manifest components, native libraries, and ad domains without modifying the APK.

### Strict Non-Goals & Built-In Safeguards
- **No DRM / Licensing / Integrity Bypass:** APK ZERO will never modify, stub, or disable Google Play Licensing (LVL), Play Integrity, SafetyNet, Google Play Billing, authentication, or anti-cheat code. Any detected integrity/billing SDK is tagged `PROTECTED` and locked from modification, with a visible warning banner.
- **Explicit Consent Gate:** Before every cleanup operation, the user must explicitly confirm: *"I own this app or have permission to modify it."*
- **Non-Destructive Guarantee:** The original imported APK is copied to an immutable backup directory before any modification. Original user files are never overwritten.
- **Signature Transparency:** The Results screen explicitly states that the rebuilt APK carries a new cryptographic signature and may require uninstalling the original app before installation.
- **Zero Telemetry / Offline Execution:** No APK bytes, metadata, or analysis logs are ever uploaded. Network access is optional and strictly limited to user-initiated signature database updates.

---

## 2. Core Architectural Trade-Offs

| Trade-Off | Decision | Rationale |
| :--- | :--- | :--- |
| **In-process Java/Kotlin libraries vs. bundled desktop binaries (`apktool`, `zipalign`)** | **In-process libraries only** (`ARSCLib`, `smali-dexlib2`, `apksig`, pure-Kotlin `AlignedZipWriter`) | Android 10+ enforces W^X (`noexec` on writable directories) and SELinux restrictions. Pure JVM/ART libraries work reliably on API 26–35 across all ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`). |
| **16KB vs. 4KB `.so` alignment** | **16KB (`16384` bytes) default alignment for uncompressed `.so` files** (which is also 4KB-aligned) | Android 15 (API 35) requires 16KB ELF page alignment for uncompressed native libraries in APKs. Since `16384 % 4096 == 0`, 16KB satisfies both legacy 4KB devices and Android 15+ devices. |
| **Full DEX decompilation vs. streaming DEX symbol/string scanning** | **Streaming per-DEX scanning via `smali-dexlib2`** | Decompiling 10+ DEX files into Java ASTs on a phone causes OOM on 200 MB+ APKs. Scanning DEX class descriptors, method references, and string pools one `classesN.dex` at a time keeps peak heap bounded. |
| **Aggressive patching vs. Safe Mode default** | **Safe Mode is the default** | Safe Mode restricts changes to `HIGH` confidence + `SAFE` risk + zero unresolved dependents (disabling/removing ad manifest components and stripping unreferenced ad assets/resources), minimizing crash risk. Advanced Mode unlocks per-finding toggles (including `.so` removal and DEX method stubbing) behind explicit HIGH-risk confirmation. |
| **Foreground Service + WorkManager vs. ViewModel coroutines** | **WorkManager (`CoroutineWorker`) with Foreground Service (`dataSync`)** | Processing 200 MB+ APKs takes tens of seconds; tying it to a ViewModel risks OS process kill when backgrounded. WorkManager provides cancellation, progress observation, and surviving configuration changes. |

---

## 3. Android SDK & Device Resource Constraints

- **Min SDK 26 (Android 8.0) / Target SDK 35 (Android 15):**
  - Scoped Storage / Storage Access Framework (SAF) used exclusively for importing and exporting APKs (`ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`). No `READ_EXTERNAL_STORAGE` or `MANAGE_EXTERNAL_STORAGE` required.
  - `REQUEST_INSTALL_PACKAGES` checked dynamically via `PackageManager.canRequestPackageInstalls()`.
  - `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` declared with `android:foregroundServiceType="dataSync"` for API 34+ compliance, plus `POST_NOTIFICATIONS` on API 33+.
  - `RenderEffect` blur applied conditionally on API 31+ (Android 12+) with a translucent layered gradient glass fallback on API 26–30.
- **RAM Budget (200 MB+ APKs):**
  - Never call `readBytes()` on the whole APK or hold multiple `DexBackedDexFile` instances in RAM simultaneously.
  - Stream ZIP entries using 64 KB buffers; pass `RandomAccessFile` to `apksig` via `DataSources.asDataSource(...)`.
  - Enforce a heap headroom check before DEX rewriting; degrade gracefully with a clear error message rather than crashing with `OutOfMemoryError`.
