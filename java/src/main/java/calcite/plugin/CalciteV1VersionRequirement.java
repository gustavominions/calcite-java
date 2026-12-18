package calcite.plugin;

import calcite.plugin.CalciteV1ManifestDigest.Version;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** An inert version requirement from plugin manifest metadata. Does not choose or load plugins. */
public final class CalciteV1VersionRequirement {
    private enum Op {
        AT_LEAST(">="), AT_MOST("<="), GREATER(">"), LESS("<"), EXACT("="), TILDE("~"), CARET("^"), ANY("*");

        final String sign;
        Op(String sign) { this.sign = sign; }
    }

    private static final List<Op> EXPLICIT = List.of(Op.AT_LEAST, Op.AT_MOST, Op.GREATER, Op.LESS,
            Op.EXACT, Op.TILDE, Op.CARET);
    private static final Bound ANY = new Bound(Op.ANY, new Version(0, 0, 0, ""), 0);

    private record Bound(Op op, Version version, int parts) {
        boolean admitsPrerelease(Version candidate) {
            return parts == 3 && !version.preRelease().isEmpty() && version.major() == candidate.major()
                    && version.minor() == candidate.minor() && version.patch() == candidate.patch();
        }

        boolean accepts(Version candidate) {
            boolean prefix = version.major() == candidate.major() && (parts < 2 || version.minor() == candidate.minor());
            int c = parts < 3 && prefix ? 0 : candidate.compare(version);
            boolean exact = c == 0 && candidate.preRelease().equals(version.preRelease());
            return switch (op) {
                case EXACT -> exact;
                case GREATER -> c > 0;
                case AT_LEAST -> c > 0 || exact;
                case LESS -> c < 0;
                case AT_MOST -> c < 0 || exact;
                case ANY -> true;
                case TILDE -> prefix && (c > 0 || exact);
                case CARET -> {
                    boolean sameMinor = version.major() != 0 || parts < 2 || candidate.minor() == version.minor();
                    boolean samePatch = version.major() != 0 || version.minor() != 0 || parts < 3
                            || candidate.patch() == version.patch();
                    yield c >= 0 && candidate.major() == version.major() && sameMinor && samePatch;
                }
            };
        }
    }

    private final List<Bound> bounds;
    private final String text;

    private CalciteV1VersionRequirement(List<Bound> bounds, String text) {
        this.bounds = List.copyOf(bounds);
        this.text = text;
    }

    public static CalciteV1VersionRequirement parse(String declaration) {
        String whole = Version.trim(declaration);
        if (whole.isEmpty() || wildcard(whole)) return new CalciteV1VersionRequirement(List.of(ANY), "*");
        var bounds = new ArrayList<Bound>();
        for (String item : whole.split(",", -1)) bounds.add(bound(Version.trim(item)));
        return new CalciteV1VersionRequirement(bounds, whole);
    }

    public String text() { return text; }

    /** All the bounds must accept; at least one must name this exact prerelease core. */
    public boolean matches(Version candidate) {
        boolean eligible = candidate.preRelease().isEmpty();
        for (Bound bound : bounds) {
            if (!bound.accepts(candidate)) return false;
            eligible |= bound.admitsPrerelease(candidate);
        }
        return eligible;
    }

    private static Bound bound(String part) {
        Op explicit = null;
        String rest = part;
        for (Op op : EXPLICIT) {
            if (part.startsWith(op.sign)) {
                explicit = op;
                rest = Version.trim(part.substring(op.sign.length()));
                break;
            }
        }
        if (rest.equals("*")) return ANY;

        String[] segments = rest.split("\\.", -1);
        int numeric = 0;
        while (numeric < segments.length && !wildcard(segments[numeric])) numeric++;
        if (numeric < segments.length) {
            if (numeric == 0 || segments.length > 3 || rest.indexOf('-') >= 0 || rest.indexOf('+') >= 0)
                throw invalid();
            for (int i = numeric + 1; i < segments.length; i++) if (!wildcard(segments[i])) throw invalid();
            String prefix = String.join(".", Arrays.copyOf(segments, numeric));
            return new Bound(explicit == null ? Op.EXACT : explicit, parseVersion(prefix), numeric);
        }

        int end = rest.length();
        int plus = rest.indexOf('+'), dash = rest.indexOf('-');
        if (plus >= 0) end = plus;
        if (dash >= 0 && dash < end) end = dash;
        int parts = 1;
        for (int i = 0; i < end; i++) if (rest.charAt(i) == '.') parts++;
        return new Bound(explicit == null ? Op.CARET : explicit, parseVersion(rest), parts);
    }

    private static Version parseVersion(String text) {
        try {
            return Version.parse(text);
        } catch (IllegalArgumentException badVersion) {
            throw invalid();
        }
    }

    private static boolean wildcard(String value) { return value.equals("*") || value.equals("x") || value.equals("X"); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid plugin version requirement"); }
}
