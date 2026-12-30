package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMovementPackets;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockInsideReadOrderTest.check;

/** Actual accepted player packet descent: source-native fall_on_way
 * traversal on held physical terrain, with water/reset and player saves. */
public final class StockPlayerFallOnWayTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final double[][] CASES={
        {15.7,-47.8,15.7,16.4,-50.2,16.3,1.25,0},{-.15,-47.5,15.9,-1,-50.4,16.5,1.5,0},
        {15.75,-47,8.5,16.2,-50.5,8.5,1.5,0},{15.9,-47,15.9,15.9,-50.5,15.9,1.5,0},
        {.1,-46,.1,-.65,-50.5,-.65,1.5,0},{8.5,-57.75,8.5,8.5,-60,8.5,.25,1},
        {15.85,-46,15.85,16.3,-51,16.3,1.5,0}
    };
    private static int state(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
    private static Map<BlockPos,Integer> edits(int mode){
        return switch(mode){
            case 2->Map.of(new BlockPos(15,-48,8),state("cobweb"));
            case 3->Map.of(new BlockPos(16,-49,16),state("water"),new BlockPos(16,-48,16),state("water"));
            case 4->Map.of(new BlockPos(-1,-47,-1),state("cobweb"),new BlockPos(0,-47,-1),state("water"),new BlockPos(0,-46,-1),state("water"));
            case 6->Map.of(new BlockPos(16,-49,16),state("cobweb"),new BlockPos(16,-46,16),state("water"));
            default->Map.of();
        };
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static Tag layer(int height,String block){return new CompoundTag(Map.of("height",new IntTag(height),"block",new StringTag("minecraft:"+block)));}
    private static StockWorldGeneration generator(boolean roof)throws Exception{
        var layers=new ArrayList<Tag>();layers.add(layer(4,"stone"));
        if(roof){layers.add(layer(11,"air"));layers.add(layer(1,"stone"));}
        var dim="minecraft:overworld";
        var settings=new CompoundTag(Map.of("seed",new LongTag(1785),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,new CompoundTag(Map.of("type",new StringTag(dim),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                    new CompoundTag(Map.of("layers",new ListTag(10,layers),"biome",new StringTag("minecraft:plains")))))))))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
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
    private static String snapshot(TicketedStockLevel level){
        var slots=level.residentReadHeldSlots();var raw=new ArrayList<String>();
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Long.toString(slots.get(i).key()):"8053347149716602");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Byte.toString(slots.get(i).status()):"-1");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Integer.toString(slots.get(i).held()):"0");
        var description=new ArrayList<String>();
        for(int i=0;i<4;i++){if(i>=slots.size()){description.add("none");continue;}var r=slots.get(i);var at=ChunkPos.unpack(r.key());description.add(at.x()+":"+at.z()+":"+r.status());}
        var pending=level.pendingResidentReadRows().stream().map(r->{var at=ChunkPos.unpack(r.key());return at.x()+":"+at.z()+"@"+r.level();}).toList();
        return "["+String.join(", ",raw)+"]\tslots=["+String.join(",",description)+"] pending=["+String.join(",",pending)+"]";
    }
    private static void before(TicketedStockLevel level,long seed){
        level.clearResidentReadSlots();var r=new WorldgenRandom.Legacy(seed);
        var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        for(int j=0,n=r.nextInt(7);j<n;j++){
            var at=new BlockPos((r.nextInt(3)-1)*16,-60,(r.nextInt(3)-1)*16);
            if(r.nextInt(2)==0)plan.load(at);else plan.peek(at);
        }
        check(level.acceptResidentReads(plan),"native prefix");
    }
    private static LiveFluidCurrents currents(LivePlayWorld play,MovementShapeCatalog shapes)throws Exception{
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        return new LiveFluidCurrents(play,fluids);
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;List<String> expected;
        if(emit)expected=List.of();else try(var in=Objects.requireNonNull(StockPlayerFallOnWayTest.class.getResourceAsStream("stock-player-fall-on-way-source.tsv"))){
            expected=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-fall-on-way");
        int lines=0,reopens=0,issued=0,refused=0;
        try{
            for(int i=0;i<CASES.length;i++){
                var a=CASES[i];var dir=root.resolve("world-"+i);var store=new Store(dir.resolve("terrain"),generator(false));
                try(var level=new TicketedStockLevel(4,1,store,store.gen,new StockInsideReadOrderTest.Immediate(),true,
                        StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(C)){
                    var cols=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                        var at=new ChunkPos(x,z);cols.add(at);tickets.add(new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
                    }
                    level.restoreTickets(tickets);for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var play=new LivePlayWorld(level,true,e->{});
                    for(var e:edits(i).entrySet()){
                        check(play.replace(e.getKey(),e.getValue(),3).isPresent(),"actual physical contact state");play.flush();
                        check(level.block(e.getKey()).orElse(-1)==e.getValue(),"live contact state");
                    }
                    var shapes=MovementShapeCatalog.builtin();var cells=currents(play,shapes);
                    var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));int loads=store.loads;
                    var files=new PlayerSaveFiles(dir.resolve("players/data"),Clock.systemUTC());
                    for(int trial=0;trial<8;trial++){
                        var id=new UUID(1785,i*100+trial);
                        var start=new Vec3(a[0],a[1],a[2]);var end=new Vec3(a[3],a[4],a[5]);
                        var vitals=new StockPlayVitals(new CompoundTag(Map.of("fall_distance",new DoubleTag(a[6]))));
                        var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
                        var landed=new AtomicInteger();vitals.completedFall((from,to)->{check(from.equals(start)&&to.equals(end),"actual fall origin");landed.incrementAndGet();});
                        var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                        var collision=new MovementCollisionWorld(geometry){
                            @Override public void playerMoved(AuthoritativeMovement.Snapshot motion,Vec3 from,boolean g,boolean accepted,boolean up){
                                if(accepted)vitals.environmentMove(1,motion,from,level,cells,inv);
                            }
                        };
                        var owner=new AuthoritativeMovement(collision,start,new AuthoritativeMovement.Angles(0,0));
                        var packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                        packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        vitals.environmentTick(1,owner.snapshot(),level,inv,ignored->{});
                        level.settleBetweenTicks();before(level,i*100L+trial);
                        packets.beginOwnerTick();
                        var r=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y(),end.z(),a[7]!=0?1:0)));
                        check(r.result()!=null&&r.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&owner.snapshot().position().equals(end),"physical accepted packet "+i+"/"+trial);
                        check(vitals.health()==20,"safe source fall");
                        var actual=i+"\t"+trial+"\t"+bits(owner.snapshot().position())+"\t"+bits(vitals.fallDistance())+"\t"+(landed.get()!=0)+"\t"+snapshot(level);
                        if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),"native "+i+"/"+trial+"\n"+actual+"\n"+expected.get(lines));
                        lines++;
                        var save=PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(end.x(),end.y(),end.z()),new SavedPlayerPosition.Rotation(0,0));
                        files.save(id,save);
                        var cold=PlayerSaveFiles.readOnly(dir.resolve("players/data")).load(id).orElseThrow().data();
                        var coldVitals=new StockPlayVitals(cold);
                        check(cold.children().get("Pos").equals(save.children().get("Pos"))&&coldVitals.fallDistance()==vitals.fallDistance()
                                &&coldVitals.health()==vitals.health(),"actual cold player body");reopens++;
                        var pending=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var read:pending){check(level.hasReadTicket(ChunkPos.unpack(read.key()),33),"actual ordinary UNKNOWN");issued++;}
                        if(trial==0){
                            // A current teleport gate declines a new move;
                            // no receipt is published by the existing callback.
                            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);
                            owner.teleport(end,new AuthoritativeMovement.Angles(0,0));
                            level.clearResidentReadSlots();String before=snapshot(level);
                            packets.beginOwnerTick();
                            var declined=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y()-.25,end.z(),0)));
                            check(declined.result().outcome()==AuthoritativeMovement.Outcome.AWAITING_TELEPORT&&snapshot(level).equals(before),"existing teleport refusal");refused++;
                        }
                        level.ageTickets(true);level.ageTickets(true);
                        for(var k:cols)check(!level.hasReadTicket(k,33),"actual UNKNOWN expiry");
                    }
                    for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"physical terrain unchanged");
                    check(store.loads==loads,"speculative terrain load");
                }
            }
            check(emit||lines==expected.size(),"native row coverage");
            System.err.println("StockPlayerFallOnWayTest: "+lines+" actual accepted native descent phases, "+reopens+" cold player saves, "+issued+" UNKNOWN tickets, "+refused+" teleport refusals, unchanged terrain");
        }finally{StockInsideReadOrderTest.cleanup(root);}
    }
}
