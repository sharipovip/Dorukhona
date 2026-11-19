# Обновление: только Windows EXE

В `.github/workflows/desktop-ci.yml` оставлена только задача `packageExe`,
выгрузка и публикация EXE; отдельные MSI и portable ZIP больше не собираются.
В `desktop/build.gradle.kts` оставлен только `TargetFormat.Exe`.
WiX 3.x остаётся необходимым инструментом jpackage для EXE на Windows.

В присланном фрагменте указана итоговая ошибка после двух попыток, а не её
первопричина: нельзя установить, действительно ли ошибка вызвана MSI.
Сборка Windows и запуск установщика локально не проверены; необходим новый
запуск GitHub Actions. При ошибке нужен полный лог шага сборки с первой строкой
`FAILURE: Build failed with an exception` и разделами `What went wrong`/`Caused by`.
