package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** A single stock proto marker whose fresh type needs no ticking, listener or custom codec. */
public final class SavedPendingBlockEntity {
    private SavedPendingBlockEntity() {}
    private static final Set<String> MARKER=Set.of("x","y","z","id");
    private static final Set<String> PACKED=Set.of("x","y","z","id","keepPacked");

    private static CompoundTag marker(ChunkNbtDocument doc,boolean requirePacked){
        if(!(doc.tag().children().get("block_entities") instanceof ListTag list)||list.elements().size()!=1
                ||!(list.elements().getFirst() instanceof CompoundTag tag))return null;
        var f=tag.children();
        if(!new StringTag("DUMMY").equals(f.get("id"))||!MARKER.equals(f.keySet())&&!PACKED.equals(f.keySet())
                ||!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag)||!(f.get("z") instanceof IntTag z)
                ||(x.value()>>4)!=doc.position().x()||(z.value()>>4)!=doc.position().z())return null;
        if(f.containsKey("keepPacked")&&!(f.get("keepPacked") instanceof ByteTag))return null;
        if(requirePacked&&(!(f.get("keepPacked") instanceof ByteTag packed)||packed.value()==0))return null;
        return tag;
    }

    private static String type(int state){
        var reg=VanillaWorldRegistries.v26_4_1();
        String type=StockTemplateBlockEntities.typeForStockBlock(reg.blockType(state));
        if(type==null)return null;
        return switch(type){
            case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:dispenser","minecraft:dropper",
                 "minecraft:enchanting_table","minecraft:banner","minecraft:comparator" -> type;
            default -> null;
        };
    }

    static boolean supportsProto(ChunkNbtDocument doc,SavedChunkFeed.Dimension dim){
        var row=marker(doc,false);
        if(row==null)return false;
        var f=row.children();int y=((IntTag)f.get("y")).value();
        if(y<dim.minY()||y>=dim.maxY())return false;
        try{
            var r=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=doc.section(y>>4).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,r));
            return palette.isPresent()&&type(palette.get().get(((IntTag)f.get("x")).value()&15,y&15,((IntTag)f.get("z")).value()&15))!=null;
        }catch(IllegalArgumentException malformed){return false;}
    }

    static void writePacked(Map<String,Tag> fields,ChunkNbtDocument source){
        var f=new HashMap<>(Objects.requireNonNull(marker(source,false)).children());
        f.put("keepPacked",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,List.of(new CompoundTag(f))));
    }

    public static boolean waiting(ChunkNbtDocument doc){return marker(doc,true)!=null;}

    static Optional<CompoundTag> resolve(ChunkNbtDocument doc,WorldChunk body){
        var row=marker(doc,true);
        if(row==null)return Optional.empty();
        var f=row.children();int x=((IntTag)f.get("x")).value(),y=((IntTag)f.get("y")).value(),z=((IntTag)f.get("z")).value();
        if(y<body.minY()||y>=body.maxYExclusive())return Optional.empty();
        String type=type(body.block(x&15,y,z&15));
        if(type==null)return Optional.empty();
        var out=new HashMap<String,Tag>();
        switch(type){
            case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:dispenser","minecraft:dropper"
                    -> out.put("Items",new ListTag(0,List.of()));
            case "minecraft:comparator" -> out.put("OutputSignal",new IntTag(0));
        }
        out.put("components",new CompoundTag(Map.of()));out.put("id",new StringTag(type));
        out.put("x",f.get("x"));out.put("y",f.get("y"));out.put("z",f.get("z"));out.put("keepPacked",new ByteTag((byte)0));
        return Optional.of(new CompoundTag(out));
    }

    public static Optional<ChunkNbtDocument> afterMarks(ChunkNbtDocument doc,WorldChunk body){
        if(SavedPostProcessing.hasMarks(doc))return Optional.empty();
        return resolve(doc,body).map(tag->{
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("block_entities",new ListTag(10,List.of(tag)));
            return doc.withTag(new CompoundTag(fields));
        });
    }
}
