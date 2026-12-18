package calcite.wire;

import calcite.game.MobEffects;
import calcite.game.PreparedRegeneration;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityMetadata.*;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

public final class PreparedRegenerationMetadataTest {
    public static void main(String[] args) throws Exception {
        var clear = state(false, true, 1, List.of());
        var ambient = state(true, true, 100, List.of());
        var normal = state(false, true, 50, List.of(new MobEffects.Details(100, 0, true, true, true)));
        var hiddenParticles = state(false, false, 50, List.of());
        equal(28, PlayParticlePackets.Type.ENTITY_EFFECT.ordinal());
        equal(9, MobEffects.Kind.REGENERATION.id());
        equal(List.of(particles(OptionalInt.of(0xffcd5cab)), ambience(false)), normal.metadataFields());
        equal(List.of(particles(OptionalInt.of(0x26cd5cab)), ambience(true)), ambient.metadataFields());
        equal(List.of(particles(OptionalInt.empty()), ambience(true)), hiddenParticles.metadataFields());
        clear.tickPlayer();
        equal(List.of(particles(OptionalInt.empty())), clear.metadataFields());

        Map<String, String> nativeRows = new LinkedHashMap<>();
        try (var input = PreparedRegenerationMetadataTest.class.getResourceAsStream("/calcite/wire/prepared-regeneration-metadata-calcite.txt")) {
            if (input == null) throw new AssertionError("missing pinned metadata bytes");
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                var pair = line.split(" ", 2);
                nativeRows.put(pair[0], pair[1]);
            }
        }
        // The native tracker emits only dirty fields. The projection does not do dirty tracking.
        sameBody(nativeRows, "normal", normal.metadataFields().subList(0, 1));
        sameBody(nativeRows, "ambient", ambient.metadataFields());
        sameBody(nativeRows, "ambient-refresh", ambient.metadataFields().subList(0, 1));
        sameBody(nativeRows, "clear-normal", clear.metadataFields());
        sameBody(nativeRows, "clear-ambient", clear.metadataFields());
        sameBody(nativeRows, "hidden-particles", hiddenParticles.metadataFields().subList(1, 2));
        equal("-", nativeRows.get("stays-clear"));

        rejects("66ac020a11011dffcd5cabff"); // another particle type
        rejects("66ac020a1102ff"); // outside the single-effect profile
        rejects("66ac02091100ff"); // wrong metadata slot
        System.out.println("Prepared regeneration metadata: exact stock particle/ambient fields and six native packet bodies.");
    }

    private static PreparedRegeneration state(boolean ambient, boolean visible, int ticks, List<MobEffects.Details> hidden) {
        var active = new MobEffects.Active(MobEffects.Kind.REGENERATION,
                new MobEffects.Details(ticks, 1, ambient, visible, true), hidden);
        return PreparedRegeneration.read(new CompoundTag(Map.of("Health", new FloatTag(10F),
                "active_effects", new ListTag(10, List.of(active.saved())))));
    }

    private static Field particles(OptionalInt argb) { return new Field(10, new EntityEffectParticles(argb)); }

    private static Field ambience(boolean ambient) { return new Field(11, new Flag(ambient)); }

    private static void sameBody(Map<String, String> nativeRows, String key, List<Field> fields) throws Exception {
        var nativeHex = nativeRows.get(key);
        var projected = new Update(300, fields);
        equal(nativeHex, HexFormat.of().formatHex(PlayEntityMetadata.write(projected)));
        equal(projected, PlayEntityMetadata.read(HexFormat.of().parseHex(nativeHex)));
    }

    private static void rejects(String hex) throws Exception {
        try {
            PlayEntityMetadata.read(HexFormat.of().parseHex(hex));
            throw new AssertionError("accepted unsupported particle metadata: " + hex);
        } catch (ProtocolException expected) { }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
