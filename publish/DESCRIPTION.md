# BlockBeat

**Rhythm + aim, in first person, inside Minecraft.** Notes pop up in 3D space to the beat of the song, an approach frame shrinks onto each one, and you hit them with your crosshair right on time. Follow smooth ribbon sliders, chain combos, customize your skin and background dim, and challenge your friends to **1v1 duels with a live audience**.

![WhiteCat skin with ribbon sliders, hit error bar and K1/K2 overlay](https://raw.githubusercontent.com/yay99857/blockbeat-mod/main/publish/gallery/gameplay-whitecat.png)

## Features

- **Thousands of songs via `/blockbeat browse`:** search osu! beatmaps directly in-game (powered by public mirrors `catboy.best` / `osu.direct`) and click **Download → Play** — `.osz` archives convert automatically with all difficulties and sliders.
- **Play local maps & music too:** drop any `.osz` or `.bbmap` into `.minecraft/blockbeat/maps/`, or drop any MP3/OGG into `.minecraft/blockbeat/` to generate a beatmap on the fly.
- **Customizable visuals & focus mode (`/blockbeat settings`):**
  - **5 built-in skins:** **Clean**, **WhiteCat**, **Neon Block**, **Minecraft+**, and **Classic** — plus custom skin folders (`blockbeat/skins/<name>/`).
  - **Background Dim** (independent sliders for solo & duels), **Hide Hand & Vanilla HUD** during songs, and custom crosshair (style, size, colour).
  - **Rhythm HUD & audio:** Follow Points, Hide 300s toggle, Hit Error Bar + Unstable Rate (UR) on results, K1/K2 key overlay, and low-latency OpenAL hitsounds (`Crisp`, `Soft`, `Drum`, `Minecraft`, `Off`).
- **1v1 duels on servers:** `/bbduel challenge <player> <map>`. Both players are checked for the song first; if one doesn't have an osu! map yet, accepting downloads it automatically before teleporting. Spectators nearby see both players' notes, a holographic screen in their hands, and the live score bar — and both duelists return where they stood afterwards.
- **Frame-accurate timing:** clicks are read straight from the GLFW input callback (not the 20 Hz tick), and the server syncs every client's clock during duels.

![In-game Settings screen with live preview](https://raw.githubusercontent.com/yay99857/blockbeat-mod/main/publish/gallery/settings.png)

![A duel: two players and their notes, seen by a spectator](https://raw.githubusercontent.com/yay99857/blockbeat-mod/main/publish/gallery/duel.gif)

## Getting started

1. Install [Fabric Loader](https://fabricmc.net/use/) and [Fabric API](https://modrinth.com/mod/fabric-api) for **Minecraft 1.21.1**.
2. Put `blockbeat-0.1.0.jar` in your `mods` folder.
3. In game: run `/blockbeat browse` → **Download** any song → click **Play** (or run `/blockbeat play <map>`).
   Left/right click or **Z / X** to hit, hold on sliders. **R** restarts (solo), **Esc** pauses (solo).

| Command | What it does |
|---|---|
| `/blockbeat browse` | search & install osu! beatmaps in-game |
| `/blockbeat play <map> [difficulty]` | play an installed map or local song |
| `/blockbeat auto <map> [difficulty]` | watch autoplay |
| `/blockbeat settings` | open visual, skin, dim, gameplay & audio settings |
| `/blockbeat skin <name\|reload>` | switch skin or reload `blockbeat/skins/` |
| `/blockbeat dim <0-100>` | set background dim percentage |
| `/blockbeat offset <ms>` | audio calibration (`-300..+300 ms`) |
| `/blockbeat size <blocks>` | note size for solo play (`1.0..2.5`) |
| `/blockbeat maps` / `import` | list installed maps or convert dropped `.osz` files |
| `/bbduel challenge <player> <map> [difficulty] [arena]` | 1v1 duel (server) |

**Solo** only needs the mod on your client. **Duels** need it on the server and on players.

---

### Em português

Jogo de ritmo + mira em primeira pessoa dentro do Minecraft (Fabric 1.21.1): baixe mapas direto pelo `/blockbeat browse` (busca integrada em mirrors do osu!), jogue qualquer `.osz` ou MP3/OGG local, personalize **Background Dim**, **5 skins** (incluindo **Clean**, **WhiteCat** e **Neon Block** + pastas custom), barra de erro em ms, hitsounds e **duelos 1x1 com plateia** (`/bbduel challenge`). Use `/blockbeat settings` para configurar tudo com preview ao vivo.

---

Made by **yay1147** · MIT license · [source code](https://github.com/yay99857/blockbeat-mod) · bundles [JLayer](http://www.javazoom.net/javalayer/javalayer.html) (LGPL 2.1) for MP3 decoding.
