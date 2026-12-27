# Skyline Weather

A UK weather app for Android, presented by Keith, a rude seaside gull. It shows the forecast, rain radar, official weather warnings, air quality and earthquakes, with home screen widgets.

There is no account, API key, server or advert.

![Today, the 7-day forecast, air quality and earthquakes](docs/screens.png)

![Home screen widgets, including one showing an amber warning](docs/widgets.png)

*Sample data, taken from the app's automated tests.*

## Features

- **Today:** current weather, rain in 15-minute steps for the next 2 hours, the next 12 hours, and tonight's sky
- **7-day forecast** with rain, sunrise and sunset
- **Radar:** the past 2 hours of rain on a map, with recent earthquakes
- **Weather warnings:** official UK warnings matched to your saved places, with optional notifications
- **Air quality** on the UK's 1 to 10 index, with the cleanest time to go out
- **Earthquakes** near you and worldwide, with optional notifications by size and distance
- **Six home screen widgets**
- **Logbook** of nine kinds of weather to collect
- **Keith** can be Polite, Dry, Rude or Silent. He never jokes about warnings, earthquakes of magnitude 4 and above, or high air pollution

## Install

You need Android 8.0 or newer. There is no ready-made download yet, so build it first:

1. Install JDK 17 and the Android SDK, with platform 37 and build-tools 37.0.0.
2. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the SDK.
3. Run:

```
git clone https://github.com/kranmal/skyline-weather.git
cd skyline-weather
./gradlew assembleDebug
```

On Windows, use `.\gradlew.bat assembleDebug`.

Copy `app/build/outputs/apk/debug/app-debug.apk` to your phone and open it. Android Studio should also work, but hasn't been tried.

## Use it

See the [user guide](docs/user-guide.md). To change the app, see [How it works](docs/how-it-works.md).

## Status

This is an early version, built for personal use. It has automated tests, but the map, widgets, location and background checks depend on the phone and need more testing on real devices.

## Limits

- **Don't rely on it for safety.** It can miss warnings or show them late. Check the [Met Office](https://www.metoffice.gov.uk/weather/warnings-and-advice/uk-warnings) when it matters.
- **It is not an earthquake early warning.** Agencies report earthquakes after they happen, often many minutes later. Keep Android's own earthquake alerts switched on.
- Background checks run about every 15 minutes at best, and less often when Android is saving battery.
- Warnings cover the UK only. Forecasts and air quality work elsewhere.
- Radar shows past rain, not a forecast. UK rain timings are estimates.
- Air quality is modelled for an area, not measured on your street.

## Privacy

- Positions are rounded to about 1 km before being sent to Open-Meteo for the forecast and air quality.
- Place names you search for are sent to Open-Meteo.
- "My location" uses approximate location only. Its town name comes from Android's own place lookup, which is Google's on most phones, using the rounded position.
- OpenFreeMap and RainViewer can see which map squares you view.
- Warnings and earthquakes are matched to your places on the phone, so your places aren't sent to those services.
- Saved places, settings and the logbook stay on the phone and are left out of Android backups. There are no analytics.

## Credits

- Forecast and place search: [Open-Meteo](https://open-meteo.com/), free for non-commercial use
- Air quality: [Open-Meteo](https://open-meteo.com/en/docs/air-quality-api), using CAMS ENSEMBLE data
- Warnings: [EUMETNET MeteoAlarm](https://meteoalarm.org/), CC BY 4.0
- Radar: [RainViewer](https://www.rainviewer.com/), for personal use
- Map: [OpenFreeMap](https://openfreemap.org/), © OpenMapTiles, data © OpenStreetMap contributors
- Earthquakes: contains [British Geological Survey](https://earthquakes.bgs.ac.uk/) materials © UKRI 2026, and [EMSC-CSEM SeismicPortal](https://www.seismicportal.eu/), CC BY 4.0

Skyline Weather is not connected with or endorsed by any of these services.

## Licence

The code and drawings are under the [MIT licence](LICENSE). Libraries and sample data have their own licences, listed in [THIRD_PARTY.md](THIRD_PARTY.md). The data services have their own terms, so check them before any commercial use.
