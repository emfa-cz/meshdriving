# MeshDriving

[![Android CI](https://github.com/emfa-cz/meshdriving/actions/workflows/android.yml/badge.svg)](https://github.com/emfa-cz/meshdriving/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Android field companion for **MeshCore** BLE radios, focused on driving and RF observation.

MeshDriving connects over BLE to a MeshCore companion radio and passively turns the flood of
received packets into a live picture of the mesh around you: which repeater is carrying your
traffic, how healthy that link is, how busy the channel is, and where your last-hop relays are as
you drive. It also drives active tools (source-routed traces and path discovery) and records
everything to a local database you can export as CSV.

## Features

- **Now** — passive "likely last-hop repeater" inference from flooded packets, a sortable table of
  repeaters heard, live session stats and GPS drive recording.
- **Link Health** — a composite 0–100 score built from signal strength, uplink confidence,
  traffic freshness and the SNR lead over alternative repeaters.
- **Channel airtime** — estimates LoRa time-on-air from the companion's SF/BW/CR and received
  packet lengths, showing how busy the channel is over the last 60 seconds.
- **Roaming log** — detects confirmed last-hop handovers (5 s debounce), stores them with both
  SNR values and your GPS position, and exports them as CSV.
- **Traces & path discovery** — source-routed round-trip traces with per-hop SNR, stored routes
  and automatic tracing of the likely last-hop relay.
- **Nodes & map** — searchable/filterable node directory, live RF history charts, osmdroid map
  with repeaters, room servers, companions and geo-tagged observations.
- **Log & trends** — live packet log, trace history, roaming history, packet-rate and SNR trends.
- **Data & export** — packets, traces and roaming CSV exports, configurable retention and an
  optional cached Node Directory for resolving unknown path hashes.

## Screens

| Tab | What it shows |
| --- | --- |
| **Now** | Current likely last-hop repeater, link health, channel load, repeater table, session stats, drive recording controls |
| **Nodes** | All heard nodes and synced contacts, sortable and filterable, with RF history per node |
| **Map** | osmdroid map with repeaters, room servers, companions and geo-tagged observations |
| **Log** | Live packet log, trace history, roaming history, packet-rate and SNR trends |
| **Settings** | Connection, refresh/auto-trace intervals, retention, node directory, export and wipe |

Tapping a node opens a detail screen with per-node RF history charts and trace actions.

## How it works

MeshDriving is a **passive observer**. It does not join the mesh or route traffic; it listens to the
companion's `LOG_RX_DATA` stream and reasons about what it hears.

- **Last-hop inference.** In a flooded MeshCore packet, every forwarding repeater appends its path
  hash, so the *last* hash is the repeater that delivered the packet to your companion. Those
  observations are aggregated in a rolling window with recency decay and per-payload-type weights
  (data > adverts > control; traces ignored). The leader of that decayed score is the inferred
  uplink. This is an inference, not a protocol-level association.
- **Link health.** Condenses the inference into one number: Signal (40 pts, avg SNR −20…+10 dB),
  Confidence (20 pts, leader's score share), Freshness (20 pts, age within the window) and Margin
  (20 pts, SNR lead over the strongest alternative, 8 dB = full marks).
- **Channel airtime.** Uses the standard Semtech LoRa time-on-air formula with the companion's
  SF/BW/CR and observed packet lengths to estimate what share of the last 60 s the channel was busy.
- **Roaming.** A new leader must stay on top for 5 s before a handover is accepted, so two close
  repeaters do not produce a storm of bogus events. The first observation only sets the baseline.

## Requirements

- Android 8.0+ (API 26), target/compile SDK 35.
- A MeshCore companion radio advertising the MeshCore UART BLE service
  (`6e400001-b5a3-f393-e0a9-e50e24dcca9e`).
- Bluetooth and (for drive logging) location permissions.
- Internet is optional: used only for map tiles and the optional Node Directory download.

## Build & run

Open the project in Android Studio, or build from the command line with JDK 17:

```bash
# Debug APK
./gradlew assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk

# Unit tests
./gradlew testDebugUnitTest

# Lint
./gradlew lintDebug

# Everything CI runs
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug
```

Install on a connected device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### CI & releases

- `.github/workflows/android.yml` builds, tests and lints on every push/PR to `main` and uploads
  the debug APK as an artifact.
- `.github/workflows/release.yml` builds and publishes a debug APK to GitHub Releases when a
  `v*` tag is pushed.

## Architecture

Kotlin + Jetpack Compose, single module (`:app`). Plain SQLite (no Room/KSP).

```
app/src/main/java/io/meshdriving/app/
├─ MainActivity / MeshDrivingApp      # Compose entry point; application-scoped controller
├─ ble/                               # BLE scanner + native GATT client for the UART service
├─ protocol/                          # MeshCore companion protocol: commands, frames, packet parser, traces
├─ domain/                            # Pure logic: uplink inference, link health, airtime, handover detection
├─ data/                              # SQLite DB, repository, settings, cloud node directory
├─ service/                           # AppController (orchestrator) + foreground service + GPS
└─ ui/                                # Compose screens, sheets, charts and theme
```

Key pieces:

- `service/AppController.kt` — application-scoped orchestrator: BLE session, companion protocol
  state machine, RX processing, uplink inference, active tools and GPS.
- `ble/MeshCoreGatt.kt` — minimal native GATT client; each BLE write/notification is one complete
  frame, so frames are never split or concatenated.
- `domain/UplinkEngine.kt` — passive last-hop estimation from flooded packet observations.
- `service/MeshForegroundService.kt` — keeps the process alive and owns the ongoing notification
  while a companion is connected or a drive is being recorded.

## Protocol

MeshCore companion protocol constants live in `protocol/Protocol.kt` and reference the upstream
[`meshcore-dev/MeshCore`](https://github.com/meshcore-dev/MeshCore) `companion_protocol.md` and
`examples/companion_radio/MyMesh.cpp`, plus `meshcore-go/meshcore-go` `companion/constants.go`.

The app uses a subset of the protocol: session start and device query, contact sync, battery
and storage, received-packet push (`0x88`), new-advert push, traces (`0x24` / `0x89`), path
discovery (`0x34` / `0x8D`), reset path (`0x0D`) and RSSI reads.

## Data & storage

Everything is stored locally in a SQLite database (contacts, node stats, RX events, traces, drive
sessions, roaming handovers, optional cloud directory and metadata). A configurable retention
window (default 30 days) prunes old RX events.

CSV exports (UTF-8, ISO-8601 timestamps) are available from Settings:

- **Packets** — `timestamp_iso, epoch_ms, node_name, node_key, path_hash, snr_db, rssi_dbm, route, payload, hops, path_hex, packet_len, lat, lon, speed_kmh`
- **Traces** — one row per hop with outbound/return leg and per-hop SNR
- **Roaming** — from/to node, SNR and score share, plus GPS position and speed

The optional **Node Directory** downloads the public `map.meshcore.io` node list to resolve
unknown path hashes to named repeaters. This is opt-in and only touches the network on refresh.

## Permissions

| Permission | Why |
| --- | --- |
| `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` (or legacy `BLUETOOTH` / `BLUETOOTH_ADMIN`) | Scan for and connect to the companion radio |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | GPS drive logging (and legacy BLE scanning on Android ≤ 11) |
| `INTERNET` / `ACCESS_NETWORK_STATE` | Map tiles and optional node directory lookup |
| `FOREGROUND_SERVICE*`, `POST_NOTIFICATIONS`, `WAKE_LOCK` | Keep the session and GPS alive while driving |

## Limitations

- The last-hop repeater, link health and channel load are **estimates** derived from passively
  observed traffic; they are not protocol-level link metrics.
- Channel utilization is an airtime estimate from the companion's own radio parameters and only
  counts packets the companion heard.
- A debug build is currently the only published artifact; releases are not signed for the Play Store.

## Contributing

Build and test with `./gradlew testDebugUnitTest lintDebug assembleDebug` before opening a pull
request. Follow the existing Kotlin style (4-space indent, official Kotlin code style; see
`.editorconfig`).

## License

Released under the [MIT License](LICENSE).
