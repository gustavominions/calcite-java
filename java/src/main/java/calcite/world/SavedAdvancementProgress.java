package calcite.world;

// Detached records from pinned Calcite world/advancements.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader.NumberToken;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/** Typed records from a player's progress file, before applying the current advancement registry. */
public final class SavedAdvancementProgress {
    private static final Pattern NAMESPACE=Pattern.compile("[a-z0-9_.-]*");
    private static final Pattern PATH=Pattern.compile("[a-z0-9/._-]*");
    private static final DateTimeFormatter OBTAINED=new DateTimeFormatterBuilder().parseStrict()
            .appendPattern("yyyy-MM-dd HH:mm:ss Z").toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.SMART);

    private SavedAdvancementProgress() {}

    public static final class Progress {
        private final String id;
        private final Map<String,Long> obtained;

        private Progress(String id,Map<String,Long> read) {
            this.id=id;
            this.obtained=Collections.unmodifiableMap(new HashMap<>(read));
        }

        public String id() { return id; }
        public Map<String,Long> obtained() { return obtained; }
        public OptionalLong firstObtained() {
            return obtained.values().stream().mapToLong(Long::longValue).min();
        }

        /** Completion is derived from the current requirements, not the saved 'done' bit. */
        public boolean isDone(List<? extends List<String>> requirements) {
            return !requirements.isEmpty() && requirements.stream()
                    .allMatch(group->group.stream().anyMatch(obtained::containsKey));
        }
    }

    /** Decode the whole saved object before accepting any entry, then sort by first progress. */
    public static List<Progress> read(Object value) {
        if (!(value instanceof Map<?,?> fields)) throw new IllegalArgumentException("Not a JSON object");
        var results=new ArrayList<Progress>();
        var seen=new HashSet<String>();
        for (var entry:fields.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw new IllegalArgumentException("Invalid advancement key");
            if (key.equals("DataVersion")) continue;
            String id=resource(key);
            var progress=parseProgress(id,entry.getValue());
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate entry for key: '"+id+"'");
            results.add(progress);
        }
        // Stable sort keeps input order for ties, including entries with no obtained criterion.
        results.sort(Comparator.comparing(Progress::firstObtained,SavedAdvancementProgress::compareDates));
        return List.copyOf(results);
    }

    private static int compareDates(OptionalLong a,OptionalLong b) {
        if (a.isEmpty()) return b.isEmpty()?0:1;
        return b.isEmpty()?-1:Long.compare(a.getAsLong(),b.getAsLong());
    }

    private static Progress parseProgress(String id,Object raw) {
        if (!(raw instanceof Map<?,?> fields)) throw new IllegalArgumentException("Not a JSON object");
        Object criteria=fields.get("criteria");
        var obtained=new HashMap<String,Long>();
        if (criteria!=null) {
            if (!(criteria instanceof Map<?,?> names)) throw new IllegalArgumentException("Not a JSON object");
            for (var entry:names.entrySet()) {
                if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof String text))
                    throw new IllegalArgumentException("Not a string");
                obtained.put(name,parseObtained(text));
            }
        }
        Object done=fields.get("done");
        if (done!=null && !(done instanceof Boolean || done instanceof NumberToken))
            throw new IllegalArgumentException("Not a boolean");
        return new Progress(id,obtained);
    }

    private static String resource(String name) {
        int colon=name.indexOf(':');
        String namespace=colon<=0?"minecraft":name.substring(0,colon);
        String path=colon<0?name:name.substring(colon+1);
        if (namespace.equals("..") || !NAMESPACE.matcher(namespace).matches() || !PATH.matcher(path).matches())
            throw new IllegalArgumentException("Not a valid resource location: "+name);
        return namespace+":"+path;
    }

    /** Smart date resolution uses the stored offset and returns the signed millisecond instant. */
    public static long parseObtained(String supplied) {
        try { return OffsetDateTime.parse(supplied,OBTAINED).toInstant().toEpochMilli(); }
        catch (DateTimeException | ArithmeticException invalid) {
            throw new IllegalArgumentException("Text '"+supplied+"' could not be parsed",invalid);
        }
    }

    /** Serialize each instant at the requested zone's offset at that instant. */
    public static String formatObtained(long millis,ZoneId zone) {
        return OBTAINED.format(Instant.ofEpochMilli(millis).atZone(Objects.requireNonNull(zone)));
    }
}
