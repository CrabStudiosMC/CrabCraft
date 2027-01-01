package crabcraft.net.crabUtilities.tags;

import java.util.Objects;
import java.util.regex.Pattern;

/** Display metadata for an earned cosmetic, independent of its ownership. */
public record TagDefinition(String id, String name, String description, String glyphId,
                            int sortOrder, boolean enabled) {
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,95}");
    private static final Pattern GLYPH = Pattern.compile("[a-z0-9][a-z0-9_-]{0,127}");

    static void validateId(String id) {
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid tag ID");
    }

    public TagDefinition {
        validateId(id);
        if (glyphId == null || !GLYPH.matcher(glyphId).matches()) {
            throw new IllegalArgumentException("Invalid glyph ID");
        }
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        if (name.isBlank() || name.length() > 160 || description.length() > 1024) {
            throw new IllegalArgumentException("Invalid tag display text");
        }
    }
}
