"""Compile and run the desktop checks with a JDK. No Android device or SDK is required."""
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
CAMERA = ROOT / "app/src/main/java/com/gisli/ftpuploader"
PHONE = ROOT / "phone/src/main/java/com/gisli/photoinbox"
TESTS = (
    "com.gisli.ftpuploader.CameraControlsTest",
    "com.gisli.ftpuploader.PreviewReaderTest",
    "com.gisli.photoinbox.PhotoNamesTest",
    "TransferTest",
    "com.gisli.photoinbox.BatchTest",
    "com.gisli.photoinbox.RepeatUploadTest",
    "com.gisli.photoinbox.SkipTest",
)


def jdk(tool):
    home = os.environ.get("JAVA_HOME")
    if not home:
        return tool
    return str(Path(home) / "bin" / (tool + (".exe" if os.name == "nt" else "")))


def main():
    classes = [CAMERA / (name + ".java") for name in ("CameraControls", "PreviewReader", "FtpSession")]
    classes += [PHONE / (name + ".java") for name in
                ("PhotoServer", "PhotoNames", "PhotoPublisher", "ReceiveProgress")]
    for test in TESTS:
        classes.append(ROOT / "tests" / (test.split(".")[-1] + ".java"))
    scratch = ROOT / "build"
    scratch.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=scratch, prefix="tests-") as folder:
        subprocess.run([jdk("javac"), "-encoding", "UTF-8", "--release", "8", "-Xlint:-options",
                        "-d", folder, *map(str, classes)], check=True)
        for test in TESTS:
            print("Running", test, flush=True)
            subprocess.run([jdk("java"), "-Djava.awt.headless=true", "-cp", folder, test],
                           check=True, timeout=120)


if __name__ == "__main__":
    main()
