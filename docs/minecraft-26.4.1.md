# Upgrading CrabCraft to Java Edition 26.4.1

Use Java 25, [Paper 26.4.1 build 93](https://fill.papermc.io/v3/projects/paper/versions/26.4.1/builds/93)
**(beta)** and [Velocity 4.4.1](https://fill.papermc.io/v3/projects/velocity/versions/4.4.1/builds/1).
The Minecraft protocol is **779** and the world data version is **5141**.
26.4 clients use protocol 778 and 26.3 clients use 777. The plugin uses
version-specific server code. Stage every new Paper build before deploying it.

**Do not start the new server on the only copy of a world.** Stop all writers,
back up the worlds, player saves, configs, plugins, packs and PostgreSQL, and
test restoring them. Paper cannot downgrade a world once upgraded. Keep the
previous server and proxy JARs with the backup.

Isolate the rehearsal network. Point both plugins at disposable PostgreSQL
and Redis instances and remove external webhooks and tokens from copied
configs. A separate Redis instance matters because the stats channel
(`crabutilities:stats-push`) is shared across servers.

## Publishing seasonal statistics

Enable `stats-push.enabled` in `plugins/CrabUtilities/config.yml` on **one**
Paper server, the one holding the current world's player saves. Leave it off
on lobbies and archived worlds. On upgrade, Paper enables publishing wherever
the old `season` setting was non-empty unless the toggle already exists.
Check every backend before starting it. The old ID no longer selects a season.

Upgrade Velocity and Paper before changing seasons. Keep the Paper and database
clocks synchronised. Velocity checks the website's current season for each
snapshot and skips scans started before the switch. Older Paper versions
omit the scan time and their updates are skipped after the first switch.

1. Stop the old publisher before changing seasons. A fresh scan of an old
   world could overwrite the new world's statistics, awards and advancements.
2. In **Admin → Seasons**, create the season and choose **Set Current**.
3. Start the new world's publisher. Verify a player's statistics and
   advancements on the website.

If no season was current when Paper published, set one and run
`/crabutilities reload core` on the publisher to rescan all saves.

## Changes from 26.3

[Deep Freeze](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)
introduced the gameplay and network changes. The
[26.4.1 patch](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4-1)
also fixes issues in existing chunks, including missing hostile mobs,
underground rain and grey maps.

| Minecraft change | CrabCraft impact |
| --- | --- |
| Ice Caves, brittle ice, ice crystals, icicles, new brick and calcite sets | The web catalogues include the new blocks. Unverified players cannot crack brittle ice by walking on it. |
| Frostbites, ice balls and Freezing | Awards, biome progress, Bingo hints and advancement totals reflect the new rules. Restricted throws are blocked before Minecraft consumes the item. |
| Cold Sulfur Cube | This variant still counts as a Sulfur Cube. Existing kill totals continue to use `minecraft:sulfur_cube`. |
| Chest playlists and the Flurry disc | Custom tracks follow the new playlist, including ejection, single-disc repeat and chunk reload. |
| New login acknowledgements, SRV host properties and registry IDs | Update the proxy and Paper together. Check silent joins, Jade and accurate placement before admitting players. |
| Paper configuration and clock changes | Review the migrated settings and check that sleeping players get one announcement per shared clock. |

## Keep updates coordinated

Before publishing a stable release, disable `auto-update.enabled` on the
old Paper servers and Velocity proxy. Apply the setting with
`/crabutilities reload core` and `/crabutilitiesproxy reload`. The previous
updater selects releases by plugin version alone. It can stage the new plugin
on a 26.3 server before that server is ready. Check Paper's `plugins/update/`
and Velocity's `plugins/*.jar.staged` for pending CrabUtilities updates and
set them aside. Check any custom staging folder too. Paper now reads
`misc.update-folder` from `config/paper-global.yml`. An empty value disables
staging. Avoid manual downloads through the updater during cutover.

Keep automatic updates off during staging. Local Gradle builds use
`0.0.0-SNAPSHOT.local` and skip staging tagged releases. CI supplies its
own snapshot or release version with `-Pversion`. Only resume automatic
updates when all servers can run the latest stable build.

## Prepare old custom horns before first startup

Deep Freeze removed `minecraft:intentionally_empty`. Paper's data converter can leave that
reference in a custom goat horn's instrument. Minecraft then fails to decode
the item before a Bukkit listener can fix it. New horns use the inline sound
`crabutilities:silent_horn` with a range of zero. Earlier 26.4.1 test builds
used `crabcraft:silent`. Both inline events can be read without migration.
Leave both names undefined in any resource pack.

For each stopped 26.3 world that may contain CrabUtilities horns, run the
following from `apps/minecraft`. Replace the paths with absolute paths. The
world directory contains `session.lock`, `players/data` and the dimensions.

```sh
# Optional count and file list, with no replacements written
./gradlew :spigot:migrateHorns -Pworld=/backups/world

# Stage replacements outside the world in a new directory
./gradlew :spigot:migrateHorns -Pworld=/backups/world -PhornOutput=/staging/horns
```

- The tool requires a stopped world and a writable `session.lock`, even for a
  preview. Create the parent directory for the output first. The tool creates
  the output directory itself and refuses to reuse an existing one. It rejects
  symbolic links. It reads UUID-named player saves (`.dat` and `.dat_old`),
  chunk and entity regions, nested inventories, external chunks and saved
  structure templates under `generated/<namespace>/structure`. Each saved
  copy counts separately. Fallback files stay at their original paths.
  Damaged live saves stop the scan. Paper's temporary and archived corrupt
  files are skipped. Allow time for a full scan, scratch space for the
  largest region, and output space for changed regions.
- Only goat horns marked with `customdiscs:horn_remote` and using the old sound
  reference are changed. Check any third-party item storage, data pack
  templates and backups separately before restoring items from them.
- If the count is zero, no replacements are needed. Otherwise require a
  successful build and **no** `INCOMPLETE` file. Overlay the contents of the
  output directory on a separate stopped copy of that exact world, preserving
  all paths and any `.mcc` files. The output is a partial tree. Keep all the
  original files that have no replacements.
- Preview the merged copy again and confirm a count of zero. Open that copy
  on the new server. Test a horn in a chest and an inventory, including clearing
  its custom data and restoring its original instrument. Clearing an old horn
  with a missing or unknown original instrument key falls back to Ponder.
  Repeat on a fresh snapshot at cutover if the old world was used after the
  rehearsal.

## Build and install

```sh
cd apps/minecraft
./gradlew build
```

Install `jars/CrabUtilities.jar` on each Paper backend and
`jars/CrabUtilities-Velocity.jar` on Velocity. The Bingo test plugin
is for isolated test servers only. Optional integrations are installed
separately. Compile-time API versions alone cannot establish runtime support.

If you use custom discs, horns or CrabFM, review the
[media setup](../README.md#custom-discs-and-horns) before the first start.
Missing or blank `media.providers.yt-dlp-js-runtime` now enables automatic
Deno setup. Keep any existing HTTP proxy and cookie configuration private.
The server needs HTTPS access to GitHub for managed downloads. An explicit
runtime choice keeps Deno installation under operator control.

Allow up to 2 GiB per backend for the default disc cache or change
`media.discs.cache` in `modules/media.yml`. Only new or replacement links
are limited to YouTube and SoundCloud. Existing items need no URL migration.

| Integration | 26.4.1 deployment notes |
| --- | --- |
| PacketEvents | [2.15.1](https://github.com/retrooper/packetevents/releases/tag/v2.15.1) is the compile dependency and detects 778. Use a server build with [779 support](https://github.com/retrooper/packetevents/commit/6be44db815921f2a66b0f063afaf245518e01f86). The tested Spigot build is [2.15.2 snapshot 987](https://ci.codemc.io/job/retrooper/job/packetevents/987/), version `2.15.2+cad883308-SNAPSHOT`. |
| Simple Voice Chat | [Bukkit 2.6.28 beta](https://modrinth.com/plugin/simple-voice-chat/version/D1HSyonS) starts in Spigot compatibility mode on builds 92 and 93. Prefer a release including the [upstream 26.4.1 change](https://github.com/henkelmax/simple-voice-chat/commit/fb0c632bffb38c3d17d80742c1467625a636537e). Test voice with real clients before rollout. CrabUtilities compiles against API 2.6.27. |
| Jade | Test with 26.4.3 for [Fabric](https://modrinth.com/mod/jade/version/cyoM09gp) or [NeoForge](https://modrinth.com/mod/jade/version/TGzBmrcQ). Native Jade protocol v9 works independently of PacketEvents. |
| Nexo | The compile API is 1.31.0. [Upstream support](https://docs.nexomc.com/version-support) lists 26.4. Verify the licensed plugin and generated resource pack against this patch before enabling model merging. |
| Other optional plugins | Upstream lists [EssentialsX 2.22.1](https://modrinth.com/plugin/essentialsx/version/B0EYVC8h), [BlueMap 5.31 Paper](https://modrinth.com/plugin/bluemap/version/wTJt3v7t) and [InteractiveChat 2026.1.4](https://modrinth.com/plugin/interactivechat/version/84icvVsK) for 26.4.1. Check the specific plugins used on each server. |

PacketEvents snapshot 987 Spigot JAR SHA-256 is
`341a537d8085abf1741a115895f1da08f6332ce8c4b383186e2eccf5653efb08`.
If PacketEvents is absent or reports the wrong protocol, accurate block
placement, cross-version Jade item encoding and custom disc and horn interactions
stay disabled. Avoid installing a PacketEvents release that misidentifies the server.

### Translated clients and configuration changes

For networks that already accept older clients, confirm ViaVersion detects
**779** for each upgraded backend. The isolated test used
[ViaVersion 5.13.3 snapshot 1185](https://modrinth.com/plugin/viaversion/version/1pHnnvih)
and [ViaBackwards 5.13.3 snapshot 697](https://modrinth.com/plugin/viabackwards/version/NKCcX2ah)
on Velocity. Native 26.4.1 and translated 26.3 protocol clients joined together,
switched to another Paper server and back, queried polished calcite bricks
with Jade and negotiated accurate block placement. Both clients kept their
protocol when integrations reloaded during configuration.
This covers those exchanges only. Keep your existing client allowlist and
verify the client mods you actually support.

[Paper build 93](https://github.com/PaperMC/Paper/commit/287332f2c9591e54bba6373ba9e910f038fa77a2)
distinguishes a return to configuration from a disconnect. When another plugin
requests configuration, Jade restores the negotiated protocol only for the same
player on the same connection. Recheck the tooltip after returning to play and
after `/crabutilities reload integrations`. A new connection needs its own handshake.
`/jadehandshake` only repeats a completed handshake. If a player connected
while the integration was disabled, have them reconnect after enabling it.

## Upgrade the network and catalogue

1. Read [Paper's 26.4 migration notes](https://papermc.io/news/26-4/).
   On first start Paper migrates `bukkit.yml` and `spigot.yml` into
   `config/paper-global.yml`, `config/paper-world-defaults.yml` and each
   world's `paper-world.yml`. The old files move to `config/legacy-backup/`.
   Compare view and simulation distances, spawning, slime and structure seeds,
   hopper tick rates and both the player and chunk auto-save intervals.
   Adjust panel scripts that expect the old files or `/spigot reload`.
   Wait for startup to finish before sending console commands.
   Check the new `server.properties` defaults before changing them. A nonempty
   `allowed-connection-ids` list requires a matching `_id` in both pings and
   logins, including connections from your proxy. These values travel in
   plaintext. Keep modern forwarding and backend network restrictions in place.
   `status-contact-details` is public, `enable-legacy-status` defaults to true
   and `key-rotation-period-seconds` defaults to 60.
2. Update separately managed data packs to **129.0** and resource packs to
   **104.0**. Check custom sounds, jukebox models, text and plugin-generated
   packs. Inspect existing terrain as well as a newly generated ice cave.
3. Velocity seeds an empty awards table automatically. For an existing
   database, preview the targeted change from the repository root. With the
   proxy stopped, set `DATABASE_URL` to the intended database and apply it
   after review.

   ```sh
   bun packages/db/scripts/migrate-26-4-awards.ts
   bun packages/db/scripts/migrate-26-4-awards.ts --apply
   ```

   The change adds Frostbite to `kill_zombie`, packed ice bricks to
   `mine_ice` and all three new brick blocks to `place_masonry`. It leaves
   player scores, unrelated awards and disabled flags alone. No schema change
   is required. Restart Velocity so it loads the updated definitions.
   Before starting the authoritative Paper server, run
   `PUBSUB NUMSUB crabutilities:stats-push` on the network's Redis instance.
   Expect one subscriber for a single proxy. If Paper is already running,
   use `/crabutilities reload core` once the proxy is subscribed. Paper retries
   unobserved saves at the next scan if Redis reports zero subscribers.
   This cannot detect failures after delivery to a subscriber. Check for
   `Dropping stats-push message` warnings and verify a returning player's
   statistics and advancements against the saved data.
4. Deploy the rebuilt web app alongside Velocity. For a matched container
   build, use `ghcr.io/crabstudiosmc/crabcraft/web:sha-<short commit>`
   from the same CI run. Both catalogues contain
   **127** displayed advancements, including *What Goes Around Comes Around*.
   Biome progress comes from the updated Adventuring Time criteria. Hunt adds
   25 blocks, three items, Frostbite and ten prepared puzzles. The block
   gradient picker adds eight full cubes. The web tools use original CrabCraft
   previews, so their colours can differ from the game. New daily puzzle
   keys keep guesses for previous answers separate. An in-progress daily game
   starts fresh when the web update lands.

## What players will see in statistics

*Monsters Hunted* now requires a Frostbite. *Adventuring Time* includes
Ice Caves. Let Paper load and save returning players before comparing
progress with the old world. On the next stats push, Velocity records the
current completion state. Incomplete advancements have no completion date.
For a completed set, the date reflects the last required criterion.

The Discord card and Wrapped estimate blocks placed from uses of vanilla
block items. Older totals included all item uses, so a player's displayed
count may decrease on resync. Throwing ice balls still counts for most-used
item. Minecraft does not distinguish every use of a dual-purpose item, such
as planting or eating a carrot. Existing archived seasons remain unchanged
unless imported again. The live proxy and the historical importer share
`packages/db/seeds/block-items.json`. The Paper build checks it against the
registry. After a future version change, regenerate it from `apps/minecraft`
with `./gradlew :spigot:blockItemsRegressionTest -PwriteBlockItems`.

## Staging checks

- Connect through Velocity with a native 26.4.1 client. Test direct and SRV
  hostnames, silent join with and without staff permission, backend switches,
  vanish, player counts, chat, tags and command suggestions.
  Paper and Velocity handle the new login option acknowledgements. The
  client's `_o` host parameter can select an alias only for staff who already
  have vanish permission. Treat all client-supplied host properties as untrusted.
- Verify shared-clock sleep announcements, verified and unverified player
  interactions with brittle ice and ice balls, Bingo, and the Frostbite
  advancement on a test profile. A blocked throw should leave the stack and
  use count unchanged. Test the last crack on brittle ice with a single player.
  Paper omits the actor on this step. If an unrestricted player shares the
  same support block, the plugin allows the break. A vanished player should
  still earn the advancement without a public announcement. Check keyboard
  inventory interactions and permissions in inspection views.
- With Jade 26.4.3, inspect blocks, items and containers where access is
  permitted. Large tooltips should show the partial-data warning. Verify
  accurate block placement and any supported translated client separately.
  Translated connections omit shearable block hints, hover details and
  previews with incompatible item or effect IDs. Jade skips block requests
  containing a nonempty display item on these connections. Check that names,
  health, timers and flags still work. Supporting 779 does not by itself
  add translation for older clients.
- Test voice with two players, including a group, cross-server relay, a custom
  horn, a custom Flurry disc and a chest playlist. A single disc repeats.
  A second disc should play only after the current track finishes or is
  ejected. The existing `media.discs.allow-hoppers` setting controls automatic
  custom playback through both hoppers and playlists. A cancelled transfer
  must never start custom playback. After a restart or chunk reload, only a
  playing custom disc in playlist mode should restart automatically. Playback
  starts from the beginning. A failed source should advance to a working
  successor. An entirely unavailable playlist pauses for 600 ticks before
  another attempt. Check ejection during the pause.
- With optional plugins missing, verify that the proxy still starts. LuckPerms
  group synchronisation needs LuckPerms. Check bans, mute reminders and the
  history editor on matching proxy and Paper builds. Velocity owns moderation.
- If a staging check fails, keep the old network running on its original data.
  For rollback after cutover, restore the coordinated backups before restarting
  the previous binaries. While everything is stopped, check the restored
  configs and staging directories again. Keep automatic updates disabled on
  both sides and set aside any pending JARs, including downloads that finished
  after the original update freeze.
