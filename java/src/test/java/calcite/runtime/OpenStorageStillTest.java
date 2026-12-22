package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class OpenStorageStillTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos LEFT=new BlockPos(3,64,3),RIGHT=new BlockPos(4,64,3);

    private static CompoundTag item(int count){return new CompoundTag(Map.of("Slot",new ByteTag((byte)1),
            "id",new StringTag("minecraft:stone"),"count",new IntTag(count)));}
    private static CompoundTag chest(BlockPos pos){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),
                "x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"Items",new ListTag(10,List.of(item(3)))));
    }

    public static void main(String[] args)throws Exception {
        var names=new SavedChunkTicks.Names(){
            public String name(int n){throw new AssertionError();}
            public int id(String n){throw new AssertionError();}
        };
        try(var level=new TicketedStockLevel(2,1,new Columns(),p->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.enter(1,motion());level.settleBetweenTicks();
            load(level,CENTER);
            var world=new LivePlayWorld(level,false,e->{});
            var inv=new StockPlayInventoryOwner(null,0,()->true);
            var packets=new ArrayList<byte[]>();
            var parts=List.of(LEFT,RIGHT);
            require(inv.openStorage(world,parts,StockStorageMenu.Kind.DOUBLE_CHEST,()->true,packets::add),"menu open");
            var storage=new StockStorageMenu(world,parts,StockStorageMenu.Kind.DOUBLE_CHEST,null);
            require(storage.stillSaved(),"validated item lists");
            require(packets.size()==2,"open screen and initial content");
            packets.clear();
            for(int i=0;i<64;i++)inv.broadcastTable(packets::add);
            require(packets.isEmpty(),"unchanged double chest ticks");
            require(world.blockEntityField(LEFT,"CustomName",new StringTag("other"))&&storage.stillSaved(),"unrelated field");
            require(world.blockEntityField(RIGHT,"Items",new ListTag(10,List.of(item(5))))&&!storage.stillSaved(),"second half invalidates");
            inv.broadcastTable(packets::add);
            require(packets.size()==1,"one changed slot");
            var update=PlayContainerPackets.readSlot(packets.getFirst(),ScalarItemStacks.builtin().slotCodec());
            require(update.slot()==28&&update.stack().count()==5,"correct count and second-half slot");
            packets.clear();
            inv.inventory().setMenuSlot(9,new ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),1,List.of()));
            inv.broadcastTable(packets::add);
            require(packets.size()==1&&PlayContainerPackets.readSlot(packets.getFirst(),ScalarItemStacks.builtin().slotCodec()).slot()==54,"shared inventory slot");
            storage.refresh();
            storage.set(0,storage.slot(1));
            require(!storage.stillSaved(),"local edit cannot mask saved state");
            require(world.blockEntityField(RIGHT,"Items",new ListTag(10,List.of(item(2),item(4)))),"duplicate input");
            try {inv.broadcastTable(packets::add);throw new AssertionError("duplicate slot accepted");}
            catch(ProtocolException expected){require(expected.getMessage().equals("duplicate or invalid storage slot"),"duplicate error");}
        }
        System.out.println("Open storage: 64 quiet owner ticks, double-chest and player deltas, local edits and invalid saves");
    }
    private static AuthoritativeMovement.Snapshot motion(){return motion(Mode.SURVIVAL);}
    private static AuthoritativeMovement.Snapshot motion(Mode mode){
        var pos=new Vec3(3.5,64,2.5);
        var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static void load(TicketedStockLevel level,ChunkPos pos)throws Exception {
        require(level.startWork(pos,true),"start "+pos);
        level.startWork(pos,false);
        require(level.available(pos),"load "+pos);
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}


    private static final class Columns implements TicketedStockChunks.Storage {
        private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
            var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));
            if(pos.equals(CENTER))fields.put("block_entities",new ListTag(10,List.of(chest(LEFT),chest(RIGHT))));
            doc=doc.withTag(new CompoundTag(fields));docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError();}
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            require(permit.get()&&docs.replace(pos,before,after),"storage lease");
        }
    }
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
