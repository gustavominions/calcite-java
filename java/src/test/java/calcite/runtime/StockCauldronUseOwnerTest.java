package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Actual native cauldron interaction and durable ordinary held player receipts. */
public final class StockCauldronUseOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,890);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,80,8), SENSOR=new BlockPos(14,80,10);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=R.blockStates().decode(new StringTag("minecraft:water"));
    private static final Stack STONE=stack("stone",64);
    private record Scene(String key,int from,boolean wet,boolean creative,CompoundTag held,boolean taken,int to,
                         String action,CompoundTag result,String custom,String used,byte[] sound,CompoundTag listener){}
    private static Stack stack(String id,int count){return new Stack(StockItemData.id("minecraft:"+id),count,List.of());}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){
        if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual)+"\n"+
                HexFormat.of().formatHex(expected)+"\n"+HexFormat.of().formatHex(actual));
    }
    private static CompoundTag decode(String raw)throws Exception{
        return (CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(raw));
    }
    private static Stack read(CompoundTag raw)throws Exception{
        var parsed=StockItemData.fromOwnedStockPlay(raw);
        if(parsed.partial()||parsed.stack()==null)throw new AssertionError("unsupported native stack "+raw+" "+parsed);
        return parsed.stack();
    }
    private static List<Scene> nativeRows()throws Exception{
        var scenes=new ArrayList<Scene>();
        try(var in=Objects.requireNonNull(StockCauldronUseOwnerTest.class.getResourceAsStream("stock-cauldron-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");eq(13,f.length);
                scenes.add(new Scene(f[0],Integer.parseInt(f[1]),f[2].equals("1"),f[3].equals("1"),decode(f[4]),
                        f[5].equals("1"),Integer.parseInt(f[6]),f[7],f[8].equals("-")?null:decode(f[8]),
                        f[9],f[10],f[11].equals("-")?null:HexFormat.of().parseHex(f[11]),decode(f[12])));
            }
        }
        return scenes;
    }
    private static void reference(List<Scene> scenes)throws Exception{
        int accepted=0;
        for(var c:scenes){
            var held=read(c.held);var plan=StockCauldronUse.plan(c.from,c.wet,held,c.creative);
            eq(c.taken,plan!=null);
            if(plan==null){eq(c.from,c.to);continue;}
            accepted++;
            eq(c.to,plan.state());
            String action=switch(plan.handed()){
                case FILLED->"limited";case UNLIMITED_FILLED->"unlimited";case CHANGED->"changed";case QUIET->"quiet";};
            eq(c.action,action);
            eq(c.result,StockItemData.toSavedPlay(plan.result()));
            eq(c.custom,plan.custom()==null?"-":"minecraft:"+plan.custom());
            eq(c.used,plan.used()==null?"-":plan.used());
        }
        System.out.println(scenes.size()+" actual native cauldron dispatcher rows, "+accepted+" accepted; all typed hand result/state/stat receipts exact");
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag emptyListener(){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    }
    private static CompoundTag sensorRow(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),
                "y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"last_vibration_frequency",new IntTag(0),"listener",emptyListener()));
    }
    private static void seed(Path root,int initial)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(sensorRow())));
                doc=doc.withTag(new CompoundTag(fields));
                var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                cells.set(AT.x(),AT.y()&15,AT.z(),initial);
                cells.set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
                doc=doc.withSection(ChunkSectionNbt.create(5).withPalette(cells.kind(),R.blockStates(),cells));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static AuthoritativeMovement.Snapshot motion(Mode mode){
        var at=new Vec3(AT.x()+.5,AT.y(),AT.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,
                        AuthoritativeMovement.Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>end)throw new AssertionError("held cauldron column unavailable "+p);Thread.sleep(1);
        }
    }
    private static void click(LiveBlockUseIngress input,Hand hand,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),AT.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.75f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        eq(1,acks.size());bytes(PlayDiggingBinding.ack(sequence),acks.getFirst(),"ack");
    }
    private static List<LiveBlockPublications.Packet> sounds(LiveBlockPublications pubs)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();
        for(var packet:pubs.drain()){
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet.body()).varInt());
            if(name.equals("sound"))out.add(packet);
        }
        return out;
    }
    private static void set(LivePlayWorld view,BlockPos at,int state)throws Exception{
        if(view.state(at).orElseThrow()!=state)eq(true,view.replace(at,state).isPresent());
    }
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Scene> cases)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFiles=new PlayerStatisticsFiles(root);
        int accepted=0,heard=0,seq=1,off=0;Scene last=cases.getLast();CompoundTag lastPlayer=null;
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,
                        new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var live=world.liveHooks(DIM).orElseThrow();var view=live.world();eq(0L,view.gameTime());
                    {
                    // A survival overflow never loses a bucket/bottle/banner;
                    // refusal leaves both the real block and hand unchanged.
                    int full=cases.stream().filter(c->c.key.equals("4_bucket")).findFirst().orElseThrow().from;
                    set(view,AT,full);if(!emptyListener().equals(view.blockEntity(SENSOR).orElseThrow().children().get("listener")))
                            eq(true,view.blockEntityField(SENSOR,"listener",emptyListener()));pubs.drain();
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();
                    for(int i=0;i<PlayerInventory.SLOTS;i++)stock.inventory().setSlot(i,0,STONE);
                    var buckets=stack("bucket",2);stock.inventory().setMenuSlot(36,buckets);stock.inventory().setMenuSlot(45,STONE);
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,()->motion(Mode.SURVIVAL),()->false,-64,320,
                            p->true,p->false,box->true,h->{throw new AssertionError("overflow swing");},null,false,MovementShapeCatalog.builtin(),PLAYER);
                    input.withPlayerEntity(ENTITY);click(input,Hand.MAIN,seq++);
                    eq(full,view.state(AT).orElseThrow());eq(buckets,stock.held());eq(List.of(),sounds(pubs));
                    }
                    for(var c:cases){
                        set(view,AT,c.from);set(view,AT.offset(0,1,0),c.wet?WATER:0);
                        if(!emptyListener().equals(view.blockEntity(SENSOR).orElseThrow().children().get("listener")))
                            eq(true,view.blockEntityField(SENSOR,"listener",emptyListener()));pubs.drain();
                        var current=new AtomicReference<>(motion(c.creative?Mode.CREATIVE:Mode.SURVIVAL));
                        var shift=new AtomicBoolean();var protectedAt=new AtomicBoolean();var swings=new ArrayList<Hand>();
                        var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();
                        stock.withMode(()->current.get().profile().mode());var stats=new PlayerStatistics(false);stock.bindStatistics(stats);
                        var input=new LiveBlockUseIngress(view,live.blocks(),stock,current::get,shift::get,-64,320,
                                p->true,p->protectedAt.get(),box->true,swings::add,null,false,MovementShapeCatalog.builtin(),PLAYER);
                        input.withPlayerEntity(ENTITY);var held=read(c.held);
                        var hand=seq%2==0?Hand.OFF:Hand.MAIN;int slot=hand==Hand.MAIN?36:45;
                        stock.inventory().setMenuSlot(slot,held);
                        // Native creative limited result present in the opposite
                        // hand means it is kept, not copied into free storage.
                        var result=c.result==null?null:read(c.result);
                        boolean creativeDuplicate=c.creative&&c.key.equals("creative_water");
                        if(creativeDuplicate)stock.inventory().setMenuSlot(slot==36?45:36,result);
                        if(hand==Hand.OFF)off++;
                        if(seq==2){
                            protectedAt.set(true);click(input,hand,seq++);protectedAt.set(false);
                            eq(c.from,view.state(AT).orElseThrow());eq(held,stock.inventory().menuSlot(slot));eq(List.of(),sounds(pubs));
                            shift.set(true);click(input,hand,seq++);shift.set(false);
                            eq(c.from,view.state(AT).orElseThrow());eq(held,stock.inventory().menuSlot(slot));eq(List.of(),sounds(pubs));
                        }
                        click(input,hand,seq++);eq(c.to,view.state(AT).orElseThrow());
                        var heardNow=sounds(pubs);
                        if(c.sound==null)eq(List.of(),heardNow);
                        else{
                            eq(1,heardNow.size());var sound=heardNow.getFirst();
                            eq(-1,sound.except());eq(16.0,sound.radius());eq(DIM,sound.dimension());
                            eq(new Vec3(AT.x()+.5,AT.y()+.5,AT.z()+.5),sound.effect());bytes(c.sound,sound.body(),c.key);heard++;
                        }
                        if(c.taken)accepted++;
                        eq(c.taken&&!c.action.equals("quiet")?2:0,swings.size());
                        var expectedHand=held;Stack expectedInsert=null;
                        if(c.taken&&!c.action.equals("quiet")){
                            if(c.action.equals("changed")||!c.creative&&held.count()==1)expectedHand=result;
                            else if(!c.creative){expectedHand=new Stack(held.item(),held.count()-1,held.patch());expectedInsert=result;}
                            else if(!creativeDuplicate)expectedInsert=result;
                        }
                        eq(expectedHand,stock.inventory().menuSlot(slot));
                        if(expectedInsert!=null)eq(expectedInsert,stock.inventory().slot(hand==Hand.MAIN?1:0,0));
                        if(creativeDuplicate)eq(result,stock.inventory().menuSlot(slot==36?45:36));
                        if(!c.custom.equals("-"))eq(1,stats.value("minecraft:custom",c.custom));
                        if(!c.used.equals("-"))eq(1,stats.value("minecraft:used",c.used));
                        eq(c.listener,view.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                        // Each accepted native receipt is persisted and independently
                        // restored from the actual player file owner.
                        lastPlayer=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),
                                stock.inventory(),stock.selected());
                        files.save(PLAYER,lastPlayer);statsFiles.save(PLAYER,stats);
                        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);
                        eq(stock.inventory().snapshot(0),restored.inventory().snapshot(0));
                        if(!c.custom.equals("-"))eq(1,statsFiles.load(PLAYER,false).orElseThrow().value("minecraft:custom",c.custom));
                        if(!c.used.equals("-"))eq(1,statsFiles.load(PLAYER,false).orElseThrow().value("minecraft:used",c.used));
                    }
                    view.flush();
                }finally{for(var h:holds)h.close();}
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            eq(last.to,decoded.world().block(AT.x(),AT.y(),AT.z()));
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
            eq(last.listener,sensor.children().get("listener"));
        }
        eq(lastPlayer,files.load(PLAYER).orElseThrow().data());
        System.out.println(cases.size()+" real held UseItemOn turns, "+accepted+" accepted, "+off+" offhand, "+heard+
                " exact native sound packets, typed native listener each turn, player/stats cold per turn, final terrain cold, protection/sneak/capacity refusal");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cases=nativeRows();reference(cases);var temp=Files.createTempDirectory("stock-cauldron");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,cases.getFirst().from);physical(root,assets,registry,cases);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
