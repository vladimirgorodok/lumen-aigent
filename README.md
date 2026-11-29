# Lumen AIgent

Свой AI-агент для Android: чат с LLM, свои провайдеры, инструменты и навыки.

## Возможности
- **Чат со стримингом** — ответы приходят по мере генерации (SSE), с кнопкой ⏹ остановки.
- **Провайдеры**: RouterAI (`https://routerai.ru/api/v1`) и любые OpenAI-совместимые
  (Ollama, LM Studio, vLLM — пользователь вводит URL и ключ).
- **Гибкие параметры генерации**: приоритет **чат → модель → глобально** (temperature, maxTokens, промпт).
- **Инструменты**: веб-поиск — через плагин RouterAI (`plugins: [{id:"web"}]`)
  или внешний API (SerpApi / Brave / Tavily); HTTP-запрос, калькулятор.
- **Навыки (skills)**: Markdown-инструкции, добавляемые к системному промпту.
- **Картинки**: вложения (vision), рендер изображений из ответов, просмотр на весь экран, сохранение в галерею.
- **Правка и ветвление**: изменить своё сообщение и ответить заново, ♻️ повторить ответ, 🌿 ветки диалога.
- **Стоимость**: токены (↑ in / ↓ out) и ≈ ₽ под каждым ответом — по ценам модели.
- **Дневник обучения**: 👍/👎/✏️ и рефлексия LLM, предлагающая правки промпта и навыков.
- **Обновления**: проверка GitHub Releases и установка APK прямо из приложения.
- **Ключи API** — в EncryptedSharedPreferences (AES256-GCM).

## Сборка
```bash
./gradlew assembleRelease   # подписанный APK: app/build/outputs/apk/release/
./gradlew assembleDebug     # отладочный APK:  app/build/outputs/apk/debug/
```
Требуется JDK 17 и Android SDK (platform 34).

### Подпись release-сборки
Ключ и пароли берутся из `keystore.properties` (в git не попадает) или переменных окружения
`LUMEN_STORE_FILE`, `LUMEN_STORE_PASSWORD`, `LUMEN_KEY_ALIAS`, `LUMEN_KEY_PASSWORD`.
Если keystore не найден, release подписывается debug-ключом (чтобы сборка прошла).

Создать ключ:
```bash
keytool -genkeypair -v -keystore lumen-release.keystore -alias lumen \
  -keyalg RSA -keysize 2048 -validity 10000
```

## CI / автовыпуск
Готовые workflow-файлы лежат в `ci/github-workflows/`:
- `ci.yml` — сборка debug APK на каждый push/PR.
- `release.yml` — при публикации релиза собирает **подписанный** APK и прикрепляет к релизу.

Чтобы включить CI, скопируйте их в `.github/workflows/` в репозитории на GitHub
(веб-интерфейс GitHub: **Add file → Create new file**, путь `.github/workflows/release.yml`).
Через API это не проходит — у токена нет scope `workflow`, поэтому файлы хранятся отдельно.

Для подписи в CI добавьте secrets: `KEYSTORE_BASE64` (base64 от keystore),
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Получить base64 от keystore:
```bash
base64 -w0 lumen-release.keystore
```

## Установка на устройство
```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Структура
```
app/src/main/java/ru/lumen/aigent/
├── data/
│   ├── provider/LlmClient.kt      # OpenAI-совместимый клиент (SSE + tool_calls + usage)
│   ├── settings/SettingsRepository.kt
│   ├── skills/SkillRepository.kt
│   ├── update/                    # проверка и установка обновлений
│   ├── media/MediaClient.kt       # image/video/speech
│   └── tools/WebSearchTool.kt     # SerpApi / Brave / Tavily
├── domain/
│   ├── Agent.kt                   # Цикл агента: LLM → tools → LLM
│   └── model/Models.kt
└── ui/
    ├── chat/    providers/    settings/    theme/
```
