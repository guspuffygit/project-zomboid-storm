# Storm Launcher

The Storm Launcher is a standalone pre-game UI (`launcher/` subproject →
`storm-launcher.jar`) for joining Storm-enabled servers. It deliberately loads
**zero Project Zomboid classes** — it is a plain Swing app with no third-party
dependencies that runs on the JRE bundled with the game (`jre64`, Java 25).

Because it runs *before* any game JVM exists, nothing has jars memory-mapped or
locked: Storm itself, its libraries, and java mods can all be replaced freely,
and the game only ever boots against already-updated files. This is the
restart-free answer to the Windows locked-jar problem that breaks in-game
workshop updates.

## What it does

1. **Server list** — add/edit/remove saved servers (`host`, game port, server
   access password, in-game account credentials). Connection info and
   credentials live in the game's own saved-server database
   (`<Zomboid>/db/ServerListSteam.db`, the same SQLite file
   `zombie.savefile.AccountDBHelper` maintains) — the launcher reads it on
   every start and writes edits straight back, so the in-game server browser
   and the launcher always show the same servers, characters, and passwords.
   One profile per server + character, most recently played character first.
   Launcher-only extras (auto-connect, workshop pre-update, extra JVM and game args)
   stay in `launcher.json`, joined by `host:port:username`; a pre-existing
   `launcher.json` entry carrying credentials is migrated into the game
   database on first start and the json copy of the passwords is dropped. The
   *Refresh from game* toolbar button re-reads the database on demand (e.g.
   after adding a server in-game while the launcher is open). Removing a
   server in the launcher removes it from the game's list too.
2. **Workshop query over the game port** — the launcher asks the server for
   its required workshop items directly over the port it is already joining.
   See [Workshop query over UDP](#workshop-query-over-udp). A server with no
   Storm on it at all cannot answer that, so there is a second source: log in
   the way the game does and read the list the server sends every joining
   client. See
   [Mod list from the login handshake](#mod-list-from-the-login-handshake).
   A Storm version skew between client and server (reported by the UDP query)
   logs a warning. The client side of that comparison is the core the game will
   actually run: the workshop item's `storm-<pz>_<storm>.jar` name, overridden
   by the CDN-published core version when it is strictly higher for the same PZ
   build (same rule as the bootstrap's `StormCoreUpdate`; `-SNAPSHOT` items are
   never overridden).
3. **Steam workshop pre-update** — the server publishes its required workshop
   item ids (`WorkshopItems` in `server.ini`), read via the sources above.
   Before
   launching, the launcher asks the running Steam client to subscribe + update
   each item via Steam's own UGC API (the platform's `steam_api` library bound
   through `java.lang.foreign` — no SDK, no writes into steamapps; Steam
   manages its own content dir). **Storm's own workshop item is always first
   in that list**: clients get Storm from the workshop by default — a client
   with no Storm at all subscribes and downloads it, an outdated one is
   refreshed — even when the server publishes no items of its own. Items are
   brought to the exact state the game's join gate demands
   (`Subscribed|Installed`, no update pending), so the in-game "workshop
   items" download screen never appears and joins don't wedge on locked
   files. The UI offers two join modes. **Join Server Force Mod Updates**
   (the default — double-clicking a server uses it, as does headless
   `--join`): every item gets a real `DownloadItem` call and the launcher
   waits for Steam's per-item download result callback — Steam's cached item
   state is stale from the moment a new version is published until Steam
   happens to re-poll, so trusting `GetItemState` alone would happily report
   an outdated item as current. **Join Server** (fast path): one batched
   `GetPublishedFileDetails` request covers every installed and required item;
   items whose published `time_updated` equals the acf install timestamp — the
   game's own join-gate comparison — are proven current and only get an
   instant local `GetItemState` check (the subscribed/installed bits are user
   state, not the stale cached metadata), escalating back to the full
   `DownloadItem` confirm if anything is off. Only changed, never-installed,
   or hidden items pay the per-item Steam round-trip — hidden workshop items
   are invisible to the anonymous Web API (`result` 9) but the game's
   logged-in join gate still sees and timestamp-checks them, so "no published
   details" never counts as proven current. Either mode runs in a child JVM
   with cwd = game dir (where `steam_appid.txt` lives); Steam not running
   degrades gracefully to the vanilla in-game flow.
   When the server's own item list is unreachable (no UDP reply, no login
   probe),
   the launcher still pre-updates **every installed workshop item whose
   published version diverged from the local install** (`WorkshopStaleScan`):
   local install timestamps come from Steam's
   `steamapps/workshop/appworkshop_108600.acf`, published timestamps from the
   anonymous `GetPublishedFileDetails` Web API, and the comparison is the same
   `!=` the game's `ConnectToServerState.WorkshopConfirm` uses to force its
   "install workshop updates" dialog — so anything that dialog would catch is
   already fresh before the game boots. Items the player never installed are
   the one remaining first-join case the in-game subscribe flow still covers.
   (An explicitly configured bootstrap dir outside any workshop item turns the
   Storm self-update off — a pinned custom install is not fought.)
   Two guards run beyond the timestamp comparison, because Steam has been
   observed committing a new install timestamp **without writing the
   release's bytes** — a state every timestamp gate (the stale scan, the
   per-item Steam confirm, the game's WorkshopConfirm) calls current while
   the server's join-time file checksum kicks the client.
   **Byte-total check** (`ContentSizeCheck`): after the update pass, each
   required item's on-disk byte total is compared against the `size` Steam
   recorded in the acf at install time; a mismatch that survives spaced
   re-reads (so an acf commit still in flight never triggers it) forces the
   full repair — delete the content dir, cycle the subscription, real
   re-download — and a mismatch that survives even that cancels the join
   instead of launching into a guaranteed kick. Verified items are cached per
   `(timeupdated, size)` in `size-check.properties`, so the tree walk reruns
   only after Steam commits new install metadata.
   **Checksum-kick handoff** (`JoinFailureHandoff`): when a join still dies
   at the server's file checksum, Storm-core client Java
   (`StormChecksumKickNotice`) records the rejected file in
   `<home>/Zomboid/storm/launcher/last-join-failure.properties` and tells the
   player, directly below the vanilla kick message, that the launcher will
   repair it. The next launcher join maps that path to the owning workshop
   item and — when this server requires the item — forces the same full
   repair before launching. A record naming an item the server does *not*
   require points at a local mod shadowing a server file; that is logged and
   the record kept for a join to the server it belongs to (expiring after 14
   days).
   **Offline acf repair** (`WorkshopAcfRepair`): when either repair finds
   Steam not running (the Steamworks child's `EXIT_STEAM_UNAVAILABLE` —
   SteamAPI_Init fails exactly when no client is up), the content directories
   are already deleted, and a surviving install record pointing at them would
   make the next Steam start verify the *entire* workshop depot (hashing every
   installed item — ages on a big mod set). So the launcher strips those
   items' blocks from `appworkshop_108600.acf` (both `WorkshopItemsInstalled`
   and `WorkshopItemDetails`, backup kept as `.storm-backup`), cancels the
   join, and tells the player to start Steam — which then downloads just
   those items fresh — and press Join again. The edit is gated on that exit
   code because Steam rewrites the acf from memory on exit: editing under a
   live client never sticks. Records are only stripped for items whose
   content is actually gone.
