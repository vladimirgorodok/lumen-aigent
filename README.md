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
- **Сборка APK агентом** 🔨: инструмент `build_android_apk` — генерирует Android-проект и собирает APK
  **локально в Termux** (SDK тянется с `dl.google.com`) или **в облаке GitHub Actions** (авто-выбор; облако — если Termux нет).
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
- `.github/workflows/ci.yml` — сборка debug APK на каждый push/PR.
- `.github/workflows/release.yml` — при публикации релиза собирает **подписанный** APK и прикрепляет к релизу.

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

## Сборка APK агентом (🔨 в настройках)

Агент умеет создавать Android-приложения и собирать APK — просто попросите «создай APK».
Работает двумя путями, авто-выбор:

1. **Локально через Termux** (если Termux установлен). Lumen кладёт ZIP проекта и bootstrap-скрипт в
   `Download/LumenBuilds`, отправляет команду в Termux (`com.termux.RUN_COMMAND`). Скрипт сам скачивает
   `commandlinetools-linux` с `dl.google.com`, ставит `platform-tools`, `build-tools`, `platforms;android-34`,
   Gradle 8.7 и собирает APK. Готовый файл: `Download/LumenBuilds/<проект>-debug.apk`.
   > **Почему через Termux:** Android 10+ (наш targetSdk 34) запрещает запуск исполняемых файлов из
   > каталога данных приложения. Termux — легальная среда, где aapt2/d8/java могут исполняться.
   > Нужно разрешить внешние команды: в Termux `~/.termux/termux.properties` → `allow-external-apps=true`
   > и перезапустить Termux.
2. **Облако GitHub Actions** (если Termux нет или выбран режим «Облако»). Lumen коммитит сгенерированный
   проект в репозиторий через GitHub API и запускает workflow — раннер сам тянет Android SDK и собирает APK.

Настройки: **Настройки → 🔨 Сборка APK агентом** — режим (Авто/Termux/Облако), терминальный пакет,
GitHub-репозиторий и токен (`repo`+`workflow`), авто-установка.

## Структура
```
app/src/main/java/ru/lumen/aigent/
├── data/
│   ├── provider/LlmClient.kt      # OpenAI-совместимый клиент (SSE + tool_calls + usage)
│   ├── settings/SettingsRepository.kt
│   ├── skills/SkillRepository.kt
│   ├── update/                    # проверка и установка обновлений
│   ├── build/                     # сборка APK: ProjectGenerator, TermuxRunner, CloudBuilder
│   ├── media/MediaClient.kt       # image/video/speech
│   └── tools/WebSearchTool.kt     # SerpApi / Brave / Tavily
├── domain/
│   ├── Agent.kt                   # Цикл агента: LLM → tools → LLM
│   └── model/Models.kt
└── ui/
    ├── chat/    providers/    settings/    theme/
```
