package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import crabcraft.net.crabUtilities.awards.EatingAwardSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Evaluate enabled awards against vanilla stats, confirmed custom metrics and advancements. */
public final class AwardEvaluator {

    private final Map<String, AwardDefinition> definitions;
    private final Map<String, Keys> patternCache = new ConcurrentHashMap<>();

    public AwardEvaluator(Map<String, AwardDefinition> definitions) {
        this.definitions = definitions;
    }

    /** Only enabled definitions using the consumption tracker may update its checkpoints. */
    public Map<String, EatingAwardSnapshot> eatingSnapshots(JsonObject eating) {
        Map<String, EatingAwardSnapshot> snapshots = new HashMap<>();
        if (eating == null) return snapshots;
        for (String id : EatingAwardSnapshot.AWARDS) {
            AwardDefinition definition = definitions.get(id);
            if (definition == null || definition.reader == null
                    || !"custom-int".equals(definition.reader.type)
                    || !List.of(id).equals(definition.reader.path) || !eating.has(id)) continue;
            snapshots.put(id, EatingAwardSnapshot.fromJson(eating.getAsJsonObject(id)));
        }
        return snapshots;
    }

    public Map<String, Double> evaluate(JsonObject rawStats) {
        return evaluate(rawStats, null, null);
    }

    public Map<String, Double> evaluate(JsonObject rawStats, JsonObject customMetrics) {
        return evaluate(rawStats, customMetrics, null);
    }

    /**
     * Vanilla counters default to zero. Omit unconfirmed custom and advancement
     * scores entirely so missing data never overwrites a player's last score.
     */
    public Map<String, Double> evaluate(
            JsonObject rawStats, JsonObject customMetrics, JsonObject advancements) {
        var stats = rawStats != null && rawStats.get("stats") instanceof JsonObject inner ? inner : rawStats;
        JsonObject payload = new JsonObject();
        if (advancements != null) payload.add("advancements", advancements);

        Map<String, Double> scores = HashMap.newHashMap(definitions.size());
        for (AwardDefinition def : definitions.values()) {
            var reader = def.reader;
            switch (reader == null ? null : reader.type) {
                case "int" -> scores.put(def.id, number(at(stats, reader.path)).orElse(0));
                case "match-sum" -> scores.put(def.id, matchSum(def.id, reader, stats));
                case "custom-int" -> number(at(customMetrics, reader.path))
                        .ifPresent(value -> scores.put(def.id, value));
                case "set-count" -> {
                    if (at(payload, reader.path) instanceof JsonObject entries) {
                        scores.put(def.id, (double) entries.size());
                    }
                }
                case null, default -> scores.put(def.id, 0d);
            }
        }
        return scores;
    }

    private static JsonElement at(JsonElement value, List<String> path) {
        if (path == null) return null;
        for (String segment : path) {
            if (!(value instanceof JsonObject object)) return null;
            value = object.get(segment);
        }
        return value;
    }

    private static OptionalDouble number(JsonElement value) {
        return value instanceof JsonPrimitive p && p.isNumber()
                ? OptionalDouble.of(p.getAsDouble()) : OptionalDouble.empty();
    }

    /** A literal Minecraft key can use a set lookup, even in a mixed list of regular expressions. */
    private record Keys(Set<String> exact, List<Pattern> patterns) {
        private static final Pattern LITERAL = Pattern.compile("[a-zA-Z0-9_:-]+");

        static Keys compile(List<String> raw) {
            var exact = new HashSet<String>();
            var patterns = new ArrayList<Pattern>();
            for (String key : raw) {
                if (key != null && LITERAL.matcher(key).matches()) exact.add(key);
                else patterns.add(Pattern.compile("^" + key + "$"));
            }
            return new Keys(Set.copyOf(exact), List.copyOf(patterns));
        }
    }

    private double matchSum(String id, AwardDefinition.Reader reader, JsonObject stats) {
        if (reader.path == null || reader.patterns == null || reader.patterns.isEmpty()) return 0;
        Keys keys = patternCache.computeIfAbsent(id, ignored -> Keys.compile(reader.patterns));
        if (!(at(stats, reader.path) instanceof JsonObject counts)) return 0;

        // Each evaluation owns its mutable matchers. Reuse them across all keys in this category.
        Matcher[] matchers = new Matcher[keys.patterns.size()];
        for (int i = 0; i < matchers.length; i++) matchers[i] = keys.patterns.get(i).matcher("");
        double sum = 0;
        for (var entry : counts.entrySet()) {
            if (keys.exact.contains(entry.getKey()) || matchesAny(matchers, entry.getKey())) {
                sum += number(entry.getValue()).orElse(0);
            }
        }
        return sum;
    }

    private static boolean matchesAny(Matcher[] matchers, String key) {
        for (Matcher matcher : matchers) {
            if (matcher.reset(key).matches()) return true;
        }
        return false;
    }
}
