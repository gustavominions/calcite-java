package calcite.runtime;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockInsideReadOrderTest.check;

/** Actual player_inside water-only suffix: all stock levels, vertical fluid height,
 * signed axial crossings, cold player NBT and the following accepted dry descent. */
public final class StockQuietPlayerWaterTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final double[][] LEGS={{8.5,8.5,75.5},{8.5,8.5,75.95},{-1.5,1.5,75.5},{1.5,-1.5,75.95}};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int water(int level){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
            "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(level)))))));}
    private static StockWorldGeneration generator(Path assets)throws Exception {
        var flat=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                "layers",new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(128),"block",new StringTag("minecraft:stone"))))),
                "biome",new StringTag("minecraft:plains")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(3053),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",flat))))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    private static final class Store implements TicketedStockChunks.Storage {
        final Path dir;final StockWorldGeneration gen;int loads;
        Store(Path dir,StockWorldGeneration gen)throws IOException{this.dir=Files.createDirectories(dir);this.gen=gen;}
        byte[] raw(ChunkPos at)throws IOException{try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.read(at).orElseThrow();}}
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            loads++;try(var r=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                var prior=ChunkNbtDocument.readFrom(r,at);
                if(prior.isPresent())return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(prior.get(),StockInsideReadOrderTest.BOUNDS).packet(),
                        new SavedChunkTicks.Queues(List.of(),List.of()),prior.get()));
                var region=gen.begin(at);while(region.advance()){}
                var made=FreshStockLighting.finish(at,region.take().orElseThrow(),true,StockInsideReadOrderTest.TICKS,0);
                made.document().writeTo(r,AnvilCompression.DEFLATE,1);return Optional.of(made.full());
            }
        }
        public void save(ChunkPos at,ChunkNbtDocument old,ChunkNbtDocument next,AtomicBoolean permit)throws IOException{
            try(var r=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                check(permit.get()&&Arrays.equals(old.bytes(),ChunkNbtDocument.readFrom(r,at).orElseThrow().bytes()),"current physical terrain");
                next.writeTo(r,AnvilCompression.DEFLATE,1);
            }
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("independent generation");}
    }
    private static String slots(TicketedStockLevel l){return String.join(",",l.residentReadStatusSlots().stream().map(r->r.key()+":"+r.status()).toList());}
    private static String pending(TicketedStockLevel l){return String.join(",",l.pendingResidentReadRows().stream().map(r->r.key()+"@"+r.level()).toList());}
    private static int fire(StockPlayVitals p){return ((ShortTag)p.snapshot().children().get("Fire")).value();}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static void put(LivePlayWorld world,BlockPos at,int s)throws Exception{
        if(world.state(at).orElse(-1)==s)return;
        check(world.replace(at,s,3).isPresent(),"physical water");world.flush();
        check(world.state(at).orElse(-1)==s,"held water state");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockQuietPlayerWaterTest.class.getResourceAsStream("stock-quiet-player-water-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        var shapes=MovementShapeCatalog.builtin();var root=Files.createTempDirectory("player-water-owner");
        int rows=0,issued=0,moves=0,latch=0,missed=0,cleared=0;
        try{
            var store=new Store(root.resolve("terrain"),generator(assets));
            try(var level=new TicketedStockLevel(4,1,store,store.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(C)){
                var cols=List.of(new ChunkPos(-1,0),C,new ChunkPos(1,0));
                level.restoreTickets(cols.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                level.promoteWaitingBodies();level.settleBetweenTicks();int loads=store.loads;
                var clear=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                        new PreparedOverworldEnvironment.Weather(0,30,30,false,false,false),Map.of(),Set.of(DIM),false),Map.of(DIM,new Random(3053)));
                java.util.function.BooleanSupplier rain=()->clear.levels(DIM).orElseThrow().raining();
                level.bindStockPlayerRain(rain,level.stockRainAt(rain,climate,63));
                var play=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(play,fluids);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                for(int waterLevel=0;waterLevel<16;waterLevel++)for(boolean stacked:new boolean[]{false,true}){
                    for(int x:new int[]{0,8}){
                        put(play,new BlockPos(x,75,8),water(waterLevel));put(play,new BlockPos(x,76,8),stacked?water(0):0);
                    }
                    var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));
                    for(int leg=0;leg<LEGS.length;leg++)for(int initial:new int[]{-20,-5,0,1}){
                        var start=new Vec3(LEGS[leg][0],LEGS[leg][2],8.5);var end=new Vec3(LEGS[leg][1],LEGS[leg][2],8.5);
                        var phys=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                        var v=new StockPlayVitals(new CompoundTag(Map.of("Fire",new ShortTag((short)initial),"fall_distance",new DoubleTag(2))));
                        var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
                        var collision=new MovementCollisionWorld(phys){
                            public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 from,boolean ground,boolean accepted,boolean up){
                                if(accepted)v.environmentMove(1,m,from,level,cells,inv);
                            }
                        };
                        var player=new AuthoritativeMovement(collision,start,new AuthoritativeMovement.Angles(0,0));
                        var packets=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                        packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));packets.beginOwnerTick();
                        if(!start.equals(end)){
                            var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y(),end.z(),0)));
                            check(result.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&player.snapshot().position().equals(end),"accepted water crossing");moves++;
                        }
                        level.clearResidentReadSlots();
                        var output=v.environmentTick(1,player.snapshot(),level,inv,p->{throw new AssertionError("unexpected tracked packet");});
                        check(v.health()==20&&output.size()<=1,"quiet body");
                        if(!output.isEmpty())check(Arrays.equals(output.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,
                                List.of(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,v.status().air())))))),"air-only metadata");
                        var id=new UUID(3053,rows);
                        var save=PlayerSaveFiles.withPose(v.snapshot(),DIM,new SavedPlayerPosition.Position(end.x(),end.y(),end.z()),new SavedPlayerPosition.Rotation(0,0));
                        files.save(id,save);var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(id).orElseThrow().data();
                        check(cold.children().get("Pos").equals(save.children().get("Pos"))&&fire(new StockPlayVitals(cold))==-20,"actual physical player");
                        String snapshot=slots(level)+"\t"+pending(level);
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var ask:asks){check(level.hasReadTicket(ChunkPos.unpack(ask.key()),ask.level()),"physical UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);
                        for(var ask:asks)check(!level.hasReadTicket(ChunkPos.unpack(ask.key()),ask.level()),"UNKNOWN expiry");
                        String follow="-";
                        if(leg>=2){
                            check(!v.inWater(),"dry endpoint");
                            // Real next movement, before another fluid sample. The prior
                            // water-only inside effect survives this actual packet.
                            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);packets.beginOwnerTick();
                            var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y()-.125,end.z(),0)));
                            check(result.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED,"next dry fall accepted");
                            follow=bits(v.fallDistance());
                            if(v.fallDistance()==0)latch++;else{check(v.fallDistance()==2.125,"missed water shape");missed++;}
                            moves++;
                            if(waterLevel==0&&stacked&&leg==2&&initial==1){
                                // Another actual owner fluid sample at the dry position
                                // ends the latch. The subsequent dry drop must add fall.
                                v.environmentTick(1,player.snapshot(),level,inv,ignored->{});
                                packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);packets.beginOwnerTick();
                                var after=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y()-.25,end.z(),0)));
                                check(after.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&v.fallDistance()==.125,"next fluid sample cleared previous inside latch");
                                cleared++;
                            }
                        }
                        var row=waterLevel+"\t"+stacked+"\t"+leg+"\t"+initial+"\t"+fire(v)+"\t"+follow+"\t"+snapshot;
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);rows++;
                    }
                    for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"water inside never edits terrain");
                    check(store.loads==loads,"no additional terrain loads");
                }
                var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                var player=new AuthoritativeMovement(new MovementCollisionWorld(geometry),new Vec3(8.5,75.5,8.5),new AuthoritativeMovement.Angles(0,0));
                player.markLoaded();var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
                for(int before:new int[]{2,-5}){
                    var v=new StockPlayVitals(new CompoundTag(Map.of("Fire",new ShortTag((short)before),"TicksFrozen",new IntTag(before<0?140:0))));
                    level.clearResidentReadSlots();
                    v.environmentTick(1,player.snapshot(),level,inv,ignored->{});
                    check(fire(v)==(before>0?0:-4)&&slots(level).isEmpty()&&level.pendingResidentReadRows().isEmpty(),
                            "unsupported hiss / freeze unchanged");
                }
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==512&&moves==512&&cleared==1&&latch+missed==256&&latch>0&&missed>0&&issued>0,"coverage");
        if(!emit){check(nativeRows.size()==rows,"source rows");System.out.println(rows+" quiet water receipts, "+rows+" cold saves, "+moves+
                " accepted packets, "+latch+" wet latch / "+missed+" missed-shape dry descents, "+issued+" UNKNOWN issues and expiries");}
    }
}
