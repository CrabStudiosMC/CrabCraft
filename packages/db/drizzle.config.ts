import { defineConfig } from "drizzle-kit";

export default defineConfig({
  schema: "./src/schema.ts",
  out: "./drizzle",
  dialect: "postgresql",
  // Leave archived event data untouched on existing installations.
  tablesFilter: ["!halloween_events", "!halloween_player_progress"],
  dbCredentials: {
    url: process.env.DATABASE_URL!,
  },
});
