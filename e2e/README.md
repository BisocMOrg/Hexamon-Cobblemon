# Release verification

Run from the repository root with a Java 21 JDK. The client tests need a graphical session, OpenGL and room for a 6 GB game heap alongside Gradle. The first run downloads dependencies and Minecraft assets.

```powershell
.\gradlew.bat releaseCheck
```

On Linux and macOS, use `bash gradlew` in place of `.\gradlew.bat`. The local suite uses a loopback HTTP service and disposable worlds. It never needs a live key or spends Hexamon credits. Use `--continue` to collect failures across both loaders. Once dependencies are cached, the local suite also works with `--offline`.

Gradle starts a separate HTTP service for each game and passes its port to the test mod. A required [Mixin](src/shared/java/app/hexamon/cobblemon/e2e/mixin/FixtureOriginMixin.java) in that mod directs requests to `127.0.0.1` before the first catalog fetch. The client tests use a dummy key. Both clients and dedicated servers check the address and credentials at startup and after reload. The release JARs contain no fixture or endpoint override.

## Dedicated servers

NeoForge's dedicated development server runs as part of `releaseCheck`. Fabric requires an accepted [Minecraft EULA](https://aka.ms/MinecraftEULA). If you have accepted it, place your accepted `eula.txt` in this directory or supply `-PdedicatedEulaFile=/absolute/path/to/eula.txt`. The local file is ignored by Git. The test copies the supplied file into a new server directory.

Without that file, `releaseCheck` reports that it skipped the Fabric dedicated run. Use `dedicatedCheck` to require both dedicated runs. They bind to loopback only, use an empty API key and have no connected players.

| Task | Scope |
| --- | --- |
| `releaseCheck` | Both game clients, dedicated checks as configured, JVM tests, formatting, static analysis and release packaging |
| `fabricE2e` / `neoForgeE2e` | One loader’s client and integrated server |
| `fabricDedicated` / `neoForgeDedicated` | One isolated dedicated server, console commands and shutdown |
| `dedicatedCheck` | Both dedicated servers |
| `:core:test :common:test` | JVM and local HTTP tests without launching Minecraft |
| `stageRelease` | Build and check both installable JARs and publishing materials |

Use the full task names. Game checks always start new processes. Do not run a second Gradle build in the same checkout while Minecraft is running.

## Optional hosted checks

Set `HEXAMON_API_KEY` in the environment. The live tasks always contact **https://hexamon.app** and use only synthetic battle data. They do not read game profiles or the mod's JSON configuration. Missing credentials fail the requested task. Authorization failures, unsupported catalog entries, invalid responses and incomplete session cleanup also fail the run.

The hosted checks require the mod to recognise every format advertised by Base. The public catalog has expanded beyond this release's coverage, so the hosted checks currently stop at that validation step before spending credits. The figures below apply to the 15-format test catalog.

| Task | Decisions | Credits for the fixture catalog |
| --- | --- | ---: |
| `:core:liveCheck` | One Standard decision with Base in Gen 9 Regulation I | 1 |
| `:core:liveFormatsCheck` | One Standard decision for each format advertised by Base | 15 |
| `:core:liveMatrixCheck` | One decision for every available model, format and search combination | 225 |

For a single release gate, run the following command with the accepted EULA file and key configured. It requires both dedicated servers and starts the paid matrix only after every local check passes. Missing credentials fail before Minecraft launches.

```powershell
.\gradlew.bat --no-daemon fullReleaseCheck
```

The live checks open fresh sessions, verify the echoed settings, submit a synthetic doubles turn, validate the returned moves or switches and credit usage, and close each session. They stop if estimated cost exceeds 250 credits or a session reports an unexpected price. They test service interoperability, not decision quality. Offline models are excluded from paid calls and checked for rejection in the local suite.

## Coverage

