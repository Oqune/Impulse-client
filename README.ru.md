<div align="center">

<img src="assets/brand/readme-banner.png" alt="Impulse Client" width="100%">

# Impulse Client

**Постквантовый сквозно-шифрованный суверенный LAN-мессенджер**

[English](README.md) | [**Русский**](README.ru.md)

[![Kotlin](https://img.shields.io/badge/Kotlin-2.0%2B-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Platform](https://img.shields.io/badge/Platform-Android%209%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com)
[![Transport](https://img.shields.io/badge/Transport-WebTransport%20%2F%20QUIC-00E5FF)](https://developer.android.com/reference/android/net/http/WebTransport)
[![PQC](https://img.shields.io/badge/Crypto-ML--KEM--768%20%7C%20Dilithium3-22c55e)](https://csrc.nist.gov/pubs/fips/203/final)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/Oqune/Impulse-client?label=latest&color=7928CA)](https://github.com/Oqune/Impulse-client/releases)

</div>

> **Статус прототипа:** Исследовательский клиент автономного обмена сообщениями в изолированных сетях. Он не сертифицирован и не подтверждён для критической инфраструктуры или высоконадёжной эксплуатации. Тела сообщений зашифрованы, но внешние идентификаторы маршрутизации и сетевые метаданные видимы; релей рассылает пакеты подключённым клиентам. Для ML-KEM-768 используется API Kyber Bouncy Castle; подписи выполняются Dilithium3 без заявления соответствия ML-DSA-65 / FIPS 204.
>
> Работает в паре с [сервером Impulse](https://github.com/Oqune/Impulse-server/).

---

### Архитектурные спецификации

| Уровень | Технология | Описание |
| :--- | :--- | :--- |
| **Транспорт** | WebTransport / QUIC | Стримы HTTP/3 поверх UDP-порта 4433, IPv4/IPv6 Dual-Stack, RFC 3986, mDNS |
| **Инкапсуляция ключей** | ML-KEM-768 | Набор параметров ML-KEM-768 через alias Kyber в BC 1.84; сертификация не заявляется |
| **Электронная подпись** | Dilithium3 | Алгоритм JCA Bouncy Castle; соответствие ML-DSA-65 / FIPS 204 не заявляется |
| **Симметричное шифрование** | AES-256-GCM | Аутентифицированное шифрование с эфемерными IV |
| **Модель доверия** | TOFU Fingerprinting | Закрепление SHA-256 сертификата сервера через QR-код |
| **Локальное хранилище** | Room DB | Тела сообщений зашифрованы AES-256-GCM; метаданные БД не шифруются целиком; очистка по TTL 72 ч |

---

## Возможности

- **Универсальный WebTransport (IPv4/IPv6 Dual-Stack):** поддержка Android 9+ с парсингом эндпоинтов по стандарту RFC 3986 (IPv4, `[IPv6]:port`, link-local `[fe80::1%wlan0]:port` и mDNS `impulse.local:4433`).
- **Шифрование сообщений:** записи для получателей используют API Kyber с параметрами ML-KEM-768 и тела AES-256-GCM. Подписи используют Dilithium3; соответствие ML-DSA-65 / FIPS 204 не заявляется.
- **Привязка сертификата (TOFU):** верификация через QR-скан (`impulse-cert:<sha256>`), хранение в зашифрованном `SecureStorage` (Android Keystore + AES-256-GCM); хранятся до двух хешей (текущий + следующий) для бесшовной ротации.
- **Зашифрованная история:** база данных Room, в которой каждое тело сообщения шифруется AES-256-GCM перед записью; автоматическая очистка по **TTL 72 часа**.
- **Интерфейс на Jetpack Compose:** дизайн-система Material 3 (True OLED); авто-reconnect с экспоненциальной задержкой; foreground-сервис; переподключение после перезагрузки.
- **Экспорт/импорт ключей:** криптографический экспорт через Argon2id + AES-256-GCM для переноса ключей ML-KEM и Dilithium3 в формате v4. Новый ключ подписи создаётся только при импорте v1/v2.
- **Оформление и защита:** светлая / тёмная / системная темы и опциональная биометрическая блокировка приложения.

## Бинарный протокол (опкоды `0x11`–`0x34`)

Каждый кадр начинается с одного байта опкода. Опкоды структурированы по доменам:
старший полубайт — категория (`0x1_` Auth, `0x2_` Session, `0x3_` Data & Relay), младший — действие.
Кодирование полей — little-endian: `u8` (1 Б), `u32` (4 Б префикс длины), `u64` (8 Б), `bytes` (`u32` длина + raw).
Релей получает зашифрованные тела сообщений, но видит внешние хэши ключей
отправителей и идентификаторы получателей. Пакеты рассылаются подключённым
клиентам; каждый клиент выбирает подходящие записи перед расшифрованием.
Метаданные и связи между участниками этим не скрываются.

| Опкод | Домен | Имя | Направление | Тело |
|-------|-------|-----|-------------|------|
| `0x11` | Auth | `OP_AUTH_CHALLENGE` | S→C | `[16-byte nonce][u32 salt_len][B64 Argon2id salt][u32 params_len][params]` |
| `0x12` | Auth | `OP_AUTH` | C→S | `[u32 LE hmac_len=32][32 raw HMAC-SHA-256 proof bytes]` |
| `0x13` | Auth | `OP_AUTH_RESULT` | S→C | `success(u8)` [error utf8 если !success] |
| `0x21` | Session | `OP_HEARTBEAT` | обе | `client_timestamp(u64)` |
| `0x22` | Session | `OP_NEW_CERT_HASH` | S→C | `hash(32 байта raw)` + `expiry(u64)` (без префикса длины) |
| `0x23` | Session | `OP_DISCONNECT` | обе | без payload |
| `0x31` | Data | `OP_KEY_EXCHANGE_KEM_DSA` | обе | `[u32 total_len][u32 kem_len][kem_pub][u32 dsa_len][dsa_pub][u32 sig_len][sig]` |
| `0x32` | Data | `OP_DATA` | обе | C→S: `len(u32)`+`payload`. S→C relay: `server_msg_id(u64)`+`timestamp(u64)`+`len(u32)`+`payload` |
| `0x33` | Data | `OP_SYNC` | C→S | `last_seen_id(u64)` |
| `0x34` | Data | `OP_SYNC_RESPONSE` | S→C | `count(u32)` { `id(u64)`, `timestamp(u64)`, `len(u32)`, `payload(bytes)` } |

Авторитетный список — объект `Op` / константы `OP_*` в `transport/Protocol.kt` и enum `Opcode` в серверном `src/protocol.rs`; они ДОЛЖНЫ оставаться синхронизированными.

Клиент хранит авторитетную строку по реальному `server_msg_id`; собственная
оптимистичная копия использует **отрицательный** временный id, чтобы не конфликтовать.

## Аутентификация

Challenge-response на базе Argon2id + HMAC-SHA-256. Сервер хранит только Argon2id-хеш
пароля (никогда — plaintext). Поток:

1. Сервер шлёт `OP_AUTH_CHALLENGE` (0x11): 16-байтный nonce + Argon2id salt + OWASP параметры.
2. Клиент вычисляет `key = Argon2id(salt, password)`, затем `HMAC-SHA-256(key, nonce)`.
3. Клиент шлёт `OP_AUTH` (0x12): `[u32 hmac_len=32][32 raw HMAC]` (пароль не передаётся по сети).
4. Сервер проверяет HMAC и отвечает `OP_AUTH_RESULT` (0x13).

Сгенерируйте хеш сервера через `impulse-server --hash-password <pw>` и передайте
его в `config.toml` (`password_hash`) или через `--password-hash`.

В приложении: **Настройки → Настройки сервера** → встроенный сервер *Production*
(тот же пароль) или кастомный сервер (IP, порт, пароль).

## Требования и сборка

- **Android 9 (API 28)**+ устройство/эмулятор.
- Android Studio (AGP 8.13+), **JDK 17**, Android SDK 34+.
- Сервер с **WebTransport** поверх HTTPS/QUIC на заданных host:port.

```bash
git clone https://github.com/Oqune/Impulse-client.git
cd Impulse-client
./gradlew assembleDebug        # или откройте в Android Studio и Run 'app'
```

Установите APK из `app/build/outputs/apk/debug/` (API 28+). Камера запрашивается
при первом QR-скане. Подписанные release-сборки используют локальный
`keystore/impulse-release.jks` (см. `docs/policies/release.md`).

## Первый запуск

1. Откройте приложение → **Home** → нажмите **Connect**.
2. Без закреплённого сертификата состояние становится *Ошибка / нужен QR*.
3. Откройте вкладку **QR** и отсканируйте серверный QR (`impulse-cert:<64-hex-sha256>`).
   Принимается только строгий payload `impulse-cert:<64 hex>`.
4. Сервер может прислать *следующий* хеш сертификата (`OP_NEW_CERT_HASH`) для ротации.
5. Публичные ключи ML-KEM-768 и Dilithium3 обмениваются атомарно через
   `OP_KEY_EXCHANGE_KEM_DSA` (0x31); когда ключи пиров закешированы — канал `READY`.
6. **Аутентификация автоматическая** при подключении: сервер шлёт `OP_AUTH_CHALLENGE` (0x11),
   клиент отвечает `OP_AUTH` (0x12), и по `OP_AUTH_RESULT` (0x13) в течение 15 с канал
   становится `AUTHENTICATED → READY`. Отправка блокируется до `READY`.

## Заметки по реализации

- **PQC:** API Kyber Bouncy Castle 1.84 (параметры ML-KEM-768) и подписи Dilithium3 JCA; соответствие последних ML-DSA-65 / FIPS 204 не заявляется;
  на Android ART доступно только через выделенный `BouncyCastlePQCProvider`.
  См. `security/PqcCrypto.kt`.
- **Per-Recipient KEM Wrapping**: каждое сообщение шифруется N раз (по получателю)
  через API Kyber; релей видит внешние идентификаторы маршрутизации и рассылает зашифрованные тела. Публичные ключи
  пиров кешируются в Room с TTL 72 часа.
- **Безопасное хранилище** — самостоятельный `SecureStorage.kt` на Android Keystore +
  AES-256-GCM (без зависимостей Tink/Gson).
- **WebTransport** использует библиотеки DitchOoM socket-http3 и socket-quic.
- **16 KB page-size (Android 15+)**: сборка переписывает нативные `.so` в APK на
  16 KB ELF-выравнивание (`app/scripts/align16kb.py`), чтобы APK грузился на
  Android 15+. ABI `x86` включён для эмуляторов; QUIC там деградирует (нет x86 native lib) по дизайну.

## Архитектура

```mermaid
flowchart TD
    UI[Compose UI] --> VM[ChatViewModel StateFlow]
    VM --> CC[ChatController]
    CC --> WT[WebTransportClient]
    WT -->|HTTPS/QUIC| SRV[(Impulse Server)]
    CC --> CRYPTO[PqcCrypto: ML-KEM-768 + Dilithium3 + AES-256-GCM]
    CC --> SKM[SecureKeyManager]
    CC --> CERT[TrustedCertManager: TOFU]
    CC --> REPO[MessageRepository → Room]
    CC --> PKR[PublicKeyRepository → Room]
    CC --> LOG[LogManager: Debug/File/Release trees]
```

Конечный автомат соединения: `DISCONNECTED → CONNECTING → CONNECTED →
AUTHENTICATING → AUTHENTICATED → READY`; сбои уходят в `ERROR` с авто-reconnect.

## Тестирование

```bash
./gradlew test            # unit: PqcCrypto, Protocol, SecureKeyManager, PerRecipientPacket
./gradlew connectedAndroidTest   # instrumented: TrustedCertManager (TOFU), MessageDao (Room, TTL)
```

Покрытие: ML-KEM/Dilithium3 round-trips, отклонение подтасовок, TOFU-pinning,
build/parse Per-Recipient blob, полный цикл протокола без сети.

## Лицензия

MIT — см. [LICENSE](LICENSE). Клиент и сервер предназначены для совместного использования.

[Исследование корректности ML-KEM](docs/research/ml-kem/README.md) ·
[Проверка криптопровайдера и лицензий](docs/audit/2026-12-16-maintenance.md)
