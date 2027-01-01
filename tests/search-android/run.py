"""Exercise an installed YouTube app and VOX's fallback on a disposable CI emulator."""
from contextlib import contextmanager
import os
from pathlib import Path
import re
import shlex
import subprocess
from tempfile import TemporaryDirectory
import time
from urllib.parse import parse_qs, urlsplit
import xml.etree.ElementTree as ET
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
RECEIVER = "com.botcore.vox.searchtest"
ROLE = "android.app.role.BROWSER"
REPORT = Path("vox-screens/search-delivery.txt")
YOUTUBE = "com.google.android.youtube"
EXAMPLE = "VOX, найди обзор на YouTube, например обзор iPhone семнадцатого"
QUERY = "обзор iPhone 17"
RESULTS = "https://www.youtube.com/results"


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


def record(message):
    print(message, flush=True)
    with REPORT.open("a", encoding="utf-8") as file:
        print(message, file=file)


def enabled(package):
    return "package:" + package in shell("pm", "list", "packages", "-e", package).splitlines()


def submit(phrase):
    shell("am", "start", "--activity-single-top", "-n", "com.botcore.vox/.MainActivity",
          "--es", "vox_scheduled_command", phrase)


def installed_youtube():
    if not enabled(YOUTUBE):
        record("No enabled YouTube package. Only the URL fallback can be checked.")
        return
    submit(EXAMPLE)
    for _ in range(20):
        time.sleep(.5)
        tasks = shell("dumpsys", "activity", "activities")
        if any(YOUTUBE + "/" in line and "resumedactivity" in line.lower()
               for line in tasks.splitlines()):
            break
    else:
        record("YouTube did not become the resumed activity.")
        return False
    record("PASS Android resumed the preinstalled YouTube app.")
    time.sleep(2)
    image = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
    if image.startswith(b"\x89PNG"):
        (REPORT.parent / "25-youtube.png").write_bytes(image)
    # Android can redact the query in dumpsys. Do not infer it from the launched package.
    for line in tasks.splitlines():
        if YOUTUBE not in line:
            continue
        url = re.search(r"dat=(https?://[^\s}]+)", line)
        if url and url.group(1).startswith(RESULTS + "?"):
            query = parse_qs(urlsplit(url.group(1)).query).get("search_query")
            if query is not None:
                record(f"Android task for YouTube, search_query={query}")
                return query == [QUERY]
    try:
        path = "/sdcard/vox-youtube.xml"
        shell("uiautomator", "dump", path)
        nodes = ET.fromstring(shell("cat", path))
        if any(node.get("package") == YOUTUBE and QUERY in (node.get("text"), node.get("content-desc"))
               for node in nodes.iter("node")):
            record(f"PASS YouTube displayed the exact query: {QUERY}")
            return True
    except (subprocess.SubprocessError, ET.ParseError):
        pass
    record("YouTube did not expose a verifiable query to UI Automator or dumpsys.")


@contextmanager
def without_youtube():
    # The google_apis image may include YouTube. Keep its data and restore its enabled state.
    temporarily_disabled = enabled(YOUTUBE)
    if temporarily_disabled:
        shell("pm", "disable-user", "--user", "0", YOUTUBE)
    try:
        yield
    finally:
        if temporarily_disabled:
            shell("pm", "enable", "--user", "0", YOUTUBE)


def verify(phrase, package, address, params):
    # Avoid routing fallback cases to any installed third-party service.
    if enabled(package):
        raise RuntimeError(f"Package {package} is still enabled during fallback check")
    for _ in range(5):
        if handler(address) == RECEIVER:
            break
        time.sleep(.5)
    else:
        raise RuntimeError(f"{address} would not resolve to the local test receiver")
    previous = log()
    submit(phrase)
    for _ in range(60):
        time.sleep(.4)
        lines = log()
        if len(lines) > len(previous):
            url = urlsplit(lines[-1])
            actual = parse_qs(url.query, strict_parsing=True)
            if (url._replace(query="").geturl() != address or
                    actual != {k: [v] for k, v in params.items()}):
                raise AssertionError(f"Incorrect Intent URI: {lines[-1]}, expected {address} {params}")
            record(f"PASS fallback {phrase} -> ACTION_VIEW {address} {actual}")
            # The receiver logs immediately before finish(). Do not send the next phrase
            # until Android has brought the existing VOX task back to the foreground.
            for _ in range(20):
                tasks = shell("dumpsys", "activity", "activities")
                if any("com.botcore.vox/" in line and "resumedactivity" in line.lower()
                       for line in tasks.splitlines()):
                    break
                time.sleep(.25)
            else:
                raise AssertionError("VOX did not resume after receiver delivery")
            return
    raise AssertionError(f"No browser Intent for {phrase}")


