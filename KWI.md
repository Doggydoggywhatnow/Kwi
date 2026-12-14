# Kwi

Kwi is an Android port, in Kotlin, of [Go Map!!](https://github.com/bryceco/GoMap), the
OpenStreetMap editor for iPhone and iPad by Bryce Cogswell (ISC License, see `LICENSE.md`).
It aims to keep Go Map!!'s features and look.

The Android app is in `app/`. The original Swift sources in `src/` stay alongside it as a
reference until the port is complete.

## Building

Requirements: JDK 21 and the Android SDK (compileSdk 36). Kwi runs on Android 8.0 (API 26) and later.

```bash
./gradlew :app:assembleDebug
```

Unit tests:

```bash
./gradlew :app:testDebugUnitTest
```

Screenshot tests boot the app under Robolectric and write PNGs to `app/build/screenshots`:

```bash
./gradlew :app:testDebugUnitTest -Pkwi.screenshots
```

## Configuration

Kwi doesn't reuse Go Map!!'s keys or servers. These properties are read from `gradle.properties`.
OAuth client IDs aren't secret (they ship inside the app), so they're kept in the repository's
`gradle.properties`; the openstreetmap.org one is set. Put API keys in `~/.gradle/gradle.properties`
or pass them with `-P` instead, so they stay out of the repository:

| Property | Needed for |
| --- | --- |
| `kwi.osmOAuthClientId` | Logging in to openstreetmap.org and uploading edits. Register an OAuth 2 app with redirect URI `kwi://oauth/callback` and scopes `read_prefs write_prefs read_gpx write_gpx write_notes write_api`. |
| `kwi.osmDevOAuthClientId` | The same, for the OSM development server. |
| `kwi.ohmOAuthClientId`, `kwi.ogfOAuthClientId` | OpenHistoricalMap and OpenGeofiction logins. |
| `kwi.bingMapsKey` | Bing imagery metadata. Bing tiles load without it. |
| `kwi.mapboxLocatorToken` | The Mapbox locator overlay and Mapbox imagery. |
| `kwi.maxarPremiumUrl` | Maxar Premium imagery. Like Go Map!!, Kwi doesn't currently list this layer. |
| `kwi.thunderforestApiKey` | Thunderforest basemaps. |
| `kwi.nsiLogoBaseUrl` | Brand logos for Name Suggestion Index features (a mirror of NSI logo images). |

When the Mapbox or Thunderforest key is empty, the imagery layers that need it are left out of the imagery list. The locator overlay also stays hidden without the Mapbox token.

## Differences from Go Map!!

- **Platform features**
  - **Sharing:** the iOS share extension is an Android share target. Sharing a photo opens
    the map where the photo was taken. Sharing a map link opens the map at that place.
  - **Background GPX:** recording in the background uses a location foreground service, which
    shows a notification.
  - **Not ported:** HealthKit routes, the GPX widget and Live Activity, and the Mac Catalyst
    helpers have no Android equivalent.
- **Removed:** the help and contact links point to the Kwi project instead of Go Map!!'s
  email, Slack, TestFlight and Weblate. The developer FPS and touch overlays are not included.
- **Fixes to upstream bugs:**
  - The "only left turn" sign image is drawn correctly.
  - The opening hours recognizer keeps the minutes of 24-hour times.