| Area | Assertions |
| --- | --- |
| Format selection | All 360 combinations in the fixed [catalog](catalog.json), including invalid choices. Checks generation, party sizes on both sides, singles, conflicting rules, ambiguous regulations, open sheets and unsupported series IDs. |
| VGC teams | Local profiles for all 15 regulations check four participants, species and item clauses, levels, restricted counts, abilities, available moves and banned combinations. |
| Game sessions | Each loader plays three four-on-four Gen 9 doubles games. The player loses, wins and loses. Verify final winners, four knockouts per game, forced switches, correct score, three separate sessions, seven decisions and cleanup. Unit tests also cover sweeps, abandoned games and duplicate results. |
| Actions | Verify both opposing targets, an allied target, invalid targets, unavailable moves, duplicate switches and local AI recovery. Probe Mega Evolution, Ultra Burst, Z-Moves, Dynamax and Terastallization with controlled movesets on real battle actors. |
| HTTP and recovery | Auth, compression, rate limits, chunking, idempotent retries, replay on 404/409, quota exhaustion, missing credentials, deadlines, circuit reopening, competing recovery probes, cancellation and late responses. |
| Session replacement | Distinguish explicit session errors from unrelated 404/409 responses. Check delete-before-open ordering with one available slot, failed or delayed cleanup, stalled response bodies, a second conflict, mismatched replies and the original turn deadline. |
| Transcript delivery | Block the sink during a decision, check FIFO writes and snapshot isolation, fill and drain the queue, interrupt shutdown and verify that one write failure leaves later frames intact. Both clients wait for queued captures before checking all three games. |
| Privacy and diagnostics | Private updates, split visibility, metadata filtering, per-battle aliases, captures, command permissions and reload protection. |
| Command dispatch | Discovery from directories and JARs, inherited handlers, invalid annotations, duplicate paths, independent permissions under shared prefixes, generated chat links and nested calls. Compiled call checks enforce one writer per operation. Both loaders parse generated links and exercise bind-only tab completion. |
| Error handling | Expected refusals, sanitized diagnostics, cancellation, late replies, stale class restoration, failed completions and catalog refresh races. A presentation failure must never repeat a write. |
| Trainer management | Class inheritance, overrides, persistence, search, paging, stale saves, remote edits, loaded and absent trainers, blocked destinations, cross-dimension travel, chat fallback, links and save-file readback. |
| Distribution | Verify both loader JARs, version, licenses, rule data and icon. NeoForge also checks the rendered emblem. The dedicated tests exercise server-only startup, console commands, configuration reload and clean shutdown. |

The rule snapshot checks battle participants. It does not certify Pokémon origin, event provenance or every breeding combination. The local series uses three independent closed-sheet games. It does not implement the website’s ladder, open team sheets or team locking. The tests simulate missing editor support and permissions inside the integrated game. They do not join a public server or simulate multiple authenticated users.

## Reports

A passing run must exit with status zero and print **BUILD SUCCESSFUL**. The game checks require a new success stamp, the expected session lifecycle and all scripted steps. Closing a client early fails the run.

- `build/reports/e2e/<loader>/` contains `steps.txt`, screenshots, the game log and the HTTP request log. A failed game step attempts to capture `screenshots/failure.png`.
- `build/reports/e2e/<loader>-dedicated/` contains the console transcript, logs and shutdown result.
- `core/build/reports/tests/test/index.html` and `common/build/reports/tests/test/index.html` contain the JUnit reports.
- `build/distributions/` contains both installable JARs, the license, changelog, icon and screenshots. Keep test worlds and logs private.

Use `-PkeepTestWorlds` to retain a successful run’s temporary world. Failed runs retain the game directory for inspection.

## CI and catalog updates

Pushes and pull requests run the JVM suites and packaging checks. **Actions → CI → Run workflow** runs the game tests on a virtual display. Configure the repository variable `MINECRAFT_EULA_ACCEPTED=true` only if you have accepted the EULA. To opt into a hosted test, select its task and configure the `HEXAMON_API_KEY` repository secret. Live checks are off by default.

## Updating the roster checks

The mod bundles its VGC rules. Playing, building and running the local tests require no Node installation or simulator checkout.

To verify the bundled rules, use Node.js 24, npm and `tar` from the repository root.

```sh
npm ci --prefix tools --ignore-scripts
npm run check --prefix tools
```

The [exporter](../tools/export-vgc.mjs) reads the public [Pokémon Showdown](https://github.com/smogon/pokemon-showdown) revisions listed in [showdown-revisions.json](../tools/showdown-revisions.json). Older regulations use the revision that still includes them. The tool checks each download's SHA-256 before extracting it under `build/showdown/`, then compares the generated profiles and license notices with the files in `core/src/main/resources/hexamon/`.

When changing the VGC catalog, update the fixture and revision list together. Run `npm run generate --prefix tools` to replace the bundled files, inspect the changes and run `releaseCheck`.
