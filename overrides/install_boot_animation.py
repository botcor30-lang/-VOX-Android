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
    '        buildUi()\n        if (Build.VERSION.SDK_INT >= 33',
    '        buildUi()\n'
    '        val bootManager = VoxBootManager(this)\n'
    '        bootManager.initialize(prefs) { report ->\n'
    '            voxBootReported = true\n'
    '            voxBootDataReady = report.canOpenApp\n'
    '            if (!report.canOpenApp) android.util.Log.w("VOX-Boot", "Boot checks completed with warnings: ${report.warnings.joinToString()}")\n'
    '            updateVoxBootReadiness()\n'
    '        }\n'
    '        if (Build.VERSION.SDK_INT >= 33',
    'start-boot-manager'
)

replace_once(
    '        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))\n',
    '        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))\n'
    '        val boot = VoxBootAnimationView(this).apply {\n'
    '            onFinished = {\n'
    '                voxBootOverlay?.let { overlay -> (overlay.parent as? FrameLayout)?.removeView(overlay) }\n'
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

main.write_text(s, encoding="utf-8")
print("VOX boot animation integrated into MainActivity")