4. **Full auto-join (optional)** — with a username (and optionally a saved
   account password) on the profile and *Auto-connect* ticked, the launcher
   writes a one-shot credential handoff
   (`<home>/Zomboid/storm/launcher/autojoin.properties`, `java.util.Properties`
   format), passes its path to the game JVM as `-Dstorm.autojoin.file=<path>`,
   and suppresses the vanilla `+connect` args. Storm-core client Java
   (`io.pzstorm.storm.client.LauncherAutoJoin`) reads and immediately deletes
   the file at the first main menu — credentials never linger — then fills the
   vanilla `ServerConnectPopup` and starts the connect through
   `ConnectToServer` with `doHash=false`, exactly like the in-game browser's
   saved-credentials join: the handoff password is the game's **stored form**
   (BCrypt over MD5-hex with PZ's fixed salt, `PzPasswordHash`), never the
   plaintext. Clicking the popup's own CONNECT button instead would apply
   `doHash=true` and double-hash a stored credential into a guaranteed
   "incorrect password". Zero clicks from launcher to in-game. Because the
   handoff only fires when the property is present, a stale file can never
   auto-join a manually started game; the launcher also deletes handoffs older
   than ten minutes on startup. Any missing prerequisite falls back to the
   pre-filled popup flow. **Requires client Storm ≥ 2.5.1** (the first version
   whose client Java ships `LauncherAutoJoin`): against an older installed
   Storm the launcher does not arm the handoff — arming it would strand the
   player at the main menu with the `+connect` args suppressed and nobody
   consuming the file — and instead falls back to the vanilla `+connect` flow.
5. **Game launch** — on Windows, spawns `ProjectZomboid64.exe` from the game
   directory (which hosts the JVM in-process via `jvm.dll` and reads
   `ProjectZomboid64.json` for its own mainClass, classpath, and base vmArgs);
   elsewhere, and when the user has pinned a custom *JVM path* in Settings,
   builds the java command directly from `ProjectZomboid64.json` (mainClass,
   classpath, vmArgs, windows overlays) and spawns `java` instead. Going through
   the exe on Windows preserves its **"System DPI Aware"** process manifest —
   `jre64/bin/java.exe` declares **Per-Monitor V2**, so a direct spawn reports
   different pixel dimensions on any fractional-scale display and blows up
   moodle/sidebar auto-sizing and the in-vehicle zoom. Either way, appends the
   Storm agent flags, `-Dstorm.experimental.clientperf=true`
   (Storm's experimental client performance patches are **on by default**;
   untick *"Experimental client performance fixes"* in Settings or pass your
   own `-Dstorm.experimental.clientperf=…` to override),
   `-Dstorm.launcher.mods=<dir>` when a downloaded mod build is higher than its
   Workshop copy (see
   [Mod updates: the CDN channel](#mod-updates-the-cdn-channel)),
   `-Dstorm.experimental.lazytiles=true` while *"Lazy tile loading
   (experimental)"* is ticked (**on by default**; Storm then loads tile-pack
   pages when they first come into view instead of all at join — see
   [what Storm changes](what-storm-changes.md#client-side-behavior)),
   `-Dstorm.join.file=<path>` when *Client mods* lists any mod (the file
   carries their ids, see [Client mods](#client-mods)), `-Dstorm.vulkan=true`
   while *"Vulkan renderer"* is ticked (see
   [Vulkan renderer](#vulkan-renderer)),
   a managed `-Xmx` replacing the game json's stock 3 GB heap (*Game memory*
   in Settings, identical on all three OSes: *Automatic* — the default —
   allocates half the system RAM plus 1 GB, capped at 9 GB, and shows the
   resulting size next to the checkbox; untick it for a manual 4–32 GB value;
   an explicit `-Xmx` among the user JVM args wins and suppresses the managed
   one; the managed heap also gets a matching `-Xms` plus
   `-XX:+AlwaysPreTouch` so the whole heap is committed and faulted in at
   launch — a size the machine cannot back fails at startup with a clear
   allocation error instead of a native OOM hours into a session; an explicit
   user `-Xms` suppresses that pair),
   any user JVM args, then the program args: any user game args (*Global
   game args* in Settings plus the server's *Extra game args*, e.g.
   `-debuglog=ModelManager,Shader,Clothing`) and — unless the
   auto-join handoff is armed — the vanilla `+connect host:port`
   (`+password <serverPassword>`) args, then spawns the JVM with the game
   directory as working directory. On linux/mac the launcher exports the same
   loader environment vanilla's `projectzomboid.sh` would (`LD_LIBRARY_PATH`
   with `natives/`, the game dir and the bundled JRE's lib dir, plus the
   `libjsig`/`libPZXInitThreads64` preloads on linux; `DYLD_LIBRARY_PATH` on
   mac) so transitive native dependencies resolve for a direct JVM spawn.
   Game output is captured to `<home>/Zomboid/storm/launcher/logs/game.log`.
   A launch closes any game the launcher started earlier and that is still
   running, because two instances fight over the Zomboid directory and a
   leftover one file-locks the workshop update. In the UI the launcher asks
   first (*Keep waiting* / *Close it and start again*) and shows how long ago
   that game started, since a slow machine can stay windowless for minutes
   while the game boots. Headless `--join` closes it without asking. The
   launcher closes when the game it started exits on its own, but not when it
   closed that game itself for a relaunch.

Vanilla PZ behavior notes:

- `+connect` requires exactly `ip:port`; the game consumes it after the main
  menu loads and opens the connect popup. Vanilla has **no CLI for account
  credentials** — that is why the auto-join path goes through Storm's client
  Java instead, which drives the same popup with the credentials filled in.
  Without auto-join, the first join of a new server needs one manual CONNECT
  click in-game.
- The account password is saved **in the game's own saved-server database and
  only when "Save account password" is ticked** — the same `isSavePassword`
  opt-in the in-game connect popup uses, so both UIs always agree. Unticking
  it clears only the opt-in flag; a password the game stored for its own use
  is left alone. `launcher.json` never contains passwords.
- The database never holds the plaintext: the game stores
  `PZcrypt.hash(ServerWorldDatabase.encrypt(password))` (BCrypt over MD5-hex,
  fixed salt) and the server compares that string byte-for-byte at login. The
  launcher hashes a typed password into that form on save
  (`io.pzstorm.launcher.PzPasswordHash`, BCrypt borrowed from
  `projectzomboid.jar` like the SQLite driver) and re-hashes any raw value an
  older launcher left in the database on load — a raw stored password fails
  every saved-credentials login until healed.
- Steam mode comes from the game's own vmArgs (`-Dzomboid.steam=1`); the
  launcher is Steam-only — non-Steam servers are not supported.
- Workshop pre-update **subscribes** the player's Steam account to the
  server's items — the same thing the vanilla join flow does for unsubscribed
  items, and required by the game's join gate, which checks for exactly
  `Subscribed|Installed`. Bonus: Steam then keeps those items updated by
  itself whenever the game isn't running.

## Self-update: the staging loop

The launcher ships *inside* the Storm workshop item
(`<item>/mods/storm/launcher/`), and Steam fails an entire item update when
*any* file in the item dir is held open — even a byte-identical one. A JVM
holds its `-jar` open for the life of the process, so a launcher running in
place could never update the very item it ships in. Updating is not optional:
servers reject version-skewed clients.

So the launcher never runs from the item. `LauncherStage` re-enters the item's
own front door until the item stops changing:

```
[item jar]    copy self to <home>/Zomboid/storm/launcher/stage/<hash>/,
              exec the copy, exit            (holds the item; no Steam calls)
[staged jar]  wait for the parent to die  →  DownloadItem on the own item
                                             (zero open handles in the item)
              item's launcher jar == own jar →  settled: run normally
              differs                        →  exec the item jar again, exit
```

While a staged launcher checks its item, the UI is a single message —
*"Checking for updates and restarting..."* — so the window vanishing on a
restart hop is explained before it happens; the settled launcher then opens
the normal window (or continues a headless `--join`).

Design points:

- **Each version stages itself.** The restart goes through the *item's* jar
  rather than copying the new jar from the old process, so old code never
  needs to know what a newer launcher ships.
- **The loop condition is a content hash**, not Steam's per-item result —
  Steam reports "updated" even when nothing changed on disk. Three hops
  without converging logs a warning and continues on the current version.
- **Stage dirs are content-addressed** (`stage/<sha256-prefix>/`), so staging
  is idempotent, racing instances converge on the same copy, and everything
  but the running copy is swept at the next settle.
- **Identity survives staging.** The staged copy resolves "which item is
  mine" (own-item-first update order, steamapps discovery, game-dir
  detection) through the `--staged-from` origin, not its own location —
  otherwise a launcher staged from the dev or staging item would quietly
  pre-update prod.
- **"Inside the item" is decided by path segments, case-insensitively.**
  `LauncherConfig.workshopItemIdOf` walks the own-jar path for
  `content/108600/<id>` and compares each segment with `equalsIgnoreCase`.
  Windows accepts any spelling of `Content` or `SteamApps` in a Launch Options
  or shortcut path, and a case-sensitive match there silently skipped staging
  — and with it every self-update — for launchers started that way (1.2.7).
  The first launcher.log line of every run prints the own-jar path and the
  staging decision, so a stuck version is visible in the log.
- **Repo/dist builds never stage and never restart** — an explicit custom
  install is not fought; those keep the join-time update flow only.
- **Failure degrades to today's behavior.** If staging is impossible
  (antivirus, full disk) the launcher runs in place with a warning and skips
  self-update; if Steam is unreachable the join proceeds and the server's own
  version gate has the last word. The game itself still maps
  `bootstrap/agentlib.dll` while running, so item updates keep requiring the
  game to be closed — the loop only guarantees the *launcher* is never the
  thing in the way.

## Self-update: the CDN channel

Launcher releases are decoupled from workshop publishes: the launcher has its
own version (`launcherVersion` in `gradle.properties`, shown in the window
title and by `--version`, independent of the Storm/game version) and its own
release channel. The header also shows the Storm core version the game will
load, resolved the way the bootstrap resolves it (`StormInstallVersion`): the
workshop item's newest `storm-<pz>_<storm>.jar`, or the CDN-staged core under
`~/Zomboid/storm/core/stage` when that is strictly newer and the item is not a
SNAPSHOT. Hover the label for the jar path. The launcher downloads a newer
CDN core into that stage dir itself (`StormCorePrestage`, same rule and same
`stage/<sha256-prefix>/storm.jar` layout as the bootstrap's `StormCoreUpdate`)
on a background thread at startup and again in every join right after the
workshop pre-update, and the label is re-read after each, so it shows the new
version before the game has booted on it. The bootstrap then finds the staged
jar by hash and skips its own download. The launcher never sweeps the core
stage dir, because a running game maps its jar. The launcher's own channel is an
S3 object behind CloudFront at
`https://guspuffy.com/storm/launcher/storm-launcher.jar`.

Publishing a release is one task:

```
./gradlew :launcher:deployLauncher
```

which runs the tests, uploads the jar to `s3://guspuffy.com` (us-east-1) with
the jar's SHA-256 and `launcherVersion` attached as object metadata — surfaced
to clients as `x-amz-meta-sha256` / `x-amz-meta-version` response headers —
and invalidates the path on CloudFront distribution `E1BN2YPHZPOE9D`, so the
next launcher start anywhere sees the new build. It needs an AWS CLI with
`s3:PutObject` on the bucket and `cloudfront:CreateInvalidation` on the
distribution.

On the client, the CDN check (`CdnUpdate`) runs *in addition to* the workshop
loop, right after it settles, and costs one HEAD request:

- Own jar's SHA-256 **equals** the published `x-amz-meta-sha256` → this is the
  released build; settled — even when the workshop item still ships an older
  launcher (the CDN only ever publishes upgrades over the item; converging
  with the item as well would bounce between the two sources forever).
- Published `x-amz-meta-version` is **strictly higher** (dotted-numeric
  compare) than the running version → download into the same content-addressed
  stage area (`stage/<sha256-prefix>/`), verify the bytes hash to exactly the
  published metadata, and restart into the copy with `--cdn-updated` (the
  chain already ran the workshop update once) and the `--staged-from` identity
  preserved. A stale CDN object never downgrades a newer workshop launcher.
- Anything else — no network, 404, missing metadata, hash mismatch, version
  garbage — is soft: log and continue on the current version. The same
  `MAX_HOPS` budget bounds CDN restarts, and a download that fails
  verification is never executed.

The workshop item keeps shipping a launcher jar as the front door (the
bootstrap agent spawns it, and Storm-only players still get it from Steam);
the CDN just means a launcher fix no longer waits for — or forces — a
workshop item publish. Tests point the check elsewhere with
`-Dstorm.launcher.updateUrl=<url>`; repo/dist builds never stage, so they
never CDN-update either.

## Client mods

*Client mods* in Settings lists Storm mods that load on this client on every
server and on a plain start. No server has to list them. Each line holds a
Workshop item id, then a mod id, for example `3849289731 vulkan-renderer-b42`.

| Step | What the launcher does |
|---|---|
| Join or plain start | Subscribes to and downloads each Workshop item that is missing. A plain start also checks each item for a newer version. A failed download never stops the launch, and the game then starts without that mod. |
| Join | Adds the mods to the CDN channel's mod list, so a higher CDN build replaces the Workshop copy on every server. |
| Launch | Writes `storm.workshop.mods.client=<id;id;…>` into the join handoff file, which makes Storm load those mods next to the server's. A plain start writes the file too. Your own `-Dstorm.workshop.mods.client=…` wins. |

Storm loads only a client mod's java. The game's own mod list still comes from
the server, so the game loads none of the mod's `media/` files and the server's
Lua checksum is not affected. A mod that needs Lua ships it inside its jar.

The client mod list needs Storm 2.17.11 or newer. On an older Storm the launcher
leaves the list out, warns, and the game starts without the mods.

### Vulkan renderer

*"Vulkan renderer"* in Settings adds the client-only Vulkan renderer mod
(Workshop item `3849289731`, mod id `vulkan-renderer-b42`) to the client mods and
passes `-Dstorm.vulkan=true`, which starts the engine. Your own value for that
flag wins. The option is off by default.

Opening Settings starts the game's JVM with `--vulkan-probe`, which asks the
system Vulkan loader for every graphics card. The checkbox is locked when no
card supports Vulkan 1.3. A discrete card with 4 GB or more is labelled a good
match. A Mac is judged by its processor, because macOS has no system loader.

The launcher runs the same check when its window opens. When the card is a good
match, the option is off and the installed Storm can load client mods, the
launcher asks whether to turn the renderer on. Either button ends the offer,
and the option stays in Settings. Closing the popup without choosing makes the
launcher ask again at the next start.

## Mod updates: the CDN channel

A Storm mod can ship newer builds than its Workshop item without a Workshop
publish or a server restart. The mod's `mod.info` names the source.

```
stormSource=https://guspuffy.com/storm/mods/<mod id>/
```

The Workshop copy stays a normal, complete mod. The game ignores the line.

### Which copy loads

The highest `modversion` wins. The Workshop copy wins a tie.

| Start | Candidates |
| --- | --- |
| Join | The Workshop copy, the downloaded builds and the build on the CDN |
| Plain start | The Workshop copy and the downloaded builds. Nothing is fetched. |

- A join covers the mods in the server's `Mods=` that the launcher finds in the
  server's Workshop items. When the item list is empty it searches every
  installed item.
- A plain start covers every installed Workshop item. A downloaded build needs
  the Workshop copy to be installed.
- The launcher skips and logs a mod that has a copy in `~/Zomboid/mods` or
  `~/Zomboid/Workshop`.
- A Workshop copy without a jar loses to any build.
- A Workshop copy whose `modversion` is not a dotted number always loads.
- `ModChannel` runs after the Storm core prestage. It passes the winners as
  `-Dstorm.launcher.mods=<dir>`, which Storm catalogs last and does not gate.
- A `-Dstorm.launcher.mods` in the player's own JVM args wins.
- Storm loads jars from that folder. The game still reads Lua, scripts and other
  media from the Workshop copy, so the join checksums do not change.

### Manifest

`https://guspuffy.com/storm/mods/<mod id>/manifest.json`

```json
{
  "id": "example-b42",
  "builds": [
    {
      "version": "1.0.1",
      "pz": "42.22.2",
      "minStorm": "2.16.0",
      "platform": "windows-x64",
      "files": [{"path": "42/example.jar", "sha256": "<hex>", "size": 12345}]
    }
  ]
}
```

| Field | A build suits the player when |
| --- | --- |
| `pz` | It equals the PZ version of the Storm that will load |
| `minStorm` | It is not above the Storm version that will load, staged core included |
| `platform` | It is `any`, or it names the game JVM, for example `windows-x64`, `macos-arm64` or `linux-x64` |

`files` lists the whole mod folder. Each file is served at `files/<sha256>`.

### Trust

- The prefix `https://guspuffy.com/storm/mods/` is compiled in. The source must
  be that prefix plus the mod's own id.
- Redirects are refused.
- The manifest carries no URLs, and its `id` must be the mod id.
- File paths must stay inside the mod folder.
- A download stops at its declared size and must match its SHA-256.
- The finished folder must hold a mod with that id, that version and a jar.

### Failures

A failure never stops the launch. The launcher gives up on a manifest after 8
seconds and on a build after 2 minutes.

| Failure | Result |
| --- | --- |
| No network, an error status, or a reply that is not a manifest | The Workshop copy or a higher downloaded build loads |
| Wrong hash, size or content | Same, and the recorded build is kept |
| Damaged file in the store | That build does not load. The next join downloads the file again. |

### Store

| Path under `<Zomboid>/storm/mods` | Holds |
| --- | --- |
| `files/<sha256>` | Each downloaded file once. A file that no record names is deleted after a day. |
| `builds/<id>/<pz>_<platform>.json` | The last complete build. It is written after its files are verified. |
| `sets/<hash>/<id>/` | The folder that the game reads. It is verified at each launch and deleted after 7 unused days. |

### Publish

Publishing is a task in the mod's own repo. `project-zomboid-java-mod-private`
has `deployModCdn`.

## Workshop query over UDP

The launcher's primary source for the workshop list needs no extra port open:
it asks over the game's own UDP transport, before anything logs in.

- **Wire format** — a Storm-only packet pair carried inside PZ's normal user
  packet framing (`byte 134`, then a `short` id). Ids `0x7A17` (query) and
  `0x7A18` (reply) sit far above the vanilla `PacketType` ordinal range, and
  the payload starts with the magic `"STMQ"` plus a protocol version. Constants
  live in `io.pzstorm.storm.query.StormQueryProtocol`.
- **Server side** — `ServerQueryPatch` puts `StormQueryResponder` at the top of
  `GameServer.addIncoming`. That is deliberately *ahead* of vanilla's login
  gate, which force-disconnects any not-yet-logged-in connection that sends
  anything outside a five-packet allowlist; it also sidesteps vanilla's
  unknown-id path, which leaks the pooled `ZomboidNetData` it allocated. The
  reply carries the workshop item ids, the server mod ids, the Storm and game
  versions, the server name, and the player counts — all of it already visible
  to anyone who can join. Replies are capped per connection and the whole
  handler fails soft.
- **Client side** — the launcher may not touch PZ classes, and RakNet's
  connected layer (MTU, reliability, split-packet reassembly) plus PZ's BCrypt
  password hashing are not worth reimplementing. So the query runs in a child
  JVM on the game's own classpath: `io.pzstorm.storm.query.StormQueryClient`
  (in Storm core), which drives PZ's own `UdpEngine` and prints `key=value`
  lines that `io.pzstorm.launcher.ServerQuery` parses. It never logs in, so it
  never occupies a player slot.
- **Which port** — a Steam-mode server holds `DefaultPort` with its Steam
  socket and answers raw RakNet on `UDPPort` (conventionally `DefaultPort + 1`);
  a `-nosteam` server answers on `DefaultPort` itself. The child tries both, so
  the profile only needs the port players already type.
- **Degradation** — no Storm on the server, an older Storm, or a blocked port
  all end as "no reply", and the game's own in-game workshop flow still runs.

The result feeds the workshop pre-update and the Storm version-skew warning.

## Mod list from the login handshake

The UDP query needs Storm on the server. Against a stock server — or one
whose Storm predates `StormQueryResponder` — it goes unanswered, and
`WorkshopStaleScan` can only refresh items that are already installed. That
leaves the case a first-time player actually hits: **items the server requires
and the player has never had.**

Every PZ server already sends that list to every client that logs in. It is the
`ConnectionDetails` payload — server name, map, player cap, then the workshop
ids with their published timestamps, then the mod ids — pushed as a
`RequestData` transfer right after login. So the launcher's last source is a
real login: `io.pzstorm.storm.query.ServerModListProbe` (Storm core) in a child
JVM, driven by `io.pzstorm.launcher.ServerModList`.

- **It is a real client.** Steam mode, PZ's own `UdpEngine`, a real
  `LoginPacket` carrying the account password in the game's stored form
  (MD5-hex, then BCrypt with PZ's fixed salt — the launcher hands it over
  already hashed, `PzPasswordHash`; the probe must not hash again). Anything
  else and the server answers `InvalidUsernamePassword`. It disconnects the moment the payload is complete,
  so it holds a slot for a few seconds, not a session.
- **It suppresses the client half it does not need.** The probe's `UdpEngine`
  subclass overrides `connected()`, which in vanilla fires a voice-connect
  request and the automatic login; `askPing`/`sendQR`/`askCustomizationData`
  stay false. Login is then sent by hand.
- **Credentials go over stdin** as `java.util.Properties`
  (`accountPassword`, `serverPassword`), never as arguments — arguments are
  visible in every process listing on the machine. The child reads stdin to
  end-of-stream, so the launcher must close the pipe.
- **Steam-mode traps, all three found by live failure** (they are cheap to
  re-break):
  - The Steam handshake only advances while `SteamUtils.runLoop()` is pumped —
    vanilla pumps it per frame. Blocking on a latch without pumping looks
    exactly like a dead server ("RakNet handshake timed out").
  - `RakNetPeerInterface.connectionStateChangedCallback` fires
    `LuaEventManager.triggerEvent` when it runs on the thread that called
    `RakNetPeerInterface.init()` — which NPEs with no Lua environment. The probe
    calls `init()` on a throwaway thread so the callback always takes its
    off-main branch, which only logs and still calls `connected()`.
  - In Steam mode the native callback reaches the engine through
    `GameClient.instance.udpEngine`, not through whichever engine owns the
    socket, so the probe assigns itself there.
- **Chunked payload.** A heavily-modded server's list arrives as ~2.3 MB in
  1024-byte `PartData` frames; the server bursts 200 KB then waits for an ACK. The probe ACKs
  mid-transfer only — vanilla's `RequestDataManager.ACKWasReceived` walks its
  request list with an `i <= size` bound and throws server-side if an ACK
  arrives after the transfer is done.
- **Failures are all soft**: no username on the profile, no Steam, wrong
  password (`AccessDenied`/`Kicked` are reported and dropped), no Storm jar to
  run. Each ends as "no mod list" with the game's own workshop flow still to
  come. And nothing is trusted without the child's `STORM_MODLIST_OK` marker,
  so a child that crashes halfway through printing can never read as "this
  server requires no mods".

Ordering in `JoinFlow.serverWorkshopItems`: UDP query → login probe, the probe
only if the query produced nothing. The probe is last because it is the only
one that costs a login. Its ids are unioned with `WorkshopStaleScan`'s,
which still runs: the server states what it needs, the scan catches everything
else on disk that Steam has since republished.

## Player setup

The launcher ships inside the Storm workshop item:

```
steamapps/workshop/content/108600/<storm id>/mods/storm/launcher/StormLauncher.bat
steamapps/workshop/content/108600/<storm id>/mods/storm/launcher/StormLauncher.sh
steamapps/workshop/content/108600/<storm id>/mods/storm/launcher/storm-launcher.jar
```

Run `StormLauncher.bat` on Windows or `sh StormLauncher.sh` on linux/mac
(both use the game's bundled JRE; Steam does not preserve the execute bit, so
invoke the shell script through `sh`). Add a server, Join. Paths (game dir,
bootstrap dir, JVM) are auto-detected on all three platforms — including the
linux/mac depots that nest the game in a `projectzomboid/` subdirectory and
the macOS JRE bundle layout; override them in Settings if needed. Config
lives at `<home>/Zomboid/storm/launcher/launcher.json`; the launcher log at
`<home>/Zomboid/storm/launcher/logs/launcher.log`.

### Starting from Steam

Make Steam's Play button open the launcher: right-click Project Zomboid →
*Properties…* → *General* → *Launch Options*, and paste the Storm agent line
for your OS (workshop item `3670772371`):

```
Windows: -agentpath:../../workshop/content/108600/3670772371/mods/storm/bootstrap/agentlib.dll=storm-bootstrap.jar --
Linux:   -javaagent:../../../workshop/content/108600/3670772371/mods/storm/bootstrap/storm-bootstrap.jar --
macOS:   -javaagent:../../../../../workshop/content/108600/3670772371/mods/storm/bootstrap/storm-bootstrap.jar --
```

This is the same paste that has always enabled Storm, and it stays the
recommended one: the paths are **relative to the game directory**, so one line
works for every player no matter which drive their Steam library lives on.
What changed is what it boots. At JVM startup — before any game code runs —
the bootstrap agent spawns `mods/storm/launcher/storm-launcher.jar` from the
same workshop item (passing `--parent-pid` so the launcher waits for the
agent-mapped files to be released before touching Steam) and exits the game
process. The launcher does its update work and starts the real game with
`-Dstorm.launcher.handoff=false`, which tells the agent in that JVM to boot
straight into the game. Fail-soft: on a server JVM (`-Dstorm.server=true`), or
if the launcher jar is missing or won't spawn, the agent boots the game with
Storm directly, exactly as before the launcher existed. Early hand-off output
lands in `<home>/Zomboid/storm/launcher/logs/handoff.log`.

To keep the old direct boot (game with Storm, no launcher), put the opt-out in
front of the agent flag in the same paste:

```
-Dstorm.launcher.handoff=false -javaagent:… --
```

The `%command%` interposition form still works as an alternative (absolute
path required, so it is per-machine):

```
"<steam library>\steamapps\workshop\content\108600\3670772371\mods\storm\launcher\StormLauncher.bat" %command%
```

With `%command%` present, Steam runs the quoted program **instead of** the
game, appending the vanilla game command — which the launcher deliberately
ignores (it builds its own command from the game's json and starts the game
itself when you hit Join). Insert `--join <server>` before `%command%` to skip
the UI and go straight to a saved server. Two caveats for both forms: Steam's
green "In-Game" status follows the process it launched, not the game the
launcher spawns, and accepting a Steam invite bypasses Launch Options entirely
(see above).

Alternatively, *Add a Non-Steam Game* pointing at `StormLauncher.bat` gives
the launcher its own library entry; the game still authenticates through the
running Steam client either way.

## Terms of Use & Privacy Policy

The launcher will not launch the game, talk to Steam, or go on the network
until the player has accepted the current Terms of Use & Privacy Policy. The
document is `launcher/src/main/resources/privacy-policy.txt`;
`PrivacyPolicy` loads it and `TermsDialog` shows it. On first start
the consent dialog blocks the UI (and a `--join` from Steam Launch Options)
with a "read and agree" checkbox; declining exits with status 3. Acceptance
is recorded in `launcher.json` as `termsAccepted` (`version`, `sha256`,
`acceptedAt`).

The identity that gates the launcher is the **SHA-256 of the normalized
document text**, not the `Version:` header, so *any* edit to the file —
including one nobody remembered to version — re-prompts every player with
"the terms have changed" wording on their next start; the header line is
purely for humans reading the acceptance record, so keep it in step with real
revisions. The *Privacy* header button re-opens the accepted document
read-only. A JVM with no display cannot prompt: scripted `--join` runs accept
once with `--accept-terms` (prints the document, records acceptance, exits).

The same file is copied into `storm.jar` by the core project's
`processResources` and logged at every Storm JVM boot by `StormPrivacyNotice`
(see [Privacy notice](server-configuration.md#privacy-notice)),
so dedicated-server operators — who never see the launcher dialog — get the
notice in their server log.

## Join timeline

Every client JVM times its path from launch to the first in-game tick and prints
one table when the join ends (in game, connect failed, or back at the main
menu). Lines carry the `[StormJoinTimeline]` tag in `storm/main.log` and in the
vanilla `DebugLog`.

| Source | Marks |
| --- | --- |
| Launcher (`JoinTiming`) | Process start, join start, server requirements, workshop stale scan, Steam workshop update, auto-join handoff, content fingerprint. Passed as `-Dstorm.join.launcherTimeline`. |
| `StormLauncher` | Game process start, Storm main entered, transformers applied, mods registered, hand-over to the game. |
| Lua events | `OnGameBoot`, main menu, `OnConnectionStateChanged`, `OnResetLua`, `OnConnected`, map load events, `OnCreatePlayer`, `OnGameStart`. |
| Sampler (10 ms poll) | Game state changes, `ConnectToServerState` steps, loading-screen text, loader thread start and finish, RakNet connection, checksum state, first in-game tick. |
| Storm TCP join stages | Channel established, login, login queue, checksum, request data, player profiles, first chunk, fast ResetLua. |

The table lists each mark with its offset from the first mark and the time since
the mark before it. A second block ranks the slowest steps.

`-Dstorm.join.profile=true` (launcher: extra JVM args) also samples the stacks of
the boot thread, the game thread and the loader thread on every poll, and prints
a call tree per game state after the table. The tree keeps `zombie.*` and
`io.pzstorm.*` frames plus the innermost frame, and hides branches under 2% of
the state's time.

## Hitch monitor

`-Dstorm.client.hitches=true` (launcher: extra JVM args) records every in-game
frame that runs far longer than the frames around it. Reports go to
`<STORM_LOG_DIR>/storm/hitches.log` (25 MB cap, one rolled archive).

| Part | Behavior |
| --- | --- |
| Frame clock | `OnTickEvenPaused` fires once per in-game frame on the game thread. The gap between two of them is one frame. |
| Hitch rule | A frame is a hitch at 50 ms or twice the typical frame, whichever is longer. `-Dstorm.client.hitches.thresholdMs=<n>` changes the 50. The typical frame is a moving average, so a lasting slowdown stops counting as a hitch. |
| Stack samples | A watchdog thread samples the game thread (`MainThread`) and the render thread (`main`) every 2 ms, and only while a frame is at least 20 ms and 1.5 typical frames in. Frames on time cost one clock read. |
| Render clock | The render thread can stall inside a game frame that ends on time, and that stall stops every generated frame. While in game, the watchdog queues a probe on the render thread's invoke queue and wakes the thread the way a frame pacer does. A probe that waits 8 ms or longer becomes a `RENDER` report. `-Dstorm.client.hitches.renderThresholdMs=<n>` changes the 8. Sampling starts at a third of the threshold and no earlier than 4 ms. |
| Lua frames | Each sample taken inside Kahlua also records the running Lua function and the event callback it started from, with the workshop id and mod path. |
| JVM events | An in-process JFR stream keeps GC cycles, GC pauses, ZGC allocation stalls, safepoint operations, lock waits, waits and sleeps on the two frame threads, file reads and writes over 5 ms, long JIT compiles, and CPU load. A report lists the events inside its frame. |

Each report starts with one line that can be counted with `grep`:

```
HITCH 212 ms typical=6.9 ms game=IsoChunk.doLoadGridsquare(71%) render=SpriteRenderer.waitForReadyState(96%) lua=... luaEvent=... pos=10712,9844,0 heap=1432/3072MB samples=88
```

A render stall starts with its own line:

```
RENDER 48 ms render=TextureID.generateHwId(82%) game=SpriteRenderer.pushFrameDown(60%) pos=10712,9844,0 heap=1432/3072MB samples=19
```

`game=` and `render=` name the deepest frame that holds at least half of that
thread's samples. `lua=` is the Lua function seen most often and `luaEvent=`
is the event callback it ran under. Call trees for both threads, the Lua functions and the JVM
events follow. A report is written 2.5 s after its frame so the JFR stream can
flush.

## Headless / scripting

```
java -jar storm-launcher.jar --list
java -jar storm-launcher.jar --accept-terms
java -jar storm-launcher.jar --print-launch <name|host:port>
java -jar storm-launcher.jar --join <name|host:port>
java -jar storm-launcher.jar --join <name|host:port> --user <username> --vm-arg <arg> ...
```

Several saved profiles can share a server (one per account). `--user` picks
the one with that username instead of the first match. With no saved match, a
`host:port` selector becomes an ad-hoc auto-connect profile carrying that
username. `--vm-arg` (repeatable) appends a JVM arg to this launch only. It
never reaches launcher.json, so the profile stays as saved. `--join` uses the
UI's "Join Server" mod check, so only stale items go through Steam.

`--print-launch` prints the exact command line (password masked) without
starting anything — useful for debugging launch problems. (It shows the
`+connect` form; a real `--join` with auto-join armed omits those args and
passes `-Dstorm.autojoin.file` instead, because Storm's client Java drives the
connect.) `--steam-update <ids…>` is internal — the child-process mode the
workshop pre-update spawns with cwd = game dir.

## Development

- Build: `./gradlew :launcher:jar` → `launcher/build/libs/storm-launcher.jar`
  (also copied into the workshop layout by `installStorm`).
- Test: `./gradlew :launcher:test`.
- Release: bump `launcherVersion` in `gradle.properties`, then
  `./gradlew :launcher:deployLauncher` (see
  [Self-update: the CDN channel](#self-update-the-cdn-channel)).
- Bootstrap resolution is workshop-first: an installed Storm workshop item
  (the item the launcher jar itself ships inside is tried first, then
  prod/stage/dev) always wins over the local-dev install under
  `~/Zomboid/Workshop/storm/…` — clients run the Storm that Steam downloaded,
  and the join flow keeps it current. The local-dev tree is only used when no
  workshop item is installed (the launcher then adds `-DstormType=local` so
  the bootstrapper finds its libs), or when the bootstrap dir is set
  explicitly in Settings.
- Hard rule reminder: the launcher itself must stay free of PZ classes — it
  only writes files and spawns a process. Anything that needs the game's
  runtime (Lua env, UI, world state) belongs in Storm-core client Java on the
  other side of a system-property or file handoff, like
  `io.pzstorm.storm.client.LauncherAutoJoin`.
