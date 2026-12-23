# Commands and state ownership

A CQRS request declares what Hexamon can do, who may do it, and how players can reach it. Commands change state. Queries read it. [RequestDispatcher](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/RequestDispatcher.kt) checks access on every invocation, including calls from other handlers.

**Brigadier** is Minecraft’s parser. [BrigadierAdapter](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/BrigadierAdapter.kt) builds its syntax tree from the request registrations. A typed route reads the arguments and displays the result. The trainer editor sends the same requests directly after validating its session.

## Where a command comes from

[StatusQuery](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/queries/StatusQuery.kt) defines the status command and the link in the help menu.

```kotlin
@RequiresPermission(HexamonPermission.STATUS)
@SlashCommand(
    "status",
    StatusRoute::class,
    label = "Status",
    group = MenuGroup.BROWSE,
    order = 30,
    runOnClick = true
)
internal data object StatusQuery : Query<HexamonStatusSummary>
```

At startup [CommandModule](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/CommandModule.kt) scans the mod’s command package. It resolves handler and route types through interfaces and abstract classes. [CommandCatalog](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/CommandCatalog.kt) validates the paths and determines menu order. Minecraft command reloads reuse this catalog.

`/hexamon` opens the editor for supported players and otherwise shows the chat menu. `/hexamon help` always shows the menu. [HelpQuery](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/queries/HelpQuery.kt) filters entries by the current sender’s permissions and player status. [ChatMenu](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/chat/ChatMenu.kt) renders them by group, order and path.

Chat navigation is stateless. **Next** runs `/hexamon models 2`. **Bind** fills the input with the targeted trainer’s UUID for review. Model links explicitly set search to `off`. Only a complete query marked `runOnClick = true` may execute on click.

## Follow a binding change

```mermaid
flowchart TD
    chat["Chat or console"] --> parser["Brigadier parses /hexamon bind"]
    parser --> bind["BindRoute resolves the target and settings"]
    editor["TrainerScreen submits Save"] --> session["TrainerUi checks the token and the current binding"]
    bind --> request["BindCommand"]
    session --> request
    request --> dispatcher["RequestDispatcher checks BIND"]
    dispatcher --> handler["BindCommandHandler validates the selection"]
    handler --> manager["BindingManager stamps and writes the binding"]
    manager --> storage["BindingSavedData marks world data dirty"]
```

[BindRoute](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/routes/BindRoute.kt) and [TrainerUi](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/editor/TrainerUi.kt) both submit a `BindCommand` through `RequestContext.send`. [BindCommandHandler](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/commands/BindCommand.kt) verifies the class and model settings. [BindingManager](../common/src/main/kotlin/app/hexamon/cobblemon/common/binding/BindingManager.kt) records who made the change and writes it once. Removing an override goes through the same manager, which determines whether a class default takes effect. Readers use the [BindingService](../common/src/main/kotlin/app/hexamon/cobblemon/common/binding/BindingService.kt) interface.

## Who owns the state?

| State | Owner | What changes it |
| --- | --- | --- |
| Selected panel, unsaved settings, confirmation and pending action | [TrainerScreen](../common/src/main/kotlin/app/hexamon/cobblemon/common/client/TrainerScreen.kt) | Navigation and choices update the local draft. Save submits the draft. Manage opens the trainer after a successful response. A successful teleport closes the screen. |
| Server editor session | [TrainerUi](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/editor/TrainerUi.kt) | Issuing a view replaces the player’s session. A matching reply consumes its token before dispatch. The server rejects a stale edit and sends a fresh view. |
| Saved NPC overrides and class defaults | [BindingManager](../common/src/main/kotlin/app/hexamon/cobblemon/common/binding/BindingManager.kt) | Bind and unbind handlers submit validated changes. Storage persists them in the current world. |
| Series opponent, settings and score | [TrainerSeries](../common/src/main/kotlin/app/hexamon/cobblemon/common/battle/TrainerSeries.kt) | Start and cancel come from commands. The battle coordinator reports starts and results. Status reads the score. |
| Active configuration and capture flag | [HexamonCobblemon](../common/src/main/kotlin/app/hexamon/cobblemon/common/HexamonCobblemon.kt) | Server initialization, an idle reload or a capture command updates the runtime. |

## Add a command

1. Put a `Command<R>` in `cqrs/commands` or a `Query<R>` in `cqrs/queries`. Declare `@RequiresPermission` on the request. Use `playersOnly = true` for requests that need a player. The help query uses `@RequiresAnyPermission` for access through any Hexamon grant.
2. Implement `CommandHandler<T, R>` or `QueryHandler<T, R>` as a stateless Kotlin object or class with a public zero-argument constructor. Mark the handler and its public methods with `@EntryPoint`. Delegate writes to the state owner.
3. To publish a command, add [@SlashCommand](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/SlashCommand.kt) to the request. The path contains only literal words. A label adds a menu link. Omit the label for direct access only, or omit the annotation entirely for requests such as [TeleportCommand](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/commands/TeleportCommand.kt) that have no chat path.
4. Use [SimpleRoute](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/routes/BrigadierRoute.kt) for commands without arguments, [PagedRoute](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/routes/PagedRoute.kt) for lists, or [TargetRoute](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/brigadier/routes/TargetRoute.kt) for trainers. Mark each concrete route and public method with `@EntryPoint`. Optional tab completion providers implement `CommandSuggestions` and use the same marker.
5. Add a test for the result and access rules. [CommandModuleTest](../common/src/test/kotlin/app/hexamon/cobblemon/common/command/CommandModuleTest.kt) adds two requests under a shared prefix and verifies independent visibility and execution.

Paths such as `series start` and `series status` can have independent permissions. A shared prefix is visible when any child is available. [SetCaptureCommand](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/commands/SetCaptureCommand.kt) shows how two paths supply different values for the same command.

## Failures and recovery

Use `context.reject(message)` for expected refusals with player-safe text. [RequestErrors](../common/src/main/kotlin/app/hexamon/cobblemon/common/command/cqrs/RequestErrors.kt) handles failures at the command, completion and editor boundaries. Unexpected exceptions produce a reference and sanitized diagnostics. Native Brigadier syntax errors, cancellation, interruption and fatal errors propagate. A failed response never repeats a write.

An editor reply identifies the token it consumed. The client ignores late replies to a closed or superseded screen. When the server cannot send a fresh view it can send a compact close notice. A missing reply times out after 15 seconds.

## Verification

Run `./gradlew :common:test` for discovery, registration, permissions, errors and write ownership. [StateOwnershipTest](../common/src/test/kotlin/app/hexamon/cobblemon/common/command/StateOwnershipTest.kt) inspects compiled calls for direct handler use and competing writers. Startup rejects missing annotations, duplicate paths, missing or duplicate handlers, mismatched routes and writes marked to run on click.

Run the [release checks](../e2e/README.md) on both loaders for changes to player-facing behavior.
