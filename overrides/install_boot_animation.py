from pathlib import Path
import sys

root = Path(sys.argv[1])
main = root / "MainActivity.kt"
s = main.read_text(encoding="utf-8")

def replace_once(old, new, label):
    global s
    count = s.count(old)
    if count != 1:
        raise SystemExit(f"VOX boot patch failed ({label}): expected one match, found {count}")
    s = s.replace(old, new, 1)

replace_once(
    '    private var capturingLiquidGlassBackdrop = false\n',
    '    private var capturingLiquidGlassBackdrop = false\n'
    '    private var voxBootOverlay: VoxBootAnimationView? = null\n'
    '    private var voxBootDataReady = false\n'
    '    private var voxBootReported = false\n',
    'boot-state'
)

replace_once(
    '        buildUi()\n        handleExternalIntent(intent)\n        if (Build.VERSION.SDK_INT >= 33',
    '        buildUi()\n'
    '        val bootManager = VoxBootManager(this)\n'
    '        bootManager.initialize(prefs) { report ->\n'
    '            voxBootReported = true\n'
    '            voxBootDataReady = report.canOpenApp\n'
    '            if (!report.canOpenApp) android.util.Log.w("VOX-Boot", "Boot checks completed with warnings: ${report.warnings.joinToString()}")\n'
    '            updateVoxBootReadiness()\n'
    '        }\n'
    '        handleExternalIntent(intent)\n'
    '        if (Build.VERSION.SDK_INT >= 33',
    'start-boot-manager'
)

replace_once(
    '        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))\n',
    '        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))\n'
    '        val boot = VoxBootAnimationView(this).apply {\n'
    '            onFinished = {\n'
    '                voxBootOverlay?.let { overlay -> (overlay.parent as? FrameLayout)?.removeView(overlay) }\n'
    '                voxBootInProgress = false\n'
    '                voxBootOverlay = null\n'
    '            }\n'
    '        }\n'
    '        voxBootOverlay = boot\n'
    '        frame.addView(boot, FrameLayout.LayoutParams(-1, -1))\n'
    '        boot.bringToFront()\n',
    'attach-boot-overlay'
)

needle = '                webUiReady = true\n'
if needle not in s:
    raise SystemExit("VOX boot patch failed (webview-ready): readiness marker not found")
s = s.replace(needle, needle + '                updateVoxBootReadiness()\n', 1)

# Insert one small readiness gate before the existing native-content methods.
replace_once(
    '    private fun showNativeContent() {\n',
    '    private fun updateVoxBootReadiness() {\n'
    '        if (voxBootDataReady && webUiReady) voxBootOverlay?.markReady()\n'
    '    }\n\n'
    '    private fun showNativeContent() {\n',
    'readiness-gate'
)

# Force the Android launch window itself to black, before Activity content exists.
replace_once(
    '        ensureBundledRollbackBackup()\n',
    '        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))\n'
    '        window.statusBarColor = android.graphics.Color.BLACK\n'
    '        window.navigationBarColor = android.graphics.Color.BLACK\n'
    '        ensureBundledRollbackBackup()\n',
    'black-launch-window'
)

# Keep the splash/boot overlay black through its fade, then restore the app's
# transparent edge-to-edge bars so the saved VOX wallpaper is visible again.
replace_once(
    '                voxBootOverlay = null\n',
    '                voxBootOverlay = null\n'
    '                window.statusBarColor = android.graphics.Color.TRANSPARENT\n'
    '                window.navigationBarColor = android.graphics.Color.TRANSPARENT\n'
    '                applyBackdrop()\n',
    'restore-user-backdrop-after-boot'
)

main.write_text(s, encoding="utf-8")

# Patch the launch Activity theme as well: Android draws this before onCreate,
# so a runtime-only background change cannot prevent the first-frame flash.
import re
import xml.etree.ElementTree as ET

manifest = next(root.parents[3].glob("**/AndroidManifest.xml"), None)
if manifest is None:
    manifest = next(root.glob("../../../../**/AndroidManifest.xml"), None)
if manifest is not None:
    ns = "{http://schemas.android.com/apk/res/android}"
    tree = ET.parse(manifest)
    app = tree.getroot().find("application")
    theme_names = set()
    if app is not None:
        for node in [app] + list(app.findall("activity")):
            theme = node.get(ns + "theme")
            if theme and theme.startswith("@style/"):
                theme_names.add(theme.split("/", 1)[1])
    res = manifest.parent / "res"
    values_files = list((res / "values").glob("*.xml")) if (res / "values").exists() else []
    for values_file in values_files:
        try:
            xml = ET.parse(values_file)
            changed = False
            for style in xml.getroot().findall("style"):
                if style.get("name") not in theme_names:
                    continue
                for item_name, item_value in [
                    ("android:windowBackground", "#000000"),
                    ("android:statusBarColor", "#000000"),
                    ("android:navigationBarColor", "#000000"),
                    ("android:windowLightStatusBar", "false"),
                    ("android:windowLightNavigationBar", "false")
                ]:
                    item = next((x for x in style.findall("item") if x.get("name") == item_name), None)
                    if item is None:
                        item = ET.SubElement(style, "item", {"name": item_name})
                    item.text = item_value
                changed = True
            if changed:
                xml.write(values_file, encoding="utf-8", xml_declaration=True)
        except ET.ParseError:
            continue

print("VOX boot animation integrated with a black launch window and post-boot wallpaper restore")
