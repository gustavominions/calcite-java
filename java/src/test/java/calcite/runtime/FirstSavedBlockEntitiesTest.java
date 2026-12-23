package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

public final class FirstSavedBlockEntitiesTest {
    private static final String OVERWORLD="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos HOME=new ChunkPos(0,0),AWAY=new ChunkPos(80,0);

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("first-block-entities");
        try{
            SavedWorldStartTest.setUp(root);
            var dir=root.resolve("dimensions/minecraft/overworld/region");
            for(var center:List.of(HOME,AWAY))
                for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                    var p=new ChunkPos(center.x()+x,center.z()+z);
                    write(dir,fixture(p,p.equals(center)));
                }
            try(var world=SavedWorldStart.open(root);var in=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var settings=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var storage=world.openStockChunkStorage(OVERWORLD,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation "+p);},
                        new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    for(var center:List.of(HOME,AWAY)){
                        var raw=read(dir,center);
                        var projected=storage.load(center).orElseThrow().packet();
                        check(rows(projected)==2&&Arrays.equals(raw.bytes(),read(dir,center).bytes()),"read-only projection kept both entities");
                        var tickets=new ArrayList<TicketSavedData.Restored>();
                        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)tickets.add(new TicketSavedData.Restored(
                                new ChunkPos(center.x()+x,center.z()+z),new Ticket(Type.PREGEN,33)));
                        level.restoreTickets(tickets);
                        // The first full body is loaded before any ticking neighborhood or item command.
                        TicketedStockReadinessTest.install(level,center);
                        var live=new LivePlayWorld(level,true,ignored->{});
                        var chest=new BlockPos(center.x()*16+1,-60,1);var barrel=new BlockPos(center.x()*16+3,-60,1);
                        checkItems(live.blockEntity(chest).orElseThrow(),stack(0,"stone",1));
                        check(new ByteTag((byte)1).equals(live.blockEntity(barrel).orElseThrow().children().get("keepPacked")),
                                "pending barrel should still await a ticking body");
                        byte[] first=level.full(center).orElseThrow().packet().encode();
                        check(rows(ChunkPacket.decode(first))==2,"initial packet includes both entity types");
                        for(var t:tickets)if(!t.position().equals(center))TicketedStockReadinessTest.install(level,t.position());
                        level.restoreTickets(List.of(new TicketSavedData.Restored(center,new Ticket(Type.FORCED,31))));
                        level.settleBetweenTicks();
                        check(level.blocksTicking(center)&&!SavedPendingBlockEntity.waiting(level.full(center).orElseThrow().document()),
                                "packed barrel failed to become real alongside chest");
                        var active=live.blockEntity(barrel).orElseThrow();
                        checkItems(active,stack(0,"diamond",5));
                        check(new ByteTag((byte)0).equals(active.children().get("keepPacked")),"packed flag not retired");
                        check(Arrays.equals(first,level.full(center).orElseThrow().packet().encode()),"container promotion changed public packet bytes");
                        var edit=new BlockPos(center.x()*16+8,-50,8);
                        int emerald=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:emerald_block"));
                        check(live.replace(edit,emerald).isPresent(),"ordinary block save failed");
                    }
                }
            }
            try(var world=SavedWorldStart.open(root)){
                for(var center:List.of(HOME,AWAY)){
                    var doc=read(dir,center);
                    var list=(ListTag)doc.tag().children().get("block_entities");
                    check(list.elements().size()==2,"save lost a block entity");
                    var chest=(CompoundTag)list.elements().get(0);var barrel=(CompoundTag)list.elements().get(1);
                    checkItems(chest,stack(0,"stone",1));checkItems(barrel,stack(0,"diamond",5));
                    check(new ByteTag((byte)0).equals(barrel.children().get("keepPacked")),"reopened barrel is still packed");
                    var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
                    check(rows(decoded.packet())==2,"reopened packet");
                }
            }
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("initial saved block entities: invalid chest slot discarded, simultaneous packed barrel retained, stable packet and Anvil reopen");
    }
    private static ChunkNbtDocument fixture(ChunkPos p,boolean entities){
        var doc=ChunkNbtDocument.createFull(p,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(fields));
        if(!entities)return doc;
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
        states.set(1,4,1,registry.decode(new StringTag("minecraft:chest")));
        states.set(3,4,1,registry.decode(new StringTag("minecraft:barrel")));
        doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,states));
        fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("block_entities",new ListTag(10,List.of(
                entity(p,1,"chest",false,List.of(stack(0,"stone",1),stack(40,"dirt",1))),
                entity(p,3,"barrel",true,List.of(stack(0,"diamond",5))))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static CompoundTag entity(ChunkPos p,int x,String name,boolean packed,List<CompoundTag> items){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+name));fields.put("x",new IntTag(p.x()*16+x));
        fields.put("y",new IntTag(-60));fields.put("z",new IntTag(1));fields.put("Items",new ListTag(10,new ArrayList<Tag>(items)));
        if(packed)fields.put("keepPacked",new ByteTag((byte)1));
        return new CompoundTag(fields);
    }
    private static CompoundTag stack(int slot,String id,int count){return new CompoundTag(Map.of(
            "Slot",new ByteTag((byte)slot),"id",new StringTag("minecraft:"+id),"count",new IntTag(count)));}
    private static int rows(ChunkPacket p){return p.blockEntities().size();}
    private static void checkItems(CompoundTag row,CompoundTag only){check(row.children().get("Items").equals(new ListTag(10,List.of(only))),"wrong loaded slots: "+row);}
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void write(Path dir,ChunkNbtDocument doc)throws Exception{
        var at=doc.position();try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,77);}
    }
    private static ChunkNbtDocument read(Path dir,ChunkPos p)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(file,p).orElseThrow();}
    }
    private static final class Immediate extends AbstractExecutorService {
        private boolean stopped;
        public void shutdown(){stopped=true;}
        public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}
        public boolean isTerminated(){return stopped;}
        public boolean awaitTermination(long timeout,TimeUnit unit){return stopped;}
        public void execute(Runnable job){job.run();}
    }
}
