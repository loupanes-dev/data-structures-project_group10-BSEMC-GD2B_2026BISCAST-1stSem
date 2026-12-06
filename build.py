#!/usr/bin/env python3
"""Build StudentRecordSystem for the current OS (Linux or Windows).

Expected layout beside this script:
  StudentRecordSystem.java
  students.txt
  cramp-data-processors/
    cramp_ascendingSort[.exe]
    cramp_descendingSort[.exe]
    cramp_search[.exe]
    src/*.crm

Requires JDK 17+ (javac, jar, jpackage). Build separately on each OS.
"""
from __future__ import annotations

import argparse
import os
import platform
import shutil
import subprocess
import tempfile
from pathlib import Path

APP_NAME = "StudentRecordSystem"
MAIN_CLASS = "StudentRecordSystem"
SYSTEMS = {"Linux": "linux", "Windows": "windows"}
CRAMP_NAMES = ("cramp_ascendingSort", "cramp_descendingSort", "cramp_linearSearch", "cramp_binarySearch")

def find_tool(name: str) -> str:
    executable = name + (".exe" if os.name == "nt" else "")
    found = shutil.which(executable)
    if found:
        return found
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidate = Path(java_home) / "bin" / executable
        if candidate.is_file():
            return str(candidate)
    raise SystemExit(f"Missing JDK tool: {name}. Install JDK 17+ and add its bin folder to PATH or set JAVA_HOME.")


def target_name() -> str:
    system = platform.system()
    if system not in SYSTEMS:
        raise SystemExit(f"Unsupported OS: {system}. Only Linux and Windows are supported.")
    machine = platform.machine().lower()
    arch = {
        "x86_64": "x64", "amd64": "x64", "aarch64": "arm64",
        "arm64": "arm64", "i386": "x86", "i686": "x86",
    }.get(machine, machine.replace(" ", "_"))
    return f"{SYSTEMS[system]}-{arch}"


def run(command: list[str]) -> None:
    print("+", subprocess.list2cmdline(command))
    subprocess.run(command, check=True)


def main() -> int:
    project = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description="Build a standalone StudentRecordSystem app for Linux or Windows.")
    parser.add_argument("--output", type=Path, default=project / "dist", help="Output directory (default: ./dist)")
    parser.add_argument("--clean", action="store_true", help="Remove this platform's previous output first")
    parser.add_argument("--allow-missing-cramp", action="store_true", help="Build without CRAMP binaries (CRAMP operations will not work)")
    args = parser.parse_args()

    source = project / "StudentRecordSystem.java"
    data_file = project / "students.txt"
    cramp_dir = project / "cramp-data-processors"
    for required in (source, data_file, cramp_dir):
        if not required.exists():
            raise SystemExit(f"Required project item not found: {required}")

    suffix = ".exe" if os.name == "nt" else ""
    expected = [cramp_dir / f"{name}{suffix}" for name in CRAMP_NAMES]
    missing = [p.name for p in expected if not p.is_file()]
    if missing and not args.allow_missing_cramp:
        os_label = "Windows" if os.name == "nt" else "Linux"
        raise SystemExit(
            f"Missing {os_label} CRAMP processor(s): {', '.join(missing)}\n"
            f"Place the matching native binaries in {cramp_dir} and rebuild."
        )
    if missing:
        print("WARNING: missing CRAMP binaries:", ", ".join(missing))

    javac, jar, jpackage = (find_tool(tool) for tool in ("javac", "jar", "jpackage"))
    target = target_name()
    output = args.output.expanduser().resolve() / target
    app_image = output / "runtime"
    if args.clean and output.exists():
        shutil.rmtree(output)
    output.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="srms-build-") as temp_name:
        temp = Path(temp_name)
        classes, input_dir = temp / "classes", temp / "input"
        classes.mkdir()
        input_dir.mkdir()
        jar_file = input_dir / f"{APP_NAME}.jar"
        run([javac, "-encoding", "UTF-8", "-d", str(classes), str(source)])
        run([jar, "--create", "--file", str(jar_file), "--main-class", MAIN_CLASS, "-C", str(classes), "."])

        target_entry = output / APP_NAME
        if target_entry.is_symlink():
            target_entry.unlink()
        elif target_entry.exists():
            shutil.rmtree(target_entry)
        if (output / APP_NAME).exists():
            shutil.rmtree(output / APP_NAME)
        if app_image.exists() or app_image.is_symlink():
            shutil.rmtree(app_image) if app_image.is_dir() and not app_image.is_symlink() else app_image.unlink()
        run([jpackage, "--type", "app-image", "--name", APP_NAME,
             "--input", str(input_dir), "--main-jar", jar_file.name,
             "--main-class", MAIN_CLASS, "--dest", str(output),
             "--java-options", "-Dfile.encoding=UTF-8",
             "--java-options", "-Dsun.stdout.encoding=UTF-8",
             *(["--win-console"] if os.name == "nt" else [])])
        (output / APP_NAME).rename(app_image)

    native_name = APP_NAME + (".exe" if os.name == "nt" else "")
    native_launcher = (app_image / native_name) if os.name == "nt" else (app_image / "bin" / native_name)
    if not native_launcher.is_file():
        raise SystemExit(f"jpackage did not create expected launcher: {native_launcher}")

    # Root-level entry point. Linux gets an executable symlink to jpackage's
    # native launcher. Windows gets a .bat entry point; the native .exe stays
    # in runtime/bin as required by the app-image layout.
    if os.name == "nt":
        (output / f"{APP_NAME}.bat").write_text(
            "@echo off\r\nchcp 65001 >nul\r\ncd /d \"%~dp0\"\r\n"
            f'call "runtime\\{native_name}" %*\r\n', encoding="utf-8")
    else:
        root_launcher = output / APP_NAME
        if root_launcher.exists() or root_launcher.is_symlink():
            root_launcher.unlink()
        root_launcher.symlink_to(Path("runtime") / "bin" / native_name)
        root_launcher.chmod(0o755)

    shutil.copy2(data_file, output / "students.txt")
    packaged_cramp = output / "cramp-data-processors"
    if packaged_cramp.exists():
        shutil.rmtree(packaged_cramp)
    shutil.copytree(cramp_dir, packaged_cramp)
    if os.name != "nt":
        for name in CRAMP_NAMES:
            binary = packaged_cramp / name
            if binary.is_file():
                binary.chmod(binary.stat().st_mode | 0o111)

    print("\nBuild complete")
    print(f"Target: {target}")
    print(f"Output: {output}")
    print("Included: bundled Java runtime, students.txt, complete cramp-data-processors/ folder")
    print("Launcher:", output / (f"{APP_NAME}.bat" if os.name == "nt" else APP_NAME))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except subprocess.CalledProcessError as exc:
        raise SystemExit(exc.returncode)
