# NarSpoof

A small Android app that fakes the device's location. It moves the location from one predefined place in Tehran to another at a fixed speed.

## Build

Open the folder in Android Studio and run the `app` configuration. Android Studio downloads Gradle 9.8.0 and Android SDK 36 on its own.

### Neshan API key (for road routes)

Routes come from [Neshan](https://platform.neshan.org)'s Direction API (`GET https://api.neshan.org/v4/direction`). In the Neshan panel, create a **service key** (API key) with the **routing (مسیریابی)** service enabled. Neshan has two other kinds of credential, and neither works here: the Web SDK key, and the Android map SDK licence (made from the package name and SHA-1). Neshan offers a free plan to start.

Add this line to `local.properties` in the project root and rebuild:

```
neshan.apiKey=YOUR_KEY
```

If it fails, the screen shows the reason. HTTP 401 means the key is wrong, 403 means the key doesn't include routing, and 429 means you've hit the rate limit or quota.

Android Studio creates `local.properties` on the first sync, and it is not committed. Without a key, or if Neshan can't be reached, a trip goes in a straight line and the screen says why.

### On GitHub (nothing to install)

Push the project to a private GitHub repo, and add the key as a repository secret named `NESHAN_API_KEY` (Settings → Secrets and variables → Actions). Every push builds the APK. Download it from the run's **Artifacts** on the Actions tab.

All builds are signed with `app/debug.keystore`, so a new APK installs over the old one. That is a debug key with Android's standard public passwords; it isn't a secret.

### Command line

The Gradle wrapper scripts are not included. To build from the command line, run `gradle wrapper` once with any recent local Gradle, then run `./gradlew assembleDebug`.

## Phone setup (once)

1. Turn on Developer options: Settings → About phone → tap **Build number** 7 times.
2. Developer options → **Select mock location app** → NarSpoof. The app has a button that opens this screen.
3. Allow location access when the app asks on the first Start. Android requires it for the background service.

## Use

Pick **From** and **To**, set a speed in km/h, and press **Start**. The app asks Neshan for the driving route, then moves along it. The screen shows whether it is on a road route or a straight line, and a notification shows progress. After arriving, the app keeps reporting the destination until you press **Stop**, so the location doesn't jump back.

## Code

| File | What it does |
|---|---|
| `Places.kt` | The list of Tehran places and their coordinates |
| `Route.kt` | `RouteProvider`, the source of the path between two places; `Route`, which finds the position at a given distance along a polyline; the polyline decoder; and the straight-line fallback |
| `Neshan.kt` | Calls Neshan's `/v4/direction` and turns the response into a `Route` |
| `SpoofService.kt` | Foreground service: fetches the route, then sends a location to the GPS, network and fused providers once a second |
| `MainActivity.kt` | The single screen |
# narspoof
