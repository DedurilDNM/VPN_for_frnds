# VOOZDUH VPN — Android-приложение

## Решения
- **Только Android.** iOS требует Apple Developer $99/год — вне бюджета.
- **Ядро — sing-box 1.11.15 (libbox через gomobile).** Поддерживает VLESS+Reality+Vision и TUN по fd из
  `VpnService`; стабильный простой API `NewService(config, platform)` (1.12+ сильно усложнился).
  Теги: `with_gvisor,with_utls` (минимум для Reality + TUN-стека).
- **UI — Kotlin + Jetpack Compose**, тёмная «воздушная» тема, одна большая кнопка.
- **Распространение — APK через панель**: админ загружает APK в админке, друг качает из кабинета.
  Подпись — свой keystore (хранить у владельца, нужен для обновлений).

## Поток
```
Логин/пароль ─► POST {panel}/api/login ─► {token, profile}
       │                                    │ token = sub_token (отзывается «Новые ключи»)
       ▼                                    ▼
  хранится локально              GET {panel}/api/profile (Bearer token) — обновление при старте
       │
 [ПОДКЛЮЧИТЬ] ─► VpnService ─► libbox(config: tun-inbound + vless-reality outbound)
```
- Адрес сервера: по умолчанию вшит при сборке (`PANEL_URL`), можно изменить на экране входа.
- Быстрый вход из кабинета: кнопка «Открыть в VOOZDUH» → `voozduh://import?server=..&token=..`.
- 401 от панели (удалён/выключен/перевыпущены ключи) → разлогин.

## API панели
| Метод | Путь | Ответ |
|---|---|---|
| POST | `/api/login` `{username,password}` | `{token, profile}` / 401 / 429 |
| GET | `/api/profile` `Authorization: Bearer <token>` | `profile` / 401 / 403 (выкл/истёк) |
| GET | `/app.apk` | APK, если загружен |

`profile = {username, expires_at, active, server:{host, port, uuid, flow, sni, public_key, short_id, fingerprint}}`

## Этапы
1. API панели + загрузка/раздача APK + кнопки в кабинете (pytest).
2. Тулчейн: Android SDK/NDK, gomobile, сборка `libbox.aar` (arm64-v8a, armeabi-v7a).
3. Приложение: конфиг-билдер (unit-тесты), API-клиент (тесты на MockWebServer-less фейке), VpnService, UI.
4. Сборка подписанного APK, проверка `apkanalyzer`, скриншоты UI (Robolectric/Paparazzi — если влезет).
5. `android/build.sh` для пересборки + README.
