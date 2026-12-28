<div align="center">
  <a href="https://www.crabcraft.net">
    <img src="apps/web/public/logo.png" width="180" alt="CrabCraft pixel-art crab logo">
  </a>

  <h1>CrabCraft</h1>

  <p>
    The website, Discord bot, Minecraft plug-ins and data platform behind the CrabCraft community.
  </p>

  <p>
    <a href="https://github.com/CrabCraftMC/CrabCraft/actions/workflows/ci.yml">
      <img src="https://img.shields.io/github/actions/workflow/status/CrabCraftMC/CrabCraft/ci.yml?branch=main&style=flat-square&label=CI&logo=github" alt="CI status">
    </a>
    <a href="https://www.crabcraft.net">
      <img src="https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fapi.crabcraft.net%2Fplayers&query=%24.count&label=players%20online&color=f97316&logo=minecraft&style=flat-square" alt="Players currently online">
    </a>
    <a href="https://www.crabcraft.net">
      <img src="https://img.shields.io/website?url=https%3A%2F%2Fwww.crabcraft.net&style=flat-square&label=website&color=22c55e" alt="Website status">
    </a>
    <a href="https://discord.crabcraft.net">
      <img src="https://img.shields.io/badge/Discord-join-5865F2?style=flat-square&logo=discord&logoColor=white" alt="Join the CrabCraft Discord">
    </a>
  </p>

  <p>
    <a href="https://www.crabcraft.net">Website</a>
    ·
    <a href="https://map.crabcraft.net">Live map</a>
    ·
    <a href="https://wiki.crabcraft.net">Wiki</a>
    ·
    <a href="https://discord.crabcraft.net">Discord</a>
    ·
    <a href="https://api.crabcraft.net">API</a>
  </p>
</div>

---

CrabCraft is a whitelisted Minecraft survival community with considerably more
going on behind the scenes than a single server JAR. This monorepo keeps the
whole experience together: the public site, seasonal stats, community
automation, Discord workflows, Paper gameplay features, Velocity network
services and the shared data layer.

## Highlights

### A website built around the players

- **CrabCraft Wrapped** turns each season into an interactive, animated story.
  Players can revisit their playtime, travel, mining, combat, building, unusual
  stats and server-wide rankings across nine responsive scenes.
- **278 data-driven awards** cover combat, mining, building, crafting, food,
  movement, interaction and more. Every award has its own leaderboard, while
  gold, silver and bronze placements feed the overall crown ranking.
- **Rich player profiles** bring together seasonal statistics, award positions,
  advancements, login streaks, linked channels and Minecraft identity.
- **Useful Minecraft tools** include block gradients, pixel-art conversion,
  circle generation, RGB nicknames, stack and XP calculators, enchantment
  planning, beacon planning and Nether portal coordinates.
- **A live home page** combines current players, community rankings, the server
  address, applications, the map and wiki.
