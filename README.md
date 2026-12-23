<p align="center">
  <img src="common/src/main/resources/hexamon.png" alt="Hexamon" width="88" height="88">
</p>
<h1 align="center">Hexamon for Cobblemon</h1>
<p align="center">
  Minecraft 1.21.1 · Java 21 · Fabric &amp; NeoForge<br>
  <a href="https://hexamon.app/models">Models</a> ·
  <a href="https://hexamon.app/docs/api">API reference</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

[Hexamon](https://hexamon.app/) selects moves and switches for Cobblemon NPC trainers. Assign a model to one trainer or an entire NPC class. If a decision times out or fails validation, Cobblemon’s AI takes the turn.

**Hexamon requires a server-side [API key](https://hexamon.app/account#api-keys).** Each battle decision uses credits from the server account.

## Installation

Install [Cobblemon](https://www.curseforge.com/minecraft/mc-mods/cobblemon) 1.8.4+ and the dependencies for your loader.

| Loader | Additional dependencies |
| --- | --- |
| Fabric 0.17.2+ | [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api) and [Fabric Language Kotlin](https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin) 1.13.6+kotlin.2.2.20 or later |
| NeoForge 21.1.195+ | [Kotlin for Forge](https://www.curseforge.com/minecraft/mc-mods/kotlin-for-forge) 5.10.0+ for NeoForge |

1. Place the matching Hexamon JAR in the server’s `mods/` directory. For single-player, use your instance’s `mods/` directory.
2. **Set the `HEXAMON_API_KEY` environment variable** in your server's hosting panel or startup environment. For single-player, set it before opening the launcher. Leave `api.api_key` blank so the key stays out of the instance files.
3. Start the server or game and run `/hexamon status` as an operator. Restart the server or launcher after changing its environment variables.
4. Face a doubles trainer within 12 blocks. For Regulation I, run `/hexamon bind hexamon-base gen9vgc2025regi off`. Verify with `/hexamon info`.

Players can join without Hexamon. Install the same JAR on an admin client to enable the graphical editor.

## Trainer editor

Run `/hexamon` to select a model and format. **Auto** requires a single compatible match. For generic Gen 9 doubles, select the regulation explicitly. Changing models turns lookahead off.

![Trainer editor with model, format and search settings](docs/gallery/trainer-editor.png)

- **Individual bindings** override class settings and prevent natural despawning. Removing an override restores the trainer’s original despawn rules and any class binding.
- **[Bindings](docs/gallery/bindings.png)** lets you search by name, model, UUID or class and edit trainers remotely.
- **Teleport** requires a loaded trainer and a safe landing spot. If a trainer appears as **Not located**, load the area and refresh. A replacement NPC needs a new binding.

## Battle formats

Hexamon includes team checks for [15 VGC regulations](tools/showdown-revisions.json). The editor also offers compatible doubles formats for the selected model. The [Hexamon catalog](https://hexamon.app/models#formats) covers more formats than this addon currently supports.

Hexamon supports closed-sheet doubles with one trainer per side. VGC checks apply to the four participating Pokémon on each side. Singles, incompatible teams, open sheets and ambiguous formats use Cobblemon’s AI. A binding does not change the battle’s rules or select four Pokémon from a larger party.

For a best-of-three, face a bound trainer and run `/hexamon series start`. Challenge that trainer for each game. The first side to win twice takes the series. The server tracks the score for your connection and opens a fresh API session for each game.

## Commands

| Command | Action |
| --- | --- |
| `/hexamon` | Open the editor or chat menu |
| `/hexamon help` | Open the clickable chat menu |
| `/hexamon bind [target] [model] [format] [search]` | Assign a model using server defaults for omitted settings |
| `/hexamon unbind [target]` | Remove a binding |
| `/hexamon info [target]` | Show effective settings and their source |
| `/hexamon list [page]` | List saved bindings |
| `/hexamon models [page]` | List models and availability |
| `/hexamon status` | Show sessions, latency, fallbacks and rate limits |
| `/hexamon series <start\|status\|cancel>` | Track a best-of-three against the targeted trainer |
| `/hexamon reload` | Reload configuration and catalog between battles |
| `/hexamon capture <on\|off>` | Toggle local battle transcripts |

For `bind`, `unbind` and `info`, use `entity <selector or UUID>` for one NPC or `class <namespace:id>` for a class. In game, omit the target to use the trainer in your crosshair.

```text
/hexamon bind class cobblemon:standard hexamon-base gen9vgc2025regi off
/hexamon bind almanac-3-glance gen9vgc2025regi full
```

### Permissions

Permission nodes follow `hexamon.command.<subcommand>` and default to operator level 2. Series uses `info`. Reload and capture share `hexamon.command.admin` (level 3).

| Access | Required nodes |
| --- | --- |
| Command menu | Any Hexamon node |
| Trainer editor | `info` and `models` |
| Remote management | `info`, `models` and `list` |
| Save or remove a binding | `bind` or `unbind`, respectively |
| Coordinates and teleportation | `list` and `teleport` |

## Data and diagnostics

The server sends the model, format, normalized battle events and NPC decision requests to [Hexamon](https://hexamon.app/). It excludes the opponent’s private updates and replaces supported identifiers with per-battle aliases.

The server connects only to `https://hexamon.app`. At startup and on reload it fetches the model and format lists, even without a key. If a key is configured, the server includes it with API requests. `HEXAMON_API_KEY` takes precedence over the key in the configuration file. Never distribute API keys with a modpack.

Transcript capture is off by default. When enabled, it writes to `logs/hexamon_cobblemon/captures/` in the background. Treat these files as sensitive. If storage falls behind, `/hexamon status` reports dropped or failed records.

## Development

See [Commands and state ownership](docs/commands.md) for adding a handler and [Battle sessions](docs/battle-sessions.md) for recovery, deadlines and capture.

Run `.\gradlew.bat releaseCheck` on Windows or `bash gradlew releaseCheck` on Linux and macOS. See the [test guide](e2e/README.md) for dedicated server setup and optional live inference checks. Use `stageRelease` to package both JARs without launching Minecraft.

## License

The mod's original code is licensed under [MIT No Attribution (MIT-0)](LICENSE).

The bundled [fonts](common/src/main/resources/assets/hexamon_cobblemon/font/) and [battle rules](core/src/main/resources/hexamon/NOTICE.txt) retain their original licenses.
