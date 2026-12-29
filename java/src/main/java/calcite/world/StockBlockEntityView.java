package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ProtocolException;
import java.util.*;

/** Frozen server block entity IDs and the types all their blocks have in an approved stock block view. */
public final class StockBlockEntityView {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int BASE=STOCK.blockEntityTypeCount();
    static final StockBlockEntityView EMPTY=new StockBlockEntityView(Map.of(),Map.of(),new int[0],new boolean[0],Map.of());
    private final Map<String,Integer> custom,owners;
    private final int[] shown;
    private final boolean[] synced;
    private final Map<Integer,Integer> remap;
    private StockBlockEntityView(Map<String,Integer> custom,Map<String,Integer> owners,int[] shown,boolean[] synced,Map<Integer,Integer> remap) {
        this.custom=custom;this.owners=owners;this.shown=shown;this.synced=synced;this.remap=remap;
    }

    /** Entries are in the frozen custom block_entity_type registry order.
     * blocks are the actual block declarations referencing the type (not the
     * native BlockEntityDef.blocks list); sync controls the saved FULL source. */
    public record Type(String name,List<String> blocks,boolean sync) {
        public Type(String name,List<String> blocks){this(name,blocks,true);}
        public Type {
            if(!ClimateRouter.qualified(name).equals(name)||name.endsWith(":")||STOCK.blockEntityType(name)>=0)
                throw new IllegalArgumentException("invalid or stock block entity type");
            blocks=List.copyOf(blocks);
        }
    }

    static StockBlockEntityView of(GeneratedBlockRegistry registry,int[] shownStates,List<Type> types) {
        var ordered=List.copyOf(types);
        if(ordered.isEmpty())return EMPTY;
        var names=new HashMap<String,Integer>();
        var owner=new HashMap<String,Integer>();
        int[] match=new int[ordered.size()];Arrays.fill(match,-2);
        var synced=new boolean[ordered.size()];
        for(int i=0;i<ordered.size();i++) {
            var type=ordered.get(i);synced[i]=type.sync();
            if(names.putIfAbsent(type.name(),BASE+i)!=null)throw new IllegalArgumentException("duplicate block entity type");
            for(var key:type.blocks())if(owner.putIfAbsent(key,i)!=null)throw new IllegalArgumentException("duplicate block entity owner");
        }
        var seen=new HashSet<String>();
        int base=STOCK.blockStates().size();
        for(int i=0;i<shownStates.length;i++) {
            var tag=registry.names().encode(base+i);
            var name=(StringTag)(tag instanceof CompoundTag c?c.children().get("id"):tag);
            Integer at=owner.get(name.value());
            if(at==null)continue;
            seen.add(name.value());
            if(shownStates[i]<0)throw new IllegalArgumentException("missing shown state for block entity owner "+name.value());
            var type=StockTemplateBlockEntities.typeForStockBlock(STOCK.blockType(shownStates[i]));
            int kind=type==null?-1:STOCK.blockEntityType(type);
            match[at]=match[at]==-2||match[at]==kind?kind:-1;
        }
        if(!seen.equals(owner.keySet()))throw new IllegalArgumentException("unknown block entity owner");
        for(int i=0;i<match.length;i++)if(match[i]<0)match[i]=-1;
        return new StockBlockEntityView(Map.copyOf(names),Map.copyOf(owner),match,synced,Map.of());
    }

    /** A stock client may reorder known types; no modded type is ever a wire target. */
    StockBlockEntityView withStockRemap(Map<Integer,Integer> mapping) {
        var keys=Map.copyOf(mapping);
        if(!keys.keySet().equals(new HashSet<>(keys.values()))||keys.keySet().stream().anyMatch(k->k<0||k>=BASE))
            throw new IllegalArgumentException("expected stock block entity permutation");
        return new StockBlockEntityView(custom,owners,shown,synced,keys);
    }

    /** Native CAL-2676 custom_update_tag: the explicit client view replaces
     * saved fields entirely, or fall back to saved data without owner metadata. */
    static Tag customUpdateTag(CompoundTag saved) {
        Tag client=saved.children().get("calcite:client");
        if(client!=null)return client;
        var update=new java.util.LinkedHashMap<>(saved.children());
        for(String key:List.of("id","x","y","z","keepPacked","calcite:placed"))update.remove(key);
        return new CompoundTag(update);
    }

    int typeForBlock(String name){var at=owners.get(name);return at==null?-1:BASE+at;}
    int serverId(String name) { return custom.getOrDefault(name,-1); }
    /** Native full chunk source includes only custom block-entity types with sync on. */
    boolean serverSynced(int id) {
        return id>=BASE&&id<BASE+synced.length&&synced[id-BASE];
    }
    int clientType(int server) throws ProtocolException {
        if(server<0||server>=BASE+shown.length)throw new ProtocolException("unknown server block entity type "+server);
        int known=server<BASE?server:shown[server-BASE];
        return known<0?-1:remap.getOrDefault(known,known);
    }
}
