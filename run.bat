@echo off
chcp 65001 >nul
if not exist out\vn\hutech\nhom07\bt03\MainApp.class (
    call build.bat
)
java -Dfile.encoding=UTF-8 -cp out vn.hutech.nhom07.bt03.MainApp %*
