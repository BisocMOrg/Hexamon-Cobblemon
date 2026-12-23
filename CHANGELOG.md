# Changelog

## 0.2.1

- The mod now connects only to `https://hexamon.app`. Older endpoint and insecure HTTP settings are ignored. Existing API keys and trainer bindings carry over.

## 0.2.0

### Trainer management

- Look at a Cobblemon trainer and run `/hexamon` to choose a model and battle format. The optional client editor uses Hexamon's model artwork and a live preview of the trainer.
- Search saved bindings by name, model, UUID or known class. Manage individual overrides remotely, including when the trainer is outside loaded chunks.
- Confirm a teleport to a loaded trainer with the new `hexamon.command.teleport` permission. The server checks the landing spot before moving you.
- Use `/hexamon help` for clickable commands, paged lists and details on hover. Server consoles still receive plain text.

### Battle behaviour

- Start a local, closed-sheet best-of-three with `/hexamon series start`. Each rematch uses a new completion session. Scores belong to the current connection.
- Auto selection rejects ambiguous or incompatible formats. For generic doubles, select a regulation explicitly. The addon no longer assigns doubles formats to singles.
- Check the four VGC participants per side against local rules for the 15 bundled formats. Invalid rosters use Cobblemon's AI.
- Recover from API outages on the first eligible turn. Opening a session early no longer consumes the only recovery attempt. Stale replies cannot override a more recent failure.
- Retire an out-of-sequence session before replaying the turn. Cleanup, retries and replay share the original deadline.
- Write transcripts in the background. Slow storage can drop diagnostic records without holding up a turn. Check `/hexamon status` for losses.
- Reject unavailable battle mechanics and invalid switches or targets before applying a move.
- The model catalog determines which formats and search options the editor offers. Switching models clears paid search. Unsupported search falls back to standard play.
- An explicit NPC binding prevents natural despawning while it remains active. Class bindings leave the original despawn rules in place.
- A **Not located** row means the server cannot find a live trainer for the saved UUID. The editor keeps the binding available until an administrator removes it.
- If a Hexamon battle is active, `/hexamon reload` asks you to retry after it finishes. Active turns keep their timeout protection.
- Chat, private messages, free-form battle errors and unknown winner names are excluded from the normalized battle transcript.

### Verification

- Run `releaseCheck` for the local format matrix, API recovery tests, completed three-game battles, editor checks and dedicated server checks. Fabric dedicated tests require an accepted Minecraft EULA file.
- Run `:core:liveCheck`, `:core:liveFormatsCheck` or `:core:liveMatrixCheck` separately for hosted decisions. These require a key and use credits.

### Upgrading

Replace the old JAR with the build for your loader. Keep the existing world and server configuration. Players who want the editor should install the matching client build. Remove the trailing `target_elo` argument from older commands. Saved Elo hints are ignored. Existing bindings cannot recreate an NPC that has already disappeared.
