# Этап 47: доступные проверки и блокеры сборки

Дата проверки: 2026-11-21.

## Изменения в исходниках

- Добавлен `tools/domain_jvm_test/run.sh`: он компилирует реальные чистые Kotlin-модули расходов, скидок, кода QR, ввода политики, расчёта возврата и проверки безопасности возврата вместе с их JUnit-тестами без запуска Android Gradle-плагина.
- Принята предоставленная пользователем иконка: исходник сохранён в `brand/icon_source.jpg`, генератор `tools/brand/make_icon.py` обновлён, пересозданы Android launcher/splash и desktop-иконки; `brand/icon_preview.png` показывает launcher-кроп и полный wordmark. Старый `tools/icon/make_ico.py` стал совместимым входом к единственному генератору. Это не означает, что Windows-версия готова.
- Android GitHub Actions workflow теперь запускает `testDebugUnitTest` перед сборкой и сохраняет APK как artifact workflow (14 дней), даже если публикация GitHub Release выключена. Workflow не запускался после этого изменения.
- У скрипта есть явное предупреждение: он НЕ проверяет Android, Room, Compose, HTTP/PostgREST или Supabase.
- `gradlew` и новый JVM-скрипт отмечены исполняемыми. В архиве исходников прежний `gradlew` терял исполняемый режим, поэтому прямой запуск завершался `Permission denied`.
- В `settings.gradle.kts` добавлено явное разрешение модулей KSP и Hilt Gradle plugin: тест конфигурации выявил, что Gradle искал их marker/module в несоответствующем репозитории.

## Результаты, реально полученные в этом окружении

- `./tools/domain_jvm_test/run.sh` — **28 тестов пройдены** (после добавления тестов предложений пользовательских категорий расходов).
- `./tools/expense_sync_jvm_test/run.sh` — **4 теста пройдены**. Это координаторы с fake DAO/session/server, не Room и не сеть.
- `python3 tools/localization/check_resources.py` — **OK**, ключи и placeholders совпадают: 612 default / 612 tg / 612 ru. Качество перевода этим не подтверждено.
- `bash -n run_sql_test.sh` и `bash -n tools/domain_jvm_test/run.sh` — проверка синтаксиса shell-скриптов.

## Что заблокировано

- `./gradlew :app:testDebugUnitTest --no-daemon` **не дошёл до компиляции исходников**. После устранения резолвинга KSP/Hilt попытка остановилась при загрузке зависимостей с `TLS handshake_failure` на Maven Central. В окружении есть только Java 11; переменные Android SDK не заданы. Android/Compose/Hilt сборка и JUnit через Gradle поэтому не подтверждены.
- SQL-набор не запускался: в окружении отсутствуют `psql`, `pg_ctl` и установленный локальный PostgreSQL. Скрипт `run_sql_test.sh` прочитан; он требует `sudo -n -u postgres`, создаёт отдельную временную базу с уникальным именем и удаляет только её. Для этой сессии отсутствуют необходимые бинарные файлы, поэтому запускать его было нечем.
- Room migration test на сохранённой базе (особенно 7→8→9→10), реальный Supabase/PostgREST, Android-устройство, multi-device/offline, безопасность и восстановление из резервной копии не проверялись.

## Вывод

Этот этап улучшает повторяемость автономных JVM-проверок и устраняет проблему разрешения двух Gradle plugins, но не завершает Android-сборку и не включает расходы/карточки в production. Серверные миграции не запускались и никуда не развёртывались. Следующий технический шаг для полноценной Android-проверки — окружение с JDK 17+, Android SDK и стабильным доступом Gradle к Maven/Google Maven; затем нужны реальные Room migration tests, отдельная тестовая Supabase/PostgREST и проверка устройств.
