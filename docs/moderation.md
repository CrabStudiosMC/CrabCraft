# Network moderation

## Deployment

1. Use the same PostgreSQL database for Velocity and the Discord bot. Stop the old bot during the switch so it cannot reconcile roles against an empty table. Remove LiteBans and any conflicting proxy commands.
2. Deploy the matching `CrabUtilities-Velocity.jar` and `CrabUtilities.jar` builds together on the proxy and every Paper backend. Paper blocks text chat until it receives the player's mute state from Velocity. The native editor also uses this connection.
3. Start Velocity against the existing CrabCraft database to initialise the tables and indexes. Complete the manual import before admitting players. Restart Velocity or run `/crabutilitiesproxy reload` after importing, then start the updated bot.
4. Set `punishments.webhook-url` in the **Velocity** `config.yml` to a private staff channel's Discord webhook. Reload the proxy after changing it. Leaving the URL blank disables embeds. Keep the existing bot setting `roles.punished` and grant the bot permission to manage that role.
5. Grant the command permissions on the proxy. Before using IP bans, verify Velocity sees individual client addresses. An incorrectly configured upstream proxy could give every player the same address.

## Commands and permissions

Each command requires `crabutilities.<command>` on Velocity, for example `crabutilities.tempban`. Use Minecraft account names. Reasons can contain spaces and are limited to 512 characters. Keep private information out of reasons because the player history endpoint is public.

| Command | Effect |
| --- | --- |
| `/warn <player> <reason>` | Warns a player, with delivery on the next join if offline. |
| `/unwarn <player> [reason]` | Removes the most recent outstanding warning. |
| `/kick <player> <reason>` | Disconnects an online player once. They can immediately rejoin. |
| `/mute <player> <reason>` and `/tempmute <player> <time> <reason>` | Blocks public, private and staff text chat and outgoing Simple Voice Chat audio, including proximity, group and cross-server speech. Players can still listen. |
| `/unmute <player> [reason]` | Lifts a permanent or temporary mute. |
| `/ban <player> <reason>` and `/tempban <player> <time> <reason>` | Disconnects and blocks the main account and all linked alts by UUID, including on first join. |
| `/unban <player> [reason]` | Lifts the shared account ban using any affected account. |
| `/banip <player> <reason>` and `/tempbanip <player> <time> <reason>` | Blocks the account group and everyone using the named account’s current or last recorded IP address. This can affect other people on a shared connection. |
| `/unbanip <player> [reason]` | Lifts the IP ban using any account in the group. A separate account ban still applies. |
| `/history <player>` | Opens all punishments for an online or offline player, newest first. Select a record to see its details, edit it or confirm an undo with an optional reason. |
| `/editpunishment <id>` | Opens the in-game editor for an unremoved record. Use the numeric ID from the staff hover card, Discord embed or appeal history. |
| `/maintenance [on\|off\|status]` | Toggles maintenance with no argument. Enabling it disconnects everyone without `crabutilities.maintenance.bypass`, including staff. The marker file in the proxy plugin directory keeps it enabled across restarts. |

Grant `crabutilities.punishments.notify` to receive staff announcements. The operator always gets a response. Grant `crabutilities.editpunishment` only to trusted administrators. It allows corrections to any reason and changes to any active ban or mute, including making it permanent.

Banning a main or an alt creates one ban for all Minecraft accounts linked to the same Discord user at that moment. The proxy captures the group for imported active bans on first load. Unlinking cannot evade the ban. Accounts linked later are outside that snapshot. Only the named account’s address is blocked by an IP ban. Mutes, warnings and kicks remain individual.

The same ban ID appears in every affected account’s history. Editing, expiry or undo applies to the whole group. If separate bans overlap, removing one leaves the others in force. Use history to choose a specific ban.

For unknown names, account bans look up the Minecraft Java profile with Mojang. An unavailable lookup leaves the account unbanned. Offline-mode test proxies use Velocity's case-sensitive offline UUID instead. IP bans still require a recorded address.

`crabutilities.history` grants read access. Editing requires `crabutilities.editpunishment` and undoing an active record requires the corresponding `unwarn`, `unmute`, `unban` or `unbanip` permission. Undo affects only the selected ID, even for older warnings. Kicks and expired punishments can have their reasons corrected. Undone records remain visible and read-only.

Durations accept `1D30M`, `1D 30M` and `1 day 30 minutes`. Units are `s`, `m`, `h`, `d`, `w`, `mo` (30 days) and `y` (365 days). In the dialogue, leave the duration blank to preserve the expiry, enter a duration measured from saving, or enter `permanent`. The editor expires after five minutes. Reopen it after a server switch or a concurrent edit.

## Storage and Discord

- The proxy is the single writer. It loads active bans and mutes on startup and reload. It checks expiry in memory on login and chat. Direct database imports require a reload.
- For the manual import, see [the shared schema](../packages/db/src/schema.ts). Use lowercase dashed UUIDs, Unix **seconds**, and null expiry for permanent records. Types are `ban`, `mute`, `warning` and `kick`. An IP ban is a `ban` with `ip_address` set. Use at most one active account ban, IP ban and mute per UUID, and one active IP ban per address. Let PostgreSQL allocate IDs or advance the serial sequence after importing explicit IDs.
- `mc_login_history.last_ip` stores the most recent address for each player. Offline IP bans need a recorded address. The IP ban keeps a snapshot of the blocked address even if the target later changes networks. Restrict database and backup access. Neither the public API nor the Discord integration includes these address fields.
- PostgreSQL notifies the bot when bans or mutes change. The bot checks the affected Discord accounts and their linked alts, schedules expiry checks and reconciles active records every five minutes. Only linked accounts with an active ban or mute qualify. Sharing an address alone never assigns a Discord role.
- The separate webhook logs issues, edits and reversals. Edits include old and new values. Delivery failures are logged on the proxy without rolling back enforcement.
