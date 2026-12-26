package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.time.Clock;
import java.io.IOException;

public final class StockCartographyRetainedMadeOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos TABLE=new BlockPos(5,6,5);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int count){return new Stack(StockItemData.id("minecraft:filled_map"),count,List.of(
            new Change(Component.MAP_ID,new NumberValue(3)),new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String wire(byte[] s){return HexFormat.of().formatHex(s);}
    private static String wire(Stack s)throws Exception{
        var w=new PacketWriter();ITEMS.stockCartographyResultCodec().write(w,s);return HexFormat.of().formatHex(w.toByteArray());
    }
    private static void mapFile(Path path,CompoundTag data)throws IOException{
        Files.createDirectories(path.getParent());
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))))));
    }
    private static AuthoritativeMovement.Snapshot pose(){
        var at=new Vec3(TABLE.x()+.5,TABLE.y(),TABLE.z()-.5);var zero=new Vec3(0,0,0);
        return new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                        AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static class Columns implements TicketedStockChunks.Storage{
        final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)pal.set(TABLE.x(),TABLE.y(),TABLE.z(),R.blockStates().decode(new StringTag("minecraft:cartography_table")));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),pal));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(doc,DIM).packet(),TICKS.read(p,doc.tag()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            eq(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),true);write(after);
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
    private static String packetName(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static final class GUI {
        final StockPlayInventoryOwner owner;
        final Stack[] slots=new Stack[39];
        final List<byte[]> packets=new ArrayList<>();
        int id,state;
        Stack cursor;
        GUI(StockPlayInventoryOwner owner){this.owner=owner;}
        String opened(List<byte[]> out)throws Exception{
            String open=null;
            for(var body:out)if(packetName(body).equals("open_screen")){
                var p=PlayContainerPackets.readOpenScreen(body);eq(p.menu(),24);eq(p.title(),new TranslatedTitle("container.cartography_table"));id=p.container();
                open=HexFormat.of().formatHex(body);
            }
            read(out);eq(open!=null,true);return open;
        }
        void read(List<byte[]> out)throws Exception{
            for(var body:out)switch(packetName(body)){
                case "container_set_content"->{var p=PlayContainerPackets.readContent(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();p.slots().toArray(slots);cursor=p.cursor();}
                case "container_set_slot"->{var p=PlayContainerPackets.readSlot(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();slots[p.slot()]=p.stack();}
                case "set_cursor_item"->cursor=PlayContainerPackets.readCursor(body,ITEMS.stockMapCodec());
                default->{}
            }
        }
        void click(int slot,int button,Input action)throws Exception{
            packets.clear();
            var body=PlayContainerPackets.writeClick(new Header(id,state,(short)slot,(byte)button,action.ordinal()),new Predictions(Map.of(),HashedStack.EMPTY),BOUNDS);
            owner.receiveTable(PlayContainerPackets.CLICK_ID,body,packets::add);read(packets);
        }
    }
    private static String exercise(Path root,StockCraftingRecipes recipes,String scenario,StockItemTransient.MapStep step)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var extra=step==StockItemTransient.MapStep.LOCK?"glass_pane":"paper";
        var folder=root.resolve("data/minecraft/maps");var source=folder.resolve("3.dat");var index=folder.resolve("last_id.dat");
        byte[] pixels=new byte[16384];pixels[5]=42;pixels[16383]=(byte)215;
        mapFile(source,new StockMapScaling.MapData("minecraft:overworld",0,0,0,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(pixels),null,null,null)).packedData());
        mapFile(index,new CompoundTag(Map.of("map",new IntTag(3))));var sourceBytes=Files.readAllBytes(source);var indexBytes=Files.readAllBytes(index);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,8,map(1));inv.setSlot(1,8,item(extra,1));
        UUID uuid=new UUID(2026,3);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,8));
        var out=new ArrayList<String>();var cols=new Columns(root.resolve("physical-region"));Files.createDirectories(cols.dir);
        var age=new AtomicLong(5);var refs=new LivePlayWorld[1];
        try(var saved=SavedWorldStart.open(root);
            var level=new TicketedStockLevel(2,1,cols,p->{throw new AssertionError("no generation");},new Immediate(),false,TICKS,age::get,DIM);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("no block tick");}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid tick");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{refs[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            for(var p:level.fullDemand()){eq(level.startWork(p,true),true);eq(level.startWork(p,false),false);eq(level.available(p),true);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)throw new AssertionError("table clone changed terrain");});refs[0]=world;world.bind(sim);
            var shapes=MovementShapeCatalog.builtin();var publications=new LiveBlockPublications();var seeds=publications.soundSeeds("minecraft:overworld");
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError("direct sound holder");}
                public void stockSound(BlockPos p,String id,float v,float pitch){publications.stockBlockSound("minecraft:overworld",p,id,v,pitch,seeds.getAsLong());}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,64);
            var stations=new LiveStockStations(world,level,blocks,recipes.stations());var maps=saved.stockMapScaling();
            var owner=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),8,()->true,recipes,maps,files.stockInventory());owner.ingress().attach();
            var use=new LiveBlockUseIngress(world,blocks,owner,StockCartographyRetainedMadeOwnerTest::pose,()->false,0,32,p->true,p->false,b->true,h->{},null,false,shapes,uuid);
            use.withStations(stations);use.withPlayerEntity(1);
            var opened=new ArrayList<byte[]>();use.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,TABLE.pack(),PlayerBlockUse.Face.UP.ordinal(),.5F,1F,.5F,false,false,1)),opened::add,CENTER::equals);
            var gui=new GUI(owner);gui.opened(opened);out.add(scenario);
            eq(owner.tableOpen(),true);
            gui.click(0,0,Input.SWAP);gui.click(1,1,Input.SWAP);
            var preview=gui.slots[2];eq(preview.count(),1);
            eq(ITEMS.effective(preview,Component.MAP_POST_PROCESSING),step);
            out.add(wire(preview));
            for(int i=0;i<PlayerInventory.SLOTS;i++)owner.inventory().setSlot(i,8,item("stone",64));
            gui.click(2,0,Input.QUICK_MOVE);
            var retained=gui.slots[2];
            eq(ITEMS.effective(retained,Component.MAP_ID),new NumberValue(4));
            eq(ITEMS.effective(retained,Component.MAP_POST_PROCESSING),null);
            out.add(wire(retained));
            eq(StockLockedMapDelivery.explorerTarget(gui.slots[0]),StockLockedMapDelivery.explorerTarget(map(1)));eq(gui.slots[0].count(),1);eq(gui.slots[1],item(extra,1));
            eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),false);
            eq(publications.drain().size(),0);eq(Files.exists(folder.resolve("4.dat")),true);
            byte[] retainedBytes=Files.readAllBytes(folder.resolve("4.dat"));
            byte[] retainedIndex=Files.readAllBytes(index);
            gui.click(2,0,Input.QUICK_MOVE);gui.click(2,0,Input.THROW);
            eq(gui.slots[2],retained);eq(Files.notExists(folder.resolve("5.dat")),true);
            eq(Arrays.equals(retainedBytes,Files.readAllBytes(folder.resolve("4.dat"))),true);
            eq(Arrays.equals(retainedIndex,Files.readAllBytes(index)),true);
            out.add(wire(gui.slots[2]));
            if(scenario.equals("replace")){
                // Remove the physical source input into an empty hotbar slot:
                // refresh clears the made result. The orphan's ID persists,
                // but its pending target receipt can never enter inventory.
                owner.inventory().setSlot(0,8,null);gui.click(0,0,Input.SWAP);
                eq(gui.slots[0],null);eq(gui.slots[2],null);out.add("-");
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),false);
                gui.click(0,0,Input.SWAP);eq(StockLockedMapDelivery.explorerTarget(gui.slots[0]),StockLockedMapDelivery.explorerTarget(map(1)));eq(gui.slots[0].count(),1);eq(gui.slots[2],preview);out.add(wire(gui.slots[2]));
                owner.inventory().setSlot(0,8,item("stone",64));gui.click(2,0,Input.QUICK_MOVE);
                retained=gui.slots[2];eq(ITEMS.effective(retained,Component.MAP_ID),new NumberValue(5));
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),false);
                out.add(wire(retained));
                eq(Files.exists(folder.resolve("5.dat")),true);
            }
            if(scenario.equals("close")){
                owner.inventory().setSlot(0,8,null);owner.inventory().setSlot(1,8,null);
                owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(gui.id),ignored->{});
                eq(owner.tableOpen(),false);
                eq(StockLockedMapDelivery.explorerTarget(owner.inventory().slot(0,8)),StockLockedMapDelivery.explorerTarget(map(1)));eq(owner.inventory().slot(0,8).count(),1);eq(owner.inventory().slot(1,8),item(extra,1));
                out.add(wire(owner.inventory().slot(0,8)));out.add(wire(owner.inventory().slot(1,8)));
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),false);
                eq(publications.drain().size(),0);out.add("-");
            }else{
                // Native full shift then hand take keeps the made item and
                // cannot allocate again, even with all inventory slots full.
                if(scenario.equals("pickup")){
                    gui.click(2,1,Input.PICKUP);eq(wire(gui.cursor),wire(retained));
                    eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),true);
                    owner.inventory().setSlot(8,8,null);
                }else{
                    owner.inventory().setSlot(8,8,null);
                    gui.click(2,0,Input.QUICK_MOVE);
                    eq(wire(owner.inventory().slot(8,8)),wire(retained));
                }
                eq(gui.slots[0],null);eq(gui.slots[1],null);eq(gui.slots[2],null);
                out.add(wire(retained));
                var sounds=publications.drain();eq(sounds.size(),1);out.add(wire(sounds.getFirst().body()));
                owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(gui.id),ignored->{});
                eq(owner.tableOpen(),false);eq(wire(owner.inventory().slot(8,8)),wire(retained));
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(retained)),true);
            }
            int targetCount=0;
            for(int n=0;n<PlayerInventory.SLOTS;n++){
                var stack=owner.inventory().slot(n,8);
                if(stack!=null&&ITEMS.effective(stack,Component.MAP_ID) instanceof NumberValue id&&id.value()>=4)targetCount+=stack.count();
            }
            eq(targetCount,scenario.equals("close")?0:1);
            eq(Files.notExists(folder.resolve(scenario.equals("replace")?"6.dat":"5.dat")),true);
            eq(Arrays.equals(retainedBytes,Files.readAllBytes(folder.resolve("4.dat"))),true);
            if(scenario.equals("replace")){
                var orphan=new Stack(retained.item(),retained.count(),List.of(new Change(Component.MAP_ID,new NumberValue(4)),
                        new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(orphan)),false);
            }
        }
        eq(Arrays.equals(sourceBytes,Files.readAllBytes(source)),true);eq(Arrays.equals(indexBytes,Files.readAllBytes(index)),false);
        try(var saved=SavedWorldStart.open(root)){
            eq(saved.stockMapScaling().snapshot(4).locked(),step==StockItemTransient.MapStep.LOCK);
            if(scenario.equals("replace"))eq(saved.stockMapScaling().snapshot(5).scale(),1);
            var indexTag=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(index)),NbtCodec.DEFAULT_LIMITS).tag();
            eq(((CompoundTag)indexTag.children().get("data")).children().get("map"),new IntTag(scenario.equals("replace")?5:4));
        }
        var cold=cols.read(CENTER).orElseThrow();eq(cold.position(),CENTER);SavedChunkFeed.decodeStock(cold,DIM);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2){calcite.test.StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        var recipes=StockCraftingRecipes.load(Path.of(args[0]),PinnedVanillaRegistrySnapshot.load(Path.of(args[1])));
        var root=Files.createTempDirectory("stock-cartography-copy");
        try{
            var out=exercise(root.resolve("pickup"),recipes,"pickup",StockItemTransient.MapStep.SCALE)+
                    exercise(root.resolve("quick"),recipes,"quick",StockItemTransient.MapStep.LOCK)+
                    exercise(root.resolve("replace"),recipes,"replace",StockItemTransient.MapStep.SCALE)+
                    exercise(root.resolve("close"),recipes,"close",StockItemTransient.MapStep.LOCK);
            if(args.length>2&&args[2].equals("--native-table"))System.out.print(out);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                        "a0043eaf2782e1c29cfea39a81ccbd5dd568a8c29bf5c876050ba42012a2fde9");
                System.out.println("cartography retained made: full repeat, real pickup/quick move, replaced/closed orphan no target grant, physical map/index and ordinary sound");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
