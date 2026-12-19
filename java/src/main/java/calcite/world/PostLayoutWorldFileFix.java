package calcite.world;

// Detached late-layout steps of pinned Calcite storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Typed metadata replacement for an already-moved world before the 4899 filefix. */
public final class PostLayoutWorldFileFix {
    private PostLayoutWorldFileFix() {}

    public record Plan(CompoundTag level, Optional<CompoundTag> gameRules, List<String> info) {
        public Plan { info = List.copyOf(info); }
    }

    /** Plans final tags only; the caller supplies an already-decoded level.dat and any game rules. */
    public static Plan plan(CompoundTag levelFile, Optional<CompoundTag> rules, long now) {
        if (!(levelFile.children().get("Data") instanceof CompoundTag original)) throw outside();
        int from = ChunkSidecarNbt.version(original, -1);
        if (from < 4772 || from >= 4899) throw outside();
        var gameRules = SavedGameRulesFileFix.plan(original, rules);
        return new Plan(stampVersion(original, now), gameRules.replacement().or(() -> rules), gameRules.info());
    }

    public static CompoundTag stampVersion(CompoundTag level, long now) {
        var updated = new LinkedHashMap<String, Tag>(level.children());
        updated.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        updated.put("LastPlayed", new LongTag(now));
        updated.put("Version", new CompoundTag(Map.of("Name", new StringTag(MinecraftProtocol.VERSION_NAME),
                "Id", new IntTag(MinecraftProtocol.DATA_VERSION), "Snapshot", new ByteTag((byte)0),
                "Series", new StringTag("main"))));
        return new CompoundTag(updated);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the 4772–4898 level metadata file fix");
    }
}
