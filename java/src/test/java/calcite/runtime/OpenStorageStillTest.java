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
            var playerFrames=new ArrayList<List<byte[]>>();
            var writer=PreparedWorldPlay.pluginInventoryWriterLease(inv,()->true,playerFrames::add).orElseThrow();
            var item=new ScalarItemStacks.Stack(StockItemData.id("minecraft:iron_boots"),1,List.of());
            var edits=Map.of(36,Optional.of(item),0,Optional.of(item));
            writer.apply(edits);
            require(playerFrames.size()==1&&playerFrames.getFirst().size()==2,"double chest: shared, then hidden equipment");
            var view=PlayContainerPackets.readSlot(playerFrames.getFirst().getFirst(),ScalarItemStacks.builtin().stockMapCodec());
            require(view.container()==1&&view.slot()==81&&view.stack().equals(item),"double chest hotbar projection");
            var projected=new calcite.wire.PacketReader(playerFrames.getFirst().getLast());
            require(projected.varInt()==calcite.wire.PlayStockInventoryReturns.UPDATE&&projected.varInt()==36&&
                    item.equals(ScalarItemStacks.builtin().stockMapCodec().read(projected)),"hidden boots projection");
            projected.finish();
            require(storage.slot(0)==null&&storage.slot(1).count()==3,"player write never edits chest");
            require(storage.stillSaved(),"validated item lists");
            require(packets.size()==2,"open screen and initial content");
            // CAL-748: the active double chest's appended hotbar slot 81 corresponds
            // to the player's menu slot 36, not to a chest slot.
            var bundleStack=new ScalarItemStacks.Stack(StockItemData.id("minecraft:bundle"),1,List.of(
                    new ScalarItemStacks.Change(ScalarItemStacks.Component.BUNDLE_CONTENTS,new ScalarItemStacks.BundleValue(List.of(
                            itemStack("stone",4),itemStack("dirt",2))))));
            inv.inventory().setMenuSlot(36,bundleStack);
            inv.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                    PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(81,1)),p->{
                        throw new AssertionError("selection sent immediate output");
                    });
            require(inv.inventory().bundlePick(36)==1,"double chest player's appended hotbar selects bundle");
            inv.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                    PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(0,0)),p->{
                        throw new AssertionError("external selection emitted output");
                    });
            require(inv.inventory().bundlePick(36)==1&&storage.slot(0)==null,"external slot not confused with player");
            inv.inventory().setMenuSlot(36,item);
            var cursor=new ScalarItemStacks.Stack(StockItemData.id("minecraft:stick"),3,List.of());
            var cut=new calcite.game.PlayerInventory.PickedStack<>(cursor,-1);
            var cursorFrames=new ArrayList<byte[]>();
            require(inv.replaceCommandCopy(499,cut,cursorFrames::add),"cursor copy in open double chest");
            require(cursorFrames.size()==1&&PlayContainerPackets.readCursor(cursorFrames.getFirst(),ScalarItemStacks.builtin().stockMapCodec()).equals(cursor),
                    "only actual carried packet, not a chest slot");
            cursorFrames.clear();
            require(inv.modifyCommandSlot(499,old->{require(old.equals(cursor),"active cursor");return null;},cursorFrames::add),"cursor clear");
            require(cursorFrames.size()==1&&PlayContainerPackets.readCursor(cursorFrames.getFirst(),ScalarItemStacks.builtin().stockMapCodec())==null
                    &&storage.slot(0)==null&&storage.slot(1).count()==3,"cursor clear preserves chest");
            cursorFrames.clear();
            require(inv.replaceCommandCopy(99,cut,cursorFrames::add),"offhand copy in open double chest");
            require(physicalOffhand(cursorFrames).equals(cursor),"double chest hidden offhand packet");
            cursorFrames.clear();
            require(inv.modifyCommandSlot(99,old->null,cursorFrames::add)&&physicalOffhand(cursorFrames)==null,"clear chest offhand");
            require(storage.slot(0)==null&&storage.slot(1).count()==3,"offhand changes only player stock");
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
            var before=inv.inventory().snapshot(0);
            writer.apply(Map.of(0,Optional.empty()));
            require(inv.inventory().snapshot(0).equals(before)&&playerFrames.size()==1,"invalidated storage cannot partially edit a player");
            require(PreparedWorldPlay.pluginInventoryWriterLease(inv,()->true,playerFrames::add).isEmpty(),"no grant over malformed storage");
            try {inv.broadcastTable(packets::add);throw new AssertionError("duplicate slot accepted");}
            catch(ProtocolException expected){require(expected.getMessage().equals("duplicate or invalid storage slot"),"duplicate error");}
            var bundle=System.getenv("CALCITE_TEST_SERVER_JAR");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if(bundle!=null&&registry!=null){
                var stationInv=new StockPlayInventoryOwner(null,0,()->true);stationInv.ingress().attach();
                var recipes=StockStationRecipes.load(java.nio.file.Path.of(bundle),
                        calcite.wire.PinnedVanillaRegistrySnapshot.load(java.nio.file.Path.of(registry)));
                var stations=new LiveStockStations(world,level,null,recipes);
                require(stationInv.openStation(stations,LEFT,StockStationMenu.Kind.STONECUTTER,()->true,p->{}),"open stonecutter");
                playerFrames.clear();
                var station=PreparedWorldPlay.pluginInventoryWriterLease(stationInv,()->true,playerFrames::add).orElseThrow();
                station.apply(edits);
                var frames=playerFrames.getFirst();
                require(frames.size()==2&&PlayContainerPackets.readSlot(frames.getFirst(),ScalarItemStacks.builtin().stockMapCodec()).slot()==29,
                        "station player hotbar precedes equipment");
                var boots=new calcite.wire.PacketReader(frames.getLast());
                require(boots.varInt()==calcite.wire.PlayStockInventoryReturns.UPDATE&&boots.varInt()==36&&
                        item.equals(ScalarItemStacks.builtin().stockMapCodec().read(boots)),"station hidden boots");
                boots.finish();
                stationInv.inventory().setMenuSlot(36,bundleStack);
                stationInv.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                        PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(29,1)),p->{
                            throw new AssertionError("station selection sent immediate output");
                        });
                require(stationInv.inventory().bundlePick(36)==1,"station player slot selects bundle");
                stationInv.inventory().setMenuSlot(36,item);
                cursorFrames.clear();
                require(stationInv.replaceCommandCopy(499,cut,cursorFrames::add),"cursor copy in open stonecutter");
                require(cursorFrames.size()==1&&PlayContainerPackets.readCursor(cursorFrames.getFirst(),ScalarItemStacks.builtin().stockMapCodec()).equals(cursor),
                        "actual station cursor packet");
                cursorFrames.clear();
                require(stationInv.modifyCommandSlot(499,old->null,cursorFrames::add),"clear station cursor");
                require(cursorFrames.size()==1&&PlayContainerPackets.readCursor(cursorFrames.getFirst(),ScalarItemStacks.builtin().stockMapCodec())==null,
                        "station cursor cleared");
                cursorFrames.clear();
                require(stationInv.replaceCommandCopy(99,cut,cursorFrames::add)&&physicalOffhand(cursorFrames).equals(cursor),
                        "station hidden physical offhand");
                cursorFrames.clear();
                require(stationInv.modifyCommandSlot(99,old->null,cursorFrames::add)&&physicalOffhand(cursorFrames)==null,
                        "station hidden offhand cleared");
                stationInv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),p->{});
                stationInv.broadcastCommandInventory(p->{throw new AssertionError("equipment or shared slot resent on station close");});
                System.out.println("Stock stonecutter: visible hotbar and physical boots, no duplicate on close");
            }
        }
        System.out.println("Open storage: 64 quiet owner ticks, double-chest and player deltas, local edits and invalid saves");
    }
    private static ScalarItemStacks.Stack physicalOffhand(List<byte[]> frames)throws ProtocolException {
        require(frames.size()==1,"one hidden update");
        var r=new calcite.wire.PacketReader(frames.getFirst());
        require(r.varInt()==calcite.wire.PlayStockInventoryReturns.UPDATE&&r.varInt()==40,"physical offhand id");
        var stack=ScalarItemStacks.builtin().stockMapCodec().read(r);r.finish();return stack;
    }
    private static ScalarItemStacks.Stack itemStack(String name,int count){
        return new ScalarItemStacks.Stack(StockItemData.id("minecraft:"+name),count,List.of());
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
            if(pos.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(chest(LEFT),chest(RIGHT))));
                var r=VanillaWorldRegistries.v26_4_1();
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,r.blockStates().size(),0);
                for(var p:List.of(LEFT,RIGHT)){
                    int state=r.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),
                            "properties",new CompoundTag(Map.of("facing",new StringTag("north"),
                                    "type",new StringTag(p.equals(LEFT)?"left":"right"))))));
                    column.setBlock(p.x()&15,p.y(),p.z()&15,state);palette.set(p.x()&15,p.y()&15,p.z()&15,state);
                }
                doc=doc.withSection(ChunkSectionNbt.create(LEFT.y()>>4).withPalette(palette.kind(),r.blockStates(),palette));
                var changed=new java.util.LinkedHashMap<>(doc.tag().children());changed.putAll(fields);
                // Preserve the new section list instead of copying the original empty one.
                changed.put("sections",doc.tag().children().get("sections"));fields=changed;
            }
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
