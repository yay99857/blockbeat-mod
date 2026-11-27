# Publishing a release

Everything here needs **your** account; nothing is uploaded unless you run the commands.

## One-time setup

1. **CurseForge** (https://authors.curseforge.com → Create Project, category *Minecraft → Mods*):
   paste `publish/DESCRIPTION.md` as the description and upload the gallery images from `publish/gallery/`.
   Put the numeric project ID in `curseforge_id` in `gradle.properties`, and generate a token at https://legacy.curseforge.com/account/api-tokens.
2. **Modrinth** *(optional / whenever you want)* (https://modrinth.com/dashboard/projects → Create a project):
   name `BlockBeat`, slug `blockbeat`, MIT license, categories *Game Mechanics* / *Minigame*, environment *Client and Server*.
   Paste `publish/DESCRIPTION.md` (Gradle also syncs it on publish) and upload images from `publish/gallery/`.
   Generate a token under Settings → PATs with permission to create versions.
3. *(Optional)* **GitHub Pages site:** `/blockbeat browse` now uses public osu! beatmap mirrors (`catboy.best` / `osu.direct`) directly, so the static site is no longer required for releasing or playing.

## Every release

1. Bump `version` in `gradle.properties` and update the `## <version>` section in `CHANGELOG.md`.
2. `./gradlew build` and test (`python tools/solo_autotest.py <map>`, `python tools/duel_autotest.py --map <map.bbmap>`).
3. In PowerShell:

   ```powershell
   # Publish to CurseForge (or both CurseForge + Modrinth):
   $env:CURSEFORGE_TOKEN = "..."
   .\gradlew.bat publishCurseForge

   # Or both at once once both IDs/tokens are configured:
   $env:MODRINTH_TOKEN = "..."; $env:CURSEFORGE_TOKEN = "..."
   .\gradlew.bat publishMods
   ```

   Tokens never go into project files.

## Gallery

`publish/gallery/` contains:
- `gameplay-whitecat.png` — live osu! beatmap with WhiteCat skin, background dim, ribbon sliders, hit error bar, and K1/K2 overlay (recommended first/cover image).
- `settings.png` — in-game Settings screen with live preview.
- `duel.gif` — 10 s duel seen by a spectator (`HumanBot` simulated players).
- `duel.png` / `duel-sliders.png` — classic block duel shots.