def log():
    return [s for s in shell("logcat", "-d", "-v", "raw", "-s", "VOX_TEST_SEARCH:I").splitlines()
            if s.startswith("https://")]


def fallback_cases():
    # Share the JVM regression corpus. Select only destinations whose packages can
    # be positively ruled out without touching the emulator's primary web services.
    cases = (HERE.parent / "SearchTest.kt").read_text(encoding="utf-8")
    routes = {
        ("YOUTUBE", "VIDEO"): (YOUTUBE, RESULTS, "search_query"),
        ("YANDEX", "WEB"): ("ru.yandex.searchplugin", "https://yandex.ru/search/", "text"),
        ("YANDEX", "IMAGE"): ("ru.yandex.searchplugin", "https://yandex.ru/images/search", "text"),
        ("YANDEX_MUSIC", "MUSIC"): ("ru.yandex.music", "https://music.yandex.ru/search", "text"),
        ("WIKIPEDIA", "WEB"): ("org.wikipedia", "https://ru.wikipedia.org/w/index.php", "search"),
        ("DUCKDUCKGO", "WEB"): ("com.duckduckgo.mobile.android", "https://duckduckgo.com/", "q"),
        ("RUTUBE", "VIDEO"): ("ru.rutube.app", "https://rutube.ru/search/", "query"),
    }
    for phrase, kind, app, query in re.findall(
            r'Case\("([^"]+)", Kind\.(\w+), App\.(\w+), "([^"]+)"\)', cases):
        if (app, kind) in routes:
            package, address, key = routes[app, kind]
            yield phrase, package, address, {key: query}
    yield ("Найди в DuckDuckGo C++ & C# 100% #1", "com.duckduckgo.mobile.android",
           "https://duckduckgo.com/", {"q": "C++ & C# 100% #1"})


def main():
    if (os.getenv("GITHUB_ACTIONS") != "true" or
            not any(shell("getprop", name) == "1" for name in ("ro.kernel.qemu", "ro.boot.qemu")) or
            shell("getprop", "ro.build.version.sdk") != "35" or shell("am", "get-current-user") != "0"):
        raise RuntimeError("Only run in a disposable API 35 GitHub Actions emulator")
    REPORT.parent.mkdir(exist_ok=True)
    REPORT.write_text("VOX Android search. Direct launch if installed, then isolated fallback checks.\n", encoding="utf-8")
    cases = list(fallback_cases())
    if len(set(case[0] for case in cases)) < 20 or (EXAMPLE, YOUTUBE, RESULTS, {"search_query": QUERY}) not in cases:
        raise AssertionError("Missing Android search fixtures")
    direct = installed_youtube()
    former = handler("https://example.invalid/")
    with TemporaryDirectory() as directory:
        apk = build(Path(directory))
        if "Success" not in run("adb", "install", "-t", apk):
            raise RuntimeError("Failed to install local test receiver")
        try:
            role("add-role-holder", RECEIVER)
            with without_youtube():
                for case in cases:
                    verify(*case)
                record(f"PASS all {len(cases)} local Android URL deliveries.")
        finally:
            run("adb", "uninstall", RECEIVER)
            if former and former != "android" and handler("https://example.invalid/") != former:
                role("add-role-holder", former)
    if direct is False:
        raise AssertionError("Preinstalled YouTube did not launch or received an incorrect query")


if __name__ == "__main__":
    main()
