<p align="center">
  <a href="https://www.crabcraft.net"><img src=".github/assets/crabcraft.png" width="100%" alt="CrabCraft: a white pixel crab on a navy banner"></a>
</p>

<h1 align="center">CrabCraft</h1>

<p align="center">
  A whitelisted Minecraft survival community. Built with Paper, Velocity and Discord.
</p>

<p align="center">
  <a href="https://www.crabcraft.net"><strong>Website</strong></a> &nbsp;·&nbsp;
  <a href="https://www.crabcraft.net/applications"><strong>Apply to play</strong></a> &nbsp;·&nbsp;
  <a href="https://map.crabcraft.net"><strong>Live map</strong></a> &nbsp;·&nbsp;
  <a href="https://wiki.crabcraft.net"><strong>Wiki</strong></a> &nbsp;·&nbsp;
  <a href="https://discord.crabcraft.net"><strong>Discord</strong></a> &nbsp;·&nbsp;
  <a href="https://api.crabcraft.net"><strong>API</strong></a>
</p>

## Inside CrabCraft

When you mine a block, Paper records it. Velocity checks your progress against the
season’s [awards](https://www.crabcraft.net/awards). Your friends can follow the
[leaderboard](https://www.crabcraft.net/leaderboard) in Discord or on the web,
and [CrabCraft Wrapped](https://www.crabcraft.net/wrapped) tells the story of your season.

| Project | What lives here | Built with |
| --- | --- | --- |
| [Website](apps/web) | Profiles, Wrapped, rankings and [building tools](https://www.crabcraft.net/tools/block-gradient) | Next.js · React · Tailwind |
| [Discord bot](apps/bot) | Whitelist applications, tickets, account linking and live player cards | Bun · discord.js |
| [Paper](apps/minecraft/spigot) | Gameplay, custom discs, voice chat, events and stat collection | Java 25 · Paper 26.4.1 |
| [Velocity](apps/minecraft/velocity) | Network chat, moderation, awards and the API | Java 25 · Velocity 4.4.1 |
| [Database](packages/db) | Player records, shared queries and award definitions | PostgreSQL · Drizzle |

[Shared Java code](apps/minecraft/shared) connects the plugins. The web app and bot
share [identity helpers](packages/shared) and [TypeScript settings](packages/tsconfig).
Redis carries live updates between servers.

## Run locally

Use [Bun 1.4.2](https://bun.sh) or newer and Docker Compose for the web app and bot.
The development containers provide PostgreSQL 18 and Redis 8. The Minecraft plugins
use [Java 25](https://adoptium.net/temurin/releases/?version=25).

```sh
git clone https://github.com/CrabStudiosMC/CrabCraft.git
cd CrabCraft
bun install
docker compose -f docker-compose.dev.yml up -d

cp apps/web/.env.example apps/web/.env
cp apps/bot/.env.example apps/bot/.env
cp apps/bot/config.example.json apps/bot/config.json
```

Fill in the local connection details and Discord IDs, then run `bun run dev`.
Keep tokens, production configs and `.infisical.json` out of Git.

### Shared settings

The shared section in both `.env.example` files uses the same values.
The Pterodactyl launcher reads `/Shared` and `/Bot` directly from the Infisical
environment selected by `INFISICAL_ENV`. Give the bot's machine identity read
access to both folders. For Web Compose, populate `apps/web/.env` with the
values from `/Shared` and `/Web`.

Set `DISCORD_GUILD_ID` and the fixed `DISCORD_ADMIN_ROLE_ID` in both apps.
Use **Admin → Permissions** for staff roles and **Admin → Seasons** for the
current season, its player role and gallery channels.

Keep the Redis host, port and password together in `apps/bot/config.json`,
alongside bot-only roles and channels. Both apps use `CRABCRAFT_API_URL`
and default to `https://api.crabcraft.net`.

<details>
<summary><strong>Build, test and database commands</strong></summary>

```sh
bun test apps/web/tests
bun run --cwd apps/web build
bun test apps/bot/tests
bun run --cwd apps/bot build

cd apps/minecraft
./gradlew test check collectJars
```

From the repository root, `bun run build` builds the workspace. Use `bun run db:generate`
to generate Drizzle migrations, `bun run db:migrate` to apply them, `bun run db:studio`
to inspect the database and `bun run seed:awards` to load award definitions.

Keep [Drizzle](packages/db/src/schema.ts) and [Velocity’s JDBC schema](apps/minecraft/velocity/src/main/java/crabcraft/net/crabUtilities/velocity/db)
in sync when changing tables, columns, indexes, constraints or enums.

To include the local playback and Redis restart tests, set
`CRABCRAFT_TEST_FFMPEG` and `CRABCRAFT_TEST_REDIS` to executable paths.
The tests generate their own audio fixtures.

</details>

<details>
<summary><strong>Website error tracking</strong></summary>

Set `NEXT_PUBLIC_POSTHOG_PROJECT_TOKEN` to the public project token and
`NEXT_PUBLIC_POSTHOG_HOST` to its HTTPS ingestion origin, such as
`https://eu.i.posthog.com`. Set these in `apps/web/.env` locally or in the GitHub
Actions `release` environment for a published image. Next.js embeds the values
at build time. Rebuild after changes. A blank token disables reporting.

</details>

## CrabUtilities

Build both plugins with `cd apps/minecraft && ./gradlew build`. Install the matching
pair from `apps/minecraft/jars/` on the same network.

| Server | Plugin | Settings | Wording |
| --- | --- | --- | --- |
| Paper 26.4.1 · build 93 beta | `CrabUtilities.jar` | [Config](apps/minecraft/spigot/src/main/resources/config.yml) · [Modules](apps/minecraft/spigot/src/main/resources/modules) | [Messages](apps/minecraft/spigot/src/main/resources/messages.yml) |
| Velocity 4.4.1 | `CrabUtilities-Velocity.jar` | [Config](apps/minecraft/velocity/src/main/resources/config.yml) · [Modules](apps/minecraft/velocity/src/main/resources/modules) | [Messages](apps/minecraft/velocity/src/main/resources/messages.yml) |

> **Upgrading a world?** Pause automatic updates and back up the network first.
> Test the offline goat horn migration, Paper configuration and updated awards
> on a restored copy before opening an existing world.

<details>
<summary><strong>Server configuration and reloads</strong></summary>

A fresh start creates the files under `plugins/CrabUtilities/` on Paper and
`plugins/crabutilities/` on Velocity. Set the same Redis connection on both.
Configure PostgreSQL on the proxy. Set `stats-push.enabled` to `true` only on
the current survival server. Velocity uses **Admin → Seasons → Set Current**
for player statistics, awards and advancements. Keep other publishers disabled.

Leave `backend-name: auto` in Paper's `config.yml` for metrics, cross-server
voice chat and Bingo. Every 10 seconds Velocity pings each registered backend
with a one-use ticket. Paper verifies it through shared Redis (6.2 or newer)
and learns its exact name even when nobody is online. Keep `enable-status=true`
in `server.properties` and allow Velocity to reach the normal Minecraft port.

If status pings are disabled or several names point to one server, set
`backend-name: "SMP"` to the exact name from `velocity.toml`. Automatic names
expire after 40 seconds without a matching ping. While the name is missing
or ambiguous, metrics and cross-server audio wait. Bingo still records
completions with `unknown` as the source.

Existing nonblank `metrics.server`, `voicechat.cross-server.this-backend`
and `bingo.source-backend` values override the shared name for their feature.
Remove them to use discovery. On the first upgrade, an existing metrics
name keeps metrics enabled. A blank one keeps them disabled.

| File | Paper | Velocity |
| --- | --- | --- |
| `config.yml` | Redis, stats, metrics and updates | Redis, database, API, metrics and updates |
| `messages.yml` | Chat, sleep, mute reminders and punishment dialogs | Chat, announcements, moderation, staff logs and maintenance |
| `modules/chat.yml` | Global chat and mentions | Staff chat, DMs, join and leave rules and Discord |
| `modules/voicechat.yml` | Cross-server groups and CrabFM | Cross-server player routing |
| `modules/moderation.yml` |   | Private staff webhook |
| `modules/events.yml` | Bingo |   |
| `modules/gameplay.yml` | Phantoms and restricted areas |   |
| `modules/integrations.yml` | Client mods, accurate placement and BlueMap |   |
| `modules/media.yml` | Music discs, horns and media providers |   |
| `modules/tweaks.yml` | Gameplay and performance tweaks |   |

Run `/crabutilities reload` on Paper or `/crabutilitiesproxy reload` on Velocity.
On Paper, append `core`, `messages` or a module name to reload just that file.
For example, `/crabutilities reload events` refreshes Bingo.
The command reports settings that still need a restart.

</details>

<details>
<summary><strong>Discord roles and player tags</strong></summary>

Deploy Velocity first so it adds the role fields and glyph catalogue to PostgreSQL.
Then update Paper, Crabby and the website. Use the same Discord server and bot
token (`DISCORD_BOT_TOKEN`) for Crabby and the website. Crabby needs the Server
Members intent and read access to the existing DiscordSRV whitelist database.

In **Admin Panel → Tags**, choose a Discord role and a Nexo glyph. Crabby
checks the primary account against both account links. Role changes trigger a
sync, link and catalogue edits are checked every 30 seconds, and Crabby refreshes
the Discord roster at startup and every 15 minutes. An incomplete roster leaves
the previous grants intact.

- **While holding a role** unlocks the tag until the role, membership, link or
  mapping is removed. This also clears the equipped icon.
- **Permanent** grants once per Discord member and tag. The unlock stays on
  the original Minecraft account. Changing the link cannot duplicate it.
- Existing staff and event awards stay permanent. Disabling a tag hides it
  and pauses new Discord grants.

Deploy the glyph artwork with Nexo on each backend. Paper reports glyph IDs
through Redis after pack generation and every minute. The admin page flags
reports older than five minutes. A reported ID does not verify a client's pack.

### Prefix and tags in TAB

In `/settings`, **Show prefix** toggles the current LuckPerms prefix in TAB.
It defaults to on. The equivalent command is `/settings showprefix on|off`.
This preference is stored in the existing player settings JSON.

Open **Tags** or run `/tags` to equip one unlocked icon. **No tag** hides
the icon and keeps the unlocks. Neither action changes the prefix. **Back**
returns to Settings and **Done** closes the menu.

Enable MiniMessage in proxy TAB and install PlaceholderAPI with its LuckPerms
expansion, Nexo and TAB-Bridge on each Paper backend.

| Placeholder | Value |
| --- | --- |
| `%crabutilities_prefix%` | The current `%luckperms_prefix%`, including its spacing. Empty when hidden, unavailable or unset. |
| `%crabutilities_tag%` | The equipped Nexo icon with its font and colour. Empty when unequipped, disabled or unavailable. |

`%crabutilities_primary_tag%` and `%crabutilities_secondary_tag%` are aliases
for the prefix and tag respectively.

In `plugins/tab/groups.yml`, replace `%luckperms_prefix%` with
`%crabutilities_prefix%` in the existing `tabprefix`. Keep any existing
conditional tag spacing. To use both placeholders directly, place them
together without a literal space.

```yaml
_DEFAULT_:
  tabprefix: "&r%javascript_voice%%crabutilities_afk%%crabutilities_prefix%%crabutilities_tag%"
```

Reload TAB. Run `/papi parse me [%crabutilities_prefix%][%crabutilities_tag%]`
on each backend. An empty slot should read `[]`. Toggle **Show prefix** with
a tag equipped, then switch servers and verify both preferences.

</details>

<details>
<summary><strong>Crafting and processing on Paper</strong></summary>

Paper adds **115 recipes** on both 26.4.1 and 26.3. Each feature defaults to
`true` under `tweaks.recipes` in `modules/tweaks.yml`.

| Setting | Recipes | How to use them |
| --- | ---: | --- |
| `expanded-blasting` | 32 | Blast stone variants, netherrack, basalt, quartz blocks, either sand or sandstone, clay and coloured terracotta. Get the usual furnace XP and twice the speed. |
| `woodcutting` | 26 | Put one plank from any of the 13 wood families in a stonecutter for one stair or two slabs. The crafting table still gives four stairs for six planks. |
| `log-stripping` | 25 | Strip logs, wood, stems, hyphae or bamboo blocks in the stonecutter, one for one. Stripping is permanent. |
| `re-dye-glass` | 32 | Fill eight slots with stained glass blocks or eight with stained panes, then add a dye anywhere. Mix colours freely within one form. A crafter works too. |

Use plain items. Custom items, including renamed stacks, are excluded.
Clear glass keeps its vanilla recipes and tinted glass cannot be re-dyed.

Run `/crabutilities reload tweaks` or `/crabutilities reload` to apply changes.
Players discover the enabled recipes automatically. The separate
`tweaks.unlock-all-recipes.enabled` switch still controls unlocking every
other recipe.

</details>

<details>
<summary><strong>Moderation, appeals and staff logs</strong></summary>

Velocity handles warnings, kicks, text and voice mutes, account bans and IP bans.
Use `/history <player>` on Paper to inspect, edit or undo a record. Staff can open a
record directly with `/editpunishment <id>`. Use `/maintenance on`, `off` or `status`
on the proxy. Grant `crabutilities.maintenance.bypass` to staff who need access.

Set `punishments.webhook-url` in Velocity’s `modules/moderation.yml` to a private
Discord webhook. Leave it empty to disable logs. The bot manages `roles.punished`
through PostgreSQL. Keep that role below the bot’s highest role.

Minecraft messages use MiniMessage. Edit the appeal link on **both** servers,
since either one can show a mute reminder. In ban notices, `<remaining>` counts
down and `<id>` identifies the record. Staff notices use `<duration>` for the full
length. Discord templates use braces, such as `{player}` and `{reason}`.

</details>

<details>
<summary><strong>Custom discs, jukebox playlists and goat horns</strong></summary>

Use Simple Voice Chat and PacketEvents builds compatible with your server.
On [Minecraft 26.4](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)
and [26.4.1](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4-1),
place a single chest, trapped chest or copper chest above the jukebox. Minecraft
swaps discs in slot order, skips non-discs and loops. Eject to skip a track.
Custom and vanilla discs can share a playlist. When a custom disc finishes,
it returns to the chest. If there are no other discs, it stays there until
moved on Paper builds with the playlist advance event. Older builds can
immediately replay it. Unavailable tracks are skipped. If the jukebox returns to a failed
source without playing anything, it waits 30 seconds before trying again.
On 26.3, use individual discs or hoppers.

Discs and horns accept individual YouTube, SoundCloud and Spotify track links. This also
applies to playback of existing items. Creation filters in `modules/media.yml`
can narrow the accepted links further. URLs are stored on items, so keep
secrets out of them.

Set `media.providers.lavalink.url` to your Lavalink node's HTTP or HTTPS origin
and `media.providers.lavalink.password` to its API password. Use HTTPS or a
trusted private network. The node handles provider requests. Keep its generic
HTTP and local file sources disabled.

Playback uses the node's `/crab/stream` endpoint. If that endpoint returns
HTTP 404, YouTube playback can use the YouTube plugin's stream endpoint.
SoundCloud requires `/crab/stream` and a compatible SoundCloud source manager.

Spotify track links require LavaSrc with Spotify enabled and YouTube search
on the same node. CrabUtilities searches for a YouTube match by recording
ID, then by artist and title. The recording can differ from Spotify's version.
Albums and playlists are unsupported.

FFmpeg runs on the Paper server. With `media.providers.ffmpeg-path` set to
`auto`, the plugin checks `PATH` first. On Linux x64 and arm64 it can also
download a checksum-verified FFmpeg binary to `plugins/CrabUtilities/media/bin`.
Restart Paper after changing the binary path. For Lavalink and volume changes,
run `/crabutilities reload media`. Volume changes apply on the next playback.

FFmpeg saves completed disc audio in `plugins/CrabUtilities/media/disc-cache/`
as it plays. Each track keeps its compressed audio and can play at different
volumes across jukeboxes. Replays use local FFmpeg and skip Lavalink, even
after a restart. Live streams, tracks with unknown duration and longer tracks
still stream. Ejecting early discards an incomplete recording. Horns have a
separate clip cache.

Configure `media.discs.cache` in `modules/media.yml`. The default limit is
2 GiB (`max-size-mb: 2048`) with a 15-minute track limit
(`max-track-duration-minutes`). The cache evicts the least recently played
tracks first and removes entries idle for 14 days (`expire-after-days`) on
startup and during use. Set `enabled: false` and run `/crabutilities reload media`
to stop cache reads and writes. To clear stored audio, remove the contents of
`disc-cache/` while the server is stopped. Keep that directory private.

The configured `voicechat.lofi.youtube-url` follows the same provider restrictions.
CrabFM releases the decoder after a minute without listeners and
reopens the source on the next join.

</details>

<details>
<summary><strong>Teleport requests</strong></summary>

Grant `crabutilities.tpa` on the Creative server to let players send requests.
Only operators have it by default. Both players must be on the same Paper server
and visible to each other.

- `/tpa <player>` asks to teleport to that player.
- `/tpahere <player>` asks that player to teleport to you.
- Click **Accept** or **Deny** within 60 seconds, or use `/tpaccept` or `/tpdeny`.
  If several requests are pending, add the sender's name to the command.
- `/tpauto` toggles automatic acceptance of new `/tpa` requests until you leave
  the server. You always have to approve `/tpahere` yourself.

Recipients can respond and use `/tpauto` without permission to send requests.

</details>

<details>
<summary><strong>Staff voice chat and network vanish</strong></summary>

Staff with `crabutilities.staffvc` (operators by default) can use `/staffvc` to
join the shared staff voice-chat group, then run it again to leave. The group is
hidden from the Simple Voice Chat group list and isolated from proximity voice.
It uses the existing cross-server voice bridge when enabled. Entry is permission
checked, including invites and automatic rejoining after a server switch.
Active members are rechecked every second and removed if their permission is revoked.
The group icon beside player name tags remains visible. Selectively hiding it
requires a client-side mod.

`/vanish` (or `/v`) toggles your own vanish across the network. `/vanish on`
and `/vanish off` set it explicitly. The command runs on Velocity and requires
`crabutilities.vanish` or the existing `crabutilities.staffchat` permission.
Vanish follows you between servers until you disconnect. You rejoin visibly
unless you use a configured silent-join hostname with the required permission.

Paper's native visibility API removes vanished players from entity tracking and
tab for ordinary players. Moderators with `crabutilities.staffchat` or
`crabutilities.vanish.see` can still see them. Grant these permissions on the
Paper servers as well as the proxy. Permission changes are applied within one
second. Public ping counts and hover previews, API/website player lists, public
chat, mentions, advancement announcements and join/leave announcements exclude
vanished players. Hidden players still earn advancements.

`/list` shows visible players on the current Paper server, grouped by their
primary LuckPerms group in descending weight order. Without LuckPerms on
that server, all visible players appear under Players. Moderators who can
see vanished players get a `[hidden]` marker before each vanished name.
Everyone else's list excludes those players from both names and counts.

While vanished, you can send private messages with `/msg` and `/r`. Only players
you message while vanished can message you back. This lasts across server
switches until you leave vanish or either of you disconnects. Mutes and private
message settings still apply. Staff chat (`/sc` or `/staffchat`) requires the
usual permission. Public chat stays blocked, including messages starting with `#`.

Deploy the Paper and Velocity jars together. The backend keeps new arrivals
hidden until it has applied the proxy's state. The configured silent-join
hostname (`mods.crabcraft.net` by default) automatically vanishes authorised
staff. Other players join normally on that address.

When a vanished player joins, changes servers or leaves, other online
moderators with `crabutilities.staffchat` or `crabutilities.vanish.see` on
Velocity receive a private in-game notice. This includes switches and departures
after using `/vanish`. These notices stay out of public chat and Discord.
Edit `silent-join`, `silent-swap` and `silent-leave` under `join-leave-messages`
in Velocity's `messages.yml` to change the wording.

If TAB supplies the cross-server tab list, grant moderators `tab.seevanished`
on the server running TAB as well. A Velocity TAB installation also needs
TAB-Bridge on the Paper servers to read CrabCraft's `vanished` metadata. Check
the deployed tab list during rollout, since it sends its own player entries.

</details>

<details>
<summary><strong>Prometheus and Grafana</strong></summary>

Metrics are opt-in. Set `metrics.enabled: true` in each participating Paper
`config.yml`. Use the same Redis instance and
synchronised clocks. On Velocity set `port` to `9105` under `metrics` and
reload both plugins. Only Velocity listens for scrapes. Keep the unauthenticated endpoint private
because counts include vanished players.

Velocity skips `Limbo` by default when fetching and exporting backend metrics.
In Velocity's `config.yml`, set `metrics.excluded-servers` to a list of exact
backend names (case-insensitive) or `[]` to include every server. Apply changes
with `/crabutilitiesproxy reload`. Network totals still include all players.

For Prometheus on the same host and network namespace, keep the default
loopback bind and add one job under `scrape_configs`.

```yaml
- job_name: crabcraft
  scrape_interval: 10s
  static_configs:
    - targets: ["127.0.0.1:9105"]
```

For a remote scraper, set `metrics.bind` to a private interface, restrict
access to the scraper and update the target. In Grafana use a label-values
variable `server` on `crabcraft_backend_up` and filter with
`crabcraft_mspt{server=~"$server",stat="p95"}`. Use `role="proxy"` for
network totals and `role="backend"` for individual servers.

Paper publishes every 100 ticks. MSPT covers the latest 1,200 ticks and
TPS covers one minute. Velocity polls registered servers every five seconds.
After 20 seconds without a fresh sample, only backend availability and last
seen remain. Check `crabcraft_redis_up` before treating this as a server
outage. Redis timings measure the snapshot read and PostgreSQL timings
measure a pooled `SELECT 1` every 30 seconds.
Use `rate(crabcraft_chat_messages_total[1m])` for accepted messages per second.

</details>

<details>
<summary><strong>Other supported Paper builds</strong></summary>

The plugins use version-specific Minecraft internals. The [Gradle settings](apps/minecraft/gradle.properties)
select the production bundle and test servers. The minimum Paper API is 26.3.
From `apps/minecraft`, build a separate JAR for the server you run.

```sh
./gradlew -PpaperBundle=26.3.build.176-stable :spigot:build
./gradlew -PpaperBundle=26.4.1.build.92-beta :spigot:build
```

Use [PacketEvents 2.15.1](https://github.com/retrooper/packetevents/releases/tag/v2.15.1)
on 26.3. For accurate placement, cross-version Jade item encoding and custom disc
and horn interactions on 26.4.1, choose a build that recognises protocol 779.
Test the client, server and plugin combination before switching.

</details>

## Contributing

Read the [contribution guide](CONTRIBUTING.md), add regression coverage and
run the checks for the components you change. [GitHub Actions](https://github.com/CrabStudiosMC/CrabCraft/actions/workflows/ci.yml)
runs the project checks on pull requests. Report security issues privately
through [GitHub security advisories](SECURITY.md).

CrabCraft’s original code is licensed under [GPLv3](LICENSE). See the
[third-party notices](THIRD_PARTY_NOTICES.md) for other licences and assets.
Gameplay tweaks draw on [GreenChunk](https://github.com/Hynse/GreenChunk),
[ViewDistanceTweaks](https://github.com/froobynooby/ViewDistanceTweaks) and
[Shared Villager Discounts](https://modrinth.com/plugin/shared-villager-discounts),
all available under the MIT licence.

Minecraft names and artwork belong to their owners. CrabCraft is an independent
community and has no affiliation with Mojang or Microsoft.
