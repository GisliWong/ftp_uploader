"""Build the Sony PMCA app and the Compose phone receiver, then sign locally."""

import argparse
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile, ZIP_DEFLATED


ROOT = Path(__file__).resolve().parent
APPS = {
    "app": ("CameraUploader.apk", "com.gisli.ftpuploader", 10),
    "phone": ("PhotoInbox.apk", "com.gisli.photoinbox", 26),
}
EXE = ".exe" if os.name == "nt" else ""


def run(*args, capture=False):
    result = subprocess.run([str(arg) for arg in args], check=True,
                            stdout=subprocess.PIPE if capture else None)
    if capture:
        return result.stdout.decode("utf-8", errors="replace")


def find_sdk():
    candidates = [os.environ.get(name) for name in ("ANDROID_HOME", "ANDROID_SDK_ROOT")]
    adb = shutil.which("adb")
    if adb:
        candidates.append(Path(adb).resolve().parent.parent)
    if os.environ.get("LOCALAPPDATA"):
        candidates.append(Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
    candidates.extend([Path.home() / "Android/Sdk", Path.home() / "Library/Android/sdk"])
    for candidate in filter(None, candidates):
        sdk = Path(candidate).expanduser().resolve()
        jar = sdk / "platforms/android-36/android.jar"
        tools = sdk / "build-tools/36.0.0"
        if jar.is_file() and (tools / ("aapt" + EXE)).is_file():
            return jar, tools
    raise RuntimeError("Set ANDROID_HOME to an SDK with android-36 and build-tools 36.0.0.")


def jdk(name):
    if os.environ.get("JAVA_HOME"):
        return Path(os.environ["JAVA_HOME"]) / "bin" / (name + EXE)
    return name


def signing_key():
    # Reuse the same private development identity so updates can be installed.
    folder = ROOT / ".keys"
    folder.mkdir(mode=0o700, exist_ok=True)
    store = folder / "local.p12"
    password = folder / "local.pass"
    if not store.exists() and not password.exists():
        fd = os.open(password, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="ascii") as stream:
            stream.write(secrets.token_hex(32) + "\n")
        run(jdk("keytool"), "-genkeypair", "-keystore", store, "-storetype", "PKCS12",
            "-storepass:file", password, "-alias", "local", "-keyalg", "RSA",
            "-keysize", "2048", "-validity", "10000", "-dname", "CN=Camera Dev")
    if not store.is_file() or not password.is_file():
        raise RuntimeError("Incomplete .keys directory. Restore local.p12 and local.pass together.")
    return store, password


def check_camera_manifest(manifest):
    android = "{http://schemas.android.com/apk/res/android}"
    app = ET.parse(manifest).getroot().find("application")
    if app is None or app.get(android + "label") != "@string/app_name":
        raise RuntimeError("PMCA requires an application label from @string/app_name.")
    if app.get(android + "icon") != "@drawable/ic_launcher":
        raise RuntimeError("Expected camera icon @drawable/ic_launcher.")
    for node in app.iter():
        if node.get(android + "icon", "@drawable/ic_launcher") != "@drawable/ic_launcher":
            raise RuntimeError("Camera launcher icon overrides are unsafe.")
        if not node.get(android + "label", "@string/app_name").startswith("@string/"):
            raise RuntimeError("Camera labels must use string resources.")


def check_apk(apk, aapt, package, minimum):
    info = run(aapt, "dump", "badging", apk, capture=True)
    for line in info.splitlines():
        if line.startswith(("package:", "sdkVersion:", "targetSdkVersion:", "application:",
                            "launchable-activity:")):
            print(line)
    if (f"package: name='{package}'" not in info or f"sdkVersion:'{minimum}'" not in info
            or "launchable-activity:" not in info):
        raise RuntimeError("Unexpected package, minimum API, or missing launcher activity.")
    with ZipFile(apk) as archive:
        if "classes.dex" not in archive.namelist():
            raise RuntimeError("Missing classes.dex.")
        if minimum == 10 and [p for p in archive.namelist() if p.endswith(".dex")] != ["classes.dex"]:
            raise RuntimeError("Expected exactly one classes.dex.")
        if minimum == 10:
            if not archive.read("classes.dex").startswith(b"dex\n035\0"):
                raise RuntimeError("Unsupported DEX format for PMCA.")
            icons = re.findall(r"^application-icon-\d+:'([^']+)'", info, re.MULTILINE)
            if not icons or not re.search(r"^application-label:'[^']+'", info, re.MULTILINE):
                raise RuntimeError("Missing camera app label or icon.")
            for icon in set(icons):
                if (not icon.endswith("/ic_launcher.png")
                        or not archive.read(icon).startswith(b"\x89PNG\r\n\x1a\n")):
                    raise RuntimeError("PMCA requires a PNG bitmap launcher icon.")


def compose_apk():
    project = ROOT / "phone"
    wrapper = project / ("gradlew.bat" if os.name == "nt" else "gradlew")
    gradle = os.environ.get("GRADLE_EXECUTABLE") or (
        str(wrapper) if wrapper.is_file() else shutil.which("gradle"))
    if not gradle:
        raise RuntimeError("Install Gradle 9.4.1 or set GRADLE_EXECUTABLE.")
    android, _ = find_sdk()
    env = os.environ.copy()
    env["ANDROID_HOME"] = str(android.parents[2])
    command = [gradle, "-p", str(project), ":assembleRelease", "--console=plain"]
    if os.environ.get("GRADLE_OFFLINE") == "1":
        command.append("--offline")
    subprocess.run(command, env=env, check=True)
    apks = list((project / "build/outputs/apk/release").glob("*-unsigned.apk"))
    if len(apks) != 1:
        raise RuntimeError("Expected one unsigned Compose release package.")
    return apks[0]


def build(module, output):
    filename, package, minimum = APPS[module]
    camera = module == "app"
    src = ROOT / module / "src/main"
    manifest = src / "AndroidManifest.xml"
    required = [manifest, src / "res/values/strings.xml",
                src / "res/drawable-nodpi/ic_launcher.png",
                src / "java" / Path(*package.split(".")) / "MainActivity.java"]
    missing = [str(path.relative_to(ROOT)) for path in required if not path.is_file()]
    if missing:
        raise RuntimeError("Application sources are incomplete: " + ", ".join(missing))
    if camera:
        check_camera_manifest(manifest)
    android, tools = find_sdk()
    aapt = tools / ("aapt" + EXE)
    align = tools / ("zipalign" + EXE)
    signer = [jdk("java"), "-jar", tools / "lib/apksigner.jar"]
    scratch = ROOT / "build"
    scratch.mkdir(exist_ok=True)
    print(f"Building {filename} (API {minimum})", flush=True)
    with tempfile.TemporaryDirectory(dir=scratch, prefix=module + "-") as work:
        work = Path(work)
        if camera:
            gen, classes = work / "gen", work / "classes"
            gen.mkdir()
            classes.mkdir()
            unsigned = work / "unsigned.apk"
            run(aapt, "package", "-m", "-J", gen, "-M", manifest, "-S", src / "res",
                "-I", android, "-F", unsigned)
            sources = sorted((src / "java").rglob("*.java")) + sorted(gen.rglob("*.java"))
            run(jdk("javac"), "-encoding", "UTF-8", "-source", "8", "-target", "8",
                "-Xlint:-options", "-classpath", android, "-d", classes, *sources)
            jar = work / "classes.jar"
            with ZipFile(jar, "w") as archive:
                for item in sorted(classes.rglob("*.class")):
                    archive.write(item, item.relative_to(classes))
            dex = work / "dex.zip"
            run(jdk("java"), "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
                "--release", "--min-api", minimum, "--lib", android, "--output", dex, jar)
            with ZipFile(dex) as bytecode, ZipFile(unsigned, "a") as apk:
                for item in bytecode.namelist():
                    apk.writestr(item, bytecode.read(item), compress_type=ZIP_DEFLATED)
            aligned = work / "aligned.apk"
        else:
            aligned = compose_apk()
        signed = work / filename
        if camera:
            run(align, "4", unsigned, aligned)
        store, password = signing_key()
        run(*signer, "sign", "--ks", store, "--ks-key-alias", "local",
            "--ks-pass", f"file:{password}", "--min-sdk-version", minimum,
            "--v1-signing-enabled", str(camera).lower(),
            "--v2-signing-enabled", str(not camera).lower(),
            "--v3-signing-enabled", "false", "--v4-signing-enabled", "false",
            "--out", signed, aligned)
        report = run(*signer, "verify", "--verbose", "--min-sdk-version", minimum,
                     signed, capture=True)
        scheme = "v1" if camera else "v2"
        if not re.search(rf"Verified using {scheme} .*: true", report):
            raise RuntimeError(f"Missing {scheme} signature.\n{report}")
        run(align, "-c", "4", signed)
        check_apk(signed, aapt, package, minimum)
        output.mkdir(exist_ok=True)
        signed.replace(output / filename)
        print(f"Verified {scheme} signature and alignment: {output / filename}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("module", nargs="?", choices=APPS, help="Default: build both apps")
    args = parser.parse_args()
    for module in ([args.module] if args.module else APPS):
        build(module, ROOT / "dist")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.CalledProcessError) as exc:
        sys.exit(f"Build failed: {exc}")
