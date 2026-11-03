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

## Российский выход для игр (Mobile Legends, FACEIT)
Эти сервисы не работают с крымского IP, а с рижского — не тот регион. Их трафик рижский сервер отправляет
через московский мост и выпускает в интернет с российского IP; всё остальное идёт как раньше.
Приложения и ссылки менять не нужно.

1. На **московском** сервере (где мост): `cd ~/VPN_for_frnds && git pull ... && bash relay/exit.sh` —
   ставит Xray (порт 47500, свои ключи, автозапуск) и печатает строку `RU_EXIT=vless://...`.
2. На **рижском** сервере добавь эту строку в `~/VPN_for_frnds/.env` и выполни `docker compose up -d`.
3. Свои домены сверх встроенного списка (`app/xray.py: RU_EXIT_DOMAINS`): `RU_EXIT_DOMAINS=game1.com,game2.net` в `.env`.

Проверка на Москве: `systemctl status voozduh-exit`. Выключить: убрать `RU_EXIT` из `.env` Риги и `docker compose up -d`.
Ограничение: правило по доменам. Вход, аккаунт, матчмейкинг идут через Москву; игровые UDP-серверы, к которым игра
ходит по IP, — как раньше.
