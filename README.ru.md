<img src="docs/relay-pixel.svg" alt="Relay Pixel" width="88" height="88">

# Relay Pixel

[English](README.md) · **Русский**

Relay Pixel переводит телефонные разговоры между английским и русским. Вы слышите оригинал и читаете перевод на экране. Ответ можно продиктовать по-русски или набрать текстом. Собеседник слышит английскую речь, устанавливать приложение ему не нужно.

**Настройки → Тема**: системная, светлая или тёмная. **Язык интерфейса**: как в ОС, русский или английский. Эти настройки не меняют направление перевода. Значок приложения поддерживает системную окраску Android.

Инженерная версия, не готовая к реальным конфиденциальным звонкам. Один владелец, один активный звонок, одно приложение на экране. Обычная телефония только на стороне адресата. Нужны интернет и оплачиваемый Twilio. Нет SIM-инъекции, root, Shizuku, Firebase, трекеров. Нет поддержки экстренных номеров. Не использовать синтез для голосовой идентификации. Предупредите человека о синтезе, переводе и обработке аудио; перед записью получите согласие.

## Маршруты

- Pixel → WSS /phone → FastAPI → REST Calls (Twilio) → PSTN. Twilio получает inline TwiML Connect/Stream, открывает WSS /media/{random}. Подпись Twilio и CallSid проверяются. Входящая речь: μ-law 8000 → PCM16 LE mono 16000 → Android AudioTrack; копия → Deepgram Nova-3 EN → OpenAI Chat Completions → русские субтитры. Промежуточные гипотезы оригинала, перевод по финальным фрагментам. Нет русской озвучки, выбран вариант субтитров.
- В голосовом режиме AudioRecord отдаёт кадры по 640 байт (20 мс), затем Deepgram RU → OpenAI EN → голос → μ-law. Текст EN минует перевод. local и auto обрабатывают фразы последовательно. У Mimvox HTTP ответ после синтеза фразы целиком; ElevenLabs Flash v2.5 отдаёт ulaw_8000 потоком. Нет гарантий задержки или точности. IVR отключает ASR, останавливает очереди, оставляет оригинал и клавиши. Микрофон напрямую только после явного включения. dtmf.digits уходит в текущий StreamSid, без перезапуска звонка. Не вводите PIN или одноразовые коды.
- Android Keystore AES-GCM защищает конфигурацию и историю на диске. При звонке ключи расшифровываются и передаются по TLS в память доверенного сервера. Это не сквозное шифрование. Постоянного хранилища ключей провайдеров на мосту нет. Отдельный секрет допуска RELAY_TOKEN нужен на обоих концах. Облачные сервисы имеют собственные политики хранения; local относится только к голосу. Даже при local используются Twilio, Deepgram и OpenAI. Mimvox может писать текст в собственный engine.log. Проверьте журналы, swap и резервные копии. Не включайте запись трафика, body logging, debug или дампы среды.

## 1. Сервер

1. Linux VPS с Docker Engine и Compose v2, DNS A/AAAA для своего домена, TCP 443 и 80 для сертификата. Оставьте 8080 только на loopback. Не публикуйте 8765. Установите Caddy на хост. В корне репозитория создайте `.env` с правами 600. Пример, значения заменить:

```ini
PUBLIC_HOST=relay.example.org
RELAY_TOKEN=REPLACE_WITH_RANDOM_HEX
ALLOW_PREFIX=+1
LOCAL_URL=http://host.docker.internal:8765
PROFILE=my-voice
MODEL=mimvox
LOCAL_TIMEOUT=45
```

Сгенерируйте отдельный токен с `openssl rand -hex 32` в приватном терминале. Для первого запуска сузьте ALLOW_PREFIX до полного собственного тестового номера. Список через запятую без пробелов. Ограничьте направления и расходы также в Twilio. Запуск из корня: `docker compose config --quiet && docker compose up -d --build relay`, проверка `docker compose ps`. Один worker обязателен: сессии в RAM. Не перезапускайте во время разговора. Для остановки после звонка `docker compose down`.

