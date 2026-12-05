# HDR boundary regressions

Run `./tests/hdr-boundary/run.sh` from the repository root. Pass case names to run a subset, for example `./tests/hdr-boundary/run.sh hdr_transition user_switch`.

The script compiles the current `Config.kt`, `FkModule.kt`, `SdrDimmer.kt`, and `XpHelpers.kt` against small Android boundary stubs. It does not use existing APKs or `app/build` classes, run Gradle, contact a device, or invoke real root commands. The fake `su` records command arguments in a temporary directory. All generated files are removed on exit.

Dependencies: Python 3, JDK 17+, and Gradle's cached Kotlin compiler/stdlib, compiler runtime dependencies, and libxposed API 102 AAR. Set `GRADLE_USER_HOME` for a nondefault cache. Alternatively provide `KOTLIN_COMPILER_CLASSPATH`, `KOTLIN_STDLIB_JAR`, and `LIBXPOSED_API_JAR` (the extracted `classes.jar`).

The module supports Android 12 / API 31 and newer. Loader cases `sdk31_loader` and `sdk36_loader` verify that `onPackageLoaded` installs SettingsProvider with `defaultClassLoader`, ignores other packages, and does not install again during the ready callback. Run only these entry-point checks with `./tests/hdr-boundary/run.sh sdk31_loader sdk36_loader`.

These tests cover state transitions and Android call boundaries. They do not establish OEM SurfaceFlinger composition behavior, Binder permissions, SELinux policy, or real libxposed callback timing; device verification is still needed for those boundaries.
