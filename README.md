# Bus Compostela

Unofficial Android app for the STELA urban buses in Santiago de Compostela: a home screen with favourite stops and lines, live arrivals, stop search,
today's departures per line, and a map with stops, buses and your position.

Data: Concello de Santiago de Compostela, STELA (CC BY-SA 4.0 per clause 5.2.1.5 of the tender specification).
Map: © OpenStreetMap contributors.

## Data source

The app calls the service behind the official STELA Bus app (`webapi005.timebus.es`, guest token) and the vehicle feed of
`bus.stela.gal`. Neither is documented and either can change without notice. Before publishing the app, ask
the council (informacion@santiagodecompostela.gal) and the operator (bonobus@stela.gal) for the documented API.

How the service is called was learned from https://github.com/buses-compostela/buses-compostela.github.io (MIT).

## Route planning

Done on the device (up to four buses, walking between nearby stops), from a timetable put together out of the STELA service:
each line's departures for the day, and one path per direction for the stops and running times. Requests are spaced 1.5 s
apart because the service limits them, so the first download takes a couple of minutes; it starts when the app opens. Times
are scheduled, not live, and walking is estimated from straight-line distance.

The service returns normal times on special days, so the app warns around holidays.

The UI only knows the `RoutePlanner` interface in `route/RoutePlanner.kt`. To use another planner, implement it and change
the line in `MainActivity` that creates `LocalRoutePlanner`.

## Street search

Matches as you type against the named roads of OpenStreetMap (ODbL), fetched from https://overpass-api.de and saved on the
phone for 30 days. The search key asks the phone's geocoder for anything the list lacks.

## Build

    ./gradlew :app:assembleDebug :app:testDebugUnitTest