- **A public API** exposes live network status, online players, seasons,
  advancements, awards, streaks and leaderboards, with interactive
  documentation at [api.crabcraft.net](https://api.crabcraft.net).

Explore [Wrapped](https://www.crabcraft.net/wrapped),
[Awards](https://www.crabcraft.net/awards) or the
[leaderboard](https://www.crabcraft.net/leaderboard).

### CrabUtilities for Paper and Velocity

CrabUtilities is the server-side foundation shared across the Paper servers
and Velocity proxy. Some of its more distinctive features are:

- playable music discs and goat horns backed by a bounded yt-dlp/FFmpeg audio
  pipeline and Simple Voice Chat;
- cross-server voice state, global chat, staff chat and synchronised player
  identity;
- network moderation with an in-game punishment editor,
  maintenance mode and Discord logs;
- automatic stat collection, award evaluation, medal assignment, advancement
  tracking and login streaks;
- per-player controls for phantoms, mentions, private messages and the locator
  bar;
- Jade and AppleSkin client-protocol integrations, BlueMap sign markers and
  Xaero lifecycle support;
- nearby slime-chunk maps, custom portal behaviour, shared villager discounts,
  persistent player heads and clustered experience orbs; and
- a live, documented Velocity API used by both the website and Discord bot.

The Spigot/Paper and Velocity artefacts are built together as
`CrabUtilities.jar` and `CrabUtilities-Velocity.jar`.

### A Discord bot that runs the community

The Discord bot is more than a command collection. It coordinates the parts of
the community that need to stay reliable between restarts:

- guided whitelist applications with private channels, reminders, review
  controls and cleanup;
- a complete ticket lifecycle with participant management, moderation controls
  and transcripts;
- live award leaderboards and generated player-list/player-card views;
- player lookup and direct links into CrabCraft Wrapped;
- Minecraft punishment-role and Discord/Minecraft identity synchronisation;
- wiki update notifications and verified live-stream role monitoring; and
- a status presence driven by the same live player API used by the badge above.

## Monorepo map

| Path | Purpose | Main technology |
| --- | --- | --- |
| [`apps/web`](apps/web) | Public site, profiles, Wrapped, awards, rankings, applications and tools | Next.js 16, React 19, Tailwind CSS |
| [`apps/bot`](apps/bot) | Discord commands, applications, tickets, leaderboards and background jobs | Bun, TypeScript, discord.js |
| [`apps/minecraft/spigot`](apps/minecraft/spigot) | Paper gameplay features and integrations | Java 25, Paper |
| [`apps/minecraft/velocity`](apps/minecraft/velocity) | Proxy services, public API, network messaging and persistence | Java 25, Velocity |
| [`packages/db`](packages/db) | PostgreSQL schema, queries and award definitions | Drizzle ORM, PostgreSQL |
| [`packages/shared`](packages/shared) | Shared data types and Minecraft identity utilities | TypeScript |
| [`packages/tsconfig`](packages/tsconfig) | Shared TypeScript compiler presets | TypeScript |

PostgreSQL is the durable source of truth. Redis carries cross-server messages
and short-lived state. The Velocity API connects live Minecraft state to the
web and bot, while the shared packages keep identity and data contracts aligned.

## Getting started

### Prerequisites

- [Bun](https://bun.sh) 1.4.2 or newer
- Java 25
- Docker with Docker Compose
- PostgreSQL 18 and Redis 8, or the supplied development containers

### Minecraft 26.4.1 deployment

CrabUtilities targets **Paper 26.4.1 build 93 (beta)** and **Velocity 4.4.1**
on Java 25. Build both plugins with `cd apps/minecraft && ./gradlew build`.
Deploy `jars/CrabUtilities.jar` on Paper and `jars/CrabUtilities-Velocity.jar`
on the proxy. The Paper plugin uses version-specific Minecraft internals.
The production build and both test servers share the
[Paper version settings](apps/minecraft/gradle.properties).

**Before publishing a stable release or opening an existing world**, pause
automatic updates, back up the network and follow the
[26.4.1 upgrade guide](docs/minecraft-26.4.1.md). Minecraft removed the sound
event stored on older custom goat horns. The guide covers the offline horn
migration, Paper's configuration merge, the three updated award definitions
and the plugin versions to check on a restored copy. PacketEvents must
recognize protocol **779** for accurate placement, cross-version Jade item
encoding and custom disc and horn interactions.

The Paper plugin keeps `api-version: '26.3'` as its minimum. The same source
also builds against **26.3 build 176** and **26.4.1 build 92 beta**.
Use [PacketEvents 2.15.1](https://github.com/retrooper/packetevents/releases/tag/v2.15.1)
on 26.3. Its 26.4 mappings do not identify the 26.4.1 protocol correctly.
Test with matching clients and server plugins before switching versions.

### Set up the workspace

```sh
git clone https://github.com/CrabCraftMC/CrabCraft.git
cd CrabCraft
bun install

docker compose -f docker-compose.dev.yml up -d

cp apps/web/.env.example apps/web/.env
cp apps/bot/.env.example apps/bot/.env
cp apps/bot/config.example.json apps/bot/config.json
```

Fill in the local environment files and Discord IDs, then start the TypeScript
applications:

```sh
bun run dev
```

Runtime `.env` files, `.infisical.json` and `apps/bot/config.json` are ignored.
Never commit credentials or a production configuration.

### Website error tracking

Set `NEXT_PUBLIC_POSTHOG_PROJECT_TOKEN` to the public project token and
`NEXT_PUBLIC_POSTHOG_HOST` to its HTTPS ingestion origin (for example,
`https://eu.i.posthog.com`). Use `apps/web/.env` for local development or the
GitHub Actions `release` environment variables for the published web image.
Next.js embeds these values during the build, so rebuild the image after
changing them. Leaving the token empty disables reporting.

### Build and test

```sh
# Web
bun test apps/web/tests
bun run --cwd apps/web build

# Discord bot
bun test apps/bot/tests
bun run --cwd apps/bot build

# Paper and Velocity
cd apps/minecraft
./gradlew check

# Other supported Paper builds
./gradlew -PpaperBundle=26.3.build.176-stable :spigot:build
./gradlew -PpaperBundle=26.4.1.build.92-beta :spigot:build
```

Set `CRABCRAFT_TEST_FFMPEG`, `CRABCRAFT_TEST_YTDLP` and `CRABCRAFT_TEST_REDIS`
to executable paths to include loopback playback and Redis restart tests in
`check`. The media fixtures generate their own PCM, Opus, AAC and MP3 samples.

Useful root commands:

| Command | What it does |
| --- | --- |
| `bun run dev` | Runs the TypeScript applications through Turborepo |
| `bun run build` | Builds the monorepo packages and applications |
| `bun run db:generate` | Generates Drizzle migrations |
| `bun run db:migrate` | Applies Drizzle migrations |
| `bun run db:studio` | Opens Drizzle Studio |
| `bun run seed:awards` | Seeds award definitions into PostgreSQL |

When changing PostgreSQL tables, columns, indexes, constraints or enums, update
both [`packages/db/src/schema.ts`](packages/db/src/schema.ts) and the Java/JDBC
schema under
[`apps/minecraft/velocity/src/main/java/crabcraft/net/crabUtilities/velocity/db`](apps/minecraft/velocity/src/main/java/crabcraft/net/crabUtilities/velocity/db).

### Paper configuration

CrabUtilities keeps shared server settings in `plugins/CrabUtilities/config.yml`
and feature settings in `plugins/CrabUtilities/modules/`. Missing files are
generated automatically from the bundled defaults:

| File | Settings |
| --- | --- |
| `config.yml` | Season, Redis, statistics publishing and updates |
| `modules/integrations.yml` | Accurate block placement, Jade, AppleSkin, Xaero and BlueMap |
| `modules/chat.yml` | Global chat and mentions |
| `modules/voicechat.yml` | Cross-server voice chat and CrabFM |
| `modules/media.yml` | Discs, horns and media providers |
| `modules/gameplay.yml` | Per-player gameplay controls |
| `modules/tweaks.yml` | Optional gameplay and performance tweaks |

Use `/crabutilities reload` or `/crabutilities reload all` to reload every
file. To reload one area, use `core`, `integrations`, `chat`, `voicechat`,
`media`, `gameplay` or `tweaks` as the final argument. The command reports
settings that still require a server restart.

Staff with `crabutilities.staffvc` (operators by default) can use `/staffvc` to
join the shared staff voice-chat group, then run it again to leave. The group is
hidden from the Simple Voice Chat group list and isolated from proximity voice.
It uses the existing cross-server voice bridge when enabled. Entry is permission
checked, including invites and automatic rejoining after a server switch.
Active members are rechecked every second and removed if their permission is revoked.
The group icon beside player name tags remains visible; selectively hiding it
requires a client-side mod.

### Custom discs and horns

Use Simple Voice Chat and PacketEvents builds compatible with your server.
On [Minecraft 26.4](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)
and [26.4.1](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4-1),
place a single chest, trapped chest or copper chest above the jukebox. Minecraft
swaps discs in slot order, skips non-discs and loops. Eject to skip a track.
An empty chest repeats the current disc. Custom and vanilla discs can share a
playlist. Unavailable tracks are skipped. If the jukebox returns to a failed
source without playing anything, it waits 30 seconds before trying again.
On 26.3, use individual discs or hoppers.

New or replacement links on discs and horns must come from YouTube or SoundCloud.
Existing items keep their original links, including when you edit only the name,
volume or range. Playback never checks the creation filters. The old HTTP
permission and filter no longer enable new links. Existing provider filters in
`modules/media.yml` can narrow the accepted links. URLs are stored on items,
so keep secrets out of them.

FFmpeg saves completed disc audio in `plugins/CrabUtilities/media/disc-cache/`
as it plays. Each track keeps its compressed audio and can play at different
volumes across jukeboxes. Replays use local FFmpeg and skip the provider,
yt-dlp and Deno, even after a restart. Live streams, tracks with unknown
duration (including direct files) and longer tracks still stream. Ejecting
early discards an incomplete recording. Horns have a separate clip cache.

Configure `media.discs.cache` in `modules/media.yml`. The default limit is
2 GiB (`max-size-mb: 2048`) with a 15-minute track limit
(`max-track-duration-minutes`). The cache evicts the least recently played
tracks first and removes entries idle for 14 days (`expire-after-days`) on
startup and during use. Set `enabled: false` and run `/crabutilities reload media`
to stop cache reads and writes. To clear stored audio, remove the contents of
`disc-cache/` while the server is stopped. Keep that directory private.

Configure the decoder and extractor under `media.providers` in the same file.
Older direct audio links such as MP3, Ogg and WAV skip yt-dlp.

On Linux x64 and arm64 with glibc, `auto` checks `PATH` first and downloads
missing FFmpeg, yt-dlp and Deno binaries into `plugins/CrabUtilities/media/bin`.
The server needs outbound HTTPS to GitHub and permission to run files there.
The plugin verifies checksums before running downloads and reuses verified
copies on restart. Direct audio can play while Deno installs. At startup, the
plugin checks for managed yt-dlp updates if the last successful check was
over a day ago.

For YouTube, `yt-dlp-js-runtime` defaults to `"auto"`. A blank value also
selects auto. The plugin uses Deno 2.3+ on `PATH` or installs the pinned
[Deno release](https://github.com/denoland/deno/releases/tag/v2.9.10).
To skip the Deno download, set `"node"` (Node.js 22+), `"deno"` (PATH only)
or an explicit runtime such as `"deno:/opt/deno/bin/deno"`. Official yt-dlp
executables include [EJS](https://github.com/yt-dlp/yt-dlp/wiki/EJS).
Access restrictions still apply. HTTP 429 pauses new lookups for that provider
for one minute. Restart after changing binary paths. Use
`/crabutilities reload media` for runtime settings.

Only the operator-configured `voicechat.lofi.youtube-url` can reach private
networks. CrabFM releases the decoder after a minute without listeners and
reopens the source on the next join.

### Prometheus monitoring

Metrics are opt-in. Set `metrics.server` in each Paper `config.yml` to its
Velocity registration name (e.g. `smp`). Use the same Redis instance and
synchronised clocks. On Velocity set `port` to `9105` under `metrics` and
reload both plugins. Only Velocity listens for scrapes. Keep the unauthenticated endpoint private
because counts include vanished players.

For Prometheus on the same host and network namespace, keep the default
loopback bind and add one job under `scrape_configs`:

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
measure a pooled `SELECT 1` every 30 seconds. API timings exclude chat streams.
Use `rate(crabcraft_chat_messages_total[1m])` for accepted messages per second.

### Network vanish

`/vanish` (or `/v`) toggles your own vanish across the network; `/vanish on`
and `/vanish off` set it explicitly. The command runs on Velocity and requires
`crabutilities.vanish` or the existing `crabutilities.staffchat` permission.
Vanish state survives server switches, reconnects and proxy restarts, with UUIDs
saved in the proxy's `plugins/crabutilities/vanished-players.txt` file.

Paper's native visibility API removes vanished players from entity tracking and
tab for ordinary players. Moderators with `crabutilities.staffchat` or
`crabutilities.vanish.see` can still see them. Grant these permissions on the
Paper servers as well as the proxy; permission changes are applied within one
second. Public ping counts and hover previews, API/website player lists, public
chat, mentions, advancement announcements and join/leave announcements exclude
vanished players. Hidden players still earn advancements.

Deploy the Paper and Velocity jars together: the backend keeps new arrivals
hidden until it has applied the proxy's state. The configured silent-join
hostname (`mods.crabcraft.net` by default) automatically vanishes authorised
staff. Vanish no longer requires EssentialsX; other features still use it.
Before rollout, clear any old EssentialsX vanish state and revoke its vanish
and silent-join auto-vanish permissions so both plugins do not manage visibility.
If TAB supplies the cross-server tab list, grant moderators `tab.seevanished`
on the server running TAB as well. A Velocity TAB installation also needs
TAB-Bridge on the Paper servers to read CrabCraft's `vanished` metadata. Check
the deployed tab list during rollout, since it sends its own player entries.

## Contributing and security

Focused contributions are welcome. Please read
[`CONTRIBUTING.md`](CONTRIBUTING.md), add regression coverage where practical
and run the checks for every component you touch.

Please do not report vulnerabilities in a public issue or Discord channel. Use
GitHub's private security-advisory flow and follow
[`SECURITY.md`](SECURITY.md).

## Licence and provenance

CrabCraft's original code is licensed under
[GNU GPL version 3](LICENSE). Third-party components and assets retain their
respective licences and notices, as recorded in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

Some CrabUtilities gameplay tweaks were inspired by
[GreenChunk](https://github.com/Hynse/GreenChunk),
[ViewDistanceTweaks](https://github.com/froobynooby/ViewDistanceTweaks) and
[Shared Villager Discounts](https://modrinth.com/plugin/shared-villager-discounts),
which are available under the MIT Licence.

Minecraft names and artwork belong to their respective owners. CrabCraft is not
an official Minecraft product and is not approved by or associated with Mojang
or Microsoft.
