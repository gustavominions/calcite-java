package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Flush-local selection of references, not serialized data or a second resident index. */
@FunctionalInterface
interface DirtyEntityRows {
    @FunctionalInterface
    interface Save<T> { CompoundTag write(T resident) throws IOException; }

    void append(ChunkPos column,List<CompoundTag> rows) throws IOException;

    DirtyEntityRows EMPTY=(column,rows)->{};

    static <T> DirtyEntityRows group(Collection<T> residents,Set<ChunkPos> dirty,
                                      Function<T,ChunkPos> column,Save<T> save) {
        if(residents.isEmpty())return EMPTY;
        var buckets=new HashMap<ChunkPos,List<T>>();
        // Preserve insertion order within each column, without keeping any clean resident.
        for(var resident:residents) {
            var pos=column.apply(resident);
            if(dirty.contains(pos))buckets.computeIfAbsent(pos,ignored->new ArrayList<>()).add(resident);
        }
        if(buckets.isEmpty())return EMPTY;
        return (pos,rows)->{
            var selected=buckets.get(pos);
            if(selected!=null)for(var resident:selected)rows.add(save.write(resident));
        };
    }
}
