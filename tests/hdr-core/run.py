#!/usr/bin/env python3
"""Compile the real HDR hook with JVM boundary stubs and run isolated cases."""

import argparse
import glob
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CASES = (
    "brightness_no_curve",
    "brightness_cap_one",
    "brightness_valid_curve",
    "fallback_exit",
    "generic_to_specific_exit",
    "specific_exit",
    "queued_boost_exit",
    "specific_downgrade",
    "coloros_capture",
    "enabled_user_change",
    "disabled_user_restore",
    "disabled_direct_restore",
    "disabled_restore_retry",
    "disabled_specific",
    "disabled_queued_boost",
    "disabled_native",
    "disabled_native_retry",
    "disabled_late_generic_ratio",
    "disabled_late_native_ratio",
    "disabled_media_lifecycle",
    "disabled_window_lifecycle",
    "coloros_cap_live",
    "coloros_cap_nan",
    "coloros_cap_disabled_queue",
    "coloros_cap_stale_queue",
    "coloros_cap_hdr_exit_queue",
    "coloros_cap_missing_handler",
    "coloros_cap_clamp_slew",
    "coloros_cap_fallback_slew",
    "coloros_cap_curve_limit",
    "coloros_exit_applied",
    "coloros_exit_pipeline",
    "coloros_exit_stale_target",
    "coloros_exit_disabled_pipeline",
    "coloros_exit_setter_retry",
    "coloros_exit_sticky_zero_rates",
    "coloros_primary_routing",
    "coloros_exit_nan_timeout",
    "coloros_exit_new_generation",
    "media_exit_recheck",
    "media_exit_recheck_cancel",
    "coloros_restore_reentrant",
    "coloros_exit_old_baseline",
    "window_exit_recheck",
    "hdr_metadata_cadence",
    "coloros_window_entry_recheck",
    "coloros_exit_final_sample_before_arm",
    "coloros_exit_final_sample_after_arm",
    "coloros_exit_final_sample_before_watcher",
)


def version_key(path):
    return tuple(int(n) for n in re.findall(r"\d+", path.name))


def cached_compiler():
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    cache = cache / "caches/modules-2/files-2.1"
    version = re.search(
        r'kotlin\.android"\) version "([^"]+)"',
        (ROOT / "hdr-module/build.gradle.kts").read_text(),
    ).group(1)
    jars = []
    for module, pinned in (
        ("org.jetbrains.kotlin/kotlin-compiler-embeddable", version),
        ("org.jetbrains.kotlin/kotlin-stdlib", version),
        ("org.jetbrains.kotlin/kotlin-script-runtime", version),
        ("org.jetbrains.kotlin/kotlin-reflect", None),
        ("org.jetbrains.intellij.deps/trove4j", None),
        ("org.jetbrains/annotations", None),
        ("org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm", None),
    ):
        directory = cache / module
        versions = [directory / pinned] if pinned else sorted(
            directory.glob("*"), key=version_key, reverse=True
        )
        matches = []
        for candidate in versions:
            matches = glob.glob(str(candidate / "*/*.jar"))
            if matches:
                break
        if not matches:
            raise RuntimeError(
                f"Missing cached {module}; install kotlinc, resolve the project's "
                "Gradle dependencies, or set KOTLIN_COMPILER_CLASSPATH."
            )
        jars.append(matches[0])
    return os.pathsep.join(jars)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", nargs="*", help="Optional case names")
    args = parser.parse_args()
    unknown = set(args.cases) - set(CASES)
    if unknown:
        parser.error("Unknown cases: " + ", ".join(sorted(unknown)))
    java = shutil.which("java")
    if not java:
        raise RuntimeError("A JDK (17 or later) is required on PATH.")
    sources = sorted(str(p) for p in (HERE / "stubs").glob("*.kt"))
    sources += [
        str(HERE / "HdrCoreRegression.kt"),
        str(ROOT / "hdr-module/app/src/main/java/io/github/fkhdr/hooks/HdrBoostHook.kt"),
    ]
    with tempfile.TemporaryDirectory(prefix="fkhdr-core-") as directory:
        output = Path(directory)
        kotlinc = shutil.which("kotlinc")
        compiler_cp = os.environ.get("KOTLIN_COMPILER_CLASSPATH")
        if kotlinc and not compiler_cp:
            runtime_cp = str(output / "tests.jar")
            compile_command = [kotlinc, "-include-runtime", "-d", runtime_cp, *sources]
        else:
            compiler_cp = compiler_cp or cached_compiler()
            runtime_cp = str(output / "classes") + os.pathsep + compiler_cp
            compile_command = [
                java, "-cp", compiler_cp, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                "-no-stdlib", "-no-reflect", "-classpath", compiler_cp,
                "-d", str(output / "classes"), *sources,
            ]
        print("Compiling current HdrBoostHook.kt with JVM boundary stubs", flush=True)
        subprocess.run(compile_command, check=True)
        failures = []
        for case in args.cases or CASES:
            result = subprocess.run(
                [java, "-cp", runtime_cp, "HdrCoreRegressionKt", case], timeout=15
            )
            if result.returncode:
                failures.append(case)
        print(f"{len(args.cases or CASES) - len(failures)} passed, {len(failures)} failed")
        return bool(failures)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (RuntimeError, subprocess.SubprocessError) as error:
        print(error, file=sys.stderr)
        sys.exit(2)
