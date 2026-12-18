package calcite.world;

// Detached scalar from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;

/** The fire-radius part of GameRuleRegistryFix, not a level or file upgrade. */
public final class LegacyFireRule {
    private static final int VERSION=4658;
    private static final String FIRE="doFireTick";
    private static final String AWAY="allowFireTicksAwayFromPlayer";
    private static final String RADIUS="minecraft:fire_spread_radius_around_player";

    private LegacyFireRule() {}

    /** Replaces only the old fire scalars in a detached rules compound. */
    public static CompoundTag upgrade(CompoundTag rules,int from,int to){
        Objects.requireNonNull(rules);
        if(from>=VERSION||to<VERSION)return rules;
        var tags=new HashMap<>(rules.children());
        boolean fire=truth(tags.remove(FIRE),true);
        boolean away=truth(tags.remove(AWAY),false);
        if(!fire||away)tags.put(RADIUS,new IntTag(fire?-1:0));
        return new CompoundTag(tags);
    }

    private static boolean truth(Tag tag,boolean fallback){
        return tag instanceof StringTag s?s.value().toLowerCase(Locale.ROOT).equals("true"):fallback;
    }
}
