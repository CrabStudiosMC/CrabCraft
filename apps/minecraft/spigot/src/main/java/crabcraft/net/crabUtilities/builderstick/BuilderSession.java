package crabcraft.net.crabUtilities.builderstick;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One session per player. Materials with the same controls share a selection. */
final class BuilderSession {
    private static final int MAX_CLICKS_PER_TICK = 4;
    private final Map<List<String>, Integer> selected = new HashMap<>();
    private int tick;
    private int clicks;

    boolean accept(int now) {
        if (now != tick) {
            tick = now;
            clicks = 0;
        }
        if (clicks >= MAX_CLICKS_PER_TICK) return false;
        clicks++;
        return true;
    }

    String property(List<String> keys, boolean select, boolean backwards) {
        int index = selected.getOrDefault(keys, 0);
        if (select && selected.containsKey(keys)) {
            index = Math.floorMod(index + (backwards ? -1 : 1), keys.size());
        }
        selected.put(keys, index);
        return keys.get(index);
    }
}
