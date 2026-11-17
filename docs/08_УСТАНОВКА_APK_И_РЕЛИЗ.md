# Почему APK не устанавливался на телефон — и как теперь устроен релиз

Документ отвечает на три вопроса: **почему** прошлый APK не вставал, **что именно** исправлено
в коде и CI, **как** теперь собрать и проверить подписанный релиз.

---

## 1. Короткий ответ

Прошлые сборки не устанавливались не из-за ошибки в коде приложения, а из-за **упаковки релиза**.
Там было четыре независимые причины, и любая одна из них ломала установку:

| № | Причина | Как проявлялась на телефоне | Статус |
|---|---|---|---|
| 1 | CI публиковал **debug**-APK (`com.darmon.app.debug`, `debuggable=true`), подписанный одноразовым `debug.keystore` раннера | `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, «Приложение не установлено», Play Protect / One UI Auto Blocker / HyperOS блокируют debug-сборки | ✅ исправлено |
| 2 | Не было `signingConfigs.release` вообще — release собирался с debug-подписью или без неё | «APK не подписан», либо подпись менялась от сборки к сборке | ✅ исправлено |
| 3 | `data_extraction_rules.xml` содержал недопустимый `<exclude domain="root" />` и конфликтовал с `android:fullBackupContent="false"` | `INSTALL_PARSE_FAILED_MANIFEST_MALFORMED` при установке | ✅ исправлено |
| 4 | Не было адаптивной иконки `mipmap-anydpi-v26` и `roundIcon` при `targetSdk=35` | установка проходит, но иконка ломается / launcher ругается на `targetSdk` | ✅ исправлено |

Плюс пятая, не «установочная», но критичная: `versionCode` был **жёстко равен 1**.
Телефон считал каждую новую сборку той же версией и отказывался обновлять
(`INSTALL_FAILED_VERSION_DOWNGRADE` при ручной установке поверх).

---

## 2. Что именно изменено

### 2.1. Подпись (`android/app/build.gradle.kts`)

Появился настоящий `signingConfigs.release`, который включается **только если найден keystore**:

```kotlin
signingConfigs {
    val keystorePath = cfg("KEYSTORE_FILE").ifBlank { cfg("KEYSTORE_PATH") }
    val keystoreFile = if (keystorePath.isNotBlank()) rootProject.file(keystorePath) else null
    if (keystoreFile?.exists() == true) {
        create("release") {
            storeFile = keystoreFile
            storePassword = cfg("KEYSTORE_PASSWORD")
            keyAlias = cfg("KEY_ALIAS")
            keyPassword = cfg("KEY_PASSWORD")
            enableV1Signing = true   // Android 6 и старше
            enableV2Signing = true   // Android 7+
            enableV3Signing = true   // Android 9+ (ротация ключа)
        }
    }
}
```

Разрешение значений идёт по цепочке `-P` свойство Gradle → `local.properties` → переменная
окружения → значение по умолчанию. Именно поэтому работает и CI (через `local.properties`),
и локальная сборка (через `export KEYSTORE_FILE=...`).

Если keystore не найден — сборка **не молча подписывается debug-ключом**, а откатывается на
debug-подпись только как явный fallback для `assembleDebug`; `assembleRelease` в CI без keystore
падает на задаче `validateSigningRelease`, а не выпускает невалидный артефакт.

### 2.2. Версионирование

```
versionCode = cfg("VERSION_CODE").toIntOrNull() ?: 1
versionName = cfg("VERSION_NAME").ifBlank { "1.0.0" }
```

В CI: `VERSION_CODE = 100 + GITHUB_RUN_NUMBER`, `VERSION_NAME = 1.0.<GITHUB_RUN_NUMBER>`.
Каждый прогон даёт **уникальный монотонно растущий** `versionCode` — обновление «поверх» теперь работает.

### 2.3. Манифест и бэкап

* `data_extraction_rules.xml` переписан на валидную схему:
  `<cloud-backup>` / `<device-transfer>` c `<include domain="sharedpref" path="." />`
  (недопустимый `<exclude domain="root" />` убран — это и был `INSTALL_PARSE_FAILED_MANIFEST_MALFORMED`).
* `android:fullBackupContent="false"` больше не конфликтует с `dataExtractionRules`.
* Добавлен deep link `com.darmon.app://auth` для возврата после подтверждения e-mail / сброса пароля.
* Добавлены адаптивная иконка `mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`
  и legacy-PNG во всех плотностях; `android:roundIcon` прописан в манифесте.

### 2.4. CI (`.github/workflows/android-ci.yml`)

* На `push` — только тесты (`testDebugUnitTest`).
* На `workflow_dispatch` — расшифровка `KEYSTORE_BASE64` (с удалением `\r`, иначе `base64 -d` падает
  на CRLF из Windows), генерация `local.properties`, затем `assembleRelease` **и** `bundleRelease`.
* Перед публикацией — `apksigner verify` и `aapt2 dump badging`; сборка **падает**, если подпись
  отсутствует или `application-debuggable` присутствует.
* Артефакты публикуются в GitHub Release.

---

## 3. Как собрать релиз локально

