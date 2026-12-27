# Third-party material

## Included in this repository

| Item | Where | Licence |
|---|---|---|
| Gradle wrapper | `gradlew`, `gradlew.bat`, `gradle/wrapper` | Apache 2.0 |
| Sample of MeteoAlarm UK warnings (EUMETNET, with UK Met Office and flood agency warnings) | `app/src/test/resources/uk-feed.json` | CC BY 4.0 |
| Sample of the British Geological Survey earthquake feed. Contains British Geological Survey materials © UKRI 2026 | `app/src/test/resources/bgs.xml` | Open Government Licence |
| Sample from EMSC-CSEM SeismicPortal | `app/src/test/resources/emsc.json` | CC BY 4.0 |
| Sample of Open-Meteo air quality data, from CAMS ENSEMBLE | `app/src/test/resources/air.json` | CC BY 4.0 |

The samples are used only by the automated tests.

## Libraries downloaded when building

| Library | Licence |
|---|---|
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache 2.0 |
| AndroidX, Jetpack Compose, Material 3, WorkManager | Apache 2.0 |
| MapLibre Native for Android | BSD 2-Clause |
| JUnit 4 (tests only) | Eclipse Public License 1.0 |
| Robolectric (tests only) | MIT |

These bring in further libraries with their own licences.

## Services used by the app

Forecasts, air quality, warnings, radar, maps and earthquakes come from outside services with their own terms. They are credited in the [README](README.md#credits) and in the app.
