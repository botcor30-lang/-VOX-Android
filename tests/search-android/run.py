"""Verify VOX's URL fallback on the disposable API 35 GitHub Actions emulator only."""
import os
from pathlib import Path
import re
import shlex
import subprocess
from tempfile import TemporaryDirectory
import time
from urllib.parse import parse_qs, urlsplit
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
RECEIVER = "com.botcore.vox.searchtest"
ROLE = "android.app.role.BROWSER"
REPORT = Path("vox-screens/search-delivery.txt")


def run(*args, timeout=60):
    return subprocess.check_output(args, timeout=timeout, text=True, encoding="utf-8").strip()


def shell(*args):
    return run("adb", "shell", shlex.join(args))


def build(tmp):
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    android = sdk / "platforms/android-35/android.jar"
    tools = max((d for d in (sdk / "build-tools").iterdir()
                 if re.fullmatch(r"\d+\.\d+\.\d+", d.name)),
                key=lambda d: (d.name.startswith("35."), tuple(map(int, d.name.split(".")))))
    apk, key = tmp / "capture.apk", tmp / "ephemeral.p12"
    run("javac", "--release", "8", "-cp", android, "-d", tmp, HERE / "SearchReceiver.java")
    run(tools / "d8", "--min-api", "26", "--lib", android, "--output", tmp,
        tmp / RECEIVER.replace(".", "/") / "SearchReceiver.class")
    run(tools / "aapt2", "link", "-I", android, "--manifest", HERE / "AndroidManifest.xml",
        "-o", tmp / "base.apk")
    with ZipFile(tmp / "base.apk", "a", compression=ZIP_DEFLATED) as archive:
        archive.write(tmp / "classes.dex", "classes.dex")
    run(tools / "zipalign", "4", tmp / "base.apk", apk)
    # A disposable key just for the test helper, independent of the VOX signing identity.
    run("keytool", "-genkeypair", "-alias", "ci", "-keystore", key, "-keyalg", "RSA",
        "-keysize", "2048", "-validity", "1", "-storepass", "testonly", "-dname", "CN=VOX CI")
    run(tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:testonly", apk)
    return apk


def handler(url):
    resolved = shell("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.VIEW",
                     "-c", "android.intent.category.BROWSABLE", "-d", url)
    return resolved.splitlines()[-1].split("/")[0] if "/" in resolved else None


def role(action, package):
    shell("cmd", "role", action, "--user", "0", ROLE, package, "0")


def verify(phrase, package, address, params):
    # Exercise only the no-app branch. Do not send test phrases to real services.
    if "package:" + package in shell("pm", "list", "packages", package).splitlines():
        raise RuntimeError(f"Expected clean google_apis image without {package}")
    if handler(address) != RECEIVER:
        raise RuntimeError(f"{address} would not resolve to the local test receiver")
    previous = log()
    shell("am", "start", "--activity-single-top", "-n", "com.botcore.vox/.MainActivity",
          "--es", "vox_scheduled_command", phrase)
    for _ in range(60):
        time.sleep(.4)
        lines = log()
        if len(lines) > len(previous):
            url = urlsplit(lines[-1])
            actual = parse_qs(url.query, strict_parsing=True)
            if (url._replace(query="").geturl() != address or
                    actual != {k: [v] for k, v in params.items()}):
                raise AssertionError(f"Incorrect Intent URI: {lines[-1]}, expected {address} {params}")
            result = f"PASS {phrase} -> ACTION_VIEW {address} {actual}"
            print(result, flush=True)
            with REPORT.open("a", encoding="utf-8") as file:
                print(result, file=file)
            return
    raise AssertionError(f"No browser Intent for {phrase}")


def log():
    return [s for s in shell("logcat", "-d", "-v", "raw", "-s", "VOX_TEST_SEARCH:I").splitlines()
            if s.startswith("https://")]


def main():
    if (os.getenv("GITHUB_ACTIONS") != "true" or
            not any(shell("getprop", name) == "1" for name in ("ro.kernel.qemu", "ro.boot.qemu")) or
            shell("getprop", "ro.build.version.sdk") != "35" or shell("am", "get-current-user") != "0"):
        raise RuntimeError("Only run in a disposable API 35 GitHub Actions emulator")
    REPORT.parent.mkdir(exist_ok=True)
    REPORT.write_text("VOX Android browser fallback. Test receiver, no outbound requests.\n", encoding="utf-8")
    former = handler("https://example.invalid/")
    with TemporaryDirectory() as directory:
        apk = build(Path(directory))
        if "Success" not in run("adb", "install", "-t", apk):
            raise RuntimeError("Failed to install local test receiver")
        try:
            role("add-role-holder", RECEIVER)
            verify("VOX, найди обзор на YouTube, например обзор iPhone семнадцатого",
                   "com.google.android.youtube", "https://www.youtube.com/results",
                   {"search_query": "обзор iPhone 17"})
            verify("Вокс, поищи через Яндекс гостиницы в Туле до 5000 рублей",
                   "ru.yandex.searchplugin", "https://yandex.ru/search/",
                   {"text": "гостиницы в Туле до 5000 рублей"})
            verify("Найди в DuckDuckGo C++ & C# 100% #1", "com.duckduckgo.mobile.android",
                   "https://duckduckgo.com/", {"q": "C++ & C# 100% #1"})
        finally:
            run("adb", "uninstall", RECEIVER)
            if former and former != "android" and handler("https://example.invalid/") != former:
                role("add-role-holder", former)


if __name__ == "__main__":
    main()
