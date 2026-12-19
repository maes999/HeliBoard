# Building and deploying (command line, Windows)

This describes how to build the debug APK from the command line and install it on a device over adb. It also covers rebuilding the Thai dictionary.

## Known issue: JDK 26 fails the build

With JDK 26 (e.g. `C:\Program Files\Java\jdk-26.0.2`) as the Gradle JDK, the build fails in `:app:compileDebugJavaWithJavac`:

```
Error while executing process ...\jdk-26.0.2\bin\jlink.exe ...
Error: jlink build '...' cannot find the build signature in the java.base specified on module path
```

The Android Gradle Plugin's JDK-image transform runs `jlink` on the Android SDK's `core-for-system-modules.jar`. That jar was built by a different JDK, so JDK 26's `jlink` rejects it. Deleting the Gradle transform cache does not fix it, because the transform regenerates the same bad input.

**Fix:** run Gradle with the JDK bundled in Android Studio (JBR), set through `JAVA_HOME` for that shell only. Your system Java can stay at 26.

Note: `-Dorg.gradle.java.home=...` on the `gradlew` command line did **not** work. Use `JAVA_HOME`.

## Build the debug APK

Git Bash:

```bash
cd "/c/Users/<you>/Downloads/Git/HeliBoard"
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
./gradlew.bat --stop
./gradlew.bat assembleDebug --console=plain --no-configuration-cache
```

Output: `app/build/outputs/apk/debug/HeliBoard_<version>-debug.apk`

If Android Studio is installed elsewhere, find its `jbr` folder and use that path. Check the JDK with `"$JAVA_HOME/bin/java" -version`.

## Install on a device over adb

Connect the device over Wi-Fi (adb pairing or `adb connect <ip>:<port>`), then:

```bash
adb devices
adb -s <ip>:<port> install -r app/build/outputs/apk/debug/HeliBoard_<version>-debug.apk
```

`-r` replaces the existing install and keeps its data.

To confirm the Thai dictionary is in the APK:

```bash
unzip -l app/build/outputs/apk/debug/HeliBoard_<version>-debug.apk | grep main_th
```

## Rebuild the Thai dictionary

The dictionary is built from the wordlist in `app/src/main/dict-sources/` with the AOSP dicttool, which lives in the assets folder. The output goes to `app/src/main/assets/dicts/main_th.dict`, the only Thai file that should be in assets:

```bash
cd app/src/main/dict-sources
java -jar ../assets/dicts/dicttool_aosp.jar makedict -s main_th.combined -d ../assets/dicts/main_th.dict
```

Use the same `java` as above (the system JDK 26 is fine for `dicttool`; the JBR is only needed for Gradle).

After rebuilding:
- Check the new size and compare it with the committed file (`git show HEAD:app/src/main/assets/dicts/main_th.dict | wc -c`). The committed file was 927,939 bytes. A large change in size should be understood before committing.
- To revert the dictionary: `git checkout -- app/src/main/assets/dicts/main_th.dict`.
- Then rebuild the APK so the new dictionary is packaged.

## Clean up

Keep the Thai wordlists and backups (`main_th.combined*`, `words_th.txt`, `main_th.dict.original`, `.bak`, `.prev`) in `app/src/main/dict-sources/`, not in `app/src/main/assets/dicts/`. The app picks the first asset whose name starts with `main_<locale>`, so any extra Thai file in assets can replace `main_th.dict`, and the Thai dictionary then fails to load.
