package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native retained ordinary arrow support loss, dry vertical fall, land, cold continuation. */
public final class StockArrowSupportFallTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    static final ChunkPos COL=new ChunkPos(0,0);
    static final BlockPos SUPPORT=new BlockPos(8,10,8);
    static final Vec3 POS=new Vec3(8.5,10.25,8.5);
    static final UUID ARROW=new UUID(7,1),OWNER=new UUID(1,2);
    static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    static final int WATER=R.blockStates().decode(new StringTag("minecraft:water"));
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static long bits(double d){return Double.doubleToRawLongBits(d);}
    static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    static CompoundTag arrow(int angle,String control){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,"ownedNotLeft".equals(control)?OWNER:null,POS,50,7).children());
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(angle),new FloatTag(25F))));
        if("ownedNotLeft".equals(control))f.remove("LeftOwner");
        // The retained state is a genuine native row, not a Java-only flag.
        return new CompoundTag(f);
    }
    static void compare(String[] row,CompoundTag physical,LiveItemEntities items,List<Float> sounds,int tick){
        var f=physical.children();var p=LiveItemEntities.savedPosition(f.get("Pos"));var v=LiveItemEntities.savedPosition(f.get("Motion"));
        var rot=ResidentRotation.read(f.get("Rotation"));
        check(p!=null&&v!=null&&rot!=null,"native saved shape");
        eq(p.x(),8.5);eq(p.z(),8.5);eq(bits(p.y()),Long.parseUnsignedLong(row[4]));
        eq(v.x(),0.0);eq(v.z(),0.0);eq(bits(v.y()),Long.parseUnsignedLong(row[5]));
        eq(Float.floatToRawIntBits(rot.yaw()),Integer.parseUnsignedInt(row[6]));eq(Float.floatToRawIntBits(rot.pitch()),Integer.parseUnsignedInt(row[7]));
        eq(f.get("inGround"),new ByteTag((byte)(Boolean.parseBoolean(row[8])?1:0)));
        eq(f.get("life"),new ShortTag(Short.parseShort(row[9])));eq(f.get("shake"),new ByteTag(Byte.parseByte(row[10])));
        eq(items.bodyRandomState(ARROW).orElseThrow().seed(),Long.parseLong(row[11]));
        eq(sounds.size(),Integer.parseInt(row[12]));if(!sounds.isEmpty())eq(Float.floatToRawIntBits(sounds.getLast()),Integer.parseUnsignedInt(row[13]));
        eq(bits(((DoubleTag)f.get("fall_distance")).value()),Long.parseUnsignedLong(row[14]));eq(f.get("HasBeenShot"),new ByteTag((byte)1));
        check(LiveEmbeddedArrows.stoneState(f.get("inBlockState")),"native retained landing-state row");
        eq(items.embeddedArrowViews().getFirst().position(),p);
    }
    static void run(int floor,int angle,boolean cold,List<String[]> rows,String control)throws Exception{
        var dir=Files.createTempDirectory("stock-arrow-support-fall");var time=new AtomicLong();
        try{
            var terrain=new Columns(dir.resolve("region"),floor,control);var disk=new ItemEntityAnvil(dir.resolve("entity"));
            var original=arrow(angle,control);disk.initializeIfAbsent(COL,List.of(original),0,()->{});
            var sounds=new ArrayList<Float>();var impacts=new AtomicInteger();
            for(int segment=0;segment<(cold?2:1);segment++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,play,false,true);
                    physics.ordinaryArrowSound((at,pitch)->{eq(at,new Vec3(8.5,floor+1+(double).05F,8.5));sounds.add(pitch);});
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(!"unlisted".equals(control)||x!=1||z!=1)items.activate(new ChunkPos(x,z));
                    items.arrowFlightPlayers("online".equals(control)?Set.of(OWNER):Set.of());
                    items.projectileImpact(hit->{eq(hit.projectileUuid(),ARROW);eq(hit.block(),new BlockPos(8,floor,8));impacts.incrementAndGet();return true;});
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    eq(items.embeddedArrowViews().size(),1);
                    if(segment==0){
                        check(physics.embeddedArrowContact(POS),"physical retained contact");
                        check(play.replace(SUPPORT,0,3).isPresent(),"real support removal");play.flush();
                        check(!physics.embeddedArrowContact(POS),"actual support gone");
                        eq(SavedChunkFeed.decodeStock(terrain.read(COL).orElseThrow(),BOUNDS).world().block(8,10,8),0);
                    }
                    int first=segment==0?1:4,last=control!=null?1:cold&&segment==0?3:21;
                    var before=items.bodyRandomState(ARROW);
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var physical=disk.read(COL).entities().getFirst();
                        if(control==null){try{compare(rows.get(tick-1),physical,items,sounds,tick);}catch(AssertionError e){throw new AssertionError(String.join(" ",rows.get(tick-1)),e);}}
                        else{eq(physical,original);eq(items.bodyRandomState(ARROW),before);eq(sounds,List.of());eq(impacts.get(),0);}
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            if(control==null){eq(impacts.get(),1);eq(sounds.size(),1);}
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockArrowSupportFallTest.class.getResourceAsStream("stock-arrow-support-fall-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),378);
        for(int floor:List.of(3,6,8))for(int angle:List.of(0,135,-179))for(boolean cold:List.of(false,true)){
            var wanted=rows.stream().filter(r->Integer.parseInt(r[0])==floor&&Integer.parseInt(r[1])==angle&&Boolean.parseBoolean(r[2])==cold).toList();
            eq(wanted.size(),21);run(floor,angle,cold,wanted,null);
        }
        for(String control:List.of("ownedNotLeft","wet","noFloor","online","unlisted"))run(6,0,false,List.of(),control);
        System.out.println("18 actual ordinary ownerless retained arrow falls, 378 exact native release/air/land/life/rotation/RNG poses, 9 physical cold airborne re-admissions, 18 real impacts/hit pitches and five refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int floor;final String control;
        Columns(Path dir,int floor,String control)throws IOException{this.dir=Files.createDirectories(dir);this.floor=floor;this.control=control;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0){palette.set(8,10,8,STONE);if(!"noFloor".equals(control))palette.set(8,floor,8,STONE);if("wet".equals(control))palette.set(9,8,8,WATER);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical before image");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
