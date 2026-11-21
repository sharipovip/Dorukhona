# Исправление метаданных jpackage

По журналу CI `createDistributable` завершился ошибкой jpackage `Input length = 1`.
В настройках `nativeDistributions` присутствовали кириллица, длинное тире и ©.
Это похоже на известную проблему кодировки аргументов jpackage на Windows:
https://github.com/JetBrains/compose-multiplatform/issues/2021

Описание и copyright в настройках упаковки заменены на ASCII. Русский и
таджикский текст интерфейса не изменялся. Это вероятное исправление, а не
подтверждённая причина: Windows-сборка и установщик не проверены. Для проверки
нужно запустить Actions → Desktop (Windows EXE); если снова ошибка, прислать
весь вывод блоков `=== jpackage: ... ===` и упавшего шага.
