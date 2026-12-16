# Building Orbit Assistant from source

These instructions are for inspecting and producing a local **debug** build. Official release signing material is intentionally not included in the repository.

## Requirements

- Git
- JDK 17
- Android SDK with API 36 (Android 16) installed, plus `build-tools;35.0.0` and `platform-tools`
- A 64-bit Windows, Linux or macOS system supported by the Android build tools

Android Studio and the Android emulator are not required. Orbit's Gradle wrapper downloads the pinned Gradle distribution on first use. Dependency downloads require an internet connection.

## Setting up the toolchain without Android Studio

These are the same packages the GitHub Actions workflows install.

**Windows:** `BUILD_ORBIT.cmd` does all of this for you (see below).

**Linux and macOS:**

1. Install a JDK 17, for example [Eclipse Temurin 17](https://adoptium.net/temurin/releases/?version=17) (CI uses Temurin 17), and set `JAVA_HOME` to it.
2. Download the Android **command-line tools** from [developer.android.com/studio](https://developer.android.com/studio#command-line-tools-only) and unpack them so that `sdkmanager` ends up at `$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager`.
3. Accept the licenses and install the packages Orbit builds against:

   ```bash
   export ANDROID_HOME="$HOME/Android/Sdk"   # any folder you like
   "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" --licenses
   "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" \
       "platform-tools" "platforms;android-36" "build-tools;35.0.0"
   ```

4. Either keep `ANDROID_HOME` set when building, or create a git-ignored `local.properties` in the repository root containing `sdk.dir=/absolute/path/to/your/sdk`.

Optionally set `GRADLE_USER_HOME` to keep Gradle's distribution and dependency caches in a folder of your choice. Robolectric (used by the unit tests) downloads its Android runtime jars into `~/.m2/repository` unless the test JVM is given a `maven.repo.local` system property.

On Linux, a Samsung or other Android phone is reachable by `adb` once USB debugging is enabled and the computer's RSA key is accepted on the phone. If `adb devices` reports `no permissions`, install your distribution's Android udev rules (for example `android-udev` on Arch Linux) and reconnect.

## Clone and build the main app

```bash
git clone https://github.com/lpnovi/Orbit-Assistant.git
cd Orbit-Assistant
```

Set `JAVA_HOME` to JDK 17 and `ANDROID_HOME` or `ANDROID_SDK_ROOT` to your Android SDK, then run:

```powershell
.\gradlew.bat :app:assembleDebug
```

On macOS or Linux:

```bash
./gradlew :app:assembleDebug
```

The APK is written below `app/build/outputs/apk/debug/`. To install it on a phone connected with USB debugging:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug APKs are signed with the debug key of the machine that built them, so a debug build from one computer cannot update a debug install made from another; uninstall the old one first.

Run the unit tests with:

```bash
./gradlew :app:testDebugUnitTest
```

The suite is expected to pass identically on Windows, Linux, macOS and CI. Stop the Gradle daemon when you are finished with `./gradlew --stop` (or `.\gradlew.bat --stop`).

On Windows, `BUILD_ORBIT.cmd` (a wrapper around `tools/build_orbit.ps1`) can also produce a debug APK. It locates or downloads JDK 17, the Android SDK packages, and Gradle for you, and writes `Orbit-Assistant-v<version>-debug.apk` to the repository root.

## Building with GitHub Actions (forks)

If you fork Orbit, the **Build Orbit APK** workflow (`.github/workflows/build-apk.yml`) builds a debug APK on every push to `main` and can also be started manually from the **Actions** tab. It installs JDK 17 and the required Android SDK packages itself and needs no secrets. The APK is attached to the workflow run as an artifact.

GitHub disables Actions on new forks until you enable them in your fork's **Actions** tab.

The **Release Orbit APK** workflow runs only for `v*` tags and requires the project's private signing secrets, so it will fail in a fork. That is expected; use the debug workflow instead.

## Optional Orbit Local component

Orbit Local is a separate APK because its inference runtime and downloaded models are optional. Its native runtime currently targets 64-bit ARM Android devices (`arm64-v8a`). Build its debug APK with:

```powershell
.\gradlew.bat :local:assembleDebug
```

On macOS or Linux:

```bash
./gradlew :local:assembleDebug
```

The component APK is written below `local/build/outputs/apk/debug/`. A compatible device must still pass Orbit's runtime capability checks, and models are downloaded separately from inside Orbit.

## Signing and update behavior

Debug APKs use a developer debug key. They do not share Orbit's official permanent release identity and normally cannot update an official installation in place. Keep source-built debug installs separate from important production data.

Release builds deliberately fail unless all required signing values are provided. Do not request, copy, or commit the project's private keystore or signing credentials.

## Google Play App Bundle

The Google Play edition is the `play` build type. It is built as an App Bundle rather than an APK:

```bash
./gradlew bundlePlay
```

The bundle is written to `app/build/outputs/bundle/play/`. It is unsigned unless the maintainer's upload key is configured. See [PLAY_STORE.md](PLAY_STORE.md) for how the two distribution channels differ.

## Project layout

- `app/`: the main Orbit application
- `local/`: the optional Orbit Local component
- `ipc/`: the shared AIDL contract between the two APKs
- `docs/`: public technical documentation
- `examples/`: example declarative Orbit Extensions

Orbit Assistant is open source under the [Mozilla Public License 2.0](../LICENSE).
