from pathlib import Path
import sys
import xml.etree.ElementTree as ET

root = Path(sys.argv[1])
main = root / "MainActivity.kt"
s = main.read_text(encoding="utf-8")


def replace_once(old, new, label):
    global s
    if s.count(old) != 1:
        raise SystemExit(f"VOX boot patch failed ({label}): expected one match")
    s = s.replace(old, new, 1)


replace_once(
    '    private var capturingLiquidGlassBackdrop = false\n',
    '''    private var capturingLiquidGlassBackdrop = false
    private var voxBootOverlay: VoxBootAnimationView? = null
    private var voxBootReported = false
    private val bootFailure = Runnable { showBootFailure() }
    private fun showBootFailure() {
        if (voxBootInProgress && !isFinishing && !isDestroyed) {
            // A broken panel must have a way out. This replaces the splash
            // only after load failure and never delays a successful launch.
            voxBootInProgress = false
            voxBootOverlay?.removeCallbacks(bootFailure)
            voxBootOverlay = null
            setContentView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(24), dp(24), dp(24))
                setBackgroundColor(bg)
                addView(label("Не удалось открыть интерфейс", 18f, white, true))
                addView(primaryAction("Повторить запуск") { recreate() }, fullLp(top = 16))
            })
        }
    }
''',
    'boot-state'
)

replace_once(
    '        buildUi()\n        handleExternalIntent(intent)\n',
    '''        VoxBootManager(this).initialize(prefs) { report ->
            if (isFinishing || isDestroyed || !voxBootInProgress) return@initialize
            voxBootReported = true
            if (!report.canOpenApp) android.util.Log.w("VOX-Boot", report.warnings.joinToString())
            if (!report.assetsReady) bootFailure.run() else updateVoxBootReadiness()
        }
        buildUi()
        handleExternalIntent(intent)
''',
    'start-boot-manager'
)

replace_once(
    '        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))\n',
    '''        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val boot = VoxBootAnimationView(this).apply {
            onFinished = {
                (parent as? FrameLayout)?.removeView(this)
                voxBootOverlay = null
            }
        }
        voxBootOverlay = boot
        frame.addView(boot, FrameLayout.LayoutParams(-1, -1))
        boot.postDelayed(bootFailure, 15_000L)
''',
    'attach-boot-overlay'
)

replace_once(
    '                webUiReady = true\n',
    '                webUiReady = true\n                updateVoxBootReadiness()\n',
    'webview-ready'
)

replace_once(
    '    private fun showNativeContent() {\n',
    '''    private fun updateVoxBootReadiness() {
        if (!voxBootInProgress || !voxBootReported || !webUiReady) return
        val overlay = voxBootOverlay ?: return
        overlay.removeCallbacks(bootFailure)
        voxBootInProgress = false
        // Restore the wallpaper behind the fading sphere, not after its exit.
        applyBackdrop()
        voxWebView?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        overlay.markReady()
    }

    private fun showNativeContent() {
''',
    'readiness-gate'
)

replace_once(
    '    override fun onDestroy() {\n',
    '''    override fun onDestroy() {
        voxBootOverlay?.removeCallbacks(bootFailure)
        voxBootOverlay?.onFinished = null
''',
    'dispose-boot'
)

main.write_text(s, encoding="utf-8")

# The original APK uses a framework theme. Give just the launcher activity
# a child theme so Android itself starts black before onCreate runs.
manifest = root.parents[3] / "AndroidManifest.xml"
if manifest.is_file():
    ns = "http://schemas.android.com/apk/res/android"
    ET.register_namespace("android", ns)
    android = "{" + ns + "}"
    tree = ET.parse(manifest)
    app = tree.getroot().find("application")
    activity = next(a for a in app.findall("activity")
                    if a.get(android + "name", "").endswith(".MainActivity"))
    parent = activity.get(android + "theme") or app.get(android + "theme")
    activity.set(android + "theme", "@style/VoxLaunchTheme")
    tree.write(manifest, encoding="utf-8", xml_declaration=True)

    def theme(folder, name, inherit, items):
        res = manifest.parent / "res" / folder
        res.mkdir(parents=True, exist_ok=True)
        resources = ET.Element("resources")
        style = ET.SubElement(resources, "style", {"name": name, "parent": inherit})
        for key, value in items.items():
            ET.SubElement(style, "item", {"name": "android:" + key}).text = value
        ET.ElementTree(resources).write(res / (name.lower() + ".xml"), encoding="utf-8")

    theme("values", "VoxLaunchBase", parent, {
        "windowBackground": "#000000",
        "statusBarColor": "#000000",
        "navigationBarColor": "#000000",
        "windowLightStatusBar": "false",
        "windowLightNavigationBar": "false",
    })
    theme("values", "VoxLaunchTheme", "@style/VoxLaunchBase", {})
    # Hide the OS's default launcher icon without changing the icon on the device.
    theme("values-v31", "VoxLaunchTheme", "@style/VoxLaunchBase", {
        "windowSplashScreenBackground": "#000000",
        "windowSplashScreenAnimatedIcon": "@android:color/transparent",
    })

print("VOX boot animation installed with a black launch theme and readiness-driven exit.")
