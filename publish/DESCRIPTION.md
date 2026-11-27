# BlockBeat

**Rhythm + aim, in first person, inside Minecraft.** Blocks pop up to the beat of the song, a square shrinks onto each one,
and you hit it with your crosshair right on time. Follow sliders along their path, chain combos, and challenge your
friends to **1v1 duels with a live audience**.

![A duel: two players and their notes, seen by a spectator](https://yay99857.github.io/blockbeat/gallery/duel.gif)

## Features

- **Play any song.** Install maps from the in-game catalogue (`/blockbeat browse`), or drop your own MP3/OGG into
  `.minecraft/blockbeat/` and a map is generated on the spot.
- **osu!-style gameplay:** approach squares, combo colours, 300/100/50 judgements, **sliders** with ticks and repeats,
  ranks from D to SS.
- **Duels on servers:** `/bbduel challenge <player> <map>`. Both players are checked for the song first; if one doesn't
  have it, accepting downloads it automatically. Everyone nearby sees both players' notes, a holographic screen in
  their hands, the live score bar — and both duelists are sent back where they were afterwards.
- **Fair timing:** clicks are read straight from the input callback (not the 20 Hz tick), the server syncs every
  client's clock and validates every hit.
- **Make maps:** convert osu! beatmaps (`.osz`) with the site's converter, or export an auto-generated map with
  `/blockbeat export <song>` and tweak it.

## Getting started

1. Install [Fabric Loader](https://fabricmc.net/use/) and [Fabric API](https://modrinth.com/mod/fabric-api) for 1.21.1.
2. Put BlockBeat in your `mods` folder.
3. In game: `/blockbeat browse` → download a map → `/blockbeat play <map>`.
   Left/right click or **Z/X** to hit, hold them on sliders. **R** restarts, **Esc** pauses.

| Command | What it does |
|---|---|
| `/blockbeat play <map> [difficulty]` | play |
| `/blockbeat auto <map>` | watch autoplay |
| `/blockbeat browse` | map catalogue |
| `/blockbeat offset <ms>` | audio calibration |
| `/blockbeat size <blocks>` | note size (solo) |
| `/bbduel challenge <player> <map> [difficulty] [arena]` | duel (server) |

**Solo** only needs the mod on your client. **Duels** need it on the server and on both players.

## Maps

The catalogue lives at **https://yay99857.github.io/blockbeat** — maps are added by pull request.

---

### Em português

Jogo de ritmo + mira em primeira pessoa no Minecraft: blocos aparecem no ritmo da música e você acerta com a mira.
Sliders, combos, ranks e **duelos 1x1 com plateia** em servidores. Use `/blockbeat browse` para baixar mapas e
`/bbduel challenge <jogador> <mapa>` para desafiar alguém.

---

Made by **yay1147** · MIT license · [source code](https://github.com/yay99857/blockbeat-mod) · bundles [JLayer](http://www.javazoom.net/javalayer/javalayer.html) (LGPL 2.1) for MP3 decoding.
