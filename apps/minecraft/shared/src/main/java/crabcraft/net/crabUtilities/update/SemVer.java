package crabcraft.net.crabUtilities.update;

import java.util.Arrays;
import java.util.Comparator;

public record SemVer(int major, int minor, int patch, String prerelease) implements Comparable<SemVer> {
    private static final Comparator<SemVer> ORDER = Comparator.comparingInt(SemVer::major)
            .thenComparingInt(SemVer::minor)
            .thenComparingInt(SemVer::patch)
            .thenComparing(SemVer::prerelease, Comparator.nullsLast(SemVer::comparePrerelease));

    public static SemVer parse(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        if (s.toUpperCase().contains("SNAPSHOT")) return null;

        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);

        String pre = null;
        int dash = s.indexOf('-');
        if (dash >= 0) {
            pre = s.substring(dash + 1);
            s = s.substring(0, dash);
        }

        String[] parts = s.split("\\.");
        if (parts.length < 1 || parts.length > 3) return null;
        try {
            int maj = Integer.parseInt(parts[0]);
            int min = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int pat = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return new SemVer(maj, min, pat, pre);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public int compareTo(SemVer other) {
        return ORDER.compare(this, other);
    }

    private static int comparePrerelease(String a, String b) {
        return Arrays.compare(a.split("\\."), b.split("\\."), SemVer::compareIdentifier);
    }

    private static int compareIdentifier(String a, String b) {
        boolean aNum = a.matches("\\d+");
        boolean bNum = b.matches("\\d+");
        if (aNum && bNum) return Integer.compare(Integer.parseInt(a), Integer.parseInt(b));
        if (aNum) return -1;
        if (bNum) return 1;
        return a.compareTo(b);
    }

    @Override
    public String toString() {
        String base = major + "." + minor + "." + patch;
        return prerelease != null ? base + "-" + prerelease : base;
    }
}
