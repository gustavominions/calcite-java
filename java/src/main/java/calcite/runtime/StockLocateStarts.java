package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.wire.NbtCodec.CompoundTag;
import java.util.Optional;
import java.util.Set;
import java.util.Objects;

/**
 * One real owner's view of a start before any locate generation. A known empty set is not
 * the same as a scan returning no structures. Held starts take precedence over storage.
 */
public record StockLocateStarts(ChunkPos column,Optional<Set<String>> known,
                                Optional<LocateSearchTape.Scan> read) {
    public StockLocateStarts {
        Objects.requireNonNull(column);
        known=known.map(Set::copyOf);
        Objects.requireNonNull(read);
        if(read.isPresent()&&!read.get().column().equals(column))
            throw new IllegalArgumentException("locate scan moved its column");
    }
    static StockLocateStarts held(ChunkPos at,Set<String> names){
        return new StockLocateStarts(at,Optional.of(names),Optional.empty());
    }
    public static StockLocateStarts unknown(ChunkPos at){
        return new StockLocateStarts(at,Optional.empty(),Optional.empty());
    }
    /** A successful physical scan which could or could not establish the starts. */
    public static StockLocateStarts stored(ChunkPos at,Optional<CompoundTag> structures,
            Optional<Set<String>> names){
        return new StockLocateStarts(at,names,Optional.of(new LocateSearchTape.Scan(at,true,
                false,false,structures.map(t->t),java.util.List.of())));
    }
}
