# Lumen AIgent

Свой AI-агент для Android: чат с LLM, свои провайдеры, инструменты и навыки.

## Возможности (v0.1)
- **Чат со стримингом** — ответы приходят по мере генерации (SSE).
- **Провайдеры**: RouterAI (`https://routerai.ru/api/v1`) и любые OpenAI-совместимые
  (Ollama, LM Studio, vLLM — пользователь вводит URL и ключ).
- **Инструменты**: веб-поиск — через плагин RouterAI (`plugins: [{id:"web"}]`)
  или внешний API (SerpApi / Brave / Tavily).
- **Навыки (skills)**: Markdown-инструкции, добавляемые к системному промпту
  (файлы `skills/<id>/skill.json` + `SKILL.md`).
- **Ключи API** — в EncryptedSharedPreferences (шифрование AES256-GCM).

## Сборка
```bash
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/
```

Требуется JDK 17 и Android SDK (platform 34).

## Установка на устройство
```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Структура
```
app/src/main/java/ru/lumen/aigent/
├── data/
│   ├── provider/LlmClient.kt      # OpenAI-совместимый клиент (SSE + tool_calls)
│   ├── settings/SettingsRepository.kt
│   ├── skills/SkillRepository.kt
│   └── tools/WebSearchTool.kt     # SerpApi / Brave / Tavily
├── domain/
│   ├── Agent.kt                   # Цикл агента: LLM → tools → LLM
│   └── model/Models.kt
└── ui/
    ├── chat/    providers/    settings/    theme/
```

## Дорожная карта
- [ ] История чатов в БД (Room) с сохранением между запусками
- [ ] Markdown-рендеринг ответов
- [ ] Больше инструментов: HTTP-запросы, чтение файлов приложения, калькулятор
- [ ] Импорт навыков из файлов/URL
- [ ] Голосовой ввод
