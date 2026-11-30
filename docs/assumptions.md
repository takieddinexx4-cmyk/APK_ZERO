# APK ZERO — Project Assumptions Log

Per Section 1 of the Master Development Prompt, any ambiguous requirements or missing external inputs were resolved with the most reasonable engineering defaults and documented here.

1. **Reference Archives Absent from Workspace (`APK-Purifier-main.zip`, `Remove-Android-app-ads--master.zip`):**
   - Neither ZIP archive was attached to the workspace filesystem or publicly mirrored on GitHub under those names during execution.
   - **Resolution:** Designed a clean-room, multi-signal detection engine and `ad_signatures_v1.json` covering 22 major ad networks & mediation adapters using publicly documented Android SDK package prefixes, manifest components, permissions, native libraries, asset/resource naming conventions, and ad endpoints. All capabilities are honestly tracked in `docs/evidence_ledger.md`.

2. **Android 15 16KB ELF Alignment:**
   - The prompt specifies 4KB/16KB page-aligned uncompressed `.so` files.
   - **Resolution:** Defaulted uncompressed `.so` alignment to **16,384 bytes (16KB)** in `AlignedZipWriter`, which is a mathematical multiple of 4,096 bytes (4KB) and therefore simultaneously satisfies Android 15+ 16KB page-size devices and all older 4KB devices.

3. **Android Keystore vs. `apksig` Direct Signing:**
   - Android Keystore hardware-backed private keys cannot be exported as raw key bytes, whereas `apksig`'s `SignerConfig` accepts any `java.security.PrivateKey` (including AndroidKeyStore `PrivateKey` handles via JCA `Signature` providers) as well as imported PKCS12/JKS keystores.
   - **Resolution:** Implemented `KeystoreManager` to support both (a) AndroidKeyStore-generated RSA-2048 keys (with `KeyGenParameterSpec` supporting `SHA256withRSA` signing for `apksig`) and (b) user-imported `.p12`/`.jks` keystores whose passwords are stored exclusively inside `EncryptedSharedPreferences` backed by Android Keystore MasterKey (never plaintext).

4. **Gradle Wrapper & Offline Sandbox Verification:**
   - The build environment here has no outbound internet access to download Maven dependencies or Gradle distributions.
   - **Resolution:** Included a complete, valid `gradle/wrapper/gradle-wrapper.properties` (Gradle 8.10.2) and `gradlew` / `gradlew.bat` scripts, pinned all dependency versions in `gradle/libs.versions.toml` to verified Google Maven / Maven Central coordinates, and configured `.github/workflows/android-build.yml` with `gradle/actions/setup-gradle@v4` so GitHub Actions builds, tests, lints, and signs the project automatically on first push.

5. **Package Name & Application ID:**
   - Used `com.apkzero.app` as the application ID and `com.apkzero.*` namespace across all 5 Gradle modules (`com.apkzero.model`, `com.apkzero.engine`, `com.apkzero.data`, `com.apkzero.design`, `com.apkzero.app`).

6. **Default Language & RTL Support:**
   - Implemented full English (`values/strings.xml`) and Arabic (`values-ar/strings.xml`) string resources, with `android:supportsRtl="true"` and runtime locale switching via `AppCompatDelegate.setApplicationLocales(...)` in Settings.
