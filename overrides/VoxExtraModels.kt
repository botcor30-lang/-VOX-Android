package com.botcore.vox

/**
 * Additional verified GGUF chat models for the existing llama.cpp Android runtime.
 * Only architectures already used by the current Qwen2 runtime or established
 * Llama runtime are listed here. Newer architectures are not advertised until
 * the bundled native runtime can load them.
 */
internal object VoxExtraModels {
    val models = listOf(
        VoxModelInfo(
            "deepseek-r1-7b",
            "DeepSeek R1 Distill · 7B",
            "7B параметров",
            "4,68 ГБ · Q4_K_M",
            "◉",
            0xFF3977F6.toInt(),
            "Модель для пошаговых рассуждений, математики, объяснений и сложных вопросов.",
            "Требуется не менее 8 ГБ RAM; рекомендуется 10–12 ГБ · контекст 4K",
            "DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-7B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf",
            4_400_000_000L,
            4096,
            4,
            "Рассуждения",
            "Продвинутая",
            8,
            "731ece8d06dc7eda6f6572997feb9ee1258db0784827e642909d9b565641937b"
        ),
        VoxModelInfo(
            "llama32-3b",
            "Llama 3.2 Instruct · 3B",
            "3B параметров",
            "2,02 ГБ · Q4_K_M",
            "L",
            0xFF5C8FE8.toInt(),
            "Универсальная разговорная модель для текста, объяснений и повседневных задач.",
            "Рекомендуется от 6 ГБ RAM · контекст 4K",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            1_900_000_000L,
            4096,
            4,
            "Универсальные",
            "Умная",
            6,
            "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff"
        )

        VoxModelInfo(
            "deepseek-r1-1b5",
            "DeepSeek R1 Distill · 1.5B",
            "1.5B параметров",
            "1,12 ГБ · Q4_K_M",
            "◉",
            0xFF3977F6.toInt(),
            "Компактная модель рассуждений для логических задач, математики и объяснений.",
            "Рекомендуется от 4 ГБ RAM · контекст 4K",
            "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            1_050_000_000L,
            4096,
            3,
            "Рассуждения",
            "Умная",
            4
        ),
        VoxModelInfo(
            "qwen25-3b",
            "Qwen 2.5 Instruct · 3B",
            "3B параметров",
            "1,93 ГБ · Q4_K_M",
            "✦",
            0xFF6D63D8.toInt(),
            "Универсальная модель для общения, анализа, инструкций и русского языка.",
            "Рекомендуется от 5 ГБ RAM · контекст 4K",
            "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            1_800_000_000L,
            4096,
            4,
            "Универсальные",
            "Умная",
            5
        ),
        VoxModelInfo(
            "llama32-1b",
            "Llama 3.2 Instruct · 1B",
            "1B параметров",
            "808 МБ · Q4_K_M",
            "L",
            0xFF5C8FE8.toInt(),
            "Лёгкая универсальная модель для быстрых локальных ответов.",
            "Подходит для смартфонов с 3–4 ГБ RAM · контекст 4K",
            "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            750_000_000L,
            4096,
            3,
            "Универсальные",
            "Лёгкая",
            3,
            "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83"
        ),
    )
}
