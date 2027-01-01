import * as mariadb from "mariadb";
import config from "./config.js";

const pool = mariadb.createPool(config.DISCORD_DATABASE_URL + "?connectionLimit=10");

export default pool;

export async function findDiscordAccount(discordId: string): Promise<{ uuid: string } | undefined> {
  const [account] = await pool.query<{ uuid: string }[]>(
    "SELECT uuid FROM discordsrv_accounts WHERE discord = ? LIMIT 1",
    [discordId],
  );
  return account;
}

export async function closePool() {
  await pool.end();
}
