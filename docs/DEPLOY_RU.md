# Рабочая схема для России (проверено на телефоне, 30.10.2026)

```
Телефон ──► Москва 135.136.188.105 (мост, nftables DNAT) ──► Рига 217.60.1.14 (Xray + панель) ──► интернет
            порты 80 / 9443 (панель) / 47443 (VPN)
```

## Что и почему
| Проблема (найдена по логам) | Решение |
|---|---|
| Оператор не резолвит `*.sslip.io` | панель по IP с сертификатом Let's Encrypt на IP (профиль shortlived), `default_sni` |
| Порты 80/443/8443 к хостингу закрыты | нестандартные порты: панель 9443, VPN 47443 (`set-address.sh`) |
| Шифрованный трафик с телефона на зарубежный IP режется | мост через российский VPS (`relay/relay.sh`) |
| Поток новых TCP+Vision соединений — DPI выбрасывает ClientHello | транспорт XHTTP (`TRANSPORT=xhttp`, по умолчанию) |
| Первый пакет TLS распознаётся DPI | фрагментация ClientHello в приложении (`freedom.fragment`) |
| Android + отпечаток chrome: «подключено, но трафика нет» | `FINGERPRINT=firefox` (по умолчанию) |
| sing-box/Hiddify не проходят Reality у Xray ≥ 26.9.8 | ядро приложения — Xray; для iPhone — Happ |

## Настройки основного сервера (`.env`)
```
SERVER_ADDR=135.136.188.105      # клиенты идут на мост
PANEL_IP=135.136.188.105
PANEL_PORT=9443
PANEL_URL=https://135.136.188.105:9443
VLESS_PORT=47443
REALITY_DEST=www.microsoft.com:443
REALITY_SNI=www.microsoft.com     # НЕ *.sslip.io — домен заблокирован
TRANSPORT=xhttp
FINGERPRINT=firefox
```
Ставится: `./install.sh` → правка REALITY_* → `./set-address.sh <IP моста> 9443 47443`.
Мост: `bash relay/relay.sh <IP основного> 9443 47443`.

## Диагностика
- Доступность порта из России (с моста): `timeout 5 bash -c "</dev/tcp/<IP>/<порт>" && echo открыт`
- Что видит сервер: `docker compose logs --since 3m panel | grep -oE "accepted (tcp|udp)|invalid connection.*: [a-z ]+$" | sort | uniq -c`
  (нужен `XRAY_LOGLEVEL=info` в `.env`)
- SSH с телефона к зарубежному серверу рвётся — заходить через мост: `ssh root@<мост>` → `ssh root@<основной>`.


## Секреты GitHub (Settings → Secrets and variables → Actions)
| Секрет | Зачем | Если потерять |
|---|---|---|
| `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD` | подпись APK — обновления ставятся поверх | всем один раз переустановить приложение |
| `UPDATE_SIGNING_KEY` | подпись установщика Windows (Ed25519); панель и приложение проверяют её | новый ключ + новая версия приложения с новым открытым ключом |
| `PANEL_RELEASE_TOKEN` | CI сам загружает сборки в панель (коммит с `[release]`) | «Перевыпустить токен» в веб-админке |

Храни копии ключей у себя (не в репозитории). Включи 2FA в GitHub — аккаунт даёт доступ ко всему.
