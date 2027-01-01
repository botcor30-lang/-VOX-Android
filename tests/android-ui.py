"""Screen checks for a clean, portrait Pixel 2 API 35 CI emulator."""
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.botcore.vox"
OUT = Path("vox-screens")
OUT.mkdir(exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], timeout=25)


def shell(*args):
    return adb("shell", *args).decode("utf-8", "replace").strip()


def capture(name):
    time.sleep(.6)
    image = adb("exec-out", "screencap", "-p")
    if not image.startswith(b"\x89PNG"):
        raise RuntimeError("adb did not return a PNG")
    (OUT / f"{name}.png").write_bytes(image)
    print("Captured", name, flush=True)


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))


def dump():
    for _ in range(3):
        try:
            path = "/sdcard/vox-window.xml"
            status = shell("uiautomator", "dump", path)
            if "dumped" in status.lower():
                return ET.fromstring(adb("exec-out", "cat", path))
            print(status, flush=True)
        except (ET.ParseError, subprocess.SubprocessError) as error:
            print(error, flush=True)
        time.sleep(1)
    raise RuntimeError("Cannot read the Android accessibility hierarchy")


def native(root):
    # WebView exposes the same labels in the permanent dock and its lens.
    if root.get("class") == "android.webkit.WebView":
        return
    if root.get("package") == PACKAGE:
        yield root
    for child in root:
        yield from native(child)


def locate(label, scroll=False):
    for attempt in range(5 if scroll else 2):
        nodes = list(native(dump()))
        for node in nodes:
            if node.get("text", "").casefold() == label.casefold():
                left, top, right, bottom = bounds(node)
                if bottom - top >= 7 * dp and right > left:
                    return (left + right) // 2, (top + bottom) // 2
        if scroll:
            shell("input", "swipe", width // 2, int(base - 155 * dp),
                  width // 2, int(start + 152 * dp), 420)
        time.sleep(.65)
    raise AssertionError(f"{label} missing. Native text: {[n.get('text') for n in nodes if n.get('text')]}")


def tap(x, y):
    shell("input", "tap", round(x), round(y))
    time.sleep(.65)


def back():
    shell("input", "keyevent", "KEYCODE_BACK")
    time.sleep(.7)


def launch():
    global start, base
    shell("am", "force-stop", PACKAGE)
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    time.sleep(10)  # VOX requires a 6.4s intro plus a 620ms fade.
    for _ in range(3):
        web = dump().find(".//node[@class='android.webkit.WebView']")
        if web is not None:
            _, start, _, base = bounds(web)
            if base - start > height * .6:
                break
        time.sleep(2)
    else:
        start, base = 24 * dp, height - 48 * dp
    print(f"WebView {start}..{base}, density {dp}", flush=True)


def dock(index):
    # The panel uses a centered 440dp maximum width and 14dp side margins.
    tap(width / 2 + (index - 2) * (panel - 28 * dp) / 5, base - 43 * dp)


def more(index, home=False, screenshot=False):
    dock(4)
    if screenshot:
        capture("06-more")
    # The composer adds 52dp and one gap on the chat screen.
    tap(width / 2 + (index - 1) * 70 * dp, base - (175 if home else 109) * dp)
    locate(["Цепи", "Создать", "Настройки"][index])


def appearance():
    tap(*locate("Оформление", scroll=True))
    locate("Фон и обои")


def run():
    launch()
    capture("01-home")
    menu = ((width - panel) / 2 + 34 * dp, start + 32 * dp)
    tap(*menu)
    capture("02-chats")
    tap(*menu)
    for index, title, filename in [(1, "Команды", "03-commands"),
                                   (2, "Планы", "04-plans"), (3, "Умно", "05-smart")]:
        dock(index)
        locate(title)
        capture(filename)
        if index == 2:
            field = next((node for node in native(dump()) if node.get("class") == "android.widget.EditText"), None)
            if field is not None:
                x, y, right, bottom = bounds(field)
                tap((x + right) / 2, (y + bottom) / 2)
                if re.search(r"(?:mInputShown|mIsInputViewShown)=true", shell("dumpsys", "input_method")):
                    capture("04b-keyboard")
                    back()
                    locate(title)
                else:
                    print("IME not reported as shown, skipping keyboard check.", flush=True)
    more(0, screenshot=True)
    capture("07-chains")
    more(1)
    capture("08-create")
    more(2)
    capture("09-settings")
    appearance()
    capture("10-appearance")
    tap(*locate("Палитра · 102"))
    locate("Onyx Black")
    capture("11-palette")
    back()
    tap(*locate("Цвет акцента", scroll=True))
    mint = locate("Мятный")
    capture("12-accent")
    tap(*mint)
    locate("Мятный", scroll=True)
    back()
    locate("Настройки")
    launch()
    more(2, home=True)
    appearance()
    locate("Мятный", scroll=True)
    capture("13-persisted")
    print("Navigation, Android Back and saved accent after cold start passed.", flush=True)


if __name__ == "__main__":
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
    dp = int(re.findall(r"\d+", shell("wm", "density"))[-1]) / 160
    panel = min(width, 440 * dp)
    try:
        run()
    except Exception:
        capture("failure")
        print(shell("dumpsys", "activity", "top")[-3000:])
        print(shell("logcat", "-d", "-b", "crash", "-t", 80))
        raise
