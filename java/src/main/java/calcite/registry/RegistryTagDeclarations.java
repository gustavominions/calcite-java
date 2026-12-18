package calcite.registry;

import calcite.data.JsonReader;
import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Id;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

/** Decodes only supplied tag bytes and the names of their already indexed resources. */
public final class RegistryTagDeclarations {
    private static final RegistryTags.Declaration EMPTY = new RegistryTags.Declaration(List.of(), false);
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern IDENTIFIER_PATH = Pattern.compile("[a-z0-9/._-]*");

    private RegistryTagDeclarations() {}

    public enum State { INVALID_JSON, INVALID_DECLARATION, DECODED }
    public record Decoded(State state, Optional<RegistryTags.Declaration> declaration) {}
    public record Collected(RegistryTags tags, List<String> errors) {
        public Collected { errors = List.copyOf(errors); }
    }

    /** A malformed JSON value and a valid JSON non-declaration have different loader semantics. */
    public static Decoded decode(byte[] supplied) {
        Object json;
        try {
            json = JsonReader.parseTree(new String(supplied, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException syntax) {
            return new Decoded(State.INVALID_JSON, Optional.empty());
        }
        if (!(json instanceof Map<?, ?> fields) || !(fields.get("values") instanceof List<?> values))
            return badDeclaration();

        var entries = new ArrayList<RegistryTags.Entry>();
        for (Object value : values) {
            RegistryTags.Entry entry = entry(value);
            if (entry == null) return badDeclaration();
            entries.add(entry);
        }
        Object replace = fields.get("replace");
        if (replace != null && !(replace instanceof Boolean)) return badDeclaration();
        return new Decoded(State.DECODED, Optional.of(new RegistryTags.Declaration(entries, Boolean.TRUE.equals(replace))));
    }

    private static Decoded badDeclaration() {
        return new Decoded(State.INVALID_DECLARATION, Optional.empty());
    }

    private static RegistryTags.Entry entry(Object value) {
        if (value instanceof String reference) return reference(reference, true);
        if (!(value instanceof Map<?, ?> fields) || !(fields.get("id") instanceof String reference)) return null;
        Object flag = fields.get("required");
        if (flag != null && !(flag instanceof Boolean)) return null;
        return reference(reference, !Boolean.FALSE.equals(flag));
    }

    private static RegistryTags.Entry reference(String reference, boolean required) {
        boolean tag = reference.startsWith("#");
        String name = tag ? reference.substring(1) : reference;
        int colon = name.indexOf(':');
        String namespace = colon <= 0 ? "minecraft" : name.substring(0, colon);
        String path = name.substring(colon + 1);
        if (namespace.equals("..") || !NAMESPACE.matcher(namespace).matches() || !IDENTIFIER_PATH.matcher(path).matches())
            return null;
        return new RegistryTags.Entry(new Id(namespace, path), tag, required);
    }

    /** Collects tag definitions low to high. Invalid JSON doesn't declare a tag; other JSON does. */
    public static Collected collect(String group, List<PackResourceStacks.Stack<byte[]>> stacks,
                                    IntFunction<String> packName) {
        var errors = new ArrayList<String>();
        var fragments = new ArrayList<RegistryTags.Fragment>();
        for (var stack : stacks) {
            var name = RegistryTags.stackName(group, stack.id());
            for (var resource : stack.resources()) {
                String source = packName.apply(resource.pack());
                var decoded = decode(resource.reference());
                if (decoded.state() != State.DECODED)
                    errors.add("Couldn't read tag list " + text(name) + " from " + text(stack.id()) + " in data pack " + source);
                if (decoded.state() != State.INVALID_JSON) {
                    // A valid JSON file declares the tag even if its fields do not decode.
                    fragments.add(new RegistryTags.Fragment(name, decoded.declaration().orElse(EMPTY), source));
                }
            }
        }
        return new Collected(RegistryTags.merge(fragments), errors);
    }

    private static String text(Id id) { return id.namespace() + ":" + id.path(); }
}
