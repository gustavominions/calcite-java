package calcite.world;

// The accepted record layout comes from pinned Calcite world.body and world.experience_orb (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Evidence for the one canonical airborne XP orb a prepared owner may choose to support. */
public final class OrdinaryOrbSection {
    private OrdinaryOrbSection() {}

    public sealed interface Read permits SavedSection, NoSection {}
    public record SavedSection(CompoundTag root) implements Read {}
    public enum NoSection implements Read { ABSENT, UNREADABLE }

    public sealed interface Evidence permits Status, Orb {}
    public enum Status implements Evidence { ABSENT, UNREADABLE, EMPTY, INCOMPATIBLE_SECTION, OUTSIDE_PROFILE }
    public record Orb(ChunkPos section, UUID uuid, Vec3 position, Vec3 motion, float yaw, float pitch,
                      boolean noGravity, double fallDistance, ExperienceOrb.Saved tickFields, CompoundTag original) implements Evidence {}

    private static final Set<String> ENVELOPE = Set.of("DataVersion", "Position", "Entities");
    private static final Map<String, Tag> DEFAULT_BODY = Map.of(
            "Fire", new ShortTag((short) 0), "Air", new ShortTag((short) 300),
            "OnGround", new ByteTag((byte) 0), "Invulnerable", new ByteTag((byte) 0), "PortalCooldown", new IntTag(0));
    private static final Set<String> FIELDS;
    static {
        var required = new HashSet<>(DEFAULT_BODY.keySet());
        required.addAll(Set.of("id", "Pos", "Motion", "Rotation", "UUID", "Health", "Age", "Value", "Count", "fall_distance"));
        FIELDS = Set.copyOf(required);
    }

    /** Validates saved data only, without implying FULL terrain, simulation readiness or an allocated ID. */
    public static Evidence classify(ChunkPos expected, Read source) {
        if (source == NoSection.ABSENT) return Status.ABSENT;
        if (source == NoSection.UNREADABLE) return Status.UNREADABLE;
        var root = ((SavedSection) source).root();
        var header = root.children();
        if (!header.keySet().equals(ENVELOPE)
                || !new IntTag(MinecraftProtocol.DATA_VERSION).equals(header.get("DataVersion"))
                || !(header.get("Position") instanceof IntArrayTag position) || position.value().length != 2
                || !(header.get("Entities") instanceof ListTag list)
                || (list.elementType() != 10 && !(list.elements().isEmpty() && list.elementType() == 0)))
            return Status.INCOMPATIBLE_SECTION;
        var section = EntityChunkData.readCurrent(expected, root);
        if (section.placement() != EntityChunkData.Placement.RIGHT || !section.diagnostics().isEmpty())
            return Status.INCOMPATIBLE_SECTION;
        if (section.entities().isEmpty()) return Status.EMPTY;
        if (section.entities().size() != 1) return Status.OUTSIDE_PROFILE;
        var original = section.entities().getFirst();
        if (!list.elements().getFirst().equals(original)) return Status.INCOMPATIBLE_SECTION;
        return orb(expected, original);
    }

    private static Evidence orb(ChunkPos expected, CompoundTag entity) {
        var fields = entity.children();
        boolean floating = fields.containsKey("NoGravity");
        if (fields.size() != FIELDS.size() + (floating ? 1 : 0) || !fields.keySet().containsAll(FIELDS)
                || !new StringTag("minecraft:experience_orb").equals(fields.get("id"))
                || (floating && !new ByteTag((byte) 1).equals(fields.get("NoGravity")))
                || !fields.entrySet().containsAll(DEFAULT_BODY.entrySet())
                || !(fields.get("fall_distance") instanceof DoubleTag fall) || !Double.isFinite(fall.value())
                || fall.value()<0 || fall.value()>20_000_000) return Status.OUTSIDE_PROFILE;

        var position = vector(fields.get("Pos"));
        var motion = vector(fields.get("Motion"));
        if (position == null || motion == null || Math.abs(position.x()) > 30000512.0
                || Math.abs(position.z()) > 30000512.0 || Math.abs(position.y()) > 20000000.0
                || Math.abs(motion.x()) > 10 || Math.abs(motion.y()) > 10 || Math.abs(motion.z()) > 10
                || !expected.equals(new ChunkPos((int) Math.floor(position.x()) >> 4, (int) Math.floor(position.z()) >> 4)))
            return Status.OUTSIDE_PROFILE;
        if (!(fields.get("Rotation") instanceof ListTag angles) || angles.elementType() != 5 || angles.elements().size() != 2
                || !(fields.get("UUID") instanceof IntArrayTag uuid) || uuid.value().length != 4
                || !(fields.get("Health") instanceof ShortTag health) || health.value() <= 0 || health.value() > 5
                || !(fields.get("Age") instanceof ShortTag age) || age.value() < 0 || age.value() >= ExperienceOrb.LIFETIME
                || !(fields.get("Value") instanceof ShortTag value) || value.value() <= 0
                || !(fields.get("Count") instanceof IntTag count) || count.value() <= 0) return Status.OUTSIDE_PROFILE;
        float yaw = ((FloatTag) angles.elements().get(0)).value(), pitch = ((FloatTag) angles.elements().get(1)).value();
        if (!Float.isFinite(yaw) || Math.abs(yaw) >= 360 || !Float.isFinite(pitch) || pitch != 0) return Status.OUTSIDE_PROFILE;
        var bits = uuid.value();
        var identity = new UUID((long) bits[0] << 32 | Integer.toUnsignedLong(bits[1]),
                (long) bits[2] << 32 | Integer.toUnsignedLong(bits[3]));
        return new Orb(expected, identity, position, motion, yaw, pitch, floating, fall.value(),
                new ExperienceOrb.Saved(health.value(), age.value(), value.value(), count.value()), entity);
    }

    private static Vec3 vector(Tag tag) {
        if (!(tag instanceof ListTag list) || list.elementType() != 6 || list.elements().size() != 3) return null;
        double x = ((DoubleTag) list.elements().get(0)).value(), y = ((DoubleTag) list.elements().get(1)).value(),
                z = ((DoubleTag) list.elements().get(2)).value();
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z) ? new Vec3(x, y, z) : null;
    }
}
