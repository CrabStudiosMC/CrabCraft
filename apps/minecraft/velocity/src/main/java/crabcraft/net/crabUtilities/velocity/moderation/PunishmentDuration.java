package crabcraft.net.crabUtilities.velocity.moderation;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public record PunishmentDuration(long seconds, String reason) {
    // Anchor every part to the end of the previous match so numbers in the reason stay intact.
    private static final Pattern PART = Pattern.compile("\\G\\s*(\\d+)\\s*([a-zA-Z]+)");
    private static final List<String> EXAMPLES = List.of(
            "30s", "5m", "15m", "30m", "1h", "6h", "12h", "1d", "7d", "30d", "1d30m");
    private static final Pattern PARTIAL = Pattern.compile("(\\d+)(\\s*)([a-zA-Z]*)");
    private static final long LAST_EXPIRY = Instant.parse("9999-12-31T23:59:59Z").getEpochSecond();

    public static PunishmentDuration parse(String input) {
        PunishmentDuration parsed = parsePrefix(input);
        if (parsed.reason.isEmpty()) throw new IllegalArgumentException("Missing reason");
        return parsed;
    }

    public static long parseTime(String input) {
        PunishmentDuration parsed = parsePrefix(input);
        if (!parsed.reason.isEmpty()) throw new IllegalArgumentException("Expected only a duration");
        return parsed.seconds;
    }

    static Stream<String> completions(String previous, String remaining) {
        String input = previous + remaining;
        if (input.isEmpty()) return EXAMPLES.stream();

        // Consume completed units, keeping the last number and its partial unit
        // for completion. Stop suggesting as soon as the reason begins.
        var parts = PART.matcher(input);
        int previousUnit = Integer.MAX_VALUE;
        int end = 0;
        while (parts.find() && parts.end() < input.length()) {
            previousUnit = unitSeconds(parts.group(2));
            if (previousUnit == 0) return Stream.empty();
            end = parts.end();
        }
        while (end < input.length() && Character.isWhitespace(input.charAt(end))) end++;
        var partial = PARTIAL.matcher(input.substring(end));
        if (!partial.matches() || partial.group(1).startsWith("0")) return Stream.empty();

        String number = partial.group(1);
        String prefix = input.substring(0, end);
        int limit = previousUnit;
        String gap = partial.group(2);
        var units = gap.isEmpty() ? Stream.of("s", "m", "h", "d", "w", "mo", "y")
                : Stream.of("second", "minute", "hour", "day", "week", "month", "year");
        var options = units.filter(unit -> unitSeconds(unit) < limit)
                .map(unit -> number + gap + unit + (gap.isEmpty() || number.equals("1") ? "" : "s"));
        if (gap.isEmpty()) {
            options = Stream.concat(options, EXAMPLES.stream()
                    .filter(example -> example.startsWith(number) && parseTime(example) < limit));
        }
        return options.map(option -> (prefix + option).substring(previous.length()));
    }

    private static PunishmentDuration parsePrefix(String input) {
        var matcher = PART.matcher(input);
        long limit = LAST_EXPIRY - Instant.now().getEpochSecond();
        long seconds = 0;
        int end = 0;
        while (matcher.find()) {
            int unit = unitSeconds(matcher.group(2));
            // A number followed by a non-unit word can start the reason.
            if (unit == 0) break;
            long amount = Long.parseLong(matcher.group(1));
            if (amount == 0 || amount > (limit - seconds) / unit) {
                throw new IllegalArgumentException("Duration out of range");
            }
            seconds += amount * unit;
            end = matcher.end();
        }

        if (end == 0 || (end < input.length() && !Character.isWhitespace(input.charAt(end)))) {
            throw new IllegalArgumentException("Invalid duration");
        }
        String reason = input.substring(end).strip();
        if (reason.matches("(?:[+-]\\d|\\d+\\.\\d|\\d+[a-zA-Z]\\b).*")) {
            throw new IllegalArgumentException("Invalid duration component");
        }
        return new PunishmentDuration(seconds, reason);
    }

    private static int unitSeconds(String unit) {
        return switch (unit.toLowerCase(Locale.ROOT)) {
            case "s", "sec", "secs", "second", "seconds" -> 1;
            case "m", "min", "mins", "minute", "minutes" -> 60;
            case "h", "hr", "hrs", "hour", "hours" -> 3_600;
            case "d", "day", "days" -> 86_400;
            case "w", "wk", "wks", "week", "weeks" -> 7 * 86_400;
            case "mo", "month", "months" -> 30 * 86_400;
            case "y", "yr", "yrs", "year", "years" -> 365 * 86_400;
            default -> 0;
        };
    }
}
