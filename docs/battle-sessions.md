# Battle sessions

A Cobblemon battle can outlive a remote Hexamon session. Each NPC seat has one controller and at most one active turn. Commands and editor actions configure the trainer through [CQRS](commands.md). Battle callbacks use the controller directly.

## Ownership

| Owner | Responsibility |
| --- | --- |
| [HexamonBattleCoordinator](../common/src/main/kotlin/app/hexamon/cobblemon/common/battle/HexamonBattleCoordinator.kt) | Resolve the binding and format, keep controllers by battle and seat, and apply results on the Minecraft thread. |
| [BattleSessionController](../core/src/main/kotlin/app/hexamon/cobblemon/core/session/BattleSessionController.kt) | Advance turn generations, enforce the deadline and decide whether a retry or replay may run. |
| [RemoteBattleSession](../core/src/main/kotlin/app/hexamon/cobblemon/core/session/RemoteBattleSession.kt) | Own the session ID, sequence, pending open and deletion. Close late opens without adopting them. |
| [BattleHistory](../core/src/main/kotlin/app/hexamon/cobblemon/core/session/BattleHistory.kt) | Keep normalized events visible to the NPC and supply the latest request for replay. |
| [BattleRuntime](../common/src/main/kotlin/app/hexamon/cobblemon/common/runtime/BattleRuntime.kt) | Own HTTP and timer resources for one configuration. |
| [TranscriptCaptureQueue](../core/src/main/kotlin/app/hexamon/cobblemon/core/capture/TranscriptCaptureQueue.kt) | Serialize background writes for one server, including across configuration reloads. |

## Recovery

The deadline starts before normalization. HTTP calls, retry delays, cleanup and replay all consume the same monotonic time budget. A delayed watchdog cannot make a late answer valid. The controller checks the session and sequence on every completion. Before applying a decision the coordinator checks the generation, the current Cobblemon request and whether the battle is still active.

The [HTTP client](../core/src/main/kotlin/app/hexamon/cobblemon/core/client/JdkHexamonApiClient.kt) applies a separate request timeout through the last response byte. A stalled response body therefore cannot leave an open or delete operation pending indefinitely after the turn ends.

| Response | Action |
| --- | --- |
| Retryable transport failure or temporary service error | Retry the identical batch with the original sequence and idempotency key if the retry limit and time budget permit. |
| HTTP 404 with `session_not_found` | Discard the missing ID. Open a replacement directly if time permits. |
| HTTP 409 with `sequence_mismatch` | The old session can still occupy an account slot. Retire its ID, wait asynchronously for the delete attempt, then check the turn, breaker permit and time budget again. |
| Unrelated status or conflicting error code | Use the ordinary failure policy. No immediate session replacement. |

There is at most one replay per turn. A replacement begins at sequence 1 with normalized history and only the newest request. A failed delete is logged without the session ID or response body. The controller can still attempt one replacement within budget. If the service refuses it or the deadline expires, the trainer uses local AI. A late callback cannot resurrect the old turn.

## Capture and shutdown

Each accepted capture snapshots the timestamp, seat-visible lines and returned choice before the next turn can start. One worker performs JSON encoding, file writes and rotation. Up to 64 frames can wait behind the active write. A full queue drops the incoming record. The command `/hexamon status` reports dropped frames and write failures for this server.

Reload is available after battles and their cleanup finish. On server stop, outstanding remote cleanup and queued captures share a two-second drain budget. Once it expires, queued records can be discarded and the worker is interrupted. An operating system write that ignores interruption may finish later.

## Regression tests

- [Turn lifecycle](../core/src/test/kotlin/app/hexamon/cobblemon/core/session/BattleLifecycleTest.kt) controls time and callback order, including blocked storage, cancelled turns and late replies.
- [Loopback API](../core/src/test/kotlin/app/hexamon/cobblemon/core/e2e/BattleApiIntegrationTest.kt) verifies the actual HTTP order, session IDs, replay payloads, deadlines and counters.
- [Capture queue](../core/src/test/kotlin/app/hexamon/cobblemon/core/capture/TranscriptCaptureQueueTest.kt) checks overload, ordering, failures, shutdown and file rotation.
- [Release checks](../e2e/README.md) exercise three games on each loader, including transcript contents and privacy.
