# BlockBeat (mod)

Fabric 1.21.1 · ritmo + mira em primeira pessoa. Blocos de concreto aparecem no ritmo da música,
um quadrado encolhe até cada bloco e você clica com a mira do Minecraft no tempo certo.
Solo, autoplay e **duelos 1x1 com plateia** em servidores.

O contrato entre mod, site e editor está em [`docs/SPEC.md`](docs/SPEC.md) (formato `.bbmap` + API).

## Instalação

- **Só jogar sozinho:** o jar no cliente basta.
- **Duelos:** o jar no **servidor e em todos os clientes**. Mapas (`.bbmap`) ficam em `blockbeat/maps/`
  do servidor e de quem vai duelar (a plateia só precisa do mapa se quiser ouvir a música).

## Comandos do cliente (`/blockbeat`)

| Comando | O que faz |
|---|---|
| `play <mapa\|música> [dificuldade]` | joga um `.bbmap` (por id/nome) ou uma música solta de `blockbeat/` (mapa gerado na hora) |
| `auto <mapa\|música> [dificuldade]` | autoplay |
| `maps` | lista mapas instalados e músicas soltas |
| `browse` | abre o catálogo do site dentro do jogo e baixa mapas |
| `export <música>` | gera um `.bbmap` (easy/normal/hard) de uma música solta, para abrir no editor do site |
| `offset <ms>` | calibra áudio (positivo = notas mais tarde); fica salvo |
| `api <url>` | endereço do site (padrão `https://yay99857.github.io/blockbeat`) |
| `stop` | para |

Controles: clique esquerdo/direito ou **Z/X**; **R** reinicia (solo); **Esc** pausa (solo).

Áudio: MP3 e OGG direto; qualquer outro formato (AAC/M4A, WAV, FLAC…) é convertido com **ffmpeg** se estiver no PATH.

## Duelos (`/bbduel`, comando do servidor)

| Comando | O que faz |
|---|---|
| `challenge <jogador> <mapa> [dificuldade] [arena]` | confere se os dois têm a música e desafia; o outro recebe **[Aceitar] [Recusar]** clicáveis, ou **[Baixar e aceitar]** se ainda não tiver a música (mapas do site) |
| `accept` / `decline` | responde ao desafio |
| `leave` | desiste do duelo |
| `fetch <mapa>` | baixa do site a música de um mapa do servidor (o convite já faz isso sozinho ao aceitar) |
| `maps` | mapas no servidor |
| `arena set <nome>` (op) | salva uma arena onde você está: os duelistas ficam 13 blocos à esquerda/direita, olhando para frente |
| `arena remove <nome>` / `arena list` (op) | gerencia arenas |
| `reload` (op) | recarrega `blockbeat/server.json` e `arenas.json` |

Durante o duelo:
- o servidor sincroniza o relógio com cada cliente (ping com o menor RTT) e marca o início para todos ao mesmo tempo;
- cada duelista julga localmente (precisão de frame) e envia cada nota ao servidor, que confere se o tempo é plausível,
  mantém o placar oficial e repassa tudo para quem está a até 96 blocos;
- **a plateia vê**: os blocos de cada duelista flutuando na frente dele e quebrando a cada acerto, o duelista com os braços
  levantados segurando uma **tela holográfica** (minimapa das próximas notas + combo), um "soco" a cada acerto,
  placar acima da cabeça e a barra de quem está ganhando no topo da tela;
- no fim: vencedor no chat e na tela; com `server.json` configurado, os scores vão para o ranking do site (HMAC).

`blockbeat/server.json` (servidor):

```json
{ "apiUrl": "https://seu-site", "serverName": "nome-cadastrado-no-painel", "serverSecret": "segredo-do-painel" }
```

## Desenvolvimento

Requer Java 21.

```
./gradlew runClient        # Minecraft com o mod
./gradlew runAutotest      # solo: cria um mundo, joga 45 s em autoplay, screenshots em run/screenshots, fecha
./gradlew printClientLaunch && python tools/duel_autotest.py
                           # duelo: 3 clientes (Host abre LAN, Guest e Spectator entram), screenshots em run-duel/<papel>/screenshots
./gradlew build            # jar em build/libs/
```

## Estrutura

- `src/main` (cliente + servidor): `map/BbMap` (formato), `net/Net` (pacotes), `server/DuelManager` (duelos),
  `server/ScoreReporter` (envio assinado de scores), `Scoring` (janelas e pontuação).
- `src/client`: `Game` (partida local), `ClientDuels` (relógio, plateia, painel, placar), `NoteRenderer`,
  `SongPlayer` (OpenAL), `AudioDecoder`, `BeatmapGenerator`, `BrowseScreen`, mixins de entrada/música/pose.