```bash
cd android

# Тестовый keystore (один раз). Для настоящего релиза — свой, и НЕ в git.
keytool -genkeypair -v \
  -keystore ~/darmon-release.jks -alias darmon_release \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass ****** -keypass ****** \
  -dname "CN=Dorukhona Pharmacy, OU=Mobile, O=Darmon TJ, L=Dushanbe, S=TJ, C=TJ"

export KEYSTORE_FILE=~/darmon-release.jks
export KEYSTORE_PASSWORD=******
export KEY_ALIAS=darmon_release
export KEY_PASSWORD=******

./gradlew assembleRelease bundleRelease \
  -PVERSION_CODE=10 -PVERSION_NAME=1.0.0
```

Результат:

```
app/build/outputs/apk/release/app-release.apk
app/build/outputs/bundle/release/app-release.aab
```

> **Про R8.** `R8_MINIFY` по умолчанию `true` — это правильно для магазина и для CI (там 16 ГБ RAM).
> На слабой машине или в контейнере с 2 ГБ памяти R8 может не уложиться в heap.
> Тогда для локальной проверки: `-PR8_MINIFY=false`. В CI этого делать не нужно.

---

## 4. Как проверить APK перед раздачей

```bash
# 1. Пакет, версия, отсутствие debug-флага, локали
aapt2 dump badging app/build/outputs/apk/release/app-release.apk | head -5

# 2. Подпись: должно быть v1/v2/v3 = true и НЕ "CN=Android Debug"
apksigner verify --verbose --print-certs \
  app/build/outputs/apk/release/app-release.apk

# 3. Полная проверка v1 (Android 6 и ниже)
apksigner verify --verbose --min-sdk-version 21 \
  app/build/outputs/apk/release/app-release.apk

# 4. AAB
jarsigner -verify -verbose:summary \
  app/build/outputs/bundle/release/app-release.aab
```

### Эталонный результат (собран и проверен 2026-11-15)

```
package: name='com.darmon.app' versionCode='10' versionName='1.0.0'
targetSdkVersion:'35'
application-label:'Дорухона'
application-label-ru:'Дорухона'
application-label-tg:'Дорухона'
native-code: 'arm64-v8a' 'armeabi-v7a' 'x86' 'x86_64'
(флаг application-debuggable ОТСУТСТВУЕТ)

Verifies
Verified using v1 scheme (JAR signing): true
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
Signer #1 certificate DN: CN=Dorukhona Pharmacy, OU=Mobile, O=Darmon TJ, L=Dushanbe, ST=TJ, C=TJ

APK: 43 327 302 байт   sha256 ae938b6287e047f41656cc0fb9295dab24b859bcb7c25e96a49a7f808d327084
AAB: 28 369 034 байта  sha256 a6aaa8855f5168c951fa9e1b071a12e549a89f86aeb9e196c7091cc5a0a1527d
```

> ⚠️ Подпись проверена тестовым keystore из `/var/tmp`. Для Google Play и для раздачи
> реальным аптекам нужен **свой постоянный** keystore. Потеря keystore = невозможность
> выпустить обновление в Play (только новая публикация с новым `applicationId`).
> Сохрани `.jks` + пароли в менеджере секретов, а также загрузи сертификат в
> **Play Console → Setup → App signing → Upload key certificate**.

---

## 5. Почему телефон всё ещё может не поставить APK — чек-лист

Если установка не проходит уже с правильным подписанным APK, причина почти всегда одна из этих:

| Симптом | Причина | Что делать |
|---|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | на телефоне стоит старая сборка **с другим ключом подписи** (в т.ч. прежний debug-APK) | удалить старое приложение: `adb uninstall com.darmon.app` и `adb uninstall com.darmon.app.debug` |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | `versionCode` нового APK меньше установленного | собирать с бо́льшим `-PVERSION_CODE` |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | APK 43 МБ + распаковка | освободить ≥ 200 МБ |
| «Заблокировано Play Protect» | защита от неизвестных источников | «Подробнее» → «Всё равно установить»; для One UI: Настройки → Безопасность → Автоблокировка выключить |
| `INSTALL_PARSE_FAILED_NO_CERTIFICATES` | APK пересобран/подписан не тем инструментом | подписывать только `apksigner`, не `jarsigner` для v2+ |
| APK не скачивается целиком | раздача через мессенджер/облако с пережатием | передавать файлом, проверить `sha256` |

**Разделение пакетов.** Debug-сборка имеет `applicationId = com.darmon.app.debug`
(суффикс `.debug`), поэтому она ставится **рядом** с release и не конфликтует с ним.
Ошибка возникает только если раньше на телефон ставили APK с тем же `com.darmon.app`,
но подписанный другим ключом.

---

## 6. Что делать дальше по релизу

1. Сгенерировать **постоянный** keystore и положить его в GitHub Secrets:
   `KEYSTORE_BASE64` (base64 от `.jks` в одну строку), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
2. Запустить workflow `Android CI` вручную (`workflow_dispatch`) — получится APK + AAB в GitHub Release.
3. Загрузить AAB в **Play Console → Internal testing** (Play сам пересоберёт APK под устройства).
4. Для раздачи «по ссылке» вне Play — раздавать именно `app-release.apk` из Release.
5. Перед публикацией заменить `SUPABASE_URL` / `SUPABASE_ANON_KEY` на боевые (см. `docs/05`).
