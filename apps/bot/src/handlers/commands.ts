import { commands } from "../index.js";
import Admin from "../commands/Admin/admin.js";
import Alt from "../commands/Admin/alt.js";
import ClaimRole from "../commands/Admin/claimRole.js";
import Counting from "../commands/Admin/counting.js";
import Leaderboard from "../commands/Admin/leaderboard.js";
import Streams from "../commands/Admin/streams.js";
import Bingo from "../commands/Misc/bingo.js";
import NewTicket from "../commands/Misc/newTicket.js";
import Ping from "../commands/Misc/ping.js";
import PlayerInfo from "../commands/Misc/playerinfo.js";
import PlayerList from "../commands/Misc/playerlist.js";
import Wrapped from "../commands/Misc/wrapped.js";
import { TicketMemberCommand } from "../utils/ticketMembers.js";
import logger from "../utils/logger.js";

export function loadCommands() {
  for (const command of [
    new TicketMemberCommand("add"), new Admin(), new Alt(), new ClaimRole(), new Counting(),
    new Leaderboard(), new TicketMemberCommand("remove"), new Streams(), new Bingo(),
    new NewTicket(), new Ping(), new PlayerInfo(), new PlayerList(), new Wrapped(),
  ]) {
    commands.set(command.name, command);
    logger.info(`> Loaded command ${command.name}`);
  }
}
