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

public final class StockCartographyPostprocessOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos TABLE=new BlockPos(5,6,5);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(String type,int count){return new Stack(StockItemData.id("minecraft:"+type),count,List.of(
            new Change(Component.MAP_ID,new NumberValue(3)),new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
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
                case "container_set_content"->{var p=PlayContainerPackets.readContent(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();p.slots().toArray(slots);}
                case "container_set_slot"->{var p=PlayContainerPackets.readSlot(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();slots[p.slot()]=p.stack();}
                default->{}
            }
        }
        void click(int slot,int button,Input action)throws Exception{
            packets.clear();
            var body=PlayContainerPackets.writeClick(new Header(id,state,(short)slot,(byte)button,action.ordinal()),new Predictions(Map.of(),HashedStack.EMPTY),BOUNDS);
            owner.receiveTable(PlayContainerPackets.CLICK_ID,body,packets::add);read(packets);
        }
    }
    private static String exercise(Path root,StockCraftingRecipes recipes,String type,String extra,StockItemTransient.MapStep step,String mode)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");var source=folder.resolve("3.dat");var index=folder.resolve("last_id.dat");
        byte[] pixels=new byte[16384];pixels[5]=42;pixels[16383]=(byte)215;
        mapFile(source,new StockMapScaling.MapData("minecraft:overworld",0,0,0,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(pixels),null,null,null)).packedData());
        mapFile(index,new CompoundTag(Map.of("map",new IntTag(3))));var sourceBytes=Files.readAllBytes(source);var indexBytes=Files.readAllBytes(index);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,8,map(type,1));inv.setSlot(1,8,item(extra,1));
        UUID uuid=new UUID(2026,3);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,8));
        var out=new ArrayList<String>();boolean swap=!mode.equals("baseline");
        boolean offhand=mode.startsWith("offhand-");
        boolean retained=mode.endsWith("retained")||!swap;
        if(swap)out.add(mode+" "+type+" "+(step==null?"clone":step.name()));
        var cols=new Columns(root.resolve("physical-region"));Files.createDirectories(cols.dir);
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
            var use=new LiveBlockUseIngress(world,blocks,owner,StockCartographyPostprocessOwnerTest::pose,()->false,0,32,p->true,p->false,b->true,h->{},null,false,shapes,uuid);
            use.withStations(stations);use.withPlayerEntity(1);
            var opened=new ArrayList<byte[]>();use.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,TABLE.pack(),PlayerBlockUse.Face.UP.ordinal(),.5F,1F,.5F,false,false,1)),opened::add,CENTER::equals);
            var gui=new GUI(owner);out.add(gui.opened(opened));
            eq(owner.tableOpen(),true);
            gui.click(0,0,Input.SWAP);gui.click(1,1,Input.SWAP);
            var preview=gui.slots[2];eq(preview.count(),step==null?2:1);
            eq(ITEMS.effective(preview,Component.MAP_POST_PROCESSING),step);
            out.add(wire(preview));
            if(step!=null){
                var hash=StockItemData.hashVisibleCartographyResult(preview);
                var mapHash=hash.added().get(ITEMS.componentId(Component.MAP_ID));
                var targetHash=hash.added().get(ITEMS.componentId(Component.MAP_DECORATIONS));
                out.add(Integer.toString(mapHash)+" "+Integer.toString(targetHash));
                try{ITEMS.stockMapCodec().write(new PacketWriter(),preview);throw new AssertionError("ordinary preview");}
                catch(ProtocolException expected){}
                try{ITEMS.stockCartographyResultCodec().read(new PacketReader(HexFormat.of().parseHex(wire(preview))));throw new AssertionError("incoming preview");}
                catch(ProtocolException expected){}
                try{StockItemData.toSavedPlay(preview);throw new AssertionError("saved preview");}catch(ProtocolException expected){}
                try{ITEMS.writeCreative((short)36,preview);throw new AssertionError("creative preview");}catch(ProtocolException expected){}
                if(step==StockItemTransient.MapStep.LOCK){
                    try{ITEMS.stockMapResultCodec().write(new PacketWriter(),preview);throw new AssertionError("crafting lock");}
                    catch(ProtocolException expected){}
                    try{StockItemData.hashVisibleMapResult(preview);throw new AssertionError("crafting lock hash");}
                    catch(ProtocolException expected){}
                }
            }
            if(retained){
                // Full QUICK_MOVE creates native's retained ordinary result,
                // but doesn't spend either input or authorize its target.
                for(int i=0;i<PlayerInventory.SLOTS;i++)owner.inventory().setSlot(i,8,item("stone",64));
                gui.click(2,0,Input.QUICK_MOVE);
                var made=gui.slots[2];
                eq(ITEMS.effective(made,Component.MAP_ID),new NumberValue(4));
                eq(ITEMS.effective(made,Component.MAP_POST_PROCESSING),null);
                eq(gui.slots[0].count(),1);eq(gui.slots[1].count(),1);
                eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(made)),false);
                eq(publications.drain().size(),0);eq(Files.exists(folder.resolve("4.dat")),true);
                gui.click(2,0,Input.QUICK_MOVE);gui.click(2,0,Input.THROW);
                eq(gui.slots[2],made);eq(Files.notExists(folder.resolve("5.dat")),true);
            }else owner.inventory().setSlot(8,8,item("stone",64));
            if(swap){
                // Native numbered hotbar SWAP cannot replace an occupied
                // result destination, even with a freshly made preview.
                var before=gui.slots[2];
                gui.click(2,8,Input.SWAP);
                eq(owner.inventory().slot(8,8),item("stone",64));
                eq(gui.slots[0].count(),1);eq(gui.slots[1].count(),1);eq(gui.slots[2],before);
                eq(publications.drain().size(),0);
                eq(Files.exists(folder.resolve("4.dat")),retained);
                eq(Files.notExists(folder.resolve("5.dat")),true);
                if(!retained)eq(Arrays.equals(indexBytes,Files.readAllBytes(index)),true);
                // An occupied physical offhand cannot accept the result
                // either; no input consumption, sound or durable ID.
                owner.inventory().setMenuSlot(45,item("stone",64));
                gui.click(2,40,Input.SWAP);eq(gui.slots[2],before);eq(owner.inventory().menuSlot(45),item("stone",64));
                eq(Files.exists(folder.resolve("4.dat")),retained);eq(publications.drain().size(),0);
            }
            if(!offhand)owner.inventory().setSlot(8,8,null);
            owner.inventory().setMenuSlot(45,null);
            if(offhand){
                // Match native remote Menu.sent_all after the ordinary
                // physical inventory broadcast, without a fictitious
                // visible station offhand slot.
                var sync=new ArrayList<byte[]>();owner.broadcastTable(sync::add);gui.read(sync);
                gui.click(2,40,Input.SWAP);
                var changes=new ArrayList<String>();
                for(var packet:gui.packets){
                    eq(packetName(packet),"container_set_slot");
                    var update=PlayContainerPackets.readSlot(packet,ITEMS.stockModelCodec());
                    changes.add(update.slot()+":"+wire(update.stack()));
                }
                eq(changes,List.of("0:00","1:00","2:00"));
                out.add(String.join(" ",changes));
                eq(owner.inventory().slot(8,8),item("stone",64));
            }else if(swap)gui.click(2,8,Input.SWAP);
            else gui.click(2,step==StockItemTransient.MapStep.LOCK?1:0,step==StockItemTransient.MapStep.LOCK?Input.PICKUP:Input.QUICK_MOVE);
            eq(gui.slots[0],null);eq(gui.slots[1],null);eq(gui.slots[2],null);
            var sounds=publications.drain();eq(sounds.size(),1);
            if(swap&&!offhand)eq(gui.slots[38],owner.inventory().slot(8,8));
            owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(gui.id),ignored->{});
            eq(owner.tableOpen(),false);
            var received=offhand?owner.inventory().menuSlot(45):owner.inventory().slot(8,8);
            int id=step==null?3:4;
            eq(received.item(),StockItemData.id("minecraft:"+type));eq(received.count(),step==null?2:1);
            eq(ITEMS.effective(received,Component.MAP_ID),new NumberValue(id));
            eq(ITEMS.effective(received,Component.MAP_POST_PROCESSING),null);
            out.add(wire(received));out.add(HexFormat.of().formatHex(sounds.getFirst().body()));
            eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(received)),true);
            var mapsData=maps.snapshot(id);
            eq(mapsData.locked(),step==StockItemTransient.MapStep.LOCK);
            eq(mapsData.scale(),step==StockItemTransient.MapStep.SCALE?1:0);
            eq(mapsData.centerX(),step==StockItemTransient.MapStep.SCALE?64:0);
            eq(Arrays.equals(mapsData.contents().colors().value(),step==StockItemTransient.MapStep.SCALE?new byte[16384]:pixels),true);
            var packets=new ArrayList<byte[]>();try(var carrier=maps.carrier(owner,()->true,
                    ()->new StockLockedMapDelivery.Pose("collector","minecraft:the_end",0,0,0,false))){
                carrier.tick(group->{packets.addAll(group);return true;});
            }
            eq(packets.size(),1);out.add(HexFormat.of().formatHex(packets.getFirst()));
            var denied=new StockStationMenu(StockStationMenu.Kind.CARTOGRAPHY,recipes.stations(),maps);
            denied.setSlot(0,received);
            if(step==StockItemTransient.MapStep.LOCK){
                denied.setSlot(1,item("paper",1));eq(denied.slot(2),null);
                denied.setSlot(1,item("glass_pane",1));eq(denied.slot(2),null);
            }else if(step!=null){
                // Native drawing would now mutate map 4; the current Java carrier
                // deliberately refuses it and must not allow a lock of stale pixels.
                try(var carrier=maps.carrier(owner,()->true,
                        ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",0,0,0,false))){
                    carrier.tick(group->{throw new AssertionError("unproved draw publication");});
                }
                denied.setSlot(1,item("glass_pane",1));eq(denied.slot(2),null);
            }
            eq(Files.notExists(folder.resolve("5.dat")),true);
            if(step==null)eq(Files.notExists(folder.resolve("4.dat")),true);
            if(offhand){
                // The ordinary player save retains the real offhand, never
                // a transient result or an additional hotbar copy.
                files.save(uuid,StockPlayerSlots.write(files.load(uuid).orElseThrow().data(),owner.inventory(),8));
                var reopened=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),8,()->true,recipes,maps,files.stockInventory());
                eq(reopened.inventory().menuSlot(45),received);
                eq(reopened.inventory().slot(8,8),item("stone",64));
                eq(reopened.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(received)),true);
            }
        }
        eq(Arrays.equals(sourceBytes,Files.readAllBytes(source)),true);eq(Arrays.equals(indexBytes,Files.readAllBytes(index)),step==null);
        try(var saved=SavedWorldStart.open(root)){
            eq(saved.stockMapScaling().snapshot(step==null?3:4).locked(),step==StockItemTransient.MapStep.LOCK);
            eq(saved.stockMapScaling().snapshot(step==null?3:4).scale(),step==StockItemTransient.MapStep.SCALE?1:0);
        }
        var cold=cols.read(CENTER).orElseThrow();eq(cold.position(),CENTER);SavedChunkFeed.decodeStock(cold,DIM);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2){calcite.test.StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        var recipes=StockCraftingRecipes.load(Path.of(args[0]),PinnedVanillaRegistrySnapshot.load(Path.of(args[1])));
        var root=Files.createTempDirectory("stock-cartography-copy");
        try{
            if(args.length<3||args[2].equals("--native-table")){
                var out=exercise(root.resolve("lock"),recipes,"filled_map","glass_pane",StockItemTransient.MapStep.LOCK,"baseline")+
                        exercise(root.resolve("scale"),recipes,"filled_map","paper",StockItemTransient.MapStep.SCALE,"baseline");
                if(args.length>2){System.out.print(out);return;}
                eq(digest(out),"728a1db85ed0ec610dc5587b77fe7cb85f0e48f73b6b9108407ab95f33632630");
            }
            var swapped=new StringBuilder();
            swapped.append(exercise(root.resolve("swap-classic"),recipes,"filled_map","map",null,"fresh"));
            swapped.append(exercise(root.resolve("swap-variant"),recipes,"woodland_mansion_map","map",null,"fresh"));
            for(var mode:List.of("fresh","retained")){
                swapped.append(exercise(root.resolve(mode+"-lock"),recipes,"filled_map","glass_pane",StockItemTransient.MapStep.LOCK,mode));
                swapped.append(exercise(root.resolve(mode+"-scale"),recipes,"filled_map","paper",StockItemTransient.MapStep.SCALE,mode));
            }
            if(args.length>2&&args[2].equals("--native-swap")){System.out.print(swapped);return;}
            eq(digest(swapped.toString()),"37a7a8aa810e2021849f6a0d0acfee58e6da89d80fbed00fc244f49521712372");
            var offhand=new StringBuilder();
            offhand.append(exercise(root.resolve("offhand-classic"),recipes,"filled_map","map",null,"offhand-fresh"));
            offhand.append(exercise(root.resolve("offhand-variant"),recipes,"woodland_mansion_map","map",null,"offhand-fresh"));
            for(var mode:List.of("offhand-fresh","offhand-retained")){
                offhand.append(exercise(root.resolve(mode+"-lock"),recipes,"filled_map","glass_pane",StockItemTransient.MapStep.LOCK,mode));
                offhand.append(exercise(root.resolve(mode+"-scale"),recipes,"filled_map","paper",StockItemTransient.MapStep.SCALE,mode));
            }
            if(args.length>2&&args[2].equals("--native-offhand"))System.out.print(offhand);
            else {
                eq(digest(offhand.toString()),"54b18df2d198b0959af4db4dcb28b07f4b403e74c4c585b06900d9799fb98a78");
                System.out.println("cartography actual lock/scale preview, whole pickup/quickmove and empty numbered hotbar/offhand swap, retained made, blocked occupied/throw, fresh IDs and exact target/sound");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static String digest(String out)throws Exception{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
