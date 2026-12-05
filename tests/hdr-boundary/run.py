#!/usr/bin/env python3
"""Compile production Kotlin against Android boundary stubs, then exercise regressions."""
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CACHE = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"

def artifact(group, name, suffix="jar", version=None):
    candidates = list((CACHE / group / name).glob(f"{version or '*'}/*/*.{suffix}"))
    if not candidates:
        raise SystemExit(f"Missing cached dependency {group}:{name}; see tests/hdr-boundary/README.md")
    return max(candidates, key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.parents[1].name)))

compiler = os.environ.get("KOTLIN_COMPILER_CLASSPATH")
if not compiler:
    compiler_jar = artifact("org.jetbrains.kotlin", "kotlin-compiler-embeddable")
    version = compiler_jar.parents[1].name
    compiler = os.pathsep.join(map(str, [compiler_jar,
        artifact("org.jetbrains.kotlin", "kotlin-stdlib", version=version),
        artifact("org.jetbrains.kotlin", "kotlin-reflect"),
        artifact("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm"),
        artifact("org.jetbrains.intellij.deps", "trove4j"),
        artifact("org.jetbrains", "annotations")]))
stdlib = os.environ.get("KOTLIN_STDLIB_JAR") or str(artifact("org.jetbrains.kotlin", "kotlin-stdlib"))

with tempfile.TemporaryDirectory(prefix="fkhdr-boundary-") as temp:
    work = Path(temp)
    stubs = work / "stubs"
    classes = work / "classes"
    stubs.mkdir()
    classes.mkdir()
    api = os.environ.get("LIBXPOSED_API_JAR")
    if not api:
        api = str(work / "libxposed.jar")
        with zipfile.ZipFile(artifact("io.github.libxposed", "api", "aar", "102.0.0")) as aar:
            Path(api).write_bytes(aar.read("classes.jar"))
    subprocess.run(["javac", "--release", "17", "-d", str(stubs)] +
                   [str(p) for p in (ROOT / "tests/hdr-boundary/stubs").rglob("*.java")], check=True)
    production = ROOT / "hdr-module/app/src/main/java/io/github/fkhdr"
    sources = [production / p for p in ("Config.kt", "FkModule.kt", "hooks/SdrDimmer.kt", "xp/XpHelpers.kt")]
    sources += list((ROOT / "tests/hdr-boundary").glob("*.kt"))
    classpath = os.pathsep.join((str(stubs), stdlib, api))
    subprocess.run(["java", "-cp", compiler, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-classpath", classpath,
                    "-d", str(classes)] + [str(p) for p in sources], check=True)
    fake_bin = work / "bin"
    fake_bin.mkdir()
    fake_su = fake_bin / "su"
    fake_su.write_text('#!/bin/sh\nprintf "%s\\n" "$@" >> "$FKHDR_TEST_SU_LOG"\n')
    fake_su.chmod(0o755)
    env = dict(os.environ, PATH=str(fake_bin) + os.pathsep + os.environ.get("PATH", ""),
               FKHDR_TEST_SU_LOG=str(work / "su.log"))
    cases = sys.argv[1:] or ["hdr_transition", "restore_without_windows", "restore_failed_transaction",
        "retry_failed_dim", "new_surface", "missing_config", "foreground_user", "user_switch",
        "root_user", "sdk31_loader", "sdk36_loader", "null_surface", "released_surface",
        "restore_failed_layer", "ui_user"]
    failed = []
    for case in cases:
        result = subprocess.run(["java", "-cp", str(classes) + os.pathsep + classpath,
                                 "io.github.fkhdr.boundary.BoundaryTestsKt", case], env=env,
                                capture_output=True, text=True)
        print(("PASS " if result.returncode == 0 else "FAIL ") + case, flush=True)
        if result.returncode:
            failed.append(case)
            print(result.stdout + result.stderr, end="", flush=True)
    print(f"{len(cases) - len(failed)}/{len(cases)} passed")
    sys.exit(bool(failed))
