# BlockBeat (mod)

Fabric 1.21.1 · first-person rhythm + aim. Concrete blocks appear to the beat of the song,
a square shrinks onto each block and you click it with the Minecraft crosshair at the right time.
Solo, autoplay and **1v1 duels with spectators** on servers.

The contract between the mod, the site and the editor is in [`docs/SPEC.md`](docs/SPEC.md) (`.bbmap` format + API).

## Installation

- **Solo play only:** the jar on the client is enough.
- **Duels:** the jar on the **server and on every client**. Maps (`.bbmap`) go in `blockbeat/maps/`
  on the server and for everyone who will duel (spectators only need the map if they want to hear the song).

## Client commands (`/blockbeat`)

| Command | What it does |
|---|---|
| `play <map\|song> [difficulty]` | plays a `.bbmap` (by id/name) or a loose song from `blockbeat/` (map generated on the fly) |
| `auto <map\|song> [difficulty]` | autoplay |
| `maps` | lists installed maps and loose songs |
| `browse` | opens the site's catalog in-game and downloads maps |
| `export <song>` | generates a `.bbmap` (easy/normal/hard) from a loose song, to open in the site's editor |
| `offset <ms>` | audio calibration (positive = later notes); saved |
| `api <url>` | site address (default `https://yay99857.github.io/blockbeat`) |
| `stop` | stops |

Controls: left/right click or **Z/X**; **R** restarts (solo); **Esc** pauses (solo).

Audio: MP3 and OGG directly; any other format (AAC/M4A, WAV, FLAC…) is converted with **ffmpeg** if it is on the PATH.

## Duels (`/bbduel`, server command)

| Command | What it does |
|---|---|
| `challenge <player> <map> [difficulty] [arena]` | checks that both players have the song and sends the challenge; the other player gets clickable **[Accept] [Decline]**, or **[Download and accept]** if they don't have the song yet (site maps) |
| `accept` / `decline` | answers the challenge |
| `leave` | forfeits the duel |
| `fetch <map>` | downloads the song for a server map from the site (the invite already does this when accepted) |
| `maps` | maps on the server |
| `arena set <name>` (op) | saves an arena where you stand: duelists are placed 13 blocks to the left/right, facing forward |
| `arena remove <name>` / `arena list` (op) | manages arenas |
| `reload` (op) | reloads `blockbeat/server.json` and `arenas.json` |

During a duel:
- the server syncs its clock with each client (the ping with the lowest RTT) and schedules the start for everyone at the same moment;
- each duelist judges locally (frame-accurate) and sends every note to the server, which checks the timing is plausible,
  keeps the official scoreboard and relays everything to players within 96 blocks;
- **spectators see**: each duelist's blocks floating in front of them and breaking on every hit, the duelist with arms
  raised holding a **holographic screen** (minimap of upcoming notes + combo), a "punch" on every hit,
  the score above their head and a bar at the top of the screen showing who is winning;
- at the end: the winner in chat and on screen; with `server.json` configured, scores go to the site's leaderboard (HMAC).

`blockbeat/server.json` (server):

```json
{ "apiUrl": "https://your-site", "serverName": "name-registered-in-the-panel", "serverSecret": "secret-from-the-panel" }
```

## Development

Requires Java 21.

```
./gradlew runClient        # Minecraft with the mod
./gradlew runAutotest      # solo: creates a world, plays 45 s on autoplay, screenshots in run/screenshots, closes
./gradlew printClientLaunch && python tools/duel_autotest.py
                           # duel: 3 clients (Host opens LAN, Guest and Spectator join), screenshots in run-duel/<role>/screenshots
./gradlew build            # jar in build/libs/
```

## Structure

- `src/main` (client + server): `map/BbMap` (format), `net/Net` (packets), `server/DuelManager` (duels),
  `server/ScoreReporter` (signed score submission), `Scoring` (windows and scoring).
- `src/client`: `Game` (local match), `ClientDuels` (clock, spectators, panel, scoreboard), `NoteRenderer`,
  `SongPlayer` (OpenAL), `AudioDecoder`, `BeatmapGenerator`, `BrowseScreen`, input/music/pose mixins.
