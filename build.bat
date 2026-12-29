@echo off
chcp 65001 >nul
echo === Bien dich ma nguon Bai 08 - BT03 (Nhom 07) ===
if not exist out mkdir out
javac -encoding UTF-8 -d out src\vn\hutech\nhom07\bt03\*.java
if %errorlevel% neq 0 (
    echo [LOI] Bien dich that bai! Kiem tra lai JDK 11+.
    pause
    exit /b 1
)
echo [OK] Bien dich thanh cong vao thu muc out\
