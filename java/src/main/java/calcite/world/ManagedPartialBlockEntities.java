package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Only an exact fresh generated managed proto/receipt, never a live or foreign BE loader. */
final class ManagedPartialBlockEntities {
    private ManagedPartialBlockEntities(){}
    static List<CompoundTag> raw(ChunkNbtDocument source)throws IOException{
        if(!(source.tag().children().get("block_entities") instanceof ListTag rows)||
                !rows.elements().isEmpty()&&rows.elementType()!=10)throw new IOException("invalid managed proto block entity rows");
        var result=new ArrayList<CompoundTag>();
        for(var row:rows.elements()){
            if(!(row instanceof CompoundTag tag))throw new IOException("invalid managed proto block entity tag");result.add(tag);
        }
        return List.copyOf(result);
    }
    /** Fresh rows came from actual FeatureRegion. The cold receipt proves the same
     * bytes, but verify every stock state and position before the private projection. */
    private static Map<FeatureRegion.Pos,CompoundTag> checked(List<CompoundTag> rows,TerrainHandoff.Unlit terrain)throws IOException{
        var world=terrain.column();var center=terrain.position();var byPlace=new LinkedHashMap<FeatureRegion.Pos,CompoundTag>();
        for(var tag:rows){
            var f=tag.children();
            if(!(f.get("id") instanceof StringTag id)||!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)||
                    x.value()>>4!=center.x()||z.value()>>4!=center.z()||y.value()<world.minY()||y.value()>=world.maxYExclusive()||f.containsKey("keepPacked"))
                throw new IOException("managed proto block entity position/fields differ");
            var at=new FeatureRegion.Pos(x.value(),y.value(),z.value());
            if(byPlace.putIfAbsent(at,tag)!=null)throw new IOException("duplicate managed proto block entity");
            try{
                String actual=StockTemplateBlockEntities.kind(world.block(x.value()&15,y.value(),z.value()&15),tag);
                if(id.value().equals("DUMMY")){
                    if(!Set.of("id","x","y","z").equals(f.keySet()))throw new IOException("invalid managed proto marker");
                }else if(!actual.equals(id.value())||!(f.get("components") instanceof CompoundTag components)||!components.children().isEmpty())
                    throw new IOException("managed proto block entity differs from authenticated stock state");
            }catch(UnsupportedOperationException unsupported){throw new IOException("managed proto block entity has no stock state",unsupported);}
        }
        return byPlace;
    }
    static void validate(List<CompoundTag> rows,TerrainHandoff.Unlit terrain)throws IOException{checked(rows,terrain);}
    /** Native RegionChunk.saved puts even typed real rows into its pending map.
     * A later saved_block_entities copies that map and marks every row keepPacked=1.
     * Neither loaded() materialization nor a live ticker is entered here. */
    static List<CompoundTag> cold(List<CompoundTag> rows,TerrainHandoff.Unlit terrain)throws IOException{
        var byPlace=checked(rows,terrain);var pending=new GeneratedBlockEntityOrder.PendingPositions();
        for(var at:byPlace.keySet())pending.put(at);
        var out=new ArrayList<CompoundTag>(rows.size());
        for(var at:GeneratedBlockEntityOrder.save(null,pending,Set.of())){
            var fields=new HashMap<String,Tag>();
            byPlace.get(at).children().forEach(fields::put);fields.put("keepPacked",new ByteTag((byte)1));
            out.add(new CompoundTag(fields));
        }
        return List.copyOf(out);
    }
}
