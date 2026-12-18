package calcite.pack;

/** Data pack format validation after metadata values have been decoded. */
public record PackFormat(int major, int minor) implements Comparable<PackFormat> {
    public static final PackFormat CURRENT = new PackFormat(129, 0);
    public static final int LAST_PRE_MINOR = 81;

    public enum Compatibility { TOO_OLD, TOO_NEW, UNKNOWN, COMPATIBLE }

    public record MajorRange(int min, int max) {}
    public record Range(PackFormat min, PackFormat max) {
        public Compatibility compatibility() {
            if (min.major == Integer.MAX_VALUE) return Compatibility.UNKNOWN;
            if (max.compareTo(CURRENT) < 0) return Compatibility.TOO_OLD;
            if (CURRENT.compareTo(min) < 0) return Compatibility.TOO_NEW;
            return Compatibility.COMPATIBLE;
        }
    }

    @Override
    public int compareTo(PackFormat other) {
        int byMajor = Integer.compare(major, other.major);
        return byMajor == 0 ? Integer.compare(minor, other.minor) : byMajor;
    }

    @Override
    public String toString() {
        return major + "." + (minor == Integer.MAX_VALUE ? "*" : Integer.toString(minor));
    }

    /** An absent declaration field is null; the caller reads the metadata description separately. */
    public static Range validatePack(PackFormat min, PackFormat max, Integer packFormat, MajorRange supported) {
        return validate(min, max, packFormat, supported, true, false, "Pack", "supported_formats");
    }

    /** An overlay shares the same format rules, but has no primary pack format. */
    public static Range validateOverlay(String name, PackFormat min, PackFormat max, MajorRange supported,
                                        boolean requireLegacy) {
        return validate(min, max, null, supported, false, requireLegacy, "Overlay \"" + name + "\"", "formats");
    }

    private static Range validate(PackFormat min, PackFormat max, Integer primary, MajorRange supported,
                                  boolean hasPrimary, boolean requireLegacy, String context, String oldField) {
        int last = LAST_PRE_MINOR;
        if ((min == null) != (max == null)) {
            throw new IllegalArgumentException(context + " missing field, must declare both min_format and max_format");
        }
        if (requireLegacy && supported == null) {
            throw new IllegalArgumentException(context + " missing required field " + oldField
                    + ", must be present in all overlays for any overlays to work across game versions");
        }
        if (min != null) {
            if (min.compareTo(max) > 0) {
                throw new IllegalArgumentException(context + " min_format (" + min
                        + ") is greater than max_format (" + max + ")");
            }
            if (min.major > last && !requireLegacy) {
                if (supported != null) {
                    throw new IllegalArgumentException(context + " key " + oldField
                            + " is deprecated starting from pack format " + (last + 1) + ". Remove " + oldField
                            + " from your pack.mcmeta.");
                }
                if (hasPrimary && primary != null) checkPrimary(primary, min.major, max.major);
            } else {
                if (supported == null) {
                    throw new IllegalArgumentException(context + " declares support for format " + min.major
                            + ", but game versions supporting formats 15 to " + last + " require a " + oldField
                            + " field. Add \"" + oldField + "\": [" + min.major + ", " + last
                            + "] or require a version greater or equal to " + (last + 1) + ".0.");
                }
                if (supported.min != min.major) {
                    throw new IllegalArgumentException(context + " version declaration mismatch between " + oldField
                            + " (from " + supported.min + ") and min_format (" + min + ")");
                }
                if (supported.max != max.major && supported.max != last) {
                    throw new IllegalArgumentException(context + " version declaration mismatch between " + oldField
                            + " (up to " + supported.max + ") and max_format (" + max + ")");
                }
                if (hasPrimary) checkPrimary(requirePrimary(primary, context, min.major), min.major, max.major);
            }
            return new Range(min, max);
        }
        if (supported != null) {
            checkLegacyMax(supported.max, context);
            if (hasPrimary) checkPrimary(requirePrimary(primary, context, supported.min), supported.min, supported.max);
            return new Range(new PackFormat(supported.min, 0), new PackFormat(supported.max, 0));
        }
        if (hasPrimary && primary != null) {
            checkLegacyMax(primary, context);
            var format = new PackFormat(primary, 0);
            return new Range(format, format);
        }
        throw new IllegalArgumentException(context + " could not be parsed, missing format version information");
    }

    private static int requirePrimary(Integer primary, String context, int min) {
        if (primary != null) return primary;
        throw new IllegalArgumentException(context + " declares support for formats up to " + LAST_PRE_MINOR
                + ", but game versions supporting formats 15 to " + LAST_PRE_MINOR
                + " require a pack_format field. Add \"pack_format\": " + min
                + " or require a version greater or equal to " + (LAST_PRE_MINOR + 1) + ".0.");
    }

    private static void checkLegacyMax(int max, String context) {
        if (max > LAST_PRE_MINOR) {
            throw new IllegalArgumentException(context + " declares support for version newer than " + LAST_PRE_MINOR
                    + ", but is missing mandatory fields min_format and max_format");
        }
    }

    private static void checkPrimary(int primary, int min, int max) {
        if (primary < min || primary > max) {
            throw new IllegalArgumentException("Pack declared support for versions " + min + " to " + max
                    + " but declared main format is " + primary);
        }
        if (primary < 15) {
            throw new IllegalArgumentException("Multi-version packs cannot support minimum version of less than 15, "
                    + "since this will leave versions in range unable to load pack.");
        }
    }
}
