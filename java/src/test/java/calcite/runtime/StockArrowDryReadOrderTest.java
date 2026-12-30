package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Actual ordinary retained stone arrow: embedded, support release, flight and
 * re-embedding. Exact native Body.land, rain, RNG and delayed chunk reads. */
public final class StockArrowDryReadOrderTest {
    private static final UUID ID=new UUID(1785,85);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final BlockPos SUPPORT=new BlockPos(8,-54,8);
    private static final int STONE=StockArrowSupportFallTest.STONE;
    private static CompoundTag source(int mode){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,null,new Vec3(8.5,-53.75,8.5),50,7).children());
        f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(135),new FloatTag(25))));
        f.put("fall_distance",new DoubleTag(mode==2?1.25:0));return new CompoundTag(f);
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(float d){return Integer.toUnsignedString(Float.floatToRawIntBits(d));}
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
    private static LiveItemEntities owner(TicketedStockLevel level,LivePlayWorld play,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seed,boolean rains,
            StockSpawnSettings climate,List<ChunkPos> cols,List<Float> sounds,AtomicInteger impacts)throws Exception{
        var shapes=MovementShapeCatalog.builtin();
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.ordinaryArrowSound((pos,pitch)->{check(pos.equals(new Vec3(8.5,-60.0+(double).05F,8.5)),"actual backed landing "+pos);sounds.add(pitch);});
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seed,0));
        o.nativeSlimeRainFacts(()->rains,climate,-63);
        o.arrowFlightPlayers(Set.of());
        o.projectileImpact(event->{check(event.projectileUuid().equals(ID)&&event.entity()==null&&event.block().equals(new BlockPos(8,-61,8)),"actual stone hit");impacts.incrementAndGet();return true;});
        for(var at:cols)o.activate(at);
        return o;
    }
    private static Map<ChunkPos,byte[]> raw(Store store,List<ChunkPos> cols)throws IOException{
        var images=new HashMap<ChunkPos,byte[]>();for(var at:cols)images.put(at,store.raw(at));return images;
    }
    private static void unchanged(Store store,Map<ChunkPos,byte[]> images)throws IOException{
        for(var e:images.entrySet())check(Arrays.equals(e.getValue(),store.raw(e.getKey())),"physical terrain unchanged");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;List<String> expected;
        if(emit)expected=List.of();else try(var in=Objects.requireNonNull(StockArrowDryReadOrderTest.class.getResourceAsStream("stock-arrow-dry-read-order-source.tsv"))){
            expected=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-arrow-reads");
        var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        int lines=0,reopens=0,landings=0,issued=0;
        try{
            for(int mode=0;mode<3;mode++)for(boolean cold:new boolean[]{false,true}){
                var dir=root.resolve(mode+"-"+cold);var store=new Store(dir.resolve("terrain"),generator(mode==2));
                try(var level=new TicketedStockLevel(4,1,store,store.gen,new StockInsideReadOrderTest.Immediate(),true,
                        StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(C)){
                    var cols=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                        var at=new ChunkPos(x,z);cols.add(at);tickets.add(new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
                    }
                    level.restoreTickets(tickets);for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var play=new LivePlayWorld(level,true,e->{});
                    check(play.replace(SUPPORT,STONE,3).isPresent(),"actual physical support placement");play.flush();
                    check(level.block(SUPPORT).orElse(-1)==STONE,"current stone support");
                    var images=raw(store,cols);int loads=store.loads;
                    var bodyPath=dir.resolve("entities");var disk=new ItemEntityAnvil(bodyPath);
                    disk.initializeIfAbsent(C,List.of(source(mode)),0,()->{});
                    var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L+mode,0);
                    var sounds=new ArrayList<Float>();var impacts=new AtomicInteger();
                    var o=owner(level,play,disk,ids,seeds,mode!=0,climate,cols,sounds,impacts);CompoundTag row=null;
                    for(int t=1;t<=26;t++){
                        if(t==4){
                            unchanged(store,images);
                            check(play.replace(SUPPORT,0,3).isPresent(),"actual physical support removal");play.flush();
                            check(level.block(SUPPORT).orElse(-1)==0&&level.skyExposed(SUPPORT)==(mode!=2),"actual roof/sky");
                            images=raw(store,cols);
                        }
                        if(cold&&(t==8||t==23)){
                            var saved=new ItemEntityAnvil(bodyPath).read(C).entities().getFirst();check(saved.equals(row),"cold physical row");
                            o=owner(level,play,new ItemEntityAnvil(bodyPath),ids,seeds,mode!=0,climate,cols,sounds,impacts);
                            check(row.children().get("Pos").equals(vec(o.embeddedArrowViews().getFirst().position())),"cold admitted source");reopens++;
                        }
                        level.settleBetweenTicks();before(level,mode*100L+t);
                        o.tick(List.of(C),t,2);o.flush(t,()->{});
                        var b=o.embeddedArrowViews().getFirst();row=new ItemEntityAnvil(bodyPath).read(C).entities().getFirst();var f=row.children();
                        check(f.get("Pos").equals(vec(b.position())),"physical pose");
                        var motion=((ListTag)f.get("Motion")).elements();var rot=((ListTag)f.get("Rotation")).elements();
                        String actual=mode+"\t"+cold+"\t"+t+"\t"+b.entity()+"\t"+bits(b.position().y())+"\t"+bits(((DoubleTag)motion.get(1)).value())+"\t"+
                                bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+bits(((FloatTag)rot.get(0)).value())+"\t"+bits(((FloatTag)rot.get(1)).value())+"\t"+
                                (((ByteTag)f.get("inGround")).value()!=0)+"\t"+b.life()+"\t"+b.shake()+"\t"+o.bodyRandomState(ID).orElseThrow().seed()+"\t"+
                                sounds.size()+"\t"+(sounds.isEmpty()?"0":bits(sounds.getLast()))+"\t"+snapshot(level);
                        if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),"native "+mode+"/"+cold+"/"+t+"\n"+actual+"\n"+expected.get(lines));
                        lines++;
                        var pending=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var read:pending){check(level.hasReadTicket(ChunkPos.unpack(read.key()),33),"actual ordinary UNKNOWN");issued++;}
                    }
                    check(impacts.get()==1&&sounds.size()==1,"exact single physical landing");landings+=impacts.get();
                    unchanged(store,images);check(store.loads==loads,"speculative terrain load");
                    level.ageTickets(true);level.ageTickets(true);
                    for(var k:cols)check(!level.hasReadTicket(k,33),"actual UNKNOWN expiry");
                }
            }
            check(emit||lines==expected.size(),"native row coverage");
            System.err.println("StockArrowDryReadOrderTest: "+lines+" native frames, "+reopens+" physical cold reopens, "+landings+" exact landings, "+issued+" UNKNOWN tickets, expiry and unchanged terrain");
        }finally{StockInsideReadOrderTest.cleanup(root);}
    }
}
