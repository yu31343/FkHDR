# Host regression checks

The supported Android runtime floor is Android 12 (API 31) for both modules and
the probe player. Classloader boundary checks exercise API 31 and a newer API;
pre-31 compatibility paths are not maintained.

Run all suites from the repository root:

```sh
python3 tests/run_regressions.py
```

Select suites by name, for example:

```sh
python3 tests/run_regressions.py hdr-core player
```

Requirements: Python 3.9+, JDK 17+ (`java` and `javac`), a Kotlin compiler matching
the project, and an installed Android SDK for the player suite. The Kotlin suites
can use the compiler cached by the Gradle build; see their README files for
overrides. Set `ANDROID_HOME`, `ANDROID_SDK_ROOT` or `ANDROID_JAR` for the player
suite. The scripts do not download dependencies, run Gradle, install APKs or
connect to devices. They generate build output in temporary directories.

| Suite | Coverage |
| --- | --- |
| `hdr-core` | Actual HDR Hook code: validated brightness targets, GENERIC/SPECIFIC transitions, exit/disabled restoration and retries, late tasks, device capture, per-user enable state, and ColorOS live cap updates through the DPC/postprocess path with native/fallback ceilings. |
| `hdr-boundary` | Actual SDR dimmer, config and module entry code: SurfaceControl restoration/retries, settings fallback, user routing and classloader compatibility. |
| `legacy` | Color calculations, settings rejection/root queue, playback session lifetime, disabled-state cleanup and diagnostic archive failures. |
| `player` | Actual player engine and extracted activity methods: EOS, decode/source errors, restart, MediaSession stop, Surface removal, window HDR reset and stale callbacks during a new Surface request. |

Android, Xposed, codec and shell boundaries use narrow fixtures. The state and
calculation code under test comes from the current production sources, rather
than old `app/build` classes. The player activity tests compile its actual
`playFile`, `startEngine`, `doStop` and `onState` methods into a headless fixture.

These tests cannot validate OEM reflection compatibility, Binder/SELinux policy,
physical panel brightness or Hardware Composer behavior. Release assembly and
Android Lint remain separate checks:

```sh
cd hdr-module
./gradlew :app:assembleRelease :app:lintRelease --offline --console=plain
cd ../module
./gradlew :app:assembleRelease :player:assembleDebug :app:lintRelease :player:lintDebug --offline --console=plain
```
