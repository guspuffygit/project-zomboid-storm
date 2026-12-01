# Server Configuration

Storm's server-tunable knobs split into two groups:

- **Bootstrap / dev flags** are set as `-D<key>=<value>` on the JVM command line — they have to
  take effect before the server reaches `OnServerStarted` (bootstrap target, log level, HTTP port,
  hot-reload, Prometheus).
- **Performance knobs** are vanilla **sandbox options** — admins set them in the world's
  `<SaveName>.ini` (or the in-game world setup UI on the "Storm | Performance" tab), and Storm
  reads them at `OnServerStarted` and pushes the values through the live setters.

## Bootstrap / dev system properties

Pass as `-D<key>=<value>` on the JVM command line (or via `JAVA_TOOL_OPTIONS` in a launcher
script). All flags are opt-in unless noted.

| Flag | Purpose |
|------|---------|
| `-Dstorm.server=true` | **Required.** Tells the bootstrap agent it is running on the dedicated-server JVM so it targets `GameServer`. Storm is a server-only framework — this is always set. |
| `-DstormType=local` | Load Storm from `~/Zomboid/Workshop/storm` instead of the Steam workshop path. Local development only. |
| `-DDISABLE_ANALYTICS=true` | Opt out of Storm's startup analytics: a one-time snapshot posted to the Storm developers on `OnServerStarted` (Storm/PZ version, server `PublicName`, OS/CPU/RAM, Storm settings, and the `Mods` / `WorkshopItems` lines). **On by default**; the startup log states `Storm startup analytics: enabled …` or `… disabled via -DDISABLE_ANALYTICS` either way. See [Startup analytics & privacy notice](#startup-analytics--privacy-notice). |
| `-DLOG_LEVEL=DEBUG` | Storm log verbosity (`TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`). Default `INFO`. |
| `-Dstorm.http.port=<port>` | Start Storm's HTTP server on `<port>`. Required for inspection endpoints and developer hot-reload. Conventionally `41798` on the dedicated server. |
| `-Dstorm.http.host=<address>` | Address Storm's HTTP server binds to. Defaults to `127.0.0.1`, so only the local machine can reach it. Set `0.0.0.0` to expose it, and only behind a firewall, because `/eval` and `/reload` run code with no auth. |
| `-Dstorm.hotreload=true` | Register the `/reload` and `/eval` developer endpoints. See [Developer Hot-Reload Endpoints](http-api.md#developer-hot-reload-endpoints). **Local development only.** |
| `-Dstorm.transformers.failOnLate=true` | Abort boot when a mod transformer registers after its target class was already loaded, which means that patch can never apply. Storm always logs one `WARN` per late transformer naming the transformer, its mod, the target class and the mods collected so far. With this flag Storm logs all of them first and then throws one `IllegalStateException` listing every late transformer. Off by default. Works on the server and the client JVM. |
| `-Dstorm.workshop.mods=<id;id;…>` | Override the set of mod ids allowed to load java jars from workshop folders (Steam workshop content and `~/Zomboid/Workshop`). Without it, server JVMs read the `Mods=` line of `<cachedir>/Server/<servername>.ini` — workshop mods not enabled there are skipped at catalog time (logged at INFO). `~/Zomboid/mods` and launcher-synced mods are never gated. |
| `-Dstorm.workshop.dir=<path>` | Steam's workshop content dir for the game (`…/steamapps/workshop/content/108600`). Without it Storm walks up from the JVM's working dir to the first `steamapps` entry, so a stray file or folder named `steamapps` inside the game dir redirects the scan to a folder that does not exist and no workshop mod jars load. The Storm Launcher passes it through the join handoff file. Storm logs the resolved dir and the number of mod folders found at INFO and warns when the server enables mods but the scan found none. |
| `-DprometheusPort=<port>` | Start PZ's built-in Prometheus HTTP server on `<port>`. Required to scrape Storm + `pz_*` + `jvm_*` metrics at `/metrics`. (PZ flag — Storm registers into PZ's default registry.) |
| `-DprometheusHost=<host>` | Hostname/IP the server reports for itself in metrics endpoints. Defaults to `GameServer.ip`. (PZ flag.) |
| `-Dstorm.popman.java=true` | Run the zombie population manager (`ZombiePopulationManager`, `MPDebugInfo`, `DebugCommands`, `ZombiePopulationRenderer`) and the collision map / pathfinder (`MapCollisionData`) in pure Java instead of `PZPopMan64.dll`; the DLL is never loaded. Off by default; **experimental**. Not server-only: popman also runs in singleplayer, so this is gated on the flag alone. For `./gradlew runProjectZomboidServer`, set `popmanJava=true` in `local.properties` instead. Note that a dedicated server with `PauseEmpty=true` and no players never ticks the population manager (Java or native) — set `PauseEmpty=false` when testing without a client. See [What Storm changes](what-storm-changes.md#java-population-manager) and `docs/re-popman/00-port-status.md`. |
| `-Dstorm.mainloop.timings=true` | Emit a per-tick wall-clock breakdown of `GameServer.main`'s frame-step to a dedicated `<STORM_LOG_DIR>/storm/timings.log` (25 MB cap, one rolled archive). Each line lists every patched step (`ServerMap.preupdate`, `IngameState.update`, `VehicleManager.serverUpdate`, …) sorted by duration, plus `other=` for unmeasured wall-clock. Off by default — leave off in production unless investigating a slow tick. See [Per-tick step timings](server-thread-main-loop.md#7-per-tick-step-timings). |
| `-Dstorm.nta.debugPlayers=<id,name,…>` | Comma-separated Steam IDs and/or usernames whose `NetTimedAction` traffic is traced at DEBUG under the `[STORM-NTA]` prefix (request/accept/reject, queue state). Empty by default, so nothing is traced. Read once at class load; works on the server and the client JVM. |
| `-Dstorm.cells.keepWarm=true` / `-Dstorm.cells.maxWarm=<n>` | **Deprecated seeds** for the `Storm.KeepCellsWarm` / `Storm.MaxWarmCells` sandbox options below. They only set the values before `OnServerStarted`; the sandbox options are applied there and on every admin push and always win. PZ writes every option's default into the world `.ini` on load, so a server that still relies on the flag alone will have warming switched **off** at startup — move the setting into the `.ini`. |
| `-Dstorm.vehicle.sleepTicks=<n>` | Full-update period, in server ticks, for inert vehicles (no driver/passengers/animals, engine idle, physics inactive, not towing/alarmed/being repaired): each runs `BaseVehicle.update()` once every `n` ticks, staggered by vehicle id, instead of every tick. Any wake reason (enter, engine start, tow hook, mechanics window, alarm, headlights, physics impulse) resumes full updates on the very next tick, and part simulation is time-integrated so battery/fuel/condition come out identical. Default `10`; `0` or `1` disables the throttle. Read once at class-load time. |
| `-Dstorm.fluid.simStride=<n>` | Walk the FluidContainer bucket only every `n`th 100 ms simulation pass, integrating the skipped passes into that walk with exactly `n`-scaled fluid deltas (rain fill and petrol evaporation are linear and clamped, so amounts come out identical; rain start/stop and indoors/outdoors transitions are sampled at `n`×100 ms granularity). Only applies while the `Storm.FluidContainerUpdateFastPath` sandbox option is on — the vanilla fallback path is per-pass. Default `5`; `1` walks every pass. Read once at class-load time. |
| `-Dstorm.sound.coalesce=false` | Disable server-side coalescing of repeating `WorldSound`s. **On by default.** A steady emitter (running engine, generator, washer, siren) calls `addSound` every tick and each call allocates a fresh 16-tick copy, so one noise is ~16 live sounds — 6,960 of 7,415 live sounds on a 95-player profile, costing ~5 ms of a ~62 ms tick just to keep the per-chunk sound index current. Coalescing collapses each steady emitter to one live sound, refreshed in place only when the emission is at the same tile with radius/volume at least the slot's and identical `zombieIgnoreDist`/`stressMod`; anything else (moving vehicle, louder burst, quieter follow-up) falls through to the untouched vanilla body. Per-add side effects — the `OnWorldSound` Lua event, fish noise, native zombie attraction, the client broadcast — still run every tick, and coalesced slots are stress-weighted by the copy count vanilla would have alive. Fail-soft: any throw reverts to the vanilla add path for the rest of the run. Read once at class-load time. |
| `-Dstorm.vehicle.metricsSampleRate=<n>` | Sample rate for the `pz_base_vehicle_update_call_duration_seconds` histogram: only 1 in `n` `BaseVehicle.update()` advice invocations is timed, because the per-call `nanoTime` pair was 1.9% of total vehicle update cost. The duration distribution is preserved; histogram count/sum read `n`× low. Default `16`; `1` times every call. Read once at class-load time. |
| `-Dstorm.reapStalledConnectionMs=<ms>` | Wall-clock budget a connection gets to finish logging in **and spawn a character** before it is dropped and its RakNet slot freed. Default `600000` (10 minutes) — **on by default**, this is half of the "Getting Server Info..." fix. Applies only to connections that never reached `isFullyConnected()` (that flag flips at character spawn, so this also kicks players parked on the pre-spawn "Click Start" screen); fully-connected players are never touched, and time spent in the login queue / awaiting co-op approval / pending Google auth / **actively downloading chunks** does not count against the budget (each chunk-request wave re-stamps the clock, so a slow link cannot get a client kicked mid-load — which would crash a vanilla client outright). Raise it if your players routinely need longer than 10 minutes of *idle* pre-spawn time. Setting this flag **pins** the budget: the `Storm.ReapStalledConnectionSeconds` sandbox option is ignored while it is present. Omit the flag to make the budget sandbox-tunable at runtime. |
| `-Dstorm.reapSweepIntervalMs=<ms>` | How often the stalled-connection sweep runs on the server main thread. Default `30000`. Only worth changing in tests; detection granularity is one sweep interval on each side of the budget. |
| `-Dstorm.maxPlayers=<n>` | Pin the player-count ceiling at `<n>` (`1..255`), overriding **both** the `.ini` `MaxPlayers` and the `Storm.OverrideMaxPlayers` / `Storm.MaxPlayers` sandbox pair. Read once at JVM start, before any world data loads, so it applies to every read site from the first tick — the `LoginPacket` ServerFull gate, `LoginQueue`, co-op join, `QueuePacket`, `ConnectionDetails`, the public-server phone-home, and vanilla's boot-time `SteamGameServer.SetMaxPlayerCount`, so the server browser advertises the pinned value with no re-push. While the flag is set, admin sandbox pushes of the two options are ignored (logged once) and their gauges stay at defaults; read the pinned value from `storm_max_players_forced` instead. Out-of-range values are clamped and logged; an unparsable value is ignored and warns, leaving the `.ini`/sandbox in control. Changing it needs a restart — use the sandbox pair when you want to retune live. Slot-pool caveat as for `Storm.MaxPlayers` below: the RakNet pool is sized once at boot from this value plus `storm.raknet.connectionHeadroom`, capped at 256. |
| `-Dstorm.pathfind.chunkTaskBudgetMs=<n>` | Per-frame time budget, in milliseconds, for draining the native pathfinder's chunk task queue on the pathfinder thread. Vanilla executes at most ten chunk updates per pathfinder frame out of an unbounded queue, and every queued task holds a direct `ByteBuffer`; on a busy server, and more so with `Storm.KeepCellsWarm` on, chunk adds outrun that and the queue (and the process's native memory) grows for the life of the boot. Storm executes queued chunk tasks in order until the queue is empty or the budget is spent, then lets the vanilla loop run. Default `10`, capped at `1000`; `0` restores vanilla's ten per frame. Read once at class-load time; the effective budget is logged when the drain first runs. Counters `storm_pathfind_chunk_tasks_drained_total` and `storm_pathfind_chunk_task_budget_exhausted_total`. |
| `-Dstorm.raknet.connectionHeadroom=<n>` | Spare RakNet incoming-connection slots above `MaxPlayers`, for the login pipeline. Default `64`. The resolved cap is `clamp(max(vanilla, MaxPlayers + n), .., min(256, GameServer.SlotToConnection.length))`, so the vanilla value is a floor (small servers are never regressed) and the ceiling tracks the game's own slot table (255 in 42.20.3 — a cap of 256 overruns `SlotToConnection` in `GameServer.disconnect`). 42.20.3 raised the vanilla literal from 101 to 255, so on current builds the cap usually resolves to vanilla and the log reads `cap left at vanilla 255`; the patch still publishes the cap metrics and guards regressions. If RakNet refuses to start with a raised cap, Storm logs an error and automatically retries with the vanilla value, so a bad cap can never keep the server down. Set `n=0` to force vanilla behavior (rollback lever). |
| `-Dstorm.raknet.connectionCap=<n>` | Absolute RakNet incoming-connection cap, bypassing the headroom calculation. Still floored at the vanilla value and clamped to the same ceiling as above. Use only to pin an exact value; prefer `connectionHeadroom`. |
| `-Dstorm.steam.advertisePipelinePlayers=<bool>` | Default `true` — **on by default**. Makes the Steam-advertised player count (in-game server browser, A2S, BattleMetrics) cover everyone the server is holding: spawned players, every pre-spawn login-pipeline connection (downloading the world, character creation), and players waiting in the login queue (no player id yet — advertised under synthetic ids above the real-id range), clamped at `MaxPlayers` (the vanilla browser silently delists servers advertising above their max). Without it a busy server shows e.g. `85/100` while correctly refusing joiners at `103 >= 100`, or `85/100` while 15 people sit in the login queue — queue admission is serialized, so queues form even below capacity. While active, Storm's per-tick reconciler is the Steam user list's single writer (vanilla's spawn/disconnect/role-toggle `AddPlayer`/`RemovePlayer` calls are suppressed); on any native failure it reverts to vanilla registration for the rest of the run. Steam mode only — non-Steam servers already report the pipeline-inclusive `getPlayerCount()` to the public list. Set `false` to restore vanilla spawned-only advertising (rollback lever; also flippable live via `SteamPlayerListReconciler.setEnabled(false)`). Boot verification: `Storm: Steam advertised player count now covers the login pipeline ...` in the server log. Gauge: `storm_steam_advertised_players`. |

## Startup analytics & privacy notice

Every Storm JVM logs the Terms of Use & Privacy Policy at boot, right after the
`Storm version:` line, prefixed with *"By running Storm you agree to the Storm
Terms of Use & Privacy Policy (version …)"*. The text is the same
`privacy-policy.txt` the Storm Launcher shows players (copied into `storm.jar`
by `processResources`; `StormPrivacyNotice` logs it) — the launcher records a
player's acceptance in a dialog, but a dedicated-server operator never sees
that dialog, so the log is the operator's notice.

Dedicated servers additionally post a **one-time startup snapshot** to the Storm
developers via `StormStartupAnalytics` (server-only — client JVMs never post):
Storm/PZ version, the server's `PublicName`, OS/CPU/RAM/JVM, Storm tuning
values, and the `Mods` / `WorkshopItems` lines from the server `.ini`. No IP
address or player data is collected. It is on by default; `-DDISABLE_ANALYTICS=true`
turns it off, and either way the server log says which
(`Storm startup analytics: enabled — … Disable with -DDISABLE_ANALYTICS=true.`).

Players who join your server get Storm through the workshop auto-download and —
unless they use the Storm Launcher — never see an acceptance dialog. Telling
them is your job as the server's operator (Terms §3.5): link the policy
([`privacy-policy.txt`](https://github.com/guspuffygit/project-zomboid-storm/blob/main/launcher/src/main/resources/privacy-policy.txt),
also linked from the Steam Workshop page) in your server rules, description, or
`ServerWelcomeMessage` in your server `.ini`.

## Sandbox options (performance knobs)

All Storm performance knobs are exposed as sandbox options on the "Storm | Performance" tab in
the world setup UI. Edit them through the admin UI before world creation, or hand-edit
`<SaveName>.ini` between runs. The Storm sandbox applier reads every option on
`OnServerStarted` and pushes it through the corresponding live setter.

| Sandbox option | Default | Range | Effect |
|---|---|---|---|
| `Storm.ServerFps` | `10` | `1..240` | Server FPS. Sets the main-loop tick gate (`intervalMs = round(1000 / fps)`), `PerformanceSettings.getLockFPS()` on the server, and the `IsoPhysicsObject.update()` FPS scalar. `10` = vanilla 10 TPS. Practical ceiling is ~200 real TPS: the vanilla idle path in `GameServer.main` sleeps up to 5 ms between gate checks and `UpdateLimit` has 1 ms granularity, so values above ~200 are quantized down. Random per-tick events routed through `Rand.AdjustForFramerate` (fire spread, wound infection, footstep noise, drunk stumbles, vehicle engine auto-stall since 42.20.0) are covered: Storm rescales the vanilla hardcoded 10-TPS server scalar to the live tick rate (`RandAdjustForFrameratePatch`), keeping per-second event rates constant at any value. |
| `Storm.AnimalLOSTickInterval` | `1` | `0..64` | Per-animal stride for `IsoAnimal.updateLOS()`. `1` = vanilla every tick. Larger = each animal scans LOS every Nth tick (cheaper). `0` disables animal LOS entirely. |
| `Storm.VirtualAnimalTickInterval` | `1` | `0..16` | Stride for the whole `AnimalZones.updateVirtualAnimals()` pass (off-screen animal movement, eat/sleep, track expiry). `1` = vanilla every tick. Larger = the pass runs every Nth tick with `GameTime.perObjectMultiplier` raised to N for the call, so time-delta-driven logic advances the skipped ticks' worth of time in one step — same ground covered, coarser steps (the world-map track overlay looks jumpier at high values). `0` freezes virtual-animal simulation and track expiry entirely; debug/emergency use only. Typical busy-server value `4`. |
| `Storm.ZombieAuthTickInterval` | `1` | `1..16` | Per-zombie stride for the ownership rescan in `NetworkZombieManager.updateAuth()`, for owned and unowned zombies alike. The vanilla 2 s `lastChangeOwner` gate only stamps on an actual change, so it holds for 2 s after a handoff and is then open for good, and an unowned zombie bypasses it. Vanilla therefore re-runs the relevance scan, O(connections x players), for almost every zombie every tick. With N > 1 each zombie rescans every Nth tick, phase-spread by online ID. Worst case any change of owner waits N-1 extra ticks (1.5 s at the ceiling on a 10 TPS server), inside the 2 s vanilla already holds an owner after a change. Typical busy-server value `4`. |
| `Storm.InventoryItemSweepTickInterval` | `1` | `1..64` | Stride for the orphaned-item GC sweep in `InventoryItemSystem.update()` (unregisters item entities whose equip parent is gone or dead). The sweep is idempotent garbage collection, so striding only delays entity cleanup by up to N-1 ticks with no gameplay effect. Typical busy-server value `10`. |
| `Storm.MaxTotalZombies` | `0` | `0..32000` | World-wide ceiling on real zombies. `0` = disabled (vanilla behaviour — vanilla has **no** global cap of any kind; see [below](#zombie-culling-is-a-vanilla-option)). When the live zombie count exceeds the cap, Storm sweeps once per second and deletes up to 200 surplus zombies per sweep, restricted to zombies that satisfy vanilla's own cull predicate widened to every connection: not a reanimated player, no target, outside (no room, no roof), and beyond `(relevantRange - 2) * 10` tiles of *every* player on *every* connection. If too few zombies qualify the world stays over the cap — the sweep never deletes a zombie someone could be looking at. This is a backstop against the per-tick costs that scale with the world total (chiefly `NetworkZombiePacker.updateAuth()`), not a population control: deleted zombies re-enter the native respawn schedule, so a cap below what the population settings want shows up as a permanently non-zero `storm_zombies_total_cap_culled_total` rate — lower `ZombieConfig.PopulationMultiplier` rather than raising the cap. Sweep cadence and per-sweep budget are tunable with `-Dstorm.zombieTotalCap.sweepMs` / `-Dstorm.zombieTotalCap.perSweep`. |
| `Storm.ServerLosThreads` | `1` | `1..16` | Concurrent ServerLOS worker count. `1` = vanilla single-threaded baseline. The helper pool always pre-allocates 15 threads regardless; this only controls how many receive work each tick. Typical busy-server value `4..12`. |
| `Storm.NetDataCapMs` | `90` | `0..200` | Per-outer-loop-spin wall-clock cap on `GameServer.mainLoopDealWithNetData` (HIGH-priority + player-update + vehicle inbound drain combined). When a spin exceeds the cap, subsequent packets in that spin are dropped at the application level (already ACKed — RakNet does not retransmit them; the periodic update streams regenerate the state); the next spin starts fresh. Protects world-tick scheduling and the RakNet outbound send buffer during reconnect storms. `0` disables (vanilla behaviour, no cap). Drops counted by `pz_netdata_dropped_total`. Never dropped: `VehicleRequest`, pre-join packets (connection not yet fully connected — the unretried login funnel), and the one-shot allowlist (`CreatePlayer`, `ConnectCoop`, `TimeSync`, `RequestData`, `NetTimedAction`, `BuildAction`, `FishingAction`). |
| `Storm.PeerSendBufferKickMb` | `20` | `0..1000` | Per-peer HIGH-priority RakNet send-buffer threshold (MB) above which Storm force-disconnects the peer after `Storm.PeerSendBufferKickHoldTicks` consecutive ticks. Protects the server from OOM when a peer on a saturated/lossy uplink accumulates the server's broadcast firehose (PZ has no backpressure in the HIGH send paths). `0` disables the watchdog (per-peer telemetry still populates). |
| `Storm.PeerSendBufferKickHoldTicks` | `50` | `1..6000` | Consecutive server ticks a peer's HIGH send buffer must stay above the kick threshold before disconnect fires. At vanilla 10 TPS, 50 ticks = 5 s. A peer is not counted during its first 5 minutes after spawn. Has no effect when `Storm.PeerSendBufferKickMb = 0`. |
| `Storm.ReapStalledConnectionSeconds` | `600` | `60..7200` | Wall-clock budget a connection gets to finish logging in **and spawn** before the stalled-connection reaper drops it and frees its RakNet slot — the sandbox mirror of `-Dstorm.reapStalledConnectionMs` (see [JVM flags](#bootstrap--dev-system-properties) for the full exemption list: login queue, co-op approval, Google auth, active chunk download). Live-appliable: an admin sandbox push takes effect on the next sweep, no restart. **Precedence:** when `-Dstorm.reapStalledConnectionMs` is set on the server JVM, the flag always wins and this option is ignored (logged at INFO on every apply). |
| `Storm.ZombieSightVehicleFastPath` | `true` | boolean | Chunk-windowed fast path for the zombie-sight vehicle-occlusion test (`IsoZombie.isVehicleBetween`). Vanilla scans every loaded vehicle (two matrix inversions each) per zombie sight roll; the fast path tests only vehicles near the ≤20-tile sight segment and skips entirely when the result is provably unused. Behavior-preserving; ~14% of main-thread CPU on vehicle-heavy servers. Set `false` to restore the vanilla scan (live-appliable via admin sandbox push). |
| `Storm.PlayerLosFastPath` | `true` | boolean | Distance-culled, server-stripped fast path for `IsoPlayer.updateLOS()`. Vanilla walks every moving object in the loaded cell per player per tick; the fast path skips objects outside the player's 96×96 visibility window before any cast/visibility work and drops client-only bookkeeping (alpha targets, `musicZombies*`, jump-scare state) that nothing server-side reads. Spotting, panic, and boredom outputs are vanilla-exact. ~18% of main-thread CPU on a full server. Set `false` to restore the vanilla loop (live-appliable via admin sandbox push); the fast path also auto-reverts permanently if it ever throws. |
| `Storm.UsingPlayerSweepFastPath` | `true` | boolean | Registry-backed sweep for `UsingPlayerUpdateSystem.update()` — the per-tick pass that releases in-use entities (crafting stations, butcher hooks, build windows) when the using player leaves a ±10-tile box, changes Z, or dies. Vanilla null-checks every entity in the iso-object bucket (123k+ on a busy server) each tick; Storm tracks the handful with a non-null `usingPlayer` in a registry maintained from `setUsingPlayer` and the entity-packet handler, and sweeps only those, clearing through the real setter so the client broadcast still fires. Release rules are vanilla-exact. ~6% of main-thread CPU on a full server. Safe to flip live in either direction — registry maintenance runs even while disabled. Set `false` to restore the vanilla scan; the sweep also auto-reverts permanently if it ever throws. |
| `Storm.FluidContainerUpdateFastPath` | `true` | boolean | Hoisted, reordered fast path for `FluidContainerUpdateSystem.updateSimulation()` — the 100ms pass over every fluid-container entity (rain collectors, petrol containers). Vanilla re-reads climate and day-length state per entity and scans each container's fluid list for the `"Petrol"` compare before the cheap rain guards; Storm reads the invariants once per pass, checks the cheap shared guards first, and compares petrol by `FluidType` identity. Rain fill, petrol evaporation, and sync throttling are vanilla-exact. ~6% inclusive of main-thread CPU on a full server. Set `false` to restore the vanilla pass (live-appliable via admin sandbox push); the fast path also auto-reverts permanently if it ever throws. |
| `Storm.EcsClassCache` | `true` | boolean | `ClassValue` memoization of the static `ECSComponent.getECSClass(Class)` superclass walk — a pure function recomputed by vanilla on every ECS component lookup (millions of calls/second; ~2.9% of main-thread self time on a full server). Cached results are identical to vanilla for every input by construction. Always safe to flip live in either direction. Set `false` to restore the vanilla walk; the cache also auto-reverts permanently if a lookup ever throws. |
| `Storm.CellUnloadBudgetPerTick` | `2` | `0..32` | Per-tick cap on destructive server-cell unloads in `ServerMap.postupdate()`. Vanilla unloads every stale cell in one tick — a burst (several players logging off or driving away together) becomes one multi-hundred-ms tick spike, since each cell unload walks 64 chunks and unregisters every entity in them. With a budget, stale cells beyond the cap stay in `loadedCells` and are re-evaluated next tick; each unload that does happen is vanilla-exact (save jobs, pathfind suspend/resume bracket, zombie/animal virtualization). ~11% of the main thread during unload bursts on a full server. Set `0` to restore vanilla unload-everything-now behaviour (live-appliable via admin sandbox push); the budgeted pass also auto-reverts permanently if it ever throws. No effect while cell warming is active (`Storm.KeepCellsWarm` on, or off and still draining) — cell warming owns postupdate. |
| `Storm.OverrideMaxPlayers` | `false` | boolean | Master switch for replacing the `.ini` `MaxPlayers` with `Storm.MaxPlayers`. Ignored while `-Dstorm.maxPlayers` is set — that flag wins over both. Off (default) = the `.ini` value is used untouched, so deploying Storm never changes a server's player cap until an admin opts in. On = every read site (`LoginPacket` ServerFull gate, `LoginQueue`, `ConnectCoopPacket`, `QueuePacket`, `ConnectionDetails`, public-server phone-home) sees the override at check time, and `SteamGameServer.SetMaxPlayerCount` is re-pushed so the Steam server browser reports the live ceiling. Live-appliable via admin sandbox push. |
| `Storm.MaxPlayers` | `100` | `1..255` | Player-count ceiling used while `Storm.OverrideMaxPlayers` is on; ignored otherwise, and ignored entirely while `-Dstorm.maxPlayers` pins the ceiling. Bypasses vanilla's hard 100 cap in `ServerOptions.getMaxPlayers()` (via `ServerOptionsMaxPlayersPatch`). The 255 maximum is the physical RakNet limit: the byte-wide wire index allows 256 total connection slots. Live-appliable: raising it admits new players immediately; lowering it below the current player count kicks nobody — the server just stops admitting new players until the count drops. Slot-pool caveat: the pool is sized once at boot as `MaxPlayers + 64` login headroom capped at 256 (an override enabled in the save is accounted for at boot — the cap resolver applies this option before sizing the pool). Values above ~192 shrink login headroom; raising the option live above the boot-time pool still raises the login gate, but growing the pool needs a restart. |
| `Storm.EntityRemoveFastPath` | `true` | boolean | O(1) indexed removal from the engine's global entity array (`EngineEntityManager.entities`). Vanilla's `Array.removeValue` linearly scans ~123k live entities per removal — the dominant per-entity cost when chunks unload. Storm maintains an identity index over the array's only two mutation sites and removes by index + swap-with-last fixup, verifying `items[index] == entity` before touching anything; any inconsistency reverts to the vanilla scan permanently, so a wrong removal is impossible. Safe to flip live in either direction (re-enabling rebuilds the index once, O(n)). Set `false` to restore the vanilla scan. |
| `Storm.VehicleAlphaCheckSkip` | `true` | boolean | Skips `BaseVehicle.couldSeeIntersectedSquare` on the dedicated server. Vanilla walks every square under each loaded vehicle's polygon once per tick purely to drive `setTargetAlpha` — the client fade-out of vehicles the player cannot see — which is a no-op on the server (`getTargetAlpha` is a constant `1.0F` there and the alpha-based scheduler throttling is client-only). Exact on the server; gated on `GameServer.server` at call time so a hosted co-op client still computes it. ~4.7% of main-thread CPU on a 1,100-vehicle server. Set `false` to restore the vanilla computation (live-appliable). |
| `Storm.VehicleSoundRelevanceFastPath` | `true` | boolean | Per-tick hoist of the vehicle-only half of `Connection.isRelevant` in the vehicle sound sync (`vehicleNetworkSound.server.Manager.update()`). Vanilla re-evaluates six sound predicates for every loaded vehicle once per connected player per tick; the fast path evaluates them once per vehicle into a snapshot of noisy vehicles and tests only those against each connection with vanilla's own `RelevantTo`, producing the identical per-connection set. ~4.1% of main-thread CPU on a full server. Set `false` to restore the vanilla per-connection scan (live-appliable); auto-reverts permanently if the fast path throws. |
| `Storm.HutchDirtRatePercent` | `100` | `0..1000` | Rate at which loaded chicken coops / rabbit hutches accrue dirt, as a percentage of the game's intended (metagame) rate. Vanilla rolls hutch dirt once per server tick with no game-time scaling — ~118 floor dirt per real day per loaded coop on a 10 TPS server (past the 20-dirt heal cutoff in hours, lethal within a day or two, accruing even while the owner is offline as long as anyone streams the chunk) — where `IsoHutch.doMeta` intends one 1-in-`min(25 − animals, 10)` roll per *game* hour (~2.4/game day). `HutchDirtRateFixPatch` reverts the per-tick rolls and re-applies dirt on the game-hour cadence at `effectiveProb = doMetaProb × 100 / percent`; cleaning, healing, dirt damage, and sync stay vanilla. `100` = the intended rate; `200` = twice as dirty; `0` = no dirt while loaded (unloaded metagame accrual untouched). Live-appliable via admin sandbox push; auto-reverts permanently to vanilla per-tick accrual if the fix ever throws. |
| `Storm.AnimalZoneContainment` | `true` | boolean | Makes a player-placed animal zone (`DesignationZoneAnimal`) an actual boundary. In vanilla the zone only biases `BaseAnimalBehavior.wanderIdle()`'s random wander target, and that bias drops out entirely at hunger/thirst ≥ 0.9, falls through after 100 failed re-rolls, and accepts *any* zone rather than the animal's own; nothing else — pathfinding, collision, states — knows the zone exists. Meanwhile hunger/thirst > 0.8 flips `IsoAnimal.shouldBreakObstaclesDuringPathfinding()`, which sets `PathFindRequest.canThump` and lets `VGAStar.canAnimalBreakObstacle` route the animal straight *through* any player-built `IsoThumpable` wall (those carry both the collide bit and the can-path bit from `SquareUpdateTask`; vanilla map walls do not), after which `animalShouldThump()` + `AnimalAttackState` break the wall down and repath through the hole. `AnimalZoneContainmentPatch` returns `false` from both obstacle-breaking predicates for a contained animal and clamps `pathToLocation` targets into the animal's own connected zone. Trade-off: a contained animal with no food or water starves in its pen instead of eating the wall and leaving. Set `false` to restore vanilla (live-appliable); auto-reverts permanently if the fix ever throws. |
| `Storm.AnimalZoneLeashDistance` | `20` | `0..200` | How far outside an animal zone, in tiles, a non-wild animal is still treated as belonging to it — such a stray stops breaking obstacles and has its wander targets clamped back toward the zone, which is what brings home animals that escaped before containment was enabled. `checkZone()` nulls an animal's `dZone` the moment it steps outside, so without this an escapee is indistinguishable from a wild animal and never comes back. Wild animals are never affected; animals being led by a player or tied to a tree are exempt. `0` = only animals standing inside a zone are contained. Ignored while `Storm.AnimalZoneContainment` is `false`. |
| `Storm.AnimalZoneSafehouseProtection` | `false` | boolean | Makes the server the authority over animal-zone edits. Vanilla zones have no owner: `SyncZonePacket` lets any logged-in player add, rename, or remove any zone, and a removal cascades through every zone touching the target. While on, a zone whose rectangle overlaps a safehouse can only be added, renamed, or removed by that safehouse's owner and members (or a role with `CanGoInsideSafehouses`); a zone overlapping several safehouses is editable by anyone allowed in one of them; a zone overlapping none stays editable by everyone. A group removal drops only the zones the requester may edit, and the server re-sends the protected ones to clients. Denials are logged (`animal zone <action> denied for <user>`). Live-appliable. `false` = vanilla. |
| `Storm.PvpHitsAlwaysDamage` | `false` | boolean | Restores 42.20 PvP hit damage. The server rolls hit chance for player targets in `Hit.roll`, and under `FirearmUseDamageChance = 3` a failed roll still lands as a hit with `Hit.isIgnoreDamage` set, so `IsoGameCharacter.Hit` skips the body damage and kills take several times more bullets. In 42.20 failed rolls never reached the server, so every hit it received did damage. While on, `PlayerHitPlayerPacketHitDamagePatch` clears the flag on entry to `PlayerHitPlayerPacket.process`, after the roll, so the server's hit, the relay, and the combat log all see a normal hit. The flag also carries the shove state, so shoves and stomps on standing targets keep vanilla behaviour. No effect under `FirearmUseDamageChance` 1 or 2, which drop failed rolls against players. Zombie and animal hits use other packets and are untouched. Live-appliable. `false` = vanilla. Counter `storm_pvp_hits_damage_restored_total` counts the hits it restored. |
| `Storm.KeepCellsWarm` | `false` | boolean | Keep a server cell's chunks resident after every player has left it instead of vanilla's destructive unload. Only the pathfinding, collision, animal and zombie-population bindings are detached (animals and dead bodies are stashed); the `ServerCell` stays in `cellMap`/`loadedCells`, so a player coming back gets an in-place re-attach instead of a disk read, binary parse and `RecalcAll2`. Off = vanilla. **Live in both directions** via admin sandbox push: `true` starts warming at the next `postupdate`; `false` does *not* hand `postupdate` straight back — warm cells have no world bindings and the vanilla loop would tick or unload them detached — so `StormCellWarmer` keeps the body in a drain mode (no new warms, evict the remaining set at the normal ≤4-cells-per-tick eviction rate, rewarming any cell a player walks back into) until `storm_cell_warm_count` reaches 0, then the unload budget / vanilla owns `postupdate` again. Feature metrics under `storm_cell_warm*`; see [metrics.md](metrics.md#cell-warming-stormcellwarmingmetrics). |
| `Storm.MaxWarmCells` | `128` | `0..2048` | Bound on the warm set. Above it the least-recently-warmed cells with no player within 2 cells are evicted through the vanilla unload path, at most 4 per tick (`storm_cell_warm_over_cap` shows the transient excess). Each warm cell holds a full 64-chunk grid, so size to heap. `0` = unbounded. Ignored while `Storm.KeepCellsWarm` is `false`. Live-appliable; lowering it evicts down to the new cap over the following ticks. |
| `Storm.LoginQueueMaxConcurrentLoaders` | `1` | `1..32` | Maximum joiners allowed to be loading into the server at once. Vanilla admits exactly one connection at a time and holds the login-queue slot for the *entire* client load (~39 s observed: downloads plus purely client-local world/texture init). With `n > 1`, Storm frees the slot the moment the joiner's last server round-trip completes (the WorldMap download request — everything after it is client-local), letting the next queued player start while up to `n - 1` released joiners finish loading client-side; the server-dependent download phase itself stays one-at-a-time, so admission remains self-regulating. Default `1` = vanilla admission (the slot is held until `LoginQueueDone`). `MaxPlayers` accounting is unchanged, and a released joiner that stalls is reaped by the stalled-connection budget (`Storm.ReapStalledConnectionSeconds` above). Live-appliable via admin sandbox push. Feature metrics: `storm_login_queue_early_release_total`, `storm_login_queue_early_release_capped_total`, `storm_login_queue_concurrent_loaders`, `storm_login_queue_reclaimed_seconds`. |
| `Storm.ImportantAreasMaximum` | `100` | `100..2048` | Cap on the engine's `ImportantAreaManager` list: the 64x64-tile cells kept loaded with nobody near because a stove, oven, barbecue or fireplace is lit in them or a vehicle has its engine, alarm or siren running. Vanilla inlines the cap as 100 and, once full, evicts a *random* entry on every new booking (returning `null` to the caller) and logs `ImportantAreas size is too big` per eviction. A busy server passes 100 with nothing misconfigured: each connection pins a 3x3-to-4x4 block of cells that never unload. Storm replaces the body of `updateOrAdd` on the server: the cap is this option, the victim is the least-recently-refreshed entry (the one closest to its own 10 s expiry), and the warning is written at most once a second with the eviction count folded in. Live on an admin sandbox push; a lowered cap trims one entry per miss. Each entry keeps a full cell resident, so raising it trades heap and tick against cooking stopping in random places. Off the server, or after an internal error latches the policy off, vanilla runs. Gauge `storm_important_areas_maximum`; `pz_important_areas_size` and `pz_important_area_evictions_total` show whether the cap is binding. |

The matching `storm_*` Prometheus gauges (`storm_server_tick_interval_seconds`,
`storm_server_lock_fps`, `storm_iso_physics_server_fps`, `storm_animal_los_tick_interval`,
`storm_virtual_animal_tick_interval`, `storm_zombie_auth_tick_interval`,
`storm_inventory_item_sweep_tick_interval`, `storm_max_total_zombies`,
`storm_server_los_threads`, `storm_netdata_cap_ms`,
`storm_peer_send_buffer_kick_mb`, `storm_peer_send_buffer_kick_hold_ticks`,
`storm_connection_reap_timeout_seconds`,
`storm_zombie_sight_vehicle_fast_path`, `storm_player_los_fast_path`,
`storm_using_player_sweep_fast_path`, `storm_fluid_container_update_fast_path`,
`storm_ecs_class_cache`, `storm_cell_unload_budget_per_tick`,
`storm_entity_remove_fast_path`, `storm_vehicle_alpha_check_skip`,
`storm_vehicle_sound_relevance_fast_path`, `storm_max_players_override_enabled`,
`storm_max_players_override`, `storm_hutch_dirt_rate_percent`,
`storm_animal_zone_containment`, `storm_animal_zone_leash_distance`,
`storm_animal_zone_safehouse_protection`, `storm_pvp_hits_always_damage`,
`storm_login_queue_max_concurrent_loaders`, `storm_cell_warming_enabled`,
`storm_max_warm_cells`, `storm_important_areas_maximum`) reflect the currently-applied value.

`storm_max_players_forced` is not a sandbox option — it reports the ceiling pinned by
`-Dstorm.maxPlayers`, or `0` when the flag is unset. A non-zero value means that ceiling is
in effect and the two `storm_max_players_override*` gauges are inert.

### Zombie culling is a vanilla option

Storm no longer ships `Storm.ZombieCullThreshold` — set vanilla's
`ZombieConfig.ZombiesCountBeforeDelete` directly (world setup UI → Zombies, or
`<SaveName>_SandboxVars.lua`). Vanilla's option is now usable: the budget is the per-connection
surplus of the zombie list streamed to each client, the range is `0..5000`, and `0` means
"never cull".

Upgrading from a Storm build that had the option: any `Storm.ZombieCullThreshold` line left in
`<SaveName>_SandboxVars.lua` is inert (unregistered options are never read and are dropped on the
next save) and the server silently reverts to vanilla's default of `300` per connection. If you had
set `0` to disable culling, set `ZombieConfig.ZombiesCountBeforeDelete = 0` to keep that behaviour.
Note the units changed: `500` under 42.19.1 meant 500 zombies **map-wide**, `500` now means 500 per
connection, so a carried-over number is far more permissive than it looks. The
`storm_zombie_cull_threshold` gauge still exists and now reports vanilla's live value.

### There is no vanilla cap on the world-wide zombie total

Every ceiling vanilla ships is local. `ZombieConfig.ZombiesCountBeforeDelete` counts only the zombies
streamed to a **single connection**, and even then only deletes ones that are outside, have no
target, and are beyond `(relevantRange - 2) * 10` tiles from every player on that connection.
`MaxZombiesPerChunk` (255) bounds one 8×8 chunk. The `300` in `NetworkZombiePacker.getZombieData` is
packet framing. Nothing looks at the world total, which is just "loaded chunks around every player ×
population density" and grows without bound as players spread out.

That total is what drives the per-tick costs that scale linearly with it — chiefly
`NetworkZombiePacker.updateAuth()`, which walks the entire zombie list every tick and re-scans every
connection's players for each zombie. Servers typically start degrading somewhere in the
thousands.

Storm's `Storm.MaxTotalZombies` (default `0`, disabled) is the backstop for this. See the table
above. The complementary levers, in the order worth reaching for them:

1. `ZombieConfig.PopulationMultiplier` — fewer zombies generated in the first place. Always the right
   first move if the server is consistently over budget.
2. `Storm.ZombieAuthTickInterval = 4` — divides the dominant per-tick scan cost by 4 without changing
   the population at all.
3. `ZombieConfig.ZombiesCountBeforeDelete` — tightens the per-connection ceiling, which indirectly
   caps the total.
4. `Storm.MaxTotalZombies` — the hard ceiling, for when the above still leaves headroom spikes.

## Production launcher example (Linux)

A real-world dedicated-server launcher. Uses `JAVA_TOOL_OPTIONS` so the Storm agent
and flags apply to every `java` invocation — whether the server starts via the
`ProjectZomboid64` wrapper or by calling `java` directly.

```bash
#!/bin/bash
ulimit -c unlimited
ulimit -n 65535

INSTDIR="`dirname $0`" ; cd "${INSTDIR}" ; INSTDIR="`pwd`"
TIMESTAMP=$(date '+%Y%m%d_%H%M%S')

# Storm + your other Storm-based mod workshop ids (3670772371 = Storm itself)
WORKSHOP_IDS=(
    3670772371
    # ...your other Storm mod workshop ids here...
)

WORKSHOP_ARGS=""
for id in "${WORKSHOP_IDS[@]}"; do
    WORKSHOP_ARGS+=" +workshop_download_item 108600 $id validate"
done

# Refresh workshop mods before launching so Storm + mods are up to date
steamcmd +force_install_dir "$PWD" +login anonymous $WORKSHOP_ARGS +quit

export PATH="${INSTDIR}/jre64/bin:$PATH"
export LD_LIBRARY_PATH="${INSTDIR}/linux64:${INSTDIR}/natives:${INSTDIR}:${INSTDIR}/jre64/lib/amd64:${LD_LIBRARY_PATH}"
JSIG="${INSTDIR}/jre64/lib/libjsig.so"

export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS} \
    -javaagent:${INSTDIR}/steamapps/workshop/content/108600/3670772371/mods/storm/bootstrap/storm-bootstrap.jar \
    -Dstorm.server=true \
    -DLOG_LEVEL=debug \
    -Dstorm.http.port=41798 \
    -Dstorm.hotreload=true \
    -DprometheusPort=9092 \
    -DprometheusHost=<your-host>"

# Performance knobs (LOS threads, animal-LOS stride, zombie cull, server fps) are set in the
# "Storm | Performance" tab of the world setup UI, or by hand-editing <SaveName>.ini between
# runs. See the sandbox table above for names, defaults, and ranges.

LD_PRELOAD="${LD_PRELOAD}:${JSIG}" ./ProjectZomboid64 "$@" \
    > >(tee "${INSTDIR}/crash-logs/stdout_${TIMESTAMP}.log") \
    2> >(tee "${INSTDIR}/crash-logs/stderr_${TIMESTAMP}.log" >&2)
```

Production notes:
- `ulimit -c unlimited` plus `LD_PRELOAD=libjsig.so` is required for the JVM to
  produce usable core dumps on crash — `libjsig` cooperates with the JVM's signal
  chaining so the kernel's core-dump handler actually fires.
- `JAVA_TOOL_OPTIONS` is read by every Java invocation, so the Storm agent and
  flags apply whether the server is launched via the `ProjectZomboid64` wrapper
  or by calling `java` directly.
- The `steamcmd ... +workshop_download_item` preinstall step ensures Storm and
  every Storm-based mod is current before launch — Storm's class transformers run
  at load time and need the deployed jars in place.
- The `crash-logs/` directory captures timestamped stdout/stderr so a crash
  postmortem has both the JVM core dump and the surrounding console output.
