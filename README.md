# VOOZDUH VPN

VPN для небольшой компании друзей за ~$2–3/мес: свой VPS + Xray (VLESS + Reality) + своя админка,
где ты создаёшь логины/пароли. Друг заходит в кабинет со смартфона и одной кнопкой добавляет VPN в приложение.

Документы: [архитектура](docs/ARCHITECTURE.md) · [план](docs/PLAN.md) · **[рабочая схема для России](docs/DEPLOY_RU.md)**

## Почему так
- **VLESS + Reality** — сейчас один из самых устойчивых к блокировкам протоколов, без своего сертификата.
- **Своё Android-приложение VOOZDUH VPN** (Kotlin/Compose, ядро Xray — то же, что на сервере): вход по логину/паролю, одна кнопка.
  Подробно: [docs/ANDROID.md](docs/ANDROID.md).
- **iPhone** — через кабинет + бесплатный Happ (ядро Xray): своё iOS-приложение требует Apple Developer $99/год.
  Hiddify/Streisand (ядро sing-box) с Xray ≥ 26.9.8 не работают — Reality требует X25519MLKEM768.

## 1. Сервер
Любой KVM VPS: 1 vCPU, 512 MB–1 GB RAM, публичный IPv4, Ubuntu 22.04/24.04 или Debian 12,
вне страны с блокировками (NL/DE/FI и т.п.). Годовые тарифы у бюджетных хостеров укладываются в $2–3/мес.
Открытые порты: 22, 80, 443, 8443.

## 2. Установка (≈5 минут)
```bash
ssh root@<IP>
git clone https://github.com/DedurilDNM/VPN_for_frnds.git && cd VPN_for_frnds
./install.sh                     # домен панели по умолчанию: <ip>.sslip.io (бесплатно)
# или со своим/DuckDNS-доменом:  DOMAIN=myvpn.duckdns.org ./install.sh
```
Скрипт поставит Docker, сгенерирует `.env` (пароль админа, секретный путь), включит BBR и запустит всё.
В конце напечатает адрес админки, логин и пароль.

## 3. Как выдать доступ другу
1. Открой `https://<домен>:8443/<ADMIN_PATH>/` → «Создать» (пароль можно оставить пустым — сгенерируется).
2. Отправь другу: `https://<домен>:8443/` + логин + пароль.
3. Android: «Скачать VOOZDUH VPN» в кабинете. iPhone: ставит Happ, в кабинете жмёт «Открыть в Happ» → «Подключить».

В админке: включить/выключить, срок в днях (0 = бессрочно), сменить пароль,
«Новые ключи» (если ссылку слили — старые устройства отключатся), удалить.
Просроченные отключаются автоматически (проверка раз в минуту).

## Android-приложение
APK собирает GitHub Actions (вкладка **Actions → build → артефакт `VOOZDUH-VPN-apk`**) при каждом пуше.
1. Один раз добавь секреты (Settings → Secrets and variables → Actions):
   `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD` — ключ подписи. **Храни ключ в надёжном месте**:
   без него обновления не встанут поверх установленного приложения.
   Переменная (вкладка Variables) `PANEL_URL=https://<домен>:8443` — адрес сервера будет вшит в приложение.
2. Скачай APK из артефакта → админка → «Загрузить APK».
3. У друзей в кабинете появится «Скачать VOOZDUH VPN» и «Войти одной кнопкой».

## Обслуживание
```bash
cd VPN_for_frnds
git pull && docker compose up -d --build   # обновление (заодно свежий Xray)
docker compose logs -f panel               # логи
tar czf backup.tgz data .env               # бэкап: пользователи + ключи Reality
```
Если сайт маскировки работает плохо — поменяй `REALITY_DEST`/`REALITY_SNI` в `.env`
(нужен TLS 1.3 + HTTP/2) и `docker compose up -d`. После смены друзьям нужно обновить подписку в приложении.

## Разработка
```bash
pip install -r requirements-dev.txt
pytest -q
ADMIN_PASSWORD=devpassword XRAY_ENABLED=false COOKIE_SECURE=false \
  uvicorn app.main:run --factory --reload   # http://127.0.0.1:8000/admin/
```

## Структура
```
app/config.py    настройки из env
app/db.py        SQLite, пользователи
app/security.py  scrypt-хеши, rate-limit
app/xray.py      ключи Reality, генерация конфига, управление процессом xray
app/links.py     vless-ссылки, подписка, deep-links в клиенты
app/main.py      FastAPI: админка, кабинет, /sub/<token>
```
