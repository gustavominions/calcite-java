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

/** Actual native ordinary held bucket interaction and durable ordinary held player receipts. */
public final class StockPlayerBucketOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,890);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,80,8), SENSOR=new BlockPos(14,80,10);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=R.blockStates().decode(new StringTag("minecraft:water"));
    private static final BlockPos ABOVE=AT.offset(0,1,0);
    private static final Vec3 FEET=new Vec3(8.125,78.875,6.25);
    private record Scene(String key,int from,int above,String item,boolean shift,boolean creative,boolean hot,
                         boolean used,int after,int afterAbove,String returned,int target,byte[] sound,byte[] smoke,long next,CompoundTag listener){}
    private static Stack stack(String id,int count){return new Stack(StockItemData.id("minecraft:"+id),count,List.of());}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String key){
        if(!Arrays.equals(expected,actual))throw new AssertionError(key+" mismatch "+Arrays.mismatch(expected,actual)+"\n"+
                HexFormat.of().formatHex(expected)+"\n"+HexFormat.of().formatHex(actual));
    }
    private static List<Scene> cases()throws Exception{
        var out=new ArrayList<Scene>();
        try(var in=Objects.requireNonNull(StockPlayerBucketOwnerTest.class.getResourceAsStream("stock-player-bucket-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var f=line.split("\t");eq(16,f.length);
                out.add(new Scene(f[0],Integer.parseInt(f[1]),Integer.parseInt(f[2]),f[3],f[4].equals("1"),
                        f[5].equals("1"),f[6].equals("1"),f[7].equals("1"),Integer.parseInt(f[8]),Integer.parseInt(f[9]),f[10],
                        Integer.parseInt(f[11]),f[12].equals("-")?null:HexFormat.of().parseHex(f[12]),f[13].equals("-")?null:HexFormat.of().parseHex(f[13]),
                        Long.parseLong(f[14]),(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(f[15]))));
            }
        }
        return out;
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
    private static void set(LivePlayWorld view,BlockPos p,int state)throws Exception {
        if(view.state(p).orElseThrow()!=state)eq(true,view.replace(p,state).isPresent());
    }
    private static List<LiveBlockPublications.Packet> effects(LiveBlockPublications pub)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();
        for(var p:pub.drain()){
            String key=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p.body()).varInt());
            if(key.equals("sound")||key.equals("level_particles"))out.add(p);
        }
        return out;
    }
    private static void cold(Path root,Scene c)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            eq(c.after,decoded.world().block(AT.x(),AT.y(),AT.z()));
            eq(c.afterAbove,decoded.world().block(ABOVE.x(),ABOVE.y(),ABOVE.z()));
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().stream()
                    .filter(t->t instanceof CompoundTag a&&a.children().get("id").equals(new StringTag("minecraft:sculk_sensor"))).findFirst().orElseThrow();
            eq(c.listener,sensor.children().get("listener"));
        }
    }
    private static PlayerBlockUse.Interaction<Stack> click(Scene c,Stack stack){
        var m=c.creative?Mode.CREATIVE:Mode.SURVIVAL;
        var player=new PlayerBlockUse.View(0,true,FEET,PlayerPose.STANDING,1,4.5,m,false,c.shift,false);
        return new PlayerBlockUse.Interaction<>(new PlayerBlockUse.Hit(0,AT,Hand.MAIN,PlayerBlockUse.Face.UP,
                new Vec3(8.5,81,8.5),false),player,c.from,stack,null,false);
    }
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Scene> cases)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFiles=new PlayerStatisticsFiles(root);
        int passed=0,heard=0,smoke=0,posts=0;
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);world.bindFunctionRunner(v->{});
                world.stockGameRules().set("random_tick_speed",0);world.stockGameRules().set("spawn_mobs",0);
                var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var live=world.liveHooks(DIM).orElseThrow();var view=live.world();
                    live.productionArrowVibrationSources(world.liveItems(DIM).orElseThrow(),Set.of(PLAYER));
                    set(view,AT.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
                    for(int i=0;i<cases.size();i++){
                        var c=cases.get(i);System.out.println(c.key);
                        set(view,ABOVE,0);set(view,AT,c.from);set(view,ABOVE,c.above);
                        if(!emptyListener().equals(view.blockEntity(SENSOR).orElseThrow().children().get("listener")))
                            eq(true,view.blockEntityField(SENSOR,"listener",emptyListener()));
                        eq(List.of(),effects(pubs));
                        var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();
                        stock.withMode(()->c.creative?Mode.CREATIVE:Mode.SURVIVAL);
                        var stats=new PlayerStatistics(false);stock.bindStatistics(stats);
                        var held=stack(c.item,1);stock.inventory().setMenuSlot(36,held);
                        var bucket=new LiveBucketUse(view,live.blocks(),stock,c.hot);
                        var random=new StockLevelRandom(431+i);var actualPosts=new ArrayList<Integer>();
                        bucket.bindNative(random,pubs,DIM,ENTITY,(at,pickup,state)->{
                            actualPosts.add(at.y());live.postStockBucketFluid(at,pickup,state,PLAYER);
                        });
                        var output=new ArrayList<byte[]>();
                        if(i==0){
                            eq(false,bucket.use(click(c,held),c.creative,-64,320,p->false,true,output::add));
                            eq(held,stock.held());eq(c.from,view.state(AT).orElseThrow());eq(List.of(),effects(pubs));
                        }
                        eq(c.used,bucket.use(click(c,held),c.creative,-64,320,p->true,true,output::add));
                        eq(c.used,bucket.usedNative());eq(List.of(),output);
                        eq(c.after,view.state(AT).orElseThrow());eq(c.afterAbove,view.state(ABOVE).orElseThrow());
                        eq(c.returned,StockItemData.name(stock.held().item()).substring(10));
                        if(c.creative&&c.used&&c.item.equals("bucket")){
                            int filled=0;
                            for(int slot=0;slot<PlayerInventory.SLOTS;slot++){
                                var item=stock.inventory().slot(slot,0);
                                if(item!=null&&item.item()==StockItemData.id("minecraft:water_bucket"))filled+=item.count();
                            }
                            eq(1,filled);
                        }
                        eq(c.used?1:0,stats.value("minecraft:used","minecraft:"+c.item));
                        eq(c.target<0?List.of():List.of(c.target),actualPosts);
                        eq(c.next,random.nextLong());eq(c.listener,view.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                        var packets=effects(pubs);
                        eq(c.sound==null?0:c.smoke==null?1:2,packets.size());
                        if(c.sound!=null){
                            var p=packets.getFirst();eq(ENTITY,p.except());eq(16.0,p.radius());
                            bytes(c.sound,p.body(),c.key+" sound");heard++;
                            eq(List.of(),LiveBlockPublications.packetsFor(List.of(p),ENTITY,(d,col,l)->true,(d,x,r)->true));
                        }
                        if(c.smoke!=null){
                            var p=packets.getLast();eq(-1,p.except());eq(32.0,p.radius());
                            bytes(c.smoke,p.body(),c.key+" smoke");smoke++;
                        }
                        if(c.target>=0)posts++;
                        if(c.used)passed++;
                        view.flush();cold(root,c);
                        var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected());
                        files.save(PLAYER,data);statsFiles.save(PLAYER,stats);
                        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);
                        eq(stock.inventory().snapshot(0),restored.inventory().snapshot(0));
                        eq(c.used?1:0,statsFiles.load(PLAYER,false).orElseThrow().value("minecraft:used","minecraft:"+c.item));
                    }
                    // One actual ray-cast through the existing held-air ingress. Its
                    // source face is UP, and the selected current bucket alone changes.
                    set(view,ABOVE,0);set(view,AT,R.blockStates().decode(new StringTag("minecraft:stone")));
                    if(!emptyListener().equals(view.blockEntity(SENSOR).orElseThrow().children().get("listener")))
                        eq(true,view.blockEntityField(SENSOR,"listener",emptyListener()));
                    effects(pubs);
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();
                    stock.withMode(()->Mode.SURVIVAL);stock.inventory().setMenuSlot(36,stack("water_bucket",1));
                    var feet=new Vec3(8.5,82,8.5);var zero=new Vec3(0,0,0);
                    var m=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(feet,zero,true,false,false,false,null,false),
                            new AuthoritativeMovement.Angles(0,90),new AuthoritativeMovement.Profile(Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                            AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),feet,feet,zero,0,0,0,false,0,true,false);
                    var swings=new ArrayList<Hand>();
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,()->m,()->false,-64,320,p->true,p->false,
                            b->true,h->{},world.liveItems(DIM).orElseThrow(),false,MovementShapeCatalog.builtin(),PLAYER);
                    input.withPlayerEntity(ENTITY);
                    input.withStockBucket(new StockLevelRandom(431),pubs,DIM,(at,pickup,state)->live.postStockBucketFluid(at,pickup,state,PLAYER),swings::add);
                    eq(true,input.bucketInAir(Hand.MAIN,m,p->{},c->true));
                    eq(WATER,view.state(ABOVE).orElseThrow());eq(stack("bucket",1),stock.held());eq(List.of(Hand.MAIN),swings);
                    eq(1,effects(pubs).size());
                }finally{for(var h:holds)h.close();}
            }
        }
        System.out.println(cases.size()+" native physical bucket decisions, "+passed+" accepted, "+heard+" exact sound packets, "+smoke+" exact smoke packets, "+posts+" exact player-source listeners; independent cold terrain/player/stat reads and actual held raycast");
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cases=cases();var temp=Files.createTempDirectory("stock-player-buckets");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,cases.getFirst().from);physical(root,assets,registry,cases);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
