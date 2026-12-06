# Legacy host regressions

Run from the repository root:

```sh
python3 tests/legacy/run_regressions.py
python3 tests/legacy/run_regressions.py --only hdr
```

Requirements: Python 3.7+ (the runner uses `subprocess.run`'s `capture_output`
and `text` arguments), a JDK, `tar`, and cached Kotlin compiler dependencies.
The current checks were run with JDK 21. The runner reads Gradle's cache from
`GRADLE_USER_HOME`, or `~/.gradle` when unset, and requires Kotlin compiler,
standard library and script runtime 2.4.20, plus coroutines 1.10.2, Kotlin
reflect, Trove and JetBrains annotations. It does not fetch missing jars.

The color tests compile the full production calculator against Android stubs.
Scheduling barriers expose both root-worker races, and a fake `su` records
arguments without executing them. The HDR tests compile the current media
hooks, watcher and brightness routines against a clock, handler, driver and
display fixture. The diagnostic tests run the real shell script with its
output paths redirected to a temporary directory, including archive and copy
failures.

All generated Kotlin sources, classes, fake commands and archives live in
temporary directories. Directly executing the runner does not import local
Python modules or create `__pycache__`. It does not run Gradle, install APKs,
connect to devices or use real root commands. OEM reflection, Binder policy
and physical panel brightness still require device verification.
