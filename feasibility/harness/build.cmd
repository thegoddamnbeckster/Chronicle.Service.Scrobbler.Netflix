@echo off
rem Builds the throwaway probe APK without Gradle. Output: ..\raw\build\probe.apk
setlocal
for /d %%D in ("%USERPROFILE%\tools\jdk\*") do set "JAVA_HOME=%%D"
set "SDK=%USERPROFILE%\tools\android\sdk"
set "BT=%SDK%\build-tools\34.0.0"
set "JAR=%SDK%\platforms\android-34\android.jar"
set "SRC=%~dp0"
set "OUT=%~dp0..\raw\build"
if exist "%OUT%\obj" rmdir /s /q "%OUT%\obj"
if exist "%OUT%\dex" rmdir /s /q "%OUT%\dex"
mkdir "%OUT%\obj" 2>nul
mkdir "%OUT%\dex" 2>nul
"%JAVA_HOME%\bin\javac.exe" --release 11 -classpath "%JAR%" -d "%OUT%\obj" "%SRC%Probe.java" "%SRC%A11y.java" "%SRC%Tts.java" "%SRC%SpeakTest.java" "%SRC%Listen.java" || exit /b 1
"%JAVA_HOME%\bin\jar.exe" -cf "%OUT%\classes.jar" -C "%OUT%\obj" . || exit /b 1
call "%BT%\d8.bat" --min-api 26 --lib "%JAR%" --output "%OUT%\dex" "%OUT%\classes.jar" || exit /b 1
"%BT%\aapt2.exe" compile --dir "%SRC%res" -o "%OUT%\res.zip" || exit /b 1
"%BT%\aapt2.exe" link -I "%JAR%" --manifest "%SRC%AndroidManifest.xml" -o "%OUT%\unaligned.apk" "%OUT%\res.zip" || exit /b 1
"%JAVA_HOME%\bin\jar.exe" -uf "%OUT%\unaligned.apk" -C "%OUT%\dex" classes.dex || exit /b 1
"%BT%\zipalign.exe" -f 4 "%OUT%\unaligned.apk" "%OUT%\probe.apk" || exit /b 1
rem standard public Android debug-key password; the keystore stays in the ignored raw folder
if not exist "%OUT%\debug.keystore" "%JAVA_HOME%\bin\keytool.exe" -genkeypair -keystore "%OUT%\debug.keystore" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=Android Debug" || exit /b 1
call "%BT%\apksigner.bat" sign --ks "%OUT%\debug.keystore" --ks-pass pass:android "%OUT%\probe.apk" || exit /b 1
echo built %OUT%\probe.apk
