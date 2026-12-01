@echo off
rem Builds the throwaway self-setup test APK without Gradle. Output: ..\raw\selfsetup\selfsetup.apk
setlocal
for /d %%D in ("%USERPROFILE%\tools\jdk\*") do set "JAVA_HOME=%%D"
set "SDK=%USERPROFILE%\tools\android\sdk"
set "BT=%SDK%\build-tools\34.0.0"
set "JAR=%SDK%\platforms\android-34\android.jar"
set "SRC=%~dp0"
set "OUT=%~dp0..\raw\selfsetup"
set "KEY=%~dp0..\raw\build\debug.keystore"
if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%\obj" "%OUT%\dex" "%OUT%\test"
"%JAVA_HOME%\bin\javac.exe" -encoding UTF-8 --release 11 -classpath "%JAR%" -d "%OUT%\obj" "%SRC%Adb.java" "%SRC%Setup.java" "%SRC%SetupActivity.java" "%SRC%ScreenReader.java" "%SRC%PlaybackListener.java" "%SRC%Speech.java" "%SRC%Controls.java" || exit /b 1
"%JAVA_HOME%\bin\javac.exe" -encoding UTF-8 --release 11 -d "%OUT%\test" "%SRC%Adb.java" "%SRC%Setup.java" "%SRC%test\AdbTest.java" || exit /b 1
"%JAVA_HOME%\bin\jar.exe" -cf "%OUT%\classes.jar" -C "%OUT%\obj" . || exit /b 1
call "%BT%\d8.bat" --min-api 26 --lib "%JAR%" --output "%OUT%\dex" "%OUT%\classes.jar" || exit /b 1
"%BT%\aapt2.exe" compile --dir "%SRC%res" -o "%OUT%\res.zip" || exit /b 1
"%BT%\aapt2.exe" link -I "%JAR%" --manifest "%SRC%AndroidManifest.xml" -o "%OUT%\unaligned.apk" "%OUT%\res.zip" || exit /b 1
"%JAVA_HOME%\bin\jar.exe" -uf "%OUT%\unaligned.apk" -C "%OUT%\dex" classes.dex || exit /b 1
"%BT%\zipalign.exe" -f 4 "%OUT%\unaligned.apk" "%OUT%\selfsetup.apk" || exit /b 1
call "%BT%\apksigner.bat" sign --ks "%KEY%" --ks-pass pass:android "%OUT%\selfsetup.apk" || exit /b 1
"%BT%\aapt2.exe" dump permissions "%OUT%\selfsetup.apk"
echo built %OUT%\selfsetup.apk
