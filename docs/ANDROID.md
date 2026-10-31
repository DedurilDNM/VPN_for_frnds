# VOOZDUH VPN — Android-приложение

## Решения
- **Только Android.** iOS требует Apple Developer $99/год — вне бюджета.
- **Ядро — Xray-core** (своя gomobile-обёртка `android/xraycore`: `Start(config, tunFd)` / `Stop()`),
  TUN-вход Xray получает fd из `VpnService`. Приложение исключено из туннеля (`addDisallowedApplication`) — без петли.
- Почему не sing-box: актуальный Xray-сервер (reality от 10.2026) отвергает ClientHello без
  X25519MLKEM768 (как у настоящего Chrome). Проверено в CI: sing-box 1.11–1.14 не проходят, Xray-клиент — проходит.
- Версии сервера и ядра приложения закреплены и проверяются вместе в CI e2e
  (`Dockerfile: XRAY_VERSION`, `android/xraycore/go.mod`).
- **UI — Kotlin + Jetpack Compose**, стиль «агитплакат»: бумага `#ECE2CB`, чёрный `#111111`, один красный `#C1272D`,
  косая полоса, большой круг-кнопка с тенью-смещением, скруглённые карточки (`ui/Theme.kt`, `ui/Screens.kt`).
  Шрифты в `res/font` (SIL OFL 1.1, Google Fonts): заголовки — Sofia Sans Extra Condensed Black, текст — Golos Text.
- **Распространение — APK через панель**: админ загружает APK в админке, друг качает из кабинета.
  Подпись — свой keystore (хранить у владельца, нужен для обновлений).
- **Обновления в приложении.** CI кладёт номер версии в `assets/voozduh-version.json`; панель читает его при
  загрузке APK и отдаёт `GET /api/app/version` / `GET /api/app.apk` (Bearer-токен пользователя). Приложение при
  запуске сравнивает с `BuildConfig.VERSION_CODE` и показывает «ОБНОВИТЬ»: скачивает APK, сверяет SHA-256 и
  открывает системную установку поверх (разрешение «установка из этого источника» — один раз).
  Поверх ставится только APK с той же подписью: ключ в секретах GitHub `ANDROID_KEYSTORE_B64` и
  `ANDROID_KEYSTORE_PASSWORD` (alias `voozduh`). Потеряешь ключ — всем придётся один раз переустановить.
- **Автозагрузка в панель.** Коммит с `[release]` (или ручной запуск workflow): после зелёной сборки задача `release`
  отправляет APK и Windows-zip в `POST /api/release` с токеном из веб-админки (секрет GitHub `PANEL_RELEASE_TOKEN`).

## Поток
```
Логин/пароль ─► POST {panel}/api/login ─► {token, profile}
       │                                    │ token = sub_token (отзывается «Новые ключи»)
       ▼                                    ▼
  хранится локально              GET {panel}/api/profile (Bearer token) — обновление при старте
       │
 [ПОДКЛЮЧИТЬ] ─► VpnService(fd) ─► Xray-core (tun inbound -> vless+reality outbound)
```
- Адрес сервера вшит при сборке (переменная GitHub `PANEL_URL`, иначе `https://135.136.188.105:9443` — московский
  ретранслятор): на экране входа только логин и пароль, «Изменить сервер» — на всякий случай.
- Быстрый вход из кабинета: кнопка «Открыть в VOOZDUH» → `voozduh://import?server=..&token=..`.
- 401 от панели (удалён/выключен/перевыпущены ключи) → разлогин.
- **Раздельное туннелирование:** `.ru/.su/.рф` и российские сервисы на других доменах (`ConfigBuilder.RU_DIRECT`) идут
  напрямую (настоящий IP для банков/Госуслуг, разгрузка канала Риги); всё остальное — через VPN. Без переключателя.
- Самовосстановление: раз в 40 с `Xraycore.Probe` (HTTP 204 через ядро, мимо сокетов приложения); две неудачи подряд
  или смена физической сети → туннель и ядро пересоздаются (как выкл/вкл). XHTTP-соединения ротируются каждые 5–10 мин.

## API панели
| Метод | Путь | Ответ |
|---|---|---|
| POST | `/api/login` `{username,password}` | `{token, profile}` / 401 / 429 |
| GET | `/api/profile` `Authorization: Bearer <token>` | `profile` / 401 / 403 (выкл/истёк) |
| GET | `/app.apk` | APK, если загружен |

`profile = {username, expires_at, active, server:{host, port, uuid, flow, sni, public_key, short_id, fingerprint}}`

## Этапы
1. API панели + загрузка/раздача APK + кнопки в кабинете (pytest).
2. Сборка ядра `xraycore.aar` (gomobile, arm64-v8a + armeabi-v7a) — в GitHub Actions.
3. Приложение: ConfigBuilder, API-клиент, VpnService, UI (Compose), плитка в шторке. Unit-тесты.
4. CI: контракт с живой панелью; e2e — конфиг приложения + то же ядро -> настоящий Xray-сервер
   (туннель работает, чужой UUID отвергается); подписанный APK как артефакт.
