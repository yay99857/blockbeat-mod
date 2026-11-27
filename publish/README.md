# Publicar uma versão

Tudo aqui precisa da **sua** conta; nada é enviado sem você rodar os comandos.

## Uma vez só

1. **Desbloquear o GitHub** (Settings → Billing): o Actions está bloqueado na conta e, sem ele, o site
   `https://yay99857.github.io/blockbeat` não publica. Depois: `gh workflow run pages.yml -R yay99857/blockbeat`.
2. **Modrinth** (https://modrinth.com/dashboard/projects → Create a project):
   nome `BlockBeat`, slug `blockbeat`, licença MIT, categorias *Game Mechanics* / *Minigame*, ambiente *client + server (optional)*.
   Cole `publish/DESCRIPTION.md` como descrição (o Gradle também sincroniza) e envie as imagens de `publish/gallery/`.
   Gere um token em Settings → PATs com permissão de criar versões.
3. **CurseForge** (https://authors.curseforge.com → Create Project, categoria Minecraft → Mods):
   mesma descrição e galeria. O número do projeto vai em `curseforge_id` no `gradle.properties`.
   Token em https://legacy.curseforge.com/account/api-tokens.

## A cada versão

1. Suba `version` no `gradle.properties` e escreva a seção `## <versão>` no `CHANGELOG.md`.
2. `./gradlew build` e teste (`python tools/solo_autotest.py <mapa>`, `python tools/duel_autotest.py --map <mapa.bbmap>`).
3. No PowerShell:

   ```
   $env:MODRINTH_TOKEN = "..."; $env:CURSEFORGE_TOKEN = "..."
   ./gradlew publishMods
   ```

   `publishMods` envia o jar ao Modrinth (e sincroniza a descrição) e ao CurseForge. Sem `curseforge_id`
   ou sem o token do CurseForge, essa parte é pulada com aviso. Os tokens nunca vão para arquivos do projeto.

## Antes do primeiro lançamento (recomendado)

- **Capturas de verdade:** as imagens em `publish/gallery/` vêm dos autotestes e mostram "AUTOPLAY". Uma partida real
  e um GIF de 10–15 s de um duelo vendem muito mais.
- **Inglês no jogo:** as mensagens do mod estão só em português; o público do Modrinth/CurseForge é majoritariamente
  em inglês. Vale mover os textos para arquivos de idioma (`en_us` + `pt_br`).
