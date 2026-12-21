# Mod Author Guide

A Storm mod is a regular `.jar` that ships at least one class implementing
`io.pzstorm.storm.mod.ZomboidMod`. Storm scans every jar in a mod's
version-specific directory (e.g. `42/`), instantiates the entry point, and gives
it three hooks for registering surfaces:

Where mods load from: `~/Zomboid/mods` and the launcher's mod directory
(`-Dstorm.launcher.mods`) are always cataloged. Workshop folders (Steam workshop content under `steamapps/`
and `~/Zomboid/Workshop`) are gated. On a server JVM a workshop mod's java jars
only load when its mod id appears on the `Mods=` line of
`<cachedir>/Server/<servername>.ini` — the same list PZ itself loads.
`-Dstorm.workshop.mods=<id;id;…>` overrides the enabled set on any JVM. The
launcher passes it on a join. A client without it loads no workshop-folder mods.
`-Dstorm.workshop.mods.client=<id;id;…>` adds client-only mods to that set on a
client, whatever the server lists. Servers ignore it. The launcher passes it for
the mods a player lists under *Client mods* (see [launcher.md](launcher.md#client-mods)).
See `io.pzstorm.storm.core.StormWorkshopModGate`.
The Steam workshop content dir comes from `-Dstorm.workshop.dir` when set
(the launcher passes it), else from the first `steamapps` entry above the
JVM's working dir; the startup log prints the resolved dir and how many mod
folders each source contributed, then `Cataloged N mod jar(s)`.
A `stormSource` line in `mod.info` lets the launcher load newer builds of a
Workshop mod from the CDN. See
[Mod updates: the CDN channel](launcher.md#mod-updates-the-cdn-channel).

```java
public final class MyMod implements ZomboidMod {

    @Override
    public void registerEventHandlers() {
        StormEventDispatcher.registerEventHandler(MyHandlers.class);   // static handlers
        StormEventDispatcher.registerEventHandler(new MyOtherHandler()); // instance handlers
    }

    @Override
    public List<Class<?>> getCommandClasses() {
        return List.of(MyServerCommand.class); // CommandBase subclasses
    }

    @Override
    public List<StormClassTransformer> getClassTransformers() {
        // Server-only bytecode patches. Gate on StormEnv.isStormServer() —
        // GameServer.server is false at collectTransformers() time and will
        // silently drop every transformer. Client-side patches are not allowed.
        if (!StormEnv.isStormServer()) {
            return List.of();
        }
        return List.of(new MyServerPatch());
    }
}
```

Logging conventions: `io.pzstorm.storm.logging.StormLogger.LOGGER` is the
preconfigured SLF4J logger every Storm component uses; mods are expected to
either grab it directly or attach their own `LoggerFactory.getLogger(...)`. Log
output is routed to `~/Zomboid/Logs/storm/main.log` and `storm/debug.log` per
the `-DLOG_LEVEL` flag. `storm/debug.log` also carries every line vanilla
`DebugLog` writes, under the `Zomboid` logger, so one file shows Storm and game
output in order. `ZomboidLogger.addListener` observes the same lines from Java.

## Annotation surfaces

Every handler class registered with `StormEventDispatcher` is scanned for the
following annotations. There is no per-method registration call — drop the
annotation on a method, register the class, and Storm wires it up.

| Annotation | Method signature | Fires when |
|------------|------------------|-------------|
| `@SubscribeEvent` | `(SomeZomboidEvent)` — exactly one `ZomboidEvent` parameter | The matching event is dispatched. Used for both Java-side events (`OnPacketReceivedEvent`, `OnLuaManagerInitEvent`, `OnBanUserEvent`, `OnItemTransferCompletedEvent`, `OnMainScreenRenderEvent`, `OnServerChatMessageEvent`, `OnPreSaveEvent`, …) and the ~190 Lua event bridges (`OnGameStartEvent`, `OnFillInventoryObjectContextMenuEvent`, etc.). |
| `@OnPacketReceived("PacketSimpleName")` | `(OnPacketReceivedEvent)` | A patched server packet's `processServer` runs. Filters by simple class name so handlers only fire for the packet they care about. Read protected fields via `event.getField("name")` (cached). |
| `@OnClientCommand` + a `ClientCommandEvent` subclass annotated `@ClientCommand(module="X", command="Y")` | `(MyTypedClientCommandEvent)` — single typed event parameter | The server receives `sendClientCommand("X", "Y", args)`. The event subclass extends `StormKahluaTable`, so handlers read args directly off `event.rawget("key")` instead of `KahluaTable` plumbing. |
| `@HttpEndpoint(path = "...", method = "GET" \| "POST")` | `(HttpRequestEvent)` or `(HttpRequestEvent, BodyT)` returning `void` | Storm's HTTP server receives the request. Paths are exact-match. With a body parameter, the dispatcher Jackson-decodes the body before invoking the handler and rejects malformed bodies with `400`. Requires `-Dstorm.http.port=<port>`. |

Handlers may be static (register the class) or instance (register an
instance) — Storm rejects a mix on the same handler.

Player lifecycle on the server: `OnPlayerEnterWorldEvent` (`getPlayer()`,
`getConnection()`, `getUsername()`) fires after `GameServer.receivePlayerConnect`
registers a character, and `OnPlayerLeaveWorldEvent` (same getters plus
`isConnectionClosed()`) fires at the top of `GameServer.disconnectPlayer` while the
player is still in `IDToPlayerMap`. Both live in `io.pzstorm.storm.event.zomboid`
and run on the main thread. A respawn goes through both seams on the same
connection (old character leaves, new one enters), so a handler that tracks who
is online should treat `isConnectionClosed() == false` as a character swap rather
than a leave.

Animal deaths on the server: `OnAnimalDeathEvent` (`io.pzstorm.storm.event.lua`)
fires once per animal and carries the cause.

| Field | Meaning |
|-------|---------|
| `animal` | The `IsoAnimal` that died. |
| `cause` | `AnimalDeathCause` (`io.pzstorm.storm.animal`), never null. |
| `killer` | `IsoGameCharacter` for `PLAYER`, `ZOMBIE`, `ANIMAL` and `VEHICLE` (the driver); null otherwise or when unknown. |
| `fatalDrop` | `AnimalFatalDrop` with the site, call path, health before and after, and hunger, thirst and geriatric state at the drop; null when none was recorded. |
| `duringMetaCatchUp()` | True when the animal died while the server caught up on hours its chunk spent unloaded, so nobody saw it die. |

Storm records the call that first takes an animal's health from above zero to
zero or below (`IsoAnimal.setHealth`, or `IsoGameCharacter.applyDamage` for
fire), and that call's site decides the cause. `attackedBy` only names the
killer when the site is a hit, so an attacker from an earlier fight never
claims a later starvation. The causes are:

| Cause | Fatal site |
|-------|-----------|
| `PLAYER`, `ZOMBIE`, `ANIMAL` | Weapon hit (`IsoAnimal.hitConsequences`), `IsoGameCharacter.Kill`, animal fight (`IsoAnimal.HitByAnimal`), or a Lua kill that names the killer (`ISKillAnimal`, `ISKillAnimalInInventory`) |
| `VEHICLE` | `VehicleDamage.process` (MP), `IsoAnimal.Hit` (SP) |
| `VEHICLE_CRASH` | `IsoAnimal.carCrash` (trailer crash) |
| `FIRE` | `IsoGameCharacter.ReduceHealthWhenBurning` |
| `META_PREDATOR` | Anything under `IsoAnimal.checkKilledByMetaPredator`, inside or outside a hutch |
| `NOT_MILKED` | `AnimalData.updateMilk` |
| `STARVATION`, `THIRST`, `OLD_AGE` | `AnimalData.updateHealth`, split by hunger and thirst at the drop and the size of the step; `AnimalData.checkOld` is `OLD_AGE` |
| `DIRTY_COOP` | `IsoHutch.updateAnimalHealthInside` |
| `WILD_WOUNDED` | `BaseAnimalBehavior` drop-dead timer |
| `DIED_AT_BIRTH` | `IsoAnimal.addBaby` (`dieatbirth` disorder) |
| `LUA_SCRIPT` | A Lua call with no named killer (admin kill, mods) |
| `SPAWNED_DEAD` | `zombie.randomizedWorld.*` (ranches, road kill, hunter camps) |
| `LOADED_DEAD` | `IsoAnimal.load` |
| `CORPSE_REMATERIALIZED` | `IsoAnimal.copyFrom`, `InventoryItem.createDefaultDeadBody`, `BaseVehicle` trailer loads |
| `UNKNOWN` | No recorded drop, or a site Storm doesn't know |

`AnimalDeathCauses.of(animal)` returns the same verdict outside the event.
Client JVMs never fire `OnAnimalDeathEvent`.

Animal id moves on the server: `OnAnimalReidEvent` (`getAnimal()`, `getOldId()`,
`getNewId()`, `getReason()`, `getClaimant()`) fires on the main thread each time
Storm moves a registered animal to a fresh onlineID to settle an id conflict.
`getClaimant()` is the animal that keeps the old id. The reasons are the
constants `ADOPT_EVICT`, `COLLISION_EVICT` and `MAP_COLLISION` on the event class.
Clients drop the old id and request the animal again under the new one, so a
handler that keys state by onlineID should move it on this event. The event
fires only while the `Storm.AnimalHeldFixes` sandbox option is on, and that
option is off by default.

## Typed packet events

In addition to the raw `OnPacketReceivedEvent`, nearly every patched packet has
a typed subclass under `io.pzstorm.storm.event.packet.*` (e.g.
`ItemTransactionPacketEvent`, `EquipPacketEvent`, `NetTimedActionPacketEvent`,
`HitCharacterEvent`, `PlaySoundPacketEvent`, ~140 in total). Typed events
resolve by the packet's *runtime* class simple name, so the movement-rate base
packets (`PlayerPacket`, `AnimalUpdatePacket`, `VehiclePhysicsPacket`) have no
typed event — their wire types are the Reliable/Unreliable subclasses; use
`@OnPacketReceived("PlayerPacketReliable")` etc. to observe those. A client's
cheat toggles (god mode, noclip, invisible and the rest) arrive as
`CheatsPacketEvent`. Admin item deletes arrive as `DebugRemoveItemPacketEvent`,
a subclass of `RemoveInventoryItemFromContainerPacketEvent`; events dispatch by
exact class, so subscribe to both to see every server-side removal.
`ExtraInfoPacket` has gone only from server to client since
42.23.0, so it has no event. Subscribe with
`@SubscribeEvent` on the typed class to get a strongly-typed `getPacket()`,
field-cache helpers, and a `capturePreState()` hook for snapshotting state
before the packet's `processServer` mutates it. Typed events add no other
accessors, except a few safehouse events that expose the state they snapshot
in `capturePreState()` (e.g. `SafehouseChangeOwnerPacketEvent.getPreviousOwner()`).
Read everything else from the packet:

```java
@SubscribeEvent
public static void onTransfer(ItemTransactionPacketEvent event) {
    ItemTransactionPacket pkt = event.getPacket(); // typed, no reflection
    // Most packet fields are still protected; reach for them via
    //   event.getField("fieldName")  — cached after first read.
    Object state = event.getField("state");
}
```

## Lua API

Storm exposes a small `Storm` table plus a handful of utility libraries to
the dedicated server's Lua environment, and ships the same Lua files inside
its jar so connected players' game clients pick them up through the vanilla
mod-distribution flow. Symbols are safe to call from any Lua script after
`OnZomboidGlobalsLoad`.

| Symbol | Purpose |
|--------|---------|
| `Storm.isEnabled()` | `true` when Storm-shipped Lua loaded — handy as a feature-detect guard for vanilla-compatible mods. |
| `Storm.getVersion()` | Storm version string (matches `GET /storm/version`). |
| `Storm.debug(...)` | Forwards its arguments to Storm's debug logger. |
| `PersistedTable:save(file, tbl)` / `PersistedTable:read(file)` | Persist a flat `key=value` Lua table to a text file in Storm's mod storage (`Zomboid/mod_storage/<Storm mod id>/`) and read it back. Skips function / table values. Useful for per-player UI preference toggles read by Storm-shipped client Lua. |
| `StormBase64.encode(bytes [, start, end])` / `StormBase64.decode(str)` | Pure-Lua base64 codec; mods can use it for binary `sendClientCommand` payloads since vanilla Lua can't carry raw bytes through the network table. |

## Lua and translations in a mod jar

Storm runs Lua files packed in a mod jar on `OnZomboidGlobalsLoad`, after the game's Lua loads.

| Path in the jar | Runs on |
|-----------------|---------|
| `lua/player/**.lua` | Every game client, including the main menu and single player. The dedicated server skips it. |
| `lua/**.lua` elsewhere | Every JVM that loaded the jar, clients and the dedicated server. |

A jar's strings go in `translate/<LANG>/<name>.json`, for example `translate/EN/UI.json`. `<name>`
must be a file the game itself reads. Storm adds the strings each time the game loads its
translations, and the game's language fallbacks apply.

- A string the game or another mod already defines wins.
- `%1` becomes `%1$s`, as in the game's own files.
- A file that cannot be read is logged and skipped.

Neither is part of the Lua checksum.

Both follow the jar that loads, so a CDN build can change them. Files under `media/` always come from
the Workshop copy.

## Renderer hooks

A mod that draws the world itself subclasses `io.pzstorm.storm.client.render.RendererHooks` and
installs the subclass with `RendererHooks.install(hooks)`. Storm's OpenGL render work then steps
aside or reports to the mod. Every default keeps Storm's own behaviour.

Install once, from `ZomboidMod.registerEventHandlers()`, before the game starts its threads. The hooks
are for client mods. There is one slot, and the last install wins.

| Method | Use |
|--------|-----|
| `drawsWorld()` | Return `true` when the mod draws the chunk textures, trees and cutaways. |
| `drawsPuddles()` | Return `true` when the mod draws the puddles. |
| `puddlesOnTranslucentFloors()` | Whether puddles also lie over translucent floors. |
| `tracksTextureUploads()` | Return `true` to receive the two upload reports. They cost a GL read each. |
| `textureUploaded(...)`, `textureRegionUploaded(...)` | A texture got new contents outside `TextureID`. |
| `timesStormEvents()`, `stormEventsStart()`, `stormEventsEnd(start)` | Bracket Storm's event dispatch for a frame timer. |

The Javadoc on the class names the thread each call runs on.

## Built-in Server Commands

Storm registers a small set of debug commands in addition to vanilla's. They are
gated to `Capability.DebugConsole` and dispatched through PZ's normal command
pipeline, so they work from the server console, RCON, or any admin client.

| Command | Usage | Purpose |
|---------|-------|---------|
| `ping` | `/ping` | Responds with `pong`. Health-check the command pipeline end-to-end. |
| `printdebug` | `/printdebug events` \| `/printdebug sounds` | Dump the recorded triggered-event log or the `GameSounds` registry to `~/Zomboid/Logs/<date>_DebugLog-server.txt`. |

Mods register their own commands by adding a `CommandBase` subclass to
`StormCommandRegistry.MOD_COMMANDS`; Storm patches `CommandBase.findCommandCls`
and `CommandBase.getSubClasses` so mod commands resolve and show up in `/help`
alongside vanilla ones.
