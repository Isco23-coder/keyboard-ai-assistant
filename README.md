# SS Keyboard

Samsung-style Android keyboard (Kotlin, no third-party UI libs) with Gemini voice typing.

## Build and install
    export JAVA_HOME=<JDK 17>  ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
    ./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Then open the SS Keyboard app: 1. Enable keyboard, 2. Switch to SS Keyboard, 3. Allow microphone.

## Gemini key
Set `gemini.key=...` in `local.properties` (git-ignored); it is compiled into the APK as BuildConfig.GEMINI_KEY
and can be overridden in the app settings. Default model: `gemini-flash-lite-latest`, with automatic fallback.

## Tests
    ./gradlew testDebugUnitTest            # layout logic
    ./gradlew connectedDebugAndroidTest    # types on an emulator through the real keyboard
