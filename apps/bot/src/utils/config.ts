import fs from "fs";
import path from "path";
import { fileURLToPath } from "url";
import { CRABCRAFT_API_URL } from "./api.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const CONFIG_PATH = path.resolve(__dirname, "../../config.json");

interface IdConfig {
  roles: {
    council: string;
    punished: string;
    bingoLine?: string;
    bingoBlackout?: string;
    bingoPing?: string;
    live?: string;
  };
  redis?: {
    host?: string;
    port?: number;
    password?: string;
  };
  channels: {
    applicationCategory: string;
    log: string;
    ticketLog?: string;
    leaderboard?: string;
    wiki?: string;
    starboard?: string;
    counting?: string;
    bingo?: string;
    ticketCategory: string;
  };
  bingo?: {
    ownerUserId?: string;
    missingCardWarningHours?: number;
  };
}

let ids: IdConfig;
try {
  ids = JSON.parse(fs.readFileSync(CONFIG_PATH, "utf8")) as IdConfig;
} catch (error) {
  throw new Error(
    `Failed to load config from ${CONFIG_PATH}: ${(error as Error).message}`,
  );
}

const REQUIRED_ENV = [
  "DISCORD_BOT_TOKEN",
  "DISCORD_GUILD_ID",
  "DISCORD_ADMIN_ROLE_ID",
  "DISCORD_DATABASE_URL",
  "DATABASE_URL",
] as const;

const missingEnv = REQUIRED_ENV.filter((k) => !process.env[k]?.trim());
if (missingEnv.length > 0) {
  throw new Error(
    `Missing required environment variables: ${missingEnv.join(", ")}`,
  );
}

const REQUIRED_IDS: Array<[string, string | undefined]> = [
  ["roles.council", ids.roles?.council],
  ["roles.punished", ids.roles?.punished],
  ["channels.applicationCategory", ids.channels?.applicationCategory],
  ["channels.log", ids.channels?.log],
  ["channels.ticketCategory", ids.channels?.ticketCategory],
];
const missingIds = REQUIRED_IDS.filter(([, v]) => !v).map(([k]) => k);
if (missingIds.length > 0) {
  throw new Error(
    `Missing required IDs in ${CONFIG_PATH}: ${missingIds.join(", ")}`,
  );
}

if ([ids.roles.council, process.env.DISCORD_ADMIN_ROLE_ID!.trim()].includes(process.env.DISCORD_GUILD_ID!.trim())) {
  throw new Error("The @everyone role cannot be used for council or administrator access.");
}

interface IConfig {
  // Secrets / environment-specific
  DISCORD_BOT_TOKEN: string;
  GUILD_ID: string;
  ADMIN_ROLE_ID: string;
  DISCORD_DATABASE_URL: string;
  DATABASE_URL: string;
  CRABCRAFT_API_URL: string;
  YOUTUBE_API_KEY: string;
  TWITCH_CLIENT_ID: string;
  TWITCH_CLIENT_SECRET: string;
  OPENAI_API_KEY: string;
  GALLERY_S3_ENDPOINT: string;
  GALLERY_S3_ACCESS_KEY_ID: string;
  GALLERY_S3_SECRET_ACCESS_KEY: string;
  GALLERY_S3_BUCKET: string;
  GALLERY_S3_REGION: string;
  GALLERY_MEDIA_BASE_URL: string;
  GALLERY_CLOUDFLARE_ZONE_ID: string;
  GALLERY_CLOUDFLARE_CACHE_PURGE_TOKEN: string;

  // Bot settings (config.json)
  COUNCIL_ROLE_ID: string;
  PUNISHED_ROLE_ID: string;
  LIVE_ROLE_ID: string;
  REDIS_HOST: string;
  REDIS_PORT: number;
  REDIS_PASSWORD: string;
  APPLICATION_CATEGORY_ID: string;
  LOG_CHANNEL_ID: string;
  TICKET_LOG_CHANNEL_ID: string;
  LEADERBOARD_CHANNEL_ID: string;
  WIKI_CHANNEL_ID: string;
  STARBOARD_CHANNEL_ID: string;
  COUNTING_CHANNEL_ID: string;
  BINGO_CHANNEL_ID: string;
  BINGO_LINE_ROLE_ID: string;
  BINGO_BLACKOUT_ROLE_ID: string;
  BINGO_PING_ROLE_ID: string;
  BINGO_OWNER_USER_ID: string;
  BINGO_MISSING_CARD_WARNING_HOURS: number;
  TICKET_CATEGORY_ID: string;
}

