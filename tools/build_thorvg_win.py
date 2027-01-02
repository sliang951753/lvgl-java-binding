#!/usr/bin/env python3
"""Build and install ThorVG (GL/GLES + C API) on Windows using MSVC + Meson + Ninja."""
import argparse
import os
import shutil
import subprocess
import sys


def find_vs_install() -> str:
    vswhere = os.path.join(
        os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)"),
        "Microsoft Visual Studio",
        "Installer",
        "vswhere.exe",
    )
    if os.path.isfile(vswhere):
        out = subprocess.check_output(
            [vswhere, "-latest", "-products", "*", "-requires",
             "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
             "-property", "installationPath"],
            text=True,
        ).strip()
        if out:
            return out
    raise RuntimeError("Visual Studio with VC x64 tools not found via vswhere.exe")


def find_ninja(vs_install: str) -> str:
    found = shutil.which("ninja")
    if found:
        return found
    vs_ninja = os.path.join(
        vs_install,
        "Common7", "IDE", "CommonExtensions", "Microsoft", "CMake", "Ninja", "ninja.exe",
    )
    if os.path.isfile(vs_ninja):
        return vs_ninja
    raise RuntimeError("ninja.exe not found in PATH or Visual Studio installation")


def run_in_vs_env(vs_install: str, ninja_dir: str, cmd_str: str) -> None:
    vcvars = os.path.join(vs_install, "VC", "Auxiliary", "Build", "vcvars64.bat")
    if not os.path.isfile(vcvars):
        raise RuntimeError(f"vcvars64.bat not found at {vcvars}")
    full = f'call "{vcvars}" >nul && set "PATH={ninja_dir};%PATH%" && {cmd_str}'
    res = subprocess.run(full, shell=True)
    if res.returncode != 0:
        sys.exit(res.returncode)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("action", choices=["configure", "build", "install"])
    ap.add_argument("--source", required=True)
    ap.add_argument("--build", required=True)
    ap.add_argument("--prefix", required=True)
    args = ap.parse_args()

    vs_install = find_vs_install()
    ninja_exe = find_ninja(vs_install)
    ninja_dir = os.path.dirname(ninja_exe)
    py = sys.executable

    if args.action == "configure":
        reconf = "--reconfigure" if os.path.isfile(os.path.join(args.build, "build.ninja")) else ""
        cmd = (
            f'"{py}" -m mesonbuild.mesonmain setup {reconf} "{args.build}" "{args.source}" '
            f'--buildtype=release -Dstrip=false '
            f'-Dcpp_args=-D_DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR '
            f'-Dengines=cpu,gl -Dextra=opengl_es -Dbindings=capi '
            f'-Dloaders=ttf,lottie -Dtools= -Dtests=false --prefix="{args.prefix}"'
        )
        run_in_vs_env(vs_install, ninja_dir, cmd)
    elif args.action == "build":
        run_in_vs_env(vs_install, ninja_dir, f'ninja -C "{args.build}"')
    elif args.action == "install":
        run_in_vs_env(vs_install, ninja_dir, f'ninja -C "{args.build}" install')


if __name__ == "__main__":
    main()
