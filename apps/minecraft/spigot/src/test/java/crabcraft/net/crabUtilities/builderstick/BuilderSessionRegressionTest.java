package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

final class BuilderSessionRegressionTest {
    public static void main(String[] args) {
        selectionAndSpamGuard();
        historyRefusesUnloggedChanges();
    }

    private static void selectionAndSpamGuard() {
        var session = new BuilderSession();
        var other = new BuilderSession();
        var stairs = List.of("facing", "half", "shape");
        var wall = List.of("north", "east", "south", "west", "up");
        check(session.property(stairs, true, false).equals("facing"), "first property skipped");
        check(session.property(stairs, true, true).equals("shape"), "reverse did not wrap");
        check(session.property(wall, false, false).equals("north"), "invalid selection leaked to walls");
        check(session.property(stairs, false, false).equals("shape"), "selection lost across families");
        check(session.property(stairs, true, false).equals("facing"), "forward did not wrap");
        check(session.property(stairs, true, false).equals("half"), "wrong property order");
        check(other.property(stairs, false, false).equals("facing"), "selection leaked across players");
        for (int i = 0; i < 100; i++) {
            check(session.accept(733) == (i < 4), "unexpected click limit at " + i);
        }
        check(other.accept(733), "other players rate limited");
        check(session.accept(734), "next tick blocked");
    }

    private static void historyRefusesUnloggedChanges() {
        var before = state();
        var after = state();
        var current = new AtomicReference<>(before);
        var block = (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockData" -> current.get();
                    case "setBlockData" -> {
                        check(args.length == 2 && Boolean.FALSE.equals(args[1]), "must not apply physics");
                        current.set((BlockData) args[0]);
                        yield null;
                    }
                    default -> throw new AssertionError(method);
                });
        class FakeLog implements BuilderHistory {
            boolean enabled;
            boolean success;
            boolean fail;
            int calls;

            public boolean ready() {
                return enabled;
            }

            public boolean record(String actor, Block target, BlockData oldState, BlockData newState) {
                check("Builder".equals(actor) && target == block && oldState == before && newState == after,
                        "incorrect actor or data");
                calls++;
                if (fail) throw new IllegalStateException("logging unavailable");
                return success;
            }
        }
        var log = new FakeLog();
        check(!log.apply("Builder", block, before, after) && current.get() == before && log.calls == 0,
                "edited with unavailable API");
        log.enabled = true;
        check(!log.apply("Builder", block, before, after) && current.get() == before && log.calls == 1,
                "failed write left edit in world");
        log.fail = true;
        try {
            log.apply("Builder", block, before, after);
            throw new AssertionError("expected log error");
        } catch (IllegalStateException expected) {
            check(current.get() == before, "exception left edit in world");
        }
        log.fail = false;
        log.success = true;
        check(log.apply("Builder", block, before, after) && current.get() == after, "edit failed");
        check(!log.apply("Builder", block, before, after) && log.calls == 3, "stale state logged");
    }

    private static BlockData state() {
        return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), new Class<?>[]{BlockData.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("equals")) return proxy == args[0];
                    throw new AssertionError(method);
                });
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
