"""Screen checks for a clean, portrait Pixel 2 API 35 CI emulator."""
from pathlib import Path
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.botcore.vox"
OUT = Path("vox-screens")
OUT.mkdir(exist_ok=True)
hierarchy = None


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], timeout=25)


def shell(*args):
    global hierarchy
    if args[0] in ("input", "am", "settings"):
        hierarchy = None
    return adb("shell", *args).decode("utf-8", "replace").strip()


def capture(name):
    # A WebView accessibility update can precede its composited frame on the
    # software GPU. Wait here only in the screenshot test, never in the app.
    time.sleep(1.35 if name.startswith(("01", "02", "04b", "06-")) else .35)
    image = adb("exec-out", "screencap", "-p")
    if not image.startswith(b"\x89PNG"):
        raise RuntimeError("adb did not return a PNG")
    (OUT / f"{name}.png").write_bytes(image)
    print("Captured", name, flush=True)


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))


def dump(refresh=False):
    global hierarchy
    if hierarchy is not None and not refresh:
        return hierarchy
    for _ in range(3):
        try:
            path = "/sdcard/vox-window.xml"
            status = shell("uiautomator", "dump", path)
            if "dumped" in status.lower():
                hierarchy = ET.fromstring(adb("exec-out", "cat", path))
                return hierarchy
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
        nodes = list(native(dump(refresh=attempt > 0)))
        for node in nodes:
            if label.casefold() in (node.get("text", "").casefold(), node.get("content-desc", "").casefold()):
                left, top, right, bottom = bounds(node)
                if bottom - top >= 7 * dp and right > left:
                    return (left + right) // 2, (top + bottom) // 2
        if scroll and attempt < 4:
            shell("input", "swipe", width // 2, int(base - 150 * dp),
                  width // 2, int((start + base) / 2), 510)
        time.sleep(.4)
    raise AssertionError(f"{label} missing. Native text: {[n.get('text') for n in nodes if n.get('text')]}")


def tap(x, y):
    shell("input", "tap", round(x), round(y))
    time.sleep(.45)


def back():
    shell("input", "keyevent", "KEYCODE_BACK")
    time.sleep(.5)


def launch():
    global start, base
    shell("am", "force-stop", PACKAGE)
    status = shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    with (OUT / "launch-times.txt").open("a", encoding="utf-8") as file:
        print(status, file=file)
    # The WebView exists behind the startup sphere. Do not lose the first
    # tap by sending it before this process publishes its ready event.
    pid = shell("pidof", PACKAGE).split()[0]
    for _ in range(40):
        log = shell("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "VOX-Boot:I")
        if "ready" in log.splitlines():
            break
        time.sleep(.25)
    else:
        raise AssertionError("This launch did not finish initializing the panel")
    for _ in range(5):
        web = dump(refresh=True).find(".//node[@class='android.webkit.WebView']")
        if web is not None:
            _, start, _, base = bounds(web)
            if base - start > height * .6:
                break
        time.sleep(.4)
    else:
        raise AssertionError("WebView did not appear after a cold launch")
    print(f"WebView {start}..{base}, density {dp}", flush=True)


def measure(stage):
    for kind in ("gfxinfo", "meminfo"):
        data = shell("dumpsys", kind, PACKAGE)
        (OUT / f"{kind}-{stage}.txt").write_text(data + "\n", encoding="utf-8")
        for line in data.splitlines():
            if re.search(r"Total frames rendered|Janky frames:|95th percentile|TOTAL PSS:", line):
                print(stage, line, flush=True)


def activity():
    focused = [s for s in shell("dumpsys", "activity", "activities").splitlines() if "resumedactivity" in s.lower()]
    print("Foreground", focused[:1], flush=True)
    return any(PACKAGE + "/" in line for line in focused)


def check_chats():
    # Local arithmetic keeps the foreground tests independent of AI or the network.
    left = (width - panel) / 2
    menu = (left + 36 * dp, start + 34 * dp)
    drawer = min(342 * dp, panel * .88)
    for index, phrase in enumerate(["21-7", "36-5"]):
        if index:
            tap(*menu)
            tap(left + drawer - 36 * dp, start + 34 * dp)
        tap(width / 2, base - 114 * dp)
        # Gboard can take several seconds to initialize on its first appearance.
        # Wait for the resized WebView before sending text or measuring the dock.
        for _ in range(5):
            web = dump(refresh=True).find(".//node[@class='android.webkit.WebView']")
            if web is not None and bounds(web)[3] < base - dp * 80:
                break
            time.sleep(.35)
        else:
            raise AssertionError("Keyboard did not resize the chat viewport")
        shell("input", "text", phrase)
        time.sleep(.7)
        if not index:
            capture("01b-chat-keyboard")
        shell("input", "keyevent", "KEYCODE_ENTER")
        # Sending blurs the field. A second Back during the hide animation exits VOX.
        # InputMethodService can retain mInputViewShown after the IME is gone.
        # Measure the actual available height against this launch's full viewport.
        for _ in range(5):
            time.sleep(.35)
            web = dump(refresh=True).find(".//node[@class='android.webkit.WebView']")
            if web is not None and abs(bounds(web)[3] - base) < 4 * dp:
                break
        else:
            raise AssertionError("Chat viewport did not recover after Send")
        if not activity():
            raise AssertionError("VOX lost foreground after sending a chat")
        capture("01c-first-answer" if not index else "01d-second-answer")
    tap(*menu)
    capture("02-chats")
    # Select the older chat, then verify both saved titles again via native History after restart.
    tap(left + drawer / 3, start + 176 * dp)
    capture("02b-returned-chat")
    # The WebView accessibility tree is optional on emulator images. Check it when exposed.
    web = dump().find(".//node[@class='android.webkit.WebView']")
    if web is not None:
        content = [n.get("text") for n in web.iter("node") if n.get("text")]
        if "21-7" in content or "36-5" in content:
            if "21-7" not in content or "36-5" in content:
                raise AssertionError("Switching chats did not isolate the first conversation")
            print("Earlier WebView conversation restored.", flush=True)


def keyboard():
    return bool(re.search(r"(?:mInputShown|mIsInputViewShown)=true", shell("dumpsys", "input_method")))


def dock(index):
    # The panel uses a centered 440dp maximum width and 14dp side margins.
    tap(width / 2 + (index - 2) * (panel - 28 * dp) / 5, base - 43 * dp)


def more(index, screenshot=False):
    dock(4)
    if screenshot:
        capture("06-more")
    # Three 70dp destinations in the compact, centered tray.
    tap(width / 2 + (index - 1) * 70 * dp, base - 109 * dp)
    locate(["Цепи", "Создать", "Настройки"][index])


def appearance():
    tap(*locate("Оформление", scroll=True))
    locate("Фон и обои")


def check_switch(label):
    def control():
        return next(n for n in native(dump()) if n.get("checkable") == "true"
                    and label in (n.get("text"), n.get("content-desc")))

    before = control().get("checked")
    for expected in ["false" if before == "true" else "true", before]:
        tap(*locate(label))
        if control().get("checked") != expected:
            raise AssertionError(f"{label} did not change accessibility state")
    print("Preference changed and reverted using the accessible switch.", flush=True)


def check_preferences():
    # Work down the list in display order. Back should restore each scroll position.
    for row, title, image in [
        ("Личность VOX", "Характер VOX", "14-personality"),
        ("Голос и озвучка", "Голос и озвучка", "15-voice"),
        ("Библиотека ИИ", "Модели на устройстве", "16-models"),
        ("Настройки интерфейса", "Настройки интерфейса", "17-interface"),
        ("Кнопки на экране", "Настройка кнопок", "18-buttons"),
        ("История", "Сохранённые чаты", "19-history"),
        ("Поиск по истории", "Поиск по истории", "20-search-history"),
        ("Настройки VOX", "Управление интерфейсом", "21-settings"),
    ]:
        tap(*locate(row, scroll=True))
        locate(title)
        capture(image)
        if image == "14-personality":
            check_switch("Короткие ответы")
        if image == "18-buttons":
            check_switch("Команды")
        if image == "19-history":
            for value in ("21-7", "36-5", "= 14", "= 31"):
                locate(value, scroll=True)
            locate("Выполненные команды")
            print("Both submitted chat titles survived restart.", flush=True)
        if image == "21-settings":
            tap(*locate("Локальный профиль", scroll=True))
            locate("На этом устройстве")
            capture("21b-profile")
            back()
            locate("Обслуживание", scroll=True)
            locate("Откатить обновление", scroll=True)
            capture("22-maintenance")
        back()


def check_photo():
    # A local fixture from this same clean emulator. Never import external photos.
    wallpaper = "/sdcard/Download/vox-background.png"
    adb("push", OUT / "01-home.png", wallpaper)
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
          "-d", "file://" + wallpaper)
    time.sleep(2)
    tap(*locate("Выбрать обои"))
    # Android DocumentsUI can start at Recent with no indexed photos. Navigate
    # to Downloads by its accessible name if the local image is not listed yet.
    for attempt in range(6):
        nodes = list(dump(refresh=True).iter("node"))
        def names(n):
            return (n.get("text", "") + " " + n.get("content-desc", "")).casefold().strip()
        def click_node(n):
            left, top, right, bottom = bounds(n)
            tap((left + right) / 2, (top + bottom) / 2)
        candidate = next((node for node in nodes if "vox-back" in names(node)), None)
        if candidate is not None:
            click_node(candidate)
            locate("Сменить фото", scroll=True)
            break
        if attempt in (1, 3):
            drawer = next((n for n in nodes if names(n) in ("show roots", "show navigation drawer",
                "показать корневые папки", "показать панель навигации")), None)
            if drawer is not None:
                click_node(drawer)
            elif any("documentsui" in n.get("package", "") for n in nodes):
                shell("input", "swipe", 4, height // 2, width * 3 // 4, height // 2, 360)
        elif attempt in (2, 4):
            destination = next((n for n in nodes if names(n) in ("downloads", "загрузки")), None)
            if destination is not None:
                click_node(destination)
        time.sleep(.6)
    else:
        print("Picker labels", [names(n) for n in nodes if names(n)][:40], flush=True)
        capture("picker-diagnostics")
        back()
        print("System picker did not list the local fixture. No photo test.", flush=True)
        return False
    for title in ["Затемнение", "Размытие"]:
        for _ in range(3):
            slider = next((node for node in native(dump()) if node.get("content-desc") == title
                           and node.get("class") == "android.widget.SeekBar"), None)
            if slider is not None and bounds(slider)[3] - bounds(slider)[1] > 28 * dp:
                left, top, right, bottom = bounds(slider)
                tap((left + right) / 2, (top + bottom) / 2)
                break
            shell("input", "swipe", width // 2, int(base - 160 * dp),
                  width // 2, int(base - 305 * dp), 620)
        else:
            raise AssertionError(f"Cannot adjust {title}")
    locate("40%")
    locate("10")
    capture("23-photo-blur")
    return True


def run():
    shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    launch()
    capture("01-home")
    tap((width - panel) / 2 + 38 * dp, base - 111 * dp)
    capture("01a-actions")
    back()
    tap(width / 2 + 2 * (panel - 28 * dp) / 5, base - 43 * dp)
    capture("01aa-more")
    back()
    launch()
    failures = []
    try:
        check_chats()
    except Exception as error:
        print("Chat check failed", repr(error), flush=True)
        capture("chat-failure")
        failures.append(error)
    # Keep other tab and settings checks independent of transient IME conditions.
    launch()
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
                if keyboard():
                    capture("04b-keyboard")
                    shell("input", "text", "VOX")
                    back()
                    locate(title)
                    tap(*locate("+"))
                    locate("Выполнено 0 из 1")
                    tap(*locate("VOX"))
                    locate("Выполнено 1 из 1")
                    capture("04c-done")
                    tap(*locate("VOX"))
                    locate("Выполнено 0 из 1")
                    tap(*locate("Удалить VOX"))
                    locate("Удалить запись?")
                    capture("04d-confirmation")
                    tap(*locate("Отмена"))
                    locate("VOX")
                    locate("Выполнено 0 из 1")
                else:
                    print("IME not reported as shown, skipping keyboard check.", flush=True)
        if index == 3:
            tap(*locate("Пересчитать расписание", scroll=True))
            locate("Расписание на сегодня")
    more(0, screenshot=True)
    capture("07-chains")
    tap(*locate("Разделы"))
    locate("Разделы цепей")
    capture("07b-sections")
    back()
    locate("Цепи")
    for section, target, image in [
        ("Библиотека", "Учёба", "07c-library"),
        ("Интеграции", "Встроенные инструменты", "07d-integrations"),
        ("AI-центр", "Отправить", "07e-assistant"),
    ]:
        tap(*locate("Разделы"))
        tap(*locate(section))
        locate(target)
        capture(image)
        back()
        locate("Цепи")
    for button, target, image in [
        ("Оформление", "Предпросмотр", "07f-preview"),
        ("Создать сценарий", "Новая цепочка", "07g-editor"),
    ]:
        tap(*locate(button))
        locate(target)
        capture(image)
        back()
        locate("Цепи")
    tap(*locate("Библиотека"))
    tap(*locate("Добавить в профиль", scroll=True))
    locate("Фокус на учёбе")
    capture("07h-saved")
    tap(*locate("Действия со сценарием"))
    locate("Изменить")
    capture("07i-context")
    tap(*locate("Изменить"))
    locate("Изменить цепочку")
    capture("07j-edit")
    back()
    locate("Цепи")
    more(1)
    capture("08-create")
    tap(*locate("Действие", scroll=True))
    locate("Открыть настройки")
    capture("08b-options")
    tap(*locate("Открыть настройки"))
    locate("Открыть настройки")
    phrase = next(n for n in native(dump()) if n.get("class") == "android.widget.EditText")
    x, y, right, bottom = bounds(phrase)
    tap((x + right) / 2, (y + bottom) / 2)
    shell("input", "text", "DeviceMenu")
    time.sleep(.6)
    if keyboard():
        back()
    tap(*locate("Сохранить команду", scroll=True))
    dock(1)
    locate("DeviceMenu")
    capture("08c-command")
    tap(*locate("Удалить DeviceMenu"))
    locate("Удалить запись?")
    tap(*locate("Удалить"))
    locate("Мои команды")
    if any(n.get("text") == "DeviceMenu" for n in native(dump())):
        raise AssertionError("Command still visible after removal")
    print("Created and removed a custom command without executing it.", flush=True)
    more(2)
    capture("09-settings")
    appearance()
    capture("10-appearance")
    tap(*locate("Палитра · 102"))
    locate("Onyx Black")
    capture("11-palette")
    tap(*locate("Midnight Blue"))
    locate("Midnight Blue")
    tap(*locate("Цвет акцента", scroll=True))
    mint = locate("Мятный")
    capture("12-accent")
    tap(*mint)
    locate("Мятный", scroll=True)
    back()
    locate("Настройки")
    measure("navigation")
    launch()
    more(2)
    appearance()
    locate("Midnight Blue")
    locate("Мятный", scroll=True)
    capture("13-persisted")
    print("Navigation, Android Back and saved palette and accent after cold start passed.", flush=True)
    back()
    try:
        check_preferences()
    except Exception as error:
        print("Preference check failed", repr(error), flush=True)
        capture("preferences-failure")
        failures.append(error)
        launch()
        more(2)
    shell("input", "swipe", width // 2, int(start + 125 * dp), width // 2, int(base - 150 * dp), 300)
    time.sleep(1)
    appearance()
    if check_photo():
        measure("preferences")
        launch()
        more(2)
        appearance()
        locate("Сменить фото")
        locate("40%", scroll=True)
        locate("10", scroll=True)
        capture("24-photo-persisted")
        print("Photo selection, dimming and blur settings survived restart.", flush=True)
    if failures:
        raise AssertionError("Failed Android checks", failures)


if __name__ == "__main__":
    if os.getenv("GITHUB_ACTIONS") != "true" or not any(
            shell("getprop", key) == "1" for key in ("ro.kernel.qemu", "ro.boot.qemu")):
        raise RuntimeError("Only run on a disposable GitHub Actions emulator")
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
