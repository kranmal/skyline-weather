# How it works

One Android module in Kotlin, with Jetpack Compose for the screens. The code is in `app/src/main/java/dev/skyline/weather`.

| File | Job |
|---|---|
| `Data.kt` | Network requests, saved files and location |
| `Forecast.kt`, `Air.kt`, `Warnings.kt`, `Quakes.kt`, `Radar.kt` | Read each data source and work out what to show. `Radar.kt` also draws the map |
| `WeatherViewModel.kt` | Loads data and holds the state of the screens |
| `Screens.kt` and the other `*Screen*.kt` files | The screens |
| `WarningWorker.kt` | Background checks and notifications |
| `Widgets.kt`, `WidgetArt.kt` | Widget updates and drawing |
| `Keith.kt`, `Logbook.kt`, `Wording.kt`, `Look.kt` | Keith's lines, the logbook, weather wording and shared design |

## Rules worth keeping

- **Never claim more than is known.** "No warnings" needs a recent, complete check, and a missing pollutant means no air quality index.
- **Official wording is not changed.** Keith doesn't joke about warnings, large earthquakes or high pollution, and notifications are always plain.
- **Send as little as possible.** Positions are rounded to two decimal places.
- **Keep some names.** Android remembers the `WarningWorker` and widget class names and the "warnings" schedule. Renaming them would break installed copies.

## Air quality index

The app follows the UK's Daily Air Quality Index bands from [GOV.UK](https://www.gov.uk/government/publications/health-effects-of-air-pollution). Particles use 24-hour averages, ozone 8-hour and nitrogen dioxide hourly. The highest pollutant sets the number. Sulphur dioxide officially uses 15 minutes, but only hourly figures are available here.

## Building and testing

Set up the tools as described in the [README](../README.md#install), then run:

```
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The tests run on a computer, without a phone or live weather data. They also save pictures of the screens and widgets in `app/build/screens`. The map can't be tested this way, so check it on a phone.

The app is built for 32-bit and 64-bit Arm phones. To run it on an x86 emulator, add `x86_64` to `abiFilters` in `app/build.gradle.kts`.

[PLAN.md](../PLAN.md) records the original plan and the decisions made since.
