; Упаковка существующего Compose Desktop приложения, созданного createDistributable.
Unicode True
!cd ".."
!include "MUI2.nsh"
!ifndef APP_VERSION
  !define APP_VERSION "1.0.0"
!endif
Name "Dorukhona"
OutFile "build\installer\Dorukhona-Setup-${APP_VERSION}.exe"
InstallDir "$LOCALAPPDATA\Programs\Dorukhona"
InstallDirRegKey HKCU "Software\Dorukhona" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma

!define MUI_ABORTWARNING
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Russian"

Section "Dorukhona" SEC_MAIN
  SetShellVarContext current
  SetOutPath "$INSTDIR"
  File /r "build\compose\binaries\main\app\Dorukhona\*"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Dorukhona" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona" "DisplayName" "Dorukhona"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona" "NoModify" 1
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona" "NoRepair" 1
  CreateDirectory "$SMPROGRAMS\Dorukhona"
  CreateShortcut "$SMPROGRAMS\Dorukhona\Dorukhona.lnk" "$INSTDIR\Dorukhona.exe"
  CreateShortcut "$DESKTOP\Dorukhona.lnk" "$INSTDIR\Dorukhona.exe"
SectionEnd

Section "Uninstall"
  SetShellVarContext current
  Delete "$DESKTOP\Dorukhona.lnk"
  Delete "$SMPROGRAMS\Dorukhona\Dorukhona.lnk"
  RMDir "$SMPROGRAMS\Dorukhona"
  ; Удаляем только известные файлы и каталоги дистрибутива, а не всю выбранную папку.
  Delete "$INSTDIR\Dorukhona.exe"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Dorukhona"
  DeleteRegKey HKCU "Software\Dorukhona"
SectionEnd
