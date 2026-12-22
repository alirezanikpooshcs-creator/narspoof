# NarSpoof

A small Android app that fakes the device's location. It drives the location from one saved place to another along Neshan's road route, at Neshan's live-traffic speeds or at a speed you set.

## Build

Open the folder in Android Studio and run the `app` configuration. Android Studio downloads Gradle 9.8.0 and Android SDK 36 on its own.

### Neshan API key (for road routes)

Routes come from [Neshan](https://platform.neshan.org)'s Direction API (`GET https://api.neshan.org/v4/direction`). In the Neshan panel, create a **service key** (API key) with the **routing (مسیریابی)** service enabled. Neshan has two other kinds of credential, and neither works here: the Web SDK key, and the Android map SDK licence (made from the package name and SHA-1). Neshan offers a free plan to start.

You can enter the key in the app (**Neshan API key** button), or build it in by adding this line to `local.properties` in the project root. A key entered in the app takes priority.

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

Pick **From** and **To** and press **Start**. The app asks Neshan for the driving route, then moves along it.

- **Speed:** leave the box empty to drive each stretch of road at the speed Neshan expects with current traffic, or type a speed in km/h to drive the whole way at that speed. A straight-line trip with no speed typed goes at 40 km/h.
- **Places:** **Add place** takes a name plus coordinates (`35.7, 51.4`) or a full Google Maps or Neshan link with coordinates in it. Short `maps.app.goo.gl` links don't contain coordinates and won't work. **Remove place** deletes one. The list is saved on the phone.

The screen shows the route source, the speed mode, progress, current speed and time left. A notification shows progress too. After arriving, the app keeps reporting the destination until you press **Stop**, so the location doesn't jump back.

## Code

| File | What it does |
|---|---|
| `Places.kt` | The default places, and reading coordinates from typed text or map links |
| `Prefs.kt` | Saves the place list and the API key on the phone |
| `Route.kt` | `RouteProvider`, the source of the path between two places; `Route`, which finds the position at a given distance or time along a polyline; the polyline decoder; and the straight-line fallback |
| `Neshan.kt` | Calls Neshan's `/v4/direction` and turns the response into a `Route` with per-step travel times |
| `SpoofService.kt` | Foreground service: fetches the route, then sends a location to the GPS, network and fused providers once a second |
| `MainActivity.kt` | The single screen |
# narspoof
