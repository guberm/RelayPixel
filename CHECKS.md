# Проверка на Windows

- Python 3.12: 9 passed, 2 предупреждения (audioop, Starlette TestClient). Два WebSocket в TestClient, REST подменён. HTTP провайдеров в unit-тестах подменён. Compose YAML разобран, Docker отсутствует.
- StateTest на реальной JVM отдельно от Android через временный Kotlin/JVM проект: PASS. После установки Android SDK 35: Gradle test lintDebug assembleDebug PASS. Debug и release StateTest: 0 failures. Lint: 6 предупреждений, 0 ошибок. Debug APK dev.guber.relay 0.1, minSdk 34, arm64-v8a, подпись v2 подтверждена. adb devices пуст.
- Реальный локальный Mimvox HTTP, профиль my-voice (en), модель omnivoice, фраза Hello, I am using a voice translator. После загрузки движка два POST вернули 200, PCM 171840 и 192000 байт, время до получения ответа 156,109 и 95,688 с соответственно. Качество тембра на слух не оценивалось. Таймаут local по умолчанию 45 с недостаточен для этого ПК. Для диагностики LOCAL_TIMEOUT=300, для живой речи этот ПК не подходит.
- Нет проверки на сети Twilio, Deepgram, OpenAI, ElevenLabs, GPU sidecar или Pixel. Нет замера сквозной задержки. Не production.
