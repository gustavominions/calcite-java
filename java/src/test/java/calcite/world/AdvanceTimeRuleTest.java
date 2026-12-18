package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AdvanceTimeRuleTest {
    private record Case(String name, Optional<Tag> value) {}

    private static Case sample(String name, Tag value) { return new Case(name, Optional.of(value)); }

    public static void main(String[] args) throws Exception {
        var samples = List.of(new Case("absent", Optional.empty()),
                sample("byte-zero", new ByteTag((byte) 0)), sample("byte-negative", new ByteTag((byte) -1)),
                sample("short-zero", new ShortTag((short) 0)), sample("short-negative", new ShortTag((short) -7)),
                sample("int-zero", new IntTag(0)), sample("int-positive", new IntTag(257)),
                sample("long-zero", new LongTag(0)), sample("long-not-int", new LongTag(1L << 32)),
                sample("float-negative-zero", new FloatTag(-0.0f)), sample("float-fraction", new FloatTag(0.5f)),
                sample("float-nan", new FloatTag(Float.NaN)), sample("double-zero", new DoubleTag(0.0)),
                sample("double-fraction", new DoubleTag(-0.25)), sample("double-subnormal", new DoubleTag(Double.MIN_VALUE)),
                sample("double-infinity", new DoubleTag(Double.NEGATIVE_INFINITY)),
                sample("text-fallback", new StringTag("false")), sample("compound-fallback", new CompoundTag(Map.of())));
        var rows = new ArrayList<String>();
        for (var sample : samples) {
            rows.add(sample.name() + " " + AdvanceTimeRule.readCanonical(sample.value()).advanceTime());
        }
        String trace = String.join("\n", rows) + "\n";
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(AdvanceTimeRuleTest.class.getResourceAsStream("advance-time-rule-26.4.1.txt"))) {
            String expected = new String(fixture.readAllBytes(), StandardCharsets.UTF_8);
            if (!trace.equals(expected)) throw new AssertionError(trace + " != " + expected);
        }
    }
}
