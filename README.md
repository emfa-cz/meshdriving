# meshdriving

Android field companion for MeshCore BLE radios, focused on driving and RF observation.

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
