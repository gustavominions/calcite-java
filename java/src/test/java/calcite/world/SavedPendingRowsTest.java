package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

public final class SavedPendingRowsTest {
    public static void main(String[] args)throws Exception{
        var pos=new ChunkPos(0,0);
        var dim=new SavedChunkFeed.Dimension(0,1,false);
        var registry=VanillaWorldRegistries.v26_4_1();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),0);
        for(int x=0;x<5;x++)blocks.set(x,4,1,SurfaceAssets.state(x==2?"minecraft:white_banner":x==1?"minecraft:barrel":"minecraft:chest"));
        var doc=ChunkNbtDocument.createFull(pos,0).withSection(ChunkSectionNbt.create(0).withPalette(
                RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),blocks));
        // Custom item tags must not be silently erased because the detached codec lacks a new registry.
        var foreign=new LinkedHashMap<>(stack(5,"iron_pickaxe").children());
        foreign.put("components",new CompoundTag(Map.of("minecraft:repairable",new CompoundTag(Map.of(
                "items",new StringTag("#fixture:late"))))));
        var custom=entity(3,"minecraft:chest",false,List.of(new CompoundTag(foreign)));
        var duplicate=entity(4,"minecraft:chest",true,List.of(stack(0,"stone")));
        var duplicateLast=entity(4,"minecraft:chest",true,List.of(stack(0,"diamond")));
        var rows=List.<Tag>of(entity(0,"minecraft:chest",false,List.of(stack(40,"dirt"),stack(1,"stone"),stack(1,"emerald"))),
                entity(1,"minecraft:barrel",true,List.of(stack(2,"diamond"))),
                entity(2,"DUMMY",true,null),custom,duplicate,duplicateLast);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,rows));doc=doc.withTag(new CompoundTag(fields));
        var decoded=SavedChunkFeed.decodeStock(doc,dim);
        var typed=SavedPendingBlockEntity.normalizeActive(doc,decoded.world()).orElseThrow();
        var after=SavedPendingBlockEntity.afterMarks(typed,decoded.world()).orElseThrow();
        var actual=((ListTag)after.tag().children().get("block_entities")).elements();
        check(actual.size()==6&&actual.get(3).equals(custom)&&actual.get(4).equals(duplicate)&&actual.get(5).equals(duplicateLast),
                "unknown component or ambiguous duplicate mutated");
        check(((CompoundTag)actual.getFirst()).children().get("Items").equals(new ListTag(10,List.of(stack(1,"emerald")))),
                "typed slot order/dedup");
        var barrel=((CompoundTag)actual.get(1)).children();
        check(barrel.get("Items").equals(new ListTag(10,List.of(stack(2,"diamond"))))
                &&barrel.get("keepPacked").equals(new ByteTag((byte)0)),"barrel packed row");
        var banner=((CompoundTag)actual.get(2)).children();
        check(banner.get("id").equals(new StringTag("minecraft:banner"))&&banner.get("keepPacked").equals(new ByteTag((byte)0)),
                "second waiting row did not become real");
        check(decoded.projected().stream().anyMatch(e->e.x()==2&&e.kind()==registry.blockEntityType("minecraft:banner")),
                "read-only packet omitted promoted DUMMY banner");
        check(SavedPendingBlockEntity.normalizeActive(after,decoded.world()).isEmpty()
                &&SavedPendingBlockEntity.afterMarks(after,decoded.world()).isEmpty(),"normalization not idempotent");
        System.out.println("multiple active/pending rows: exact slot order, two promotions and conservative custom/duplicate preservation");
    }
    private static CompoundTag entity(int x,String id,boolean packed,List<CompoundTag> items){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag(id));fields.put("x",new IntTag(x));fields.put("y",new IntTag(4));fields.put("z",new IntTag(1));
        if(items!=null)fields.put("Items",new ListTag(10,new ArrayList<Tag>(items)));
        if(packed)fields.put("keepPacked",new ByteTag((byte)1));
        return new CompoundTag(fields);
    }
    private static CompoundTag stack(int slot,String id){return new CompoundTag(Map.of(
            "Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+id),"count",new IntTag(1)));}
    private static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
}
