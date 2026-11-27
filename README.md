# BlockBeat (mod)

Fabric 1.21.1 · first-person rhythm + aim inside Minecraft. Notes appear in 3D space to the beat of the song, an approach frame shrinks onto each one, and you hit them with your crosshair right on time. Includes smooth ribbon sliders, customizable skins (Clean, WhiteCat, Neon Block, Minecraft+, Classic, and custom folders), Background Dim, live osu! beatmap browsing, and **1v1 duels with spectators** on servers.

The `.bbmap` package format and API contract are documented in [`docs/SPEC.md`](docs/SPEC.md).

## Installation

- **Solo play only:** the jar on the client is enough.
- **Duels:** the jar on the **server and on every client**. Maps (`.bbmap` or `.osz`) go in `blockbeat/maps/` on the server and clients (osu! mirror maps `osu-<setId>` auto-download on accept if missing).

## Client commands (`/blockbeat`)

| Command | What it does |
|---|---|
| `browse` | opens the in-game osu! beatmap browser (`catboy.best` / `osu.direct`) with 1-click download & play |
| `play <map\|song> [difficulty]` | plays a `.bbmap`, converted `.osz`, or loose song from `blockbeat/` |
| `auto <map\|song> [difficulty]` | autoplay |
| `settings` | opens the 3-tab settings screen (Visual, Gameplay, Audio) with live preview |
| `skin [name\|reload]` | lists, selects, or reloads built-in & custom skins (`blockbeat/skins/<name>/`) |
| `dim [0-100]` | shows or sets background dim percentage |
| `maps` / `import` | lists installed maps/songs or converts dropped `.osz` archives into `.bbmap` |
| `export <song>` | generates a `.bbmap` (easy/normal/hard) from a loose song |
| `offset <ms>` | audio calibration (`-300..+300 ms`, positive = notes later); saved |
| `size <blocks>` | note size in solo play (`1.0..2.5` blocks, default `1.65`); duels always use default |
| `api <url>` | optional custom BlockBeat site address |
| `stop` | stops solo play |

Controls: left/right click or **Z/X**; **R** restarts (solo); **Esc** pauses (solo).

Audio: MP3 and OGG directly; other formats (AAC/M4A, WAV, FLAC…) are converted with **ffmpeg** if on PATH.

## Custom Skins (`blockbeat/skins/<name>/`)

Create a subfolder inside `.minecraft/blockbeat/skins/` with any combination of:
- `skin.json` (`base`, `name`, `shape`, `sliderStyle`, `hitEffect`, `colors`, `sliderTrack`, `sliderTrackAlpha`, `sliderBorder`, `sliderBorderAlpha`, `sliderCoreLine`, `approachWhite`, `crosshair`)
- PNG overrides: `hitcircle.png`, `hitcircleoverlay.png`, `approachcircle.png`, `sliderball.png`, `reversearrow.png`, `cursor.png`
- Audio overrides: `hitnormal`, `slidertick`, `sliderreverse`, `combobreak` (`.ogg`, `.mp3`, `.wav`)

## Duels (`/bbduel`, server command)

| Command | What it does |
|---|---|
| `challenge <player> <map> [difficulty] [arena]` | checks that both players have the song and sends the challenge; the opponent gets clickable **[Accept] [Decline]**, or **[Download & accept]** for osu! mirror / site maps |
| `accept` / `decline` | answers the challenge |
| `leave` | forfeits the duel |
| `fetch <map>` | downloads the song for a server map |
| `maps` | maps on the server |
| `arena set <name>` (op) | saves an arena where you stand (duelists placed 13 blocks left/right) |
| `arena remove <name>` / `arena list` (op) | manages arenas |
| `reload` (op) | reloads `blockbeat/server.json` and `arenas.json` |

During a duel:
- the server syncs its clock with each client (lowest-RTT ping) and schedules the start together;
- each duelist judges locally and sends judgements to the server, which validates timing, maintains the official scoreboard, and relays events within 96 blocks;
- **spectators see**: both players' notes and ribbon sliders, duelists holding a **holographic minimap screen**, hit animations, score plates, and the live top score bar.

## Development

Requires Java 21.

```
./gradlew runClient        # Minecraft with the mod
./gradlew runAutotest      # solo: creates a world, plays 45 s on autoplay, screenshots in run/screenshots, closes
./gradlew runBrowsetest    # opens BrowseScreen, downloads & converts a live osu! beatmap
./gradlew printClientLaunch && python tools/duel_autotest.py
                           # duel: 3 clients (Host opens LAN, Guest and Spectator join)
./gradlew build            # jar in build/libs/
```

## Structure

- `src/main` (client + server): `map/BbMap` (format), `map/OszConverter` (`.osz` → `.bbmap`), `map/MapStore`, `net/Net`, `server/DuelManager`, `server/ScoreReporter`, `Scoring`.
- `src/client`: `Game` (match loop, HUD, hit error bar, K1/K2 overlay), `NoteRenderer` (dim, SDF notes, ribbon sliders, follow points, hit bursts), `Skin` / `SkinTextures`, `Hitsounds` (OpenAL synth + custom audio), `SettingsScreen`, `BrowseScreen`, `ClientDuels`, `SongPlayer`, `AudioDecoder`, `BeatmapGenerator`, `Config`, and `mixin/`.