const config: IConfig = {
  DISCORD_BOT_TOKEN: process.env.DISCORD_BOT_TOKEN!,
  GUILD_ID: process.env.DISCORD_GUILD_ID!.trim(),
  ADMIN_ROLE_ID: process.env.DISCORD_ADMIN_ROLE_ID!.trim(),
  DISCORD_DATABASE_URL: process.env.DISCORD_DATABASE_URL!,
  DATABASE_URL: process.env.DATABASE_URL!,
  CRABCRAFT_API_URL,
  YOUTUBE_API_KEY: process.env.YOUTUBE_API_KEY ?? "",
  TWITCH_CLIENT_ID: process.env.TWITCH_CLIENT_ID ?? "",
  TWITCH_CLIENT_SECRET: process.env.TWITCH_CLIENT_SECRET ?? "",
  OPENAI_API_KEY: process.env.OPENAI_API_KEY ?? "",
  GALLERY_S3_ENDPOINT: process.env.GALLERY_S3_ENDPOINT ?? "",
  GALLERY_S3_ACCESS_KEY_ID: process.env.GALLERY_S3_ACCESS_KEY_ID ?? "",
  GALLERY_S3_SECRET_ACCESS_KEY: process.env.GALLERY_S3_SECRET_ACCESS_KEY ?? "",
  GALLERY_S3_BUCKET: process.env.GALLERY_S3_BUCKET ?? "",
  GALLERY_S3_REGION: process.env.GALLERY_S3_REGION ?? "",
  GALLERY_MEDIA_BASE_URL: process.env.GALLERY_MEDIA_BASE_URL ?? "",
  GALLERY_CLOUDFLARE_ZONE_ID:
    process.env.GALLERY_CLOUDFLARE_ZONE_ID?.trim() ?? "",
  GALLERY_CLOUDFLARE_CACHE_PURGE_TOKEN:
    process.env.GALLERY_CLOUDFLARE_CACHE_PURGE_TOKEN?.trim() ?? "",

  COUNCIL_ROLE_ID: ids.roles.council,
  PUNISHED_ROLE_ID: ids.roles.punished,
  LIVE_ROLE_ID: ids.roles.live ?? "",
  REDIS_HOST: ids.redis?.host ?? "localhost",
  REDIS_PORT: ids.redis?.port ?? 6379,
  REDIS_PASSWORD: ids.redis?.password ?? "",
  APPLICATION_CATEGORY_ID: ids.channels.applicationCategory,
  LOG_CHANNEL_ID: ids.channels.log,
  // Ticket transcripts go here; falls back to the general log channel if unset.
  TICKET_LOG_CHANNEL_ID: ids.channels.ticketLog || ids.channels.log,
  LEADERBOARD_CHANNEL_ID: ids.channels.leaderboard ?? "",
  WIKI_CHANNEL_ID: ids.channels.wiki ?? "",
  STARBOARD_CHANNEL_ID: ids.channels.starboard ?? "",
  COUNTING_CHANNEL_ID: ids.channels.counting ?? "",
  BINGO_CHANNEL_ID: ids.channels.bingo ?? "",
  BINGO_LINE_ROLE_ID: ids.roles.bingoLine ?? "",
  BINGO_BLACKOUT_ROLE_ID: ids.roles.bingoBlackout ?? "",
  BINGO_PING_ROLE_ID: ids.roles.bingoPing ?? "",
  BINGO_OWNER_USER_ID: ids.bingo?.ownerUserId ?? "",
  BINGO_MISSING_CARD_WARNING_HOURS: Math.min(
    168,
    Math.max(1, ids.bingo?.missingCardWarningHours ?? 48),
  ),
  TICKET_CATEGORY_ID: ids.channels.ticketCategory,
};

export default config;
