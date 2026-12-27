# Dark skies weather app: plan

This is the working plan for Skyline Weather. The first part is the original plan; "Decisions made" and "Progress" record what changed.

## What it does

An Android weather app in the style of the old Dark Sky app: what the weather is doing here, in the next hour, and through the day. It adds official weather warnings and earthquake alerts. "Dark Sky" was another company's product, so the app needs its own name before any store release.

| Screen | Purpose |
|---|---|
| Today | Current conditions, rain in the next hour, hourly timeline, active warning, tonight's sky |
| Next 7 days | Daily range, rain, sunrise and sunset |
| Radar | Recent rain on a map, with earthquakes as a second layer |
| Warnings | Official warnings, when they apply and what to do |
| Earthquakes | Recent quakes near you or worldwide |
| Shaking alert | Full-screen "Drop, Cover, Hold on" |
| Settings | Which alerts, how strong, how far away, units |

## What earthquake detection can and can't do

1. **Reported quakes.** Agencies publish quakes after they happen, usually minutes later. Reliable to build, but it is not early warning.
2. **This phone as a sensor.** The accelerometer can notice shaking while the phone is still and charging. One phone can't tell a quake from a passing truck, so it should not raise an alarm alone.
3. **A network of phones.** Several nearby phones reporting together can confirm shaking and warn others. It needs a server and many users in the same area.

Android already has Google's own earthquake alerts in many countries. I found no public way for other apps to use that system. This app should tell people to keep it switched on, and never present itself as a replacement.

Recommendation: ship 1 first, add 2 as an experiment, and only attempt 3 if the app gains enough users. The mockup's "38 phones nearby" alert shows stage 3.

## Data sources

| Need | Source | Limits to know |
|---|---|---|
| Forecast | Open-Meteo | Free for non-commercial use, under 10,000 calls a day. Paid plan needed for commercial use. True 15-minute data covers Central Europe and North America; elsewhere it is interpolated from hourly data |
| Radar | RainViewer | Free for personal and educational use, credit required. Past radar only: its future-radar data ended on 1 January 2026. Zoom limited to level 7 |
| Warnings, US | National Weather Service API | Official alerts |
| Warnings, UK | Met Office warnings feed | Attribution and style rules apply |
| Warnings, Europe | MeteoAlarm | Reuse terms still to be checked |
| Quakes, worldwide | USGS feeds | Refreshed about every minute. Magnitudes are often revised later |
| Quakes, faster updates | EMSC live feed | Pushes new and updated events. Usage limits still to be checked |

There is no single free worldwide source of official warnings, so the launch country matters. "Rain starting in 12 minutes" is only as good as the local data; outside the areas above the wording should be vaguer.

## How it would be built

- **App:** Kotlin, Jetpack Compose, Material 3. Room for offline data, WorkManager for background refresh, MapLibre for the map.
- **Structure:** one module each for weather, warnings, quakes and settings, with every data source behind an interface so it can be swapped by country.
- **Alerts:** Android limits repeating background work to every 15 minutes at best. That suits forecasts but is too slow for quakes and urgent warnings. Those need a small server that watches the feeds and sends push notifications through Firebase.
- **Privacy:** the server gets only a coarse area, not an exact location. No account needed.
- **Permissions:** location, notifications, and separate user approval for sounding during Do Not Disturb. Each asked for when first needed.

## Build order

1. **Weather:** Today, 7 days, saved places, offline cache. Usable on your phone.
2. **Radar and warnings:** map, warnings for the first country, background checks.
3. **Quakes:** list, map layer, filters, notifications by magnitude and distance.
4. **Fast alerts:** server and push notifications.
5. **Phone sensor (experimental):** on-device detection, logged and reviewed but raising no alarms.
6. **Release:** accessibility, battery testing, widget, store listing.

Each stage is tested before the next: alert rules against recorded past events, stale and missing data, no network, and duplicate or revised quakes.

## Decisions made (24 December 2026)

These override anything above that differs.

1. **Country:** UK first, using Met Office warnings.
2. **Audience:** personal use only. The free data tiers are enough, and stage 6 needs no store listing.
3. **Server:** none. Stage 4 is dropped. The phone checks about every 15 minutes, so quake alerts can be late. Android's own earthquake alerts should stay on.
4. **"Dark skies":** the Dark Sky app style, with one small night-sky card.
5. **Phone network detection:** dropped, since it needs a server and many users. The full-screen shaking alert in the mockup is therefore out of scope, apart from the stage 5 sensor experiment.
6. **Go-ahead:** stage 1 approved.

