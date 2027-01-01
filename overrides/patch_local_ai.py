from pathlib import Path
import sys
root = Path(sys.argv[1])
local_ai = root / "LocalAi.kt"
main = root / "MainActivity.kt"

def once(text, old, new, label):
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"Patch {label}: expected exactly one match, got {count}")
    return text.replace(old, new, 1)

s = local_ai.read_text(encoding="utf-8")
s = once(s,
    '    val fileName: String, val url: String, val minimumBytes: Long, val contextSize: Int, val threads: Int,\n)',
    '    val fileName: String, val url: String, val minimumBytes: Long, val contextSize: Int, val threads: Int,\n' +
    '    val category: String = "Универсальные", val level: String = "Умная",\n' +
    '    val recommendedRamGb: Int = 6, val sha256: String = "",\n)',
    "model metadata")
s = once(s, '    )\n\n    fun catalog(): List<VoxModelInfo> = models',
          '    ) + VoxExtraModels.models\n\n    fun catalog(): List<VoxModelInfo> = models',
          "append verified models")
s = once(s, '    fun catalog(): List<VoxModelInfo> = models\n',
          '    fun catalog(): List<VoxModelInfo> = models.map { model -> when (model.id) {\n' +
          '        "chat05", "coder05" -> model.copy(category = if (model.id.startsWith("coder")) "Программирование" else "Универсальные", level = "Лёгкая", recommendedRamGb = 3)\n' +
          '        "chat15", "coder15" -> model.copy(category = if (model.id.startsWith("coder")) "Программирование" else "Универсальные", recommendedRamGb = 4)\n' +
          '        "coder3" -> model.copy(category = "Программирование", recommendedRamGb = 6)\n' +
          '        else -> model\n' +
          '    } }\n' +
          '    fun compatibilityReason(context: Context, id: String): String? {\n' +
          '        val model = catalog().firstOrNull { it.id == id } ?: return "Модель не найдена"\n' +
          '        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager\n' +
          '        val memory = android.app.ActivityManager.MemoryInfo()\n' +
          '        activityManager?.getMemoryInfo(memory)\n' +
          '        val totalGb = memory.totalMem / (1024.0 * 1024.0 * 1024.0)\n' +
          '        if (totalGb > 0 && totalGb < model.recommendedRamGb) return "Для запуска нужно " + model.recommendedRamGb + " ГБ памяти. Доступно на устройстве около " + totalGb.toInt() + " ГБ."\n' +
          '        val free = android.os.StatFs(context.filesDir.absolutePath).availableBytes\n' +
          '        if (free < model.minimumBytes + 350_000_000L) return "Недостаточно свободного места для загрузки и запуска"\n' +
          '        return null\n' +
          '    }\n\n' +
          '    fun deleteModel(context: Context, id: String): Boolean {\n' +
          '        val model = models.firstOrNull { it.id == id } ?: return false\n' +
          '        val file = File(File(context.filesDir, "vox_models"), model.fileName)\n' +
          '        val removed = !file.exists() || file.delete()\n' +
          '        if (loadedPath == file.absolutePath) { loadedModel = null; loadedPath = null }\n' +
          '        return removed\n' +
          '    }\n',
          "device compatibility and model deletion")

s = once(s,
    '    fun selectModel(context: Context, id: String) {\n' +
    '        require(models.any { it.id == id }) { "Неизвестная модель" }\n' +
    '        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()\n' +
    '    }',
    '    fun selectModel(context: Context, id: String) {\n' +
    '        require(models.any { it.id == id }) { "Неизвестная модель" }\n' +
    '        if (selectedModelId(context) != id) { loadedModel = null; loadedPath = null; System.gc() }\n' +
    '        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()\n' +
    '    }',
    "release old native model when switching")
s = once(s,
    '                if (partial.length() < model.minimumBytes) throw IllegalStateException("Файл модели скачался не полностью: " + partial.length() + " байт")\n' +
    '                if (!hasValidGgufHeader(partial)) {\n' +
    '                    partial.delete()\n' +
    '                    throw IllegalStateException("Загруженный файл не является моделью GGUF")\n' +
    '                }\n' +
    '                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить повреждённую модель")',
    '                if (partial.length() < model.minimumBytes) throw IllegalStateException("Файл модели скачался не полностью: " + partial.length() + " байт")\n' +
    '                if (model.sha256.isNotBlank()) {\n' +
    '                    val digest = java.security.MessageDigest.getInstance("SHA-256")\n' +
    '                    partial.inputStream().use { input ->\n' +
    '                        val block = ByteArray(1024 * 1024)\n' +
    '                        while (true) { val n = input.read(block); if (n < 0) break; digest.update(block, 0, n) }\n' +
    '                    }\n' +
    '                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }\n' +
    '                    if (!actual.equals(model.sha256, ignoreCase = true)) { partial.delete(); throw IllegalStateException("Контрольная сумма модели не совпала; файл удалён") }\n' +
    '                }\n' +
    '                if (!hasValidGgufHeader(partial)) {\n' +
    '                    partial.delete()\n' +
    '                    throw IllegalStateException("Загруженный файл не является моделью GGUF")\n' +
    '                }\n' +
    '                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить повреждённую модель")',
    "model sha256 verification")
local_ai.write_text(s, encoding="utf-8")

s = main.read_text(encoding="utf-8")
s = s.replace('            "local_models" -> showLocalModels()', '            "model_picker" -> showModelPicker()\n            "local_models" -> showLocalModels()')
s = once(s, '        "local_models" -> "Локальные модели"\n',
          '        "local_models" -> "Библиотека ИИ"\n        "model_picker" -> "Выбор модели"\n',
          "native screen title")
s = once(s,
    '@JavascriptInterface fun showModels() { runIfWebUiReady { openNativeScreen("local_models") } }',
    '@JavascriptInterface fun showModels() { runIfWebUiReady { openNativeScreen("model_picker") } }\n' +
    '        @JavascriptInterface fun showModelLibrary() { runIfWebUiReady { openNativeScreen("local_models") } }',
    "separate picker bridge")

main.write_text(s, encoding="utf-8")
print("Patched model catalog, device checks and picker routes.")
