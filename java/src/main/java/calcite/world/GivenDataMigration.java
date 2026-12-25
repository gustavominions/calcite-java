package calcite.world;

// Detached value dispatch from Calcite src/datafix/given.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;
import java.util.Objects;

/**
 * Detached value migration over the existing Java historical field stages.
 * This is not a bound live_data_fix ABI call. The helpers still cover selected
 * migration stages: missing typed migrations throw rather than claim success.
 * Native warning collection is not yet represented by these helper APIs; this
 * dispatch is deliberately not exposed to the plugin host.
 */
public final class GivenDataMigration {
    private GivenDataMigration() {}

    public enum Reason { KIND, VALUE }

    public static final class Unfixed extends IllegalArgumentException {
        private final Reason reason;
        private Unfixed(Reason reason) { super(reason.name().toLowerCase(java.util.Locale.ROOT));this.reason=reason; }
        private Unfixed(Reason reason, Throwable cause) { super(reason.name().toLowerCase(java.util.Locale.ROOT),cause);this.reason=reason; }
        public Reason reason() { return reason; }
    }

    /** Unknown kinds are refused even for future versions; known future values stay unchanged. */
    public static Tag upgrade(String kind,Tag value,int version) {
        Objects.requireNonNull(kind,"kind");
        Objects.requireNonNull(value,"value");
        if (!kind.equals("structure") && !kind.equals("text_component")
                && !kind.equals("block_state") && !kind.equals("item_stack"))
            throw new Unfixed(Reason.KIND);
        if (version >= MinecraftProtocol.DATA_VERSION) return value;
        int from=Math.max(HistoricalEarlyData.FIRST,version), to=MinecraftProtocol.DATA_VERSION;
        if (kind.equals("text_component")) {
            // The flattening-stage primitive rejection is a value error, not a missing
            // implementation; don't swallow other explicitly unimplemented text stages.
            if (HistoricalItemText.rejectedPrimitive(value,from,to)) throw new Unfixed(Reason.VALUE);
            return HistoricalItemText.text(value,from,to);
        }
        if (!(value instanceof CompoundTag compound)) throw new Unfixed(Reason.VALUE);
        if (kind.equals("block_state"))
            return HistoricalBlockState.upgradeBetween(compound,from*10,to*10);
        if (kind.equals("structure")) {
            try { return HistoricalStructureData.upgrade(compound,from,to); }
            catch (HistoricalStructureData.UnloadableTemplate invalid) { throw new Unfixed(Reason.VALUE,invalid); }
        }
        try {
            Tag item=compound;
            boolean early=from<HistoricalEarlyData.LAST;
            if(early) {
                item=HistoricalEarlyData.item(item,from,HistoricalEarlyData.LAST);
                from=HistoricalEarlyData.LAST;
            }
            if(from<3819) item=HistoricalItemNames.reread(item,from,false,0);
            if(!(item instanceof CompoundTag stack)) throw new Unfixed(Reason.VALUE);
            Tag upgraded=HistoricalEraPipeline.item(stack,from,to);
            return early?HistoricalEarlyData.stripItemMarks(upgraded):upgraded;
        } catch (HistoricalEarlyData.RecordFailure invalid) {
            throw new Unfixed(Reason.VALUE,invalid);
        }
    }
}