2. Блок Caddyfile (замените домен на PUBLIC_HOST, без префикса пути):

```caddy
relay.example.org {
    reverse_proxy 127.0.0.1:8080
}
```

Проверить `caddy validate --config /etc/caddy/Caddyfile`, применить штатной перезагрузкой конфигурации. Не меняйте URL, Upgrade или X-Twilio-Signature. `/` возвращает 404 намеренно. Не включайте access logs с полным путём. Ограничьте /phone своей сетью, оставьте /media/* доступным Twilio. Без валидного токена /phone должен отклонить WebSocket.

3. Вариант без Docker для локальной проверки с Python 3.12 (audioop удалён в 3.13): `cd backend`, создайте venv, `python -m pip install -r requirements.txt pytest`, `python -m pytest -q`, экспортируйте переменные окружения вручную (.env читает Compose, не Python), `python -m uvicorn bridge:app --host 127.0.0.1 --port 8080 --no-access-log --ws websockets --ws-max-size 65536`. Для PSTN всё равно нужен публичный TLS.

## 2. Свой голос

- Mimvox: выберите английский профиль с вашим чистым reference.wav, проверьте произношение внутри Mimvox. Для нового профиля импортируйте запись одного говорящего без музыки и других голосов, укажите en, сохраните ID в PROFILE. На проверенном Windows ПК профиль `my-voice`, язык en. С закрытым GUI запустите `mimvox-server.exe --bind 127.0.0.1:8765 --require-token` или включите встроенный API. Получите токен локально через интерфейс Mimvox, введите только в приложении. Проверьте `/health`, `/v1/audio/voices`, `/v1/models` с Bearer. Первая загрузка может дать 503. Прогрейте модель заранее. `MODEL=omnivoice` выбирает её явно. Для Python на том же хосте задайте `LOCAL_URL=http://127.0.0.1:8765`. Для VPS нужен приватный защищённый маршрут к движку, например VPN и TLS-прокси с проверкой токена. host.docker.internal не указывает на удалённый Windows и не делает loopback доступным из Linux Docker. Не открывайте движок в интернет.
- Вместо Mimvox: `backend/sample.py` в отдельном окружении GPU с совместимыми PyTorch, CUDA, fastapi, uvicorn, numpy, scipy, soundfile и **одним** из `coqui-tts`, `f5-tts`. Заранее установите веса по лицензии модели. Задайте `ENGINE=xtts` или `ENGINE=f5`, `SAMPLE=/absolute/path/reference.wav`, для F5 `REFERENCE_TEXT` с точным английским текстом записи, опционально `SAMPLE_TOKEN`. Запустите `python -m uvicorn sample:app --app-dir backend --host 127.0.0.1 --port 8765 --no-access-log`. Модель загружается по первому запросу и кешируется. PolGen-RVC опционален после синтеза: нужен совместимый checkout Bebra777228/PolGen-RVC в PYTHONPATH, рабочая папка этого checkout, веса и RVC_MODEL с именем обученной модели. WAV сам по себе не модель RVC. Не загружайте недоверенные веса.
- Compose с уже подготовленным GPU-образом: `GPU_IMAGE` с этими зависимостями и весами, `SAMPLE_PATH` абсолютный путь на хосте, `LOCAL_URL=http://sample:8765`, `ENGINE`, для F5 `REFERENCE_TEXT`; `docker compose --profile gpu up -d --build`. Нужны NVIDIA Container Toolkit и Compose с поддержкой gpus. Образ GPU не входит в репозиторий. Не подключайте посторонние контейнеры к этой сети.
- ElevenLabs: при согласии на загрузку собственного образца откройте Voices → Add a voice → Instant Voice Clone, добавьте тот же WAV, подтвердите права. Скопируйте Voice ID и ограниченный TTS API key в настройки телефона. `cloud` идёт сразу в ElevenLabs, `auto` пробует local с HTTP-таймаутом 0,75 с и при ошибке до первых байтов передаёт фразу в облако. `local` никогда не использует ElevenLabs. Не считайте таймаут замером end-to-end.

## 3. Телефония и Pixel

1. В Twilio Console создайте отдельный subaccount, выберите Voice-capable номер либо подтвердите свой номер в Verified Caller IDs. Разрешите только нужные страны в Voice Geographic Permissions. Trial может ограничить адресатов. Доступ к 1-800 зависит от маршрута, страны и политики получателя. Входящий webhook номера не нужен. Используйте Account SID и Auth Token этого же аккаунта. Создайте ключи Deepgram для streaming и OpenAI для gpt-4o-mini. Не помещайте их в Git или APK.
2. JDK 17, Android Studio SDK Manager → Android SDK Platform 35, Build-Tools 35.0.0, Platform-Tools. Прочтите условия Google и подтвердите при согласии. Укажите SDK через ANDROID_HOME или `sdk.dir=C:/Users/guber/AppData/Local/Android/Sdk` в local.properties. В корне `./gradlew test lintDebug assembleDebug` (PowerShell: `.\gradlew.bat test lintDebug assembleDebug`). Ожидаемый файл `app/build/outputs/apk/debug/app-debug.apk`. В APK есть AndroidX graphics.path с поддержкой arm64-v8a, универсальный APK, minSdk 34. Это не подтверждение совместимости на Android 14-17.
3. Pixel: Настройки → О телефоне → 7 нажатий на номер сборки → Система → Для разработчиков → Отладка по USB. Подключите кабель, разрешите ПК. `adb devices -l`, убедитесь, что выбран правильный Pixel, `adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`. После установки выключите отладку. Не распространяйте debug APK.
4. Relay Pixel → Настройки → введите домен без схемы, Relay token, Caller ID E.164, ключи, режим TTS и пресеты через `|` → Сохранить. Звонок начинается с отключённым микрофоном. Для перевода: Голос → Включить перевод с микрофона → разрешить микрофон. Для текста выберите RU/EN и нажмите Озвучить. IVR → клавиши → Субтитры. При смене режима микрофон включайте заново. Подключите Pixel Buds в Android заранее, затем Buds или Динамик. Не сворачивайте и не поворачивайте приложение: нет фонового сервиса, onStop глушит микрофон, уничтожение Activity завершает звонок. История сохраняет финальные реплики перевода, не IVR. Итоги опционально по последним 30 тысячам символов. Запись, если разрешена, хранится у Twilio, включая IVR.

## Приёмка на контролируемом номере

Сначала собственный тестовый номер и согласие участника, не банк. Проверьте Caller ID, ответ, занято, отсутствие ответа, разрыв сети, завершение с обеих сторон и статус Completed/конечный в Twilio Call Logs. При сбое вручную завершите активный вызов в Twilio; сервер задаёт лимит 3600 с. Проверьте распознавание всех 12 клавиш на IVR, отсутствие утечки прямой речи в text/voice, смену Buds/динамика, эхо, длинные реплики, числа, прерывание синтеза, очистку истории. Сверяйте речь на принимающем конце. Замерьте отдельно конец фразы → финал ASR → перевод → первый байт TTS → слышимый звук на другом телефоне, холодный и прогретый режимы. Тесты с подменёнными провайдерами не доказывают работу линии.

Ссылки: [Twilio WebSocket](https://www.twilio.com/docs/voice/media-streams/websocket-messages), [Twilio demo](https://github.com/twilio-samples/live-translation-openai-realtime-api), [Palabra](https://github.com/PalabraAI/twilio-demo), [Mimvox API](https://github.com/tarpetos/mimvox/blob/main/docs/protocol/09-http-api.md).