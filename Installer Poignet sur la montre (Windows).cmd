@echo off
rem Double-clic : installe l'app Poignet sur l'Apple Watch depuis Windows (via WatchBridge).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\windows\Installer-Poignet.ps1" %*
