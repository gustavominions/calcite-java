package calcite.game;

// Port of the saved fields changed by Calcite's ordinary farm animal birth (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** Applies a farm birth to previously prepared entity records without allocating or inserting entities. */
public final class FarmBirthRecords {
    private FarmBirthRecords() {}

    public record Applied(CompoundTag parent, Optional<CompoundTag> partner, CompoundTag newborn) {}

    /**
     * The newborn template comes from a fresh entity factory. Variant names are in the kind's
     * registry order; no variant-name registry is used for mooshrooms. An absent partner has
     * already left the entity store. Experience, criteria and add order belong to the caller.
     */
    public static Applied apply(FarmBreeding.Birth birth, CompoundTag parent, Optional<CompoundTag> partner,
                                CompoundTag newbornTemplate, List<String> variantNames) {
        String type = switch (birth.kind()) {
            case COW -> "minecraft:cow";
            case PIG -> "minecraft:pig";
            case CHICKEN -> "minecraft:chicken";
            case MOOSHROOM -> "minecraft:mooshroom";
        };

        CompoundTag finishedParent = coolOff(parent, type);
        Optional<CompoundTag> finishedPartner = partner.map(entity -> coolOff(entity, type));

        requireType(newbornTemplate, type);
        var baby = new LinkedHashMap<>(newbornTemplate.children());
        var at = birth.at();
        baby.put("Pos", new ListTag(6, List.of(new DoubleTag(at.x()), new DoubleTag(at.y()), new DoubleTag(at.z()))));
        baby.put("Rotation", new ListTag(5, List.of(new FloatTag(0), new FloatTag(0))));
        new AnimalGrowth(AnimalGrowth.Kind.ORDINARY, new AnimalGrowth.Saved(-24000, 0, false, 0, null, false))
                .saveFields(baby);
        int variant = birth.variant();
        if (birth.kind() == FarmBreeding.Kind.MOOSHROOM) {
            baby.put("Type", new StringTag(variant == 1 ? "brown" : "red"));
        } else if (variant >= 0 && variant < variantNames.size()) {
            baby.put("variant", new StringTag(variantNames.get(variant)));
        } else {
            baby.remove("variant");
        }
        return new Applied(finishedParent, finishedPartner, new CompoundTag(baby));
    }

    private static CompoundTag coolOff(CompoundTag entity, String expectedType) {
        requireType(entity, expectedType);
        var clocks = AnimalGrowth.readFields(entity).orElseThrow();
        var fields = new LinkedHashMap<>(entity.children());
        clocks.finishBreeding();
        clocks.saveFields(fields);
        return new CompoundTag(fields);
    }

    private static void requireType(CompoundTag entity, String expected) {
        if (!(entity.children().get("id") instanceof StringTag id) || !expected.equals(id.value()))
            throw new IllegalArgumentException("expected a matching " + expected + " entity");
    }
}
