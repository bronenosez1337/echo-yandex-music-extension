# Echo Extension Template

This is a template for creating an Echo extension. It includes a basic structure for the extension,
so you do not have to start from scratch.

## Getting Started

### 1. you can clone this repository.
Clone this repository and name it as you want.

### 2. Configure the [gradle.properties](gradle.properties)
The file will have the following properties:
- `extType` - The type of the extension you want to create. It can be `music`, `tracker`
  or `lyrics`. More information can be found
  in [`Extension<*>`](https://github.com/brahmkshatriya/echo/blob/main/common/src/main/java/dev/brahmkshatriya/echo/common/Extension.kt#L33-L43)
  java doc.
- `extId` - The id of the extension. (Do not use spaces or special characters)
- `extClass` - The class of the extension. This should be the class that you inherit client
  interfaces to. For example in this template, it
  is [`YandexMusicExtension`](ext/src/main/java/dev/brahmkshatriya/echo/extension/YandexMusicExtension.kt).
- `extIcon` - (Optional) The icon of the extension. Will be cropped into a circle.
- `extName` - The name of the extension.
- `extDescription` - The description of the extension.
- `extAuthor` - The author of the extension.
- `extAuthorUrl` - (Optional) The author's website.
- `extRepoUrl` - (Optional) The repository URL of the extension.
- `extUpdateUrl` - (Optional) The update URL of the extension. The following urls are supported:
    - Github : https://api.github.com/repos/your_username/your_extension_repo/releases

### 3. Implement the extension
Here's where the fun begins. Echo checks for `Client` interfaces that your extension implemented to know if your extension supports the feature or not.

- What are `Client` interfaces?
  - These are interfaces that include functions your extension need to implement (`override fun`).
  - For example, if you want to create a lyrics extension, you need to implement the `LyricsClient` interface.
- What interfaces are available?
  - By default, the [`YandexMusicExtension`](ext/src/main/java/dev/brahmkshatriya/echo/extension/YandexMusicExtension.kt) implements the `ExtensionClient` interface.
  - Pro tip: Hover over the interface to see the documentation, Click on every one things that is clickable to dive deep into the rabbit hole.
  - You can find all the available interfaces, for:
      - Music Extension - [here](https://github.com/brahmkshatriya/echo/blob/main/common/src/main/java/dev/brahmkshatriya/echo/common/Extension.kt#L65-L117)
      - Tracker Extension - [here](https://github.com/brahmkshatriya/echo/blob/main/common/src/main/java/dev/brahmkshatriya/echo/common/Extension.kt#L123-L137)
      - Lyrics Extension - [here](https://github.com/brahmkshatriya/echo/blob/main/common/src/main/java/dev/brahmkshatriya/echo/common/Extension.kt#L143-L156)

The best example of how to implement an extension should be the [Spotify Extension](https://github.com/brahmkshatriya/echo-spotify-extension/blob/main/ext/src/main/java/dev/brahmkshatriya/echo/extension/SpotifyExtension.kt).

### 4. Testing the extension
There are two ways to test the extension:
- **Local testing**: Run the Python adapter tests described below.
- **App testing**: You can test the extension in the Echo app by building & installing the `app` & then opening Echo app.

### 5. Publishing the extension
This template includes a GitHub Actions workflow that will automatically build and publish the extension to GitHub releases when you make a new commit. You can find the workflow file [here](.github/workflows/build.yml).
You need to do the following steps to publish the extension:
- Enable `Read & write permissions` for workflows in the repository settings (Settings -> Actions -> General -> Workflow Permissions).
- Generate a keystore file : https://developer.android.com/studio/publish/app-signing#generate-key
- Add action secrets in the repository settings (Settings -> Secrets and variables -> Actions -> New repository secret):
    - `KEYSTORE_B64` - The base64 encoded keystore file. [How to](https://stackoverflow.com/a/70396534)
    - `PASSWORD` - The password of the keystore file.

## Chaquopy smoke test (Android APK)

The test script is [`echo_python_demo.py`](ext-android/src/main/python/echo_python_demo.py).
From Android Kotlin code with a `Context` for the extension APK, run:

```kotlin
val result = ChaquopyDemo.run(extensionContext)
check(result == "Hello, Echo! Python 3.10")
```

`ChaquopyDemo` initializes Chaquopy and passes a Kotlin callback to `runPythonDemo`
in `:ext`. The JVM module chooses the Python module, function, and arguments; the
Android module performs `python.getModule(module).callAttr(function, argument)`.
This keeps Android and Chaquopy dependencies out of the standalone `:ext` JAR.

The example does not run automatically in Echo. In a host process, pass a
context that exposes the extension APK's assets, not the host application's
context. The standalone JVM JAR cannot run the script on its own.

## Yandex Music via Chaquopy

Build the APK with Python 3.10 available. If Gradle cannot find it automatically:

```powershell
.\gradlew.bat :app:assembleDebug -PwithPython=true "-PchaquopyBuildPython=C:\path\to\Python310\python.exe"
```

In Android code, create `ChaquopyYandexMusicGateway(extensionContext)` and pass it
as a `YandexMusicGateway` to the Kotlin code in `:ext`. From a coroutine:

```kotlin
val title = gateway.trackTitle(token, trackId)
```

An empty track list or a missing title returns `null`; Python/API errors propagate.
Echo does not inject the gateway automatically. The context must expose the
extension APK's assets, and the standalone JVM JAR does not run Chaquopy.

### Test the Yandex Music adapter

Use environment variables instead of storing an OAuth token in the repository
or bundling it into the APK. For CI, define `YANDEX_MUSIC_TOKEN` as a secret.
On Windows with Python 3.10, run from the project root in PowerShell:

```powershell
$python = 'C:\path\to\Python310\python.exe'
& $python -m venv .venv
$python = '.\.venv\Scripts\python.exe'
& $python -m pip install yandex-music==3.2.2
$env:YANDEX_MUSIC_TOKEN = [System.Net.NetworkCredential]::new('', (Read-Host 'Yandex Music token' -AsSecureString)).Password
$env:YANDEX_MUSIC_TRACK_ID = Read-Host 'Track ID'
try {
    & $python -B -m unittest discover -s tests/python -v
} finally {
    Remove-Item Env:YANDEX_MUSIC_TOKEN -ErrorAction SilentlyContinue
}
```

Without the variables, only the mocked test runs. With both variables, the
integration test prints the real title. These tests run the same Python adapter
as the APK, but do not exercise Android or the Kotlin/Chaquopy bridge.

### Android integration test (Kotlin + Chaquopy)

With an Android device or emulator connected, build and install both debug APKs:

```powershell
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest "-PchaquopyBuildPython=C:\path\to\Python310\python.exe"
```

Set `YANDEX_MUSIC_TOKEN` and `YANDEX_MUSIC_TRACK_ID` in PowerShell as above, then run:

```powershell
try {
    if ($env:YANDEX_MUSIC_TOKEN -cnotmatch '^[A-Za-z0-9._~+/=-]+$' -or
        $env:YANDEX_MUSIC_TRACK_ID -cnotmatch '^\d+(:\d+)?$') {
        throw 'Set a valid Yandex Music OAuth token and track ID before running the test.'
    }
    $appId = 'dev.brahmkshatriya.echo.extension.yandex_music' # Update if extId changes.
    adb shell am instrument -w `
        -e class dev.brahmkshatriya.echo.extension.YandexMusicGatewayAndroidTest `
        -e yandexMusicToken "$env:YANDEX_MUSIC_TOKEN" `
        -e yandexMusicTrackId "$env:YANDEX_MUSIC_TRACK_ID" `
        "$appId.test/androidx.test.runner.AndroidJUnitRunner"
} finally {
    Remove-Item Env:YANDEX_MUSIC_TOKEN -ErrorAction SilentlyContinue
}
```

The token is passed at runtime only; neither APK contains it. Run on a trusted
machine and device: instrumentation arguments may be visible to process
inspection or diagnostic logs. The test skips when either argument is missing.

### Loading in the Echo host

`:app` packages the APK and runs the instrumentation test from `ext/src/test/java`; `:ext-android`
contains the Chaquopy runtime, Python code and gateway implementation. `:ext`
remains a JVM module. The Deezer reference also keeps its extension logic out of
`:app`, but does not need an Android context.

In the checked Echo source, `ExtensionParser.loadFrom` invokes the public no-arg
constructor of the extension. The host context is used internally by `DexLoader`
and is not passed to `ExtensionClient`; Echo common 1.0 has no context callback.
`DexLoader` extracts native libraries, but that does not supply Chaquopy with the
extension's assets. The Android test uses its installed target APK's context;
this is not proof that the same gateway can initialize inside Echo. A supported
host-side integration would need to supply a context backed by the extension APK
(including for imported `.eapk` files), not simply the Echo application context.

### JVM smoke test from Kotlin (no Android build)

After setting up `.venv` as above, run `./gradlew :ext:test --tests
'*YandexMusicGatewayJvmTest'` (use `./gradlew.bat` on Windows), or run the class
from Android Studio with Gradle. The test launches the same Python adapter in
local CPython; it does not build an APK or exercise Chaquopy. Set
`YANDEX_MUSIC_TEST_PYTHON` to override the path to the interpreter. The stubbed
check needs no token; the live check inherits `YANDEX_MUSIC_TOKEN` and
`YANDEX_MUSIC_TRACK_ID` and skips when either is missing.

Default APK build (no Python or Chaquopy): `.\gradlew.bat :app:assembleDebug`.
The optional Chaquopy build and its Android test require `-PwithPython=true`.