## Progress

**Stage 1 built (24 December 2026).** Today, 7 days and Places, with an offline copy of the last forecast. Working name "Skyline Weather". Automated tests pass; not yet run on a real phone.

Differences from the plan above:

- One module and small saved files instead of several modules and a Room database. The app stores too little to need more.
- The rain chart covers the next 2 hours in 15-minute steps and says "around". Minute-by-minute rain, as in the mockup, isn't available from this source for the UK.
- Radar, Warnings, Earthquakes and Settings are left out of the menu until they work.

**Stage 2 built (24 December 2026).** Radar map, UK warnings and warning notifications. Automated tests pass, but the map itself can only be tested on a phone.

- Warnings come through MeteoAlarm's UK feed (CC BY 4.0) instead of directly from the Met Office. It carries Met Office warnings plus flood warnings, each with an exact boundary, so the app can tell which ones cover a place.
- The app says "No warnings" only after a recent, complete check. Otherwise it says the check failed or is incomplete.
- Each warning notifies once per saved place, and again only if it becomes more severe. For "My location" the background check uses the last position the app saw while open.
- The map background is OpenFreeMap. Radar shows the past 2 hours in 10-minute steps.
- Quakes on the map move to stage 3, with the rest of the earthquake work.

**Stage 3 built (24 December 2026), version 0.3.** Earthquake list (near me and worldwide), earthquakes on the radar map, and notifications by magnitude and distance. Automated tests pass; not yet run on a real phone.

- UK earthquakes come from the British Geological Survey, with EMSC adding neighbouring countries and magnitude 4.5+ worldwide. USGS is not used: it listed none of the UK earthquakes in the 30 days checked.
- Notifications are off until turned on. They start at magnitude 3 within 200 km, and both can be changed. Each earthquake notifies once.
- Background checks share the 15-minute schedule with warnings.
- The menu has room for five items, so the 7-day forecast now opens from Today.

**Air quality and the Keith design built (24 December 2026), version 0.4.** Automated tests pass; not yet run on a real phone.

- The whole app now uses the "Keith" design chosen from the mockup's second row. He can be Polite, Dry, Rude or Silent. He never jokes about warnings, earthquakes of magnitude 4 and above, or high air pollution, and notifications are always plain.
- Menu: Today, Radar, Air, Quakes, Logbook. The 7-day forecast, warnings, places and settings open from Today.
- Air quality comes from Open-Meteo (CAMS ENSEMBLE data) and is turned into the UK 1 to 10 index using the GOV.UK bands and averaging periods. Sulphur dioxide uses hourly figures because 15-minute ones aren't available. If any pollutant is missing, no index is shown, because a partial one could read too low.
- Air figures are modelled for an area, not measured on a street. There are no air quality notifications, and pollen is not included.
- The logbook records nine kinds of weather, only when the app is opened while they are happening at a saved place.

Differences from the mockup: the phone's own font instead of Bricolage Grotesque, which would need a download; one "cleanest time to go out" instead of separate run, cycle and house buttons, which would all have given the same answer; and a real map in place of the sketch.

**App icon.** Keith's head, with a one-colour version for phones that recolour icons (version 0.4).

**Home screen widgets, pull to refresh and place names built (24 December 2026), version 0.5.** Automated tests pass; not yet run on a real phone.

- Six widgets cover the seven designs: Keith, Strip, Week, Rain, Air and Just Keith. "Keith in a warning" is what the Keith widget turns into, not a separate one. Strip and Just Keith also show warnings.
- Widgets follow the place selected in the app. They update when the app is left, and in the background about every 15 minutes at best. That background check now runs whenever there is a widget, even with alerts off.
- For "My location", widgets use the last position the app found; they don't look up location in the background.
- If the last warnings check is over an hour old, Keith stays polite. A forecast over two hours old shows when it was updated (Keith and Strip).
- Widgets are drawn as pictures, so they don't follow the phone's text size, but they grow when resized. Screen readers get the same words.
- Pulling down refreshes Today, 7 days, Air, Quakes and Alerts. Radar is left out because dragging moves the map.
- "My location" shows its town, using Android's own place lookup (Google on most phones) with the position rounded to about 1 km. Outside the UK, the app now says that warnings cover the UK only.

To build it, see [How it works](docs/how-it-works.md#building-and-testing).
