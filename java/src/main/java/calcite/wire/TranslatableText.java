package calcite.wire;

import calcite.wire.NbtCodec.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Trusted client text: the client, not the server, resolves the translation key. */
public record TranslatableText(String key, Optional<String> fallback, List<TranslatableText.Argument> arguments) {
    public TranslatableText {
        Objects.requireNonNull(key);
        Objects.requireNonNull(fallback);
        arguments = List.copyOf(arguments);
    }

    public TranslatableText(String key) {
        this(key, Optional.empty(), List.of());
    }

    public sealed interface Argument permits Text, Number, Flag {
        Tag toNbt();
    }

    /** A retained literal or already encoded nested component. */
    public record Text(Tag value) implements Argument {
        public Text {
            if (!(value instanceof StringTag || value instanceof CompoundTag || value instanceof ListTag))
                throw new IllegalArgumentException("not a text component root");
        }
        @Override public Tag toNbt() { return value; }
    }

    public record Number(Tag value) implements Argument {
        public Number {
            value = switch (value) {
                case ByteTag v -> v;
                case ShortTag v -> v;
                case IntTag v -> v;
                case LongTag v -> v;
                case FloatTag v -> new FloatTag(v.value() == 0.0f ? 0.0f : Float.isNaN(v.value()) ? Float.NaN : v.value());
                case DoubleTag v -> new DoubleTag(v.value() == 0.0 ? 0.0 : Double.isNaN(v.value()) ? Double.NaN : v.value());
                default -> throw new IllegalArgumentException("not a numeric translation argument");
            };
        }
        @Override public Tag toNbt() { return value; }
    }

    public record Flag(boolean value) implements Argument {
        @Override public ByteTag toNbt() { return new ByteTag((byte) (value ? 1 : 0)); }
    }

    public CompoundTag toNbt() {
        // The original uses JavaHashMap for component compounds.
        var tags = new HashMap<String, Tag>();
        tags.put("translate", new StringTag(key));
        fallback.ifPresent(text -> tags.put("fallback", new StringTag(text)));
        if (!arguments.isEmpty()) tags.put("with", argumentList());
        return new CompoundTag(tags);
    }

    private ListTag argumentList() {
        var values = arguments.stream().map(Argument::toNbt).toList();
        int kind = values.getFirst().type();
        if (kind != 10 && values.stream().allMatch(tag -> tag.type() == kind)) return new ListTag(kind, values);

        // NbtOps stores a mixed list as compounds, leaving actual compounds unwrapped.
        var wrapped = new ArrayList<Tag>(values.size());
        for (var value : values) {
            wrapped.add(value instanceof CompoundTag c && !(c.children().size() == 1 && c.children().containsKey(""))
                    ? value : new CompoundTag(Map.of("", value)));
        }
        return new ListTag(10, wrapped);
    }
}
