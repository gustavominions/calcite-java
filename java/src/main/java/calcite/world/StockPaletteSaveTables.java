package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.PalettePayload;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;

/** Native storage.chunk SaveTables/SaveCache, for ordinary generated stock
 * section entries only. Lazy shared stock IDs keep cold worlds small. The
 * bounded two-slot identity directory is only an accelerator: collisions
 * cannot change bytes or validation, and read/custom NBT is never interned. */
final class StockPaletteSaveTables {
    private StockPaletteSaveTables(){}
    private static volatile Tables shared;
    private record Entry(PalettePayload direct,PalettePayload wrapped){}

    static ListTag palette(RuntimePalette.Kind kind,ChunkSectionNbt.Registry registry,int[] ids){
        var stock=VanillaWorldRegistries.v26_4_1();
        boolean blocks=kind==RuntimePalette.Kind.BLOCK_STATES;
        // Identity, not names, sizes or equal IDs: no modded/negotiated registry.
        if(blocks?registry!=stock.blockStates()&&registry!=GeneratedStateCodec.stock():registry!=stock.biomes())return null;
        if(ids.length==0)return null;
        Tables tables=shared;
        if(tables==null)tables=initialize(stock);
        var entries=blocks?tables.blocks:tables.biomes;
        var names=new ArrayList<Tag>(ids.length);
        int type=0;boolean mixed=false;
        for(int id:ids){
            Tag tag=tables.entry(entries,registry,id).direct.tag();
            if(tag.type()!=8&&(!blocks||tag.type()!=10))throw new IllegalArgumentException("wrong NBT type for " + kind + " registry entry " + id);
            if(type==0)type=tag.type();else if(type!=tag.type())mixed=true;
            names.add(tag);
        }
        if(mixed){
            for(int i=0;i<ids.length;i++)if(names.get(i) instanceof StringTag)
                names.set(i,tables.entry(entries,registry,ids[i]).wrapped.tag());
            type=10;
        }
        return new ListTag(type,names);
    }

    static byte[] write(NbtCodec.Named named)throws IOException {
        Tables tables=shared;
        return tables==null?NbtCodec.writeNamed(named):NbtCodec.writeNamedWithPaletteCache(named,tables);
    }
    private static synchronized Tables initialize(VanillaWorldRegistries stock){
        if(shared==null)shared=new Tables(stock);
        return shared;
    }

    private static final class Tables implements Function<Tag,PalettePayload> {
        final AtomicReferenceArray<Entry> blocks,biomes;
        // At most 2 references for each bucket, no per-hit allocation, no locking
        // while writing. A full bucket does not evict the canonical ID entry.
        private static final int BUCKETS=1<<16;
        final AtomicReferenceArray<PalettePayload> identities=new AtomicReferenceArray<>(BUCKETS*2);
        Tables(VanillaWorldRegistries stock){
            blocks=new AtomicReferenceArray<>(stock.blockStates().size());
            biomes=new AtomicReferenceArray<>(stock.biomes().size());
        }
        Entry entry(AtomicReferenceArray<Entry> table,ChunkSectionNbt.Registry registry,int id){
            Entry hit=table.get(id);
            if(hit!=null)return hit;
            try{
                Tag tag=registry.encode(id);
                PalettePayload direct=NbtCodec.cachePalettePayload(tag);
                PalettePayload wrapped=tag instanceof StringTag
                        ?NbtCodec.cachePalettePayload(new CompoundTag(Map.of("",tag))):direct;
                Entry made=new Entry(direct,wrapped);
                if(table.compareAndSet(id,null,made)){
                    remember(direct);if(wrapped!=direct)remember(wrapped);return made;
                }
                return table.get(id);
            }catch(IOException impossible){throw new IllegalStateException("invalid stock palette payload",impossible);}
        }
        private static int slot(Tag tag){
            int hash=System.identityHashCode(tag);return ((hash^(hash>>>16))&(BUCKETS-1))*2;
        }
        private void remember(PalettePayload payload){
            int at=slot(payload.tag());
            if(!identities.compareAndSet(at,null,payload))identities.compareAndSet(at+1,null,payload);
        }
        @Override public PalettePayload apply(Tag tag){
            int at=slot(tag);
            PalettePayload first=identities.get(at);
            if(first!=null&&first.tag()==tag)return first;
            PalettePayload second=identities.get(at+1);
            return second!=null&&second.tag()==tag?second:null;
        }
    }
}
