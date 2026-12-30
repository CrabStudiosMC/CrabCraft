import { getOnlinePlayers } from "@/lib/leaderboardApi";

export async function GET() {
  try {
    return Response.json(await getOnlinePlayers());
  } catch {
    return new Response(null, { status: 502 });
  }
}
