# Publishing a release

Everything here needs **your** account; nothing is uploaded unless you run the commands.

## One-time setup

1. **Unblock GitHub** (Settings → Billing): Actions is blocked on the account and, without it, the site
   `https://yay99857.github.io/blockbeat` does not publish. Then: `gh workflow run pages.yml -R yay99857/blockbeat`.
2. **Modrinth** (https://modrinth.com/dashboard/projects → Create a project):
   name `BlockBeat`, slug `blockbeat`, MIT license, categories *Game Mechanics* / *Minigame*, environment *client + server (optional)*.
   Paste `publish/DESCRIPTION.md` as the description (Gradle also syncs it) and upload the images from `publish/gallery/`.
   Generate a token under Settings → PATs with permission to create versions.
3. **CurseForge** (https://authors.curseforge.com → Create Project, category Minecraft → Mods):
   same description and gallery. The project number goes in `curseforge_id` in `gradle.properties`.
   Token at https://legacy.curseforge.com/account/api-tokens.

## Every release

1. Bump `version` in `gradle.properties` and write the `## <version>` section in `CHANGELOG.md`.
2. `./gradlew build` and test (`python tools/solo_autotest.py <map>`, `python tools/duel_autotest.py --map <map.bbmap>`).
3. In PowerShell:

   ```
   $env:MODRINTH_TOKEN = "..."; $env:CURSEFORGE_TOKEN = "..."
   ./gradlew publishMods
   ```

   `publishMods` uploads the jar to Modrinth (and syncs the description) and to CurseForge. Without `curseforge_id`
   or without the CurseForge token, that part is skipped with a warning. The tokens never go into project files.

## Gallery and trailer

`publish/gallery/` has `duel.gif` (10 s, use it as the cover/first image), `duel.png` and `duel-sliders.png`.
`publish/duel-full.mp4` (not in git) is the whole duel for a video/YouTube upload.

They were recorded by the spectator of the duel autotest with two **simulated** players (`HumanBot`: reaction time,
inertial aim, timing spread, occasional misses) — no real people played. To record again:

```
./gradlew build printClientLaunch
python tools/duel_autotest.py --map <map.bbmap> --human --record   # frames in run-duel/frames (20 fps, 1280x720)
```
