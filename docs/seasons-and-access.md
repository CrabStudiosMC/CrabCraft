# Seasons and Discord access

## Start a season

1. Open **Admin → Seasons → New Season**. Check the suggested number and name. Select the Discord player role and any gallery forum or media channels for this season. Set dates if you want to limit the months available in Head Hunters.
2. Save. This prepares the season. Its gallery can start syncing immediately. The current season stays active until you choose **Set Current**.
3. Stop the old world's stats publisher. Choose **Set Current** on the new season, then start the new world with `stats-push.enabled: true`. Keep that switch off on every other Paper server.
4. If you use the Discord Season Access panel, post a new one with `/admin send` → **Season Access**. This message pings everyone. Check a player’s stats after the first scan.

The bot reads the current player role when accepting an application or granting season access. Configure that role before opening applications. It must be a normal player role that the bot can grant. Changing it does not move existing Discord members between roles.

## Head Hunters

Within the current season’s dates, standings show the current UTC month and earlier months with saved entries for eligible players. Moderators and Game Masters can also prepare the following month in **Edit points**. Those entries stay private until that month begins.

Hunter points start at zero each month. A player’s bounty follows the last value set this season, even across gaps. Editing only hunter points leaves that link intact. Changing the bounty, including setting it to zero, sets a new value from that month onwards until the next bounty change.

## Change staff access

Use **Admin → Permissions** to select Discord roles. To give or remove access for a person, change their membership in Discord. The site checks current membership on each authenticated request. If Discord is unavailable, staff actions are denied.

| Discord role | Access |
| --- | --- |
| Fixed Admin in Infisical, or Administrator in the panel | Manage seasons, permissions, tags and player verification. View applications. |
| Moderator | View the admin overview, players, seasons and applications. Moderate through the bot and edit Head Hunters. |
| Game Master | Edit Head Hunters. |

Roles combine. Administrators who score Head Hunters also need Moderator or Game Master. Player verification affects stream eligibility only. Stored website staff flags cannot grant access. The bot checks the configured Moderator role on interactions, including confirmations and modal submissions. Discord still controls slash command visibility. The default for moderation commands is **Manage Messages**.

Use dedicated staff roles. Keep the bot's Council, live, punishment and Bingo roles separate from staff and season roles. If replacing the Moderator role itself, review existing private channel permissions in Discord. The bot applies the current role to new and reused application channels and newly opened or reopened tickets. Changing the mapping does not rewrite every existing Discord channel.

## Upgrade an existing installation

1. Back up PostgreSQL. Set `DISCORD_ADMIN_ROLE_ID` in Infisical **/Shared** to a Discord role held by a trusted administrator in `DISCORD_GUILD_ID`. This fixed role keeps access even if the panel mappings are empty. Keep the old settings available until the transition is complete.
2. Upgrade Velocity and Paper together before deploying the website. On an existing CrabCraft database, Velocity creates the season columns, gallery links, Discord access table and single-current-season index on startup. It also enables inherited Head Hunters bounties. Any previously stored bounty counts as an explicit value because earlier versions did not record which field changed. Check the startup log for schema errors. A fresh database needs the full [Drizzle schema](../packages/db/src/schema.ts). See [Minecraft upgrade notes](minecraft-26.4.1.md#publishing-seasonal-statistics) for the old Paper setting.
3. Deploy the website with the same PostgreSQL database, Discord guild, bot token and fixed admin role as the bot. Sign in with the fixed admin role. In **Permissions**, select the roles previously configured by `DISCORD_MODERATOR_ROLE_ID` and `DISCORD_GAME_MASTER_ROLE_ID`. In **Seasons**, set the current player role from `DISCORD_CURRENT_SEASON_ROLE_ID` and select each existing season’s channels from the old `gallery.channels` list. This is a one-time setup. Existing scores, posts and season IDs stay in place.
4. Start the updated bot. Verify the role selections, application flow and gallery sync. Remove those three old variables and the `gallery` section in the bot JSON. Redis and bot-only role and channel settings stay in the JSON.
5. Repost the Season Access panel if used. For a previously pinned Discord leaderboard, use `/leaderboard set` with the existing message ID and omit the season to follow the current one. Explicit pins continue to show historical rankings.

## How the data moves

| Component | What it reads or writes |
| --- | --- |
| [Season queries](../packages/db/src/queries/seasons.ts) | PostgreSQL stores the season ID, name, dates, player role, active flag and activation time. Selection changes in one transaction. The gallery links each Discord channel to one season. |
| [Paper](../apps/minecraft/spigot/src/main/java/crabcraft/net/crabUtilities/StatsPushTask.java) | Scans saved player files, adds live statistics and sends changed snapshots over Redis. The payload includes the scan start time. |
| [Velocity](../apps/minecraft/velocity/src/main/java/crabcraft/net/crabUtilities/velocity/api/StatsPushSubscriber.java) | Resolves one current season per snapshot. It skips missing or ambiguous selections and scans started before activation. Stats, awards and advancements share that season. API reads default to current and accept explicit historical IDs. |
| [Bot](../apps/bot/src/utils/discordAccess.ts) | Uses the [guild role mapping](../packages/db/src/queries/access.ts) for staff checks. Application records are scoped to a season in PostgreSQL. The Minecraft whitelist still lives in DiscordSRV’s MariaDB. A season switch leaves whitelist records intact. |
| [Gallery](../apps/bot/src/utils/gallerySync.ts) | Checks the channel list every minute, imports new links and reconciles periodically. Unlinking stops sync and retains published history. Link only channels intended for public display. Use `bun run --cwd apps/bot gallery:backfill -- --dry-run --season N` to check a linked season. |
| Website | Counts members of the selected player role, falling back to accepted applications. Head Hunters uses the active season and month. Wrapped lists inactive seasons with recorded stats. |

Paper sends cumulative world data. Activation does not reset a world. A scan of the old world started after the switch can still overwrite new statistics. Keep server clocks synchronised. If a scan ran before any season was selected, run `/crabutilities reload core` on the publisher after selecting one.

`metrics.enabled` controls Prometheus monitoring separately. In-game commands still use Minecraft permission nodes. Changing website staff roles does not grant server operator rights.
