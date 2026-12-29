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

/** Actual ordinary stock source-lava orb, native hurt/ignite and body sound, no active player. */
public final class StockOrbLavaOwnerTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static final ChunkPos COL=new ChunkPos(0,0);
    static final Vec3 POS=new Vec3(8.5,64.2,8.5),MOTION=new Vec3(.012,-.022,.006);
    static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),LAVA=R.blockStates().decode(new StringTag("minecraft:lava"));
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static long bits(double d){return Double.doubleToRawLongBits(d);}
    static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    static CompoundTag row(long key,int health,boolean silent,boolean nog,Vec3 p){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:experience_orb"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,key)));
        f.put("Pos",vec(p));f.put("Motion",vec(MOTION));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)health));f.put("Age",new ShortTag((short)20));f.put("Value",new ShortTag((short)7));f.put("Count",new IntTag(2));
        f.put("fall_distance",new DoubleTag(4.25));f.put("Fire",new ShortTag((short)-1));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(silent)f.put("Silent",new ByteTag((byte)1));if(nog)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    static void compare(String[] nativeRow,ItemEntityAnvil disk,LiveItemEntities items,List<ResidentIdleAmbient.Sound> sounds,UUID id)throws Exception{
        boolean removed=Boolean.parseBoolean(nativeRow[18]);
        eq(sounds.size(),Integer.parseInt(nativeRow[20]));
        if(!sounds.isEmpty()){
            var sound=sounds.getLast();eq(sound.kind().name(),"minecraft:entity.generic.burn");
            eq(sound.kind().source(),calcite.wire.PlaySoundPackets.Source.AMBIENT);eq(sound.kind().volume(),.4F);
            eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(nativeRow[21]));
            eq(bits(sound.at().x()),Long.parseUnsignedLong(nativeRow[6]));eq(bits(sound.at().y()),Long.parseUnsignedLong(nativeRow[7]));eq(bits(sound.at().z()),Long.parseUnsignedLong(nativeRow[8]));
        }
        var saved=disk.read(COL).entities();
        if(removed){eq(saved,List.of());eq(items.orbViews(),List.of());eq(items.bodyRandomState(id),Optional.empty());return;}
        eq(saved.size(),1);var f=saved.getFirst().children();var live=items.orbViews().getFirst();
        double[] numbers={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
        for(int i=0;i<numbers.length;i++)eq(bits(numbers[i]),Long.parseUnsignedLong(nativeRow[6+i]));
        eq(f.get("Health"),new ShortTag(Short.parseShort(nativeRow[13])));eq(f.get("Fire"),new ShortTag(Short.parseShort(nativeRow[14])));
        eq(f.get("Age"),new ShortTag(Short.parseShort(nativeRow[15])));eq(f.get("Value"),new ShortTag(Short.parseShort(nativeRow[16])));eq(f.get("Count"),new IntTag(Integer.parseInt(nativeRow[17])));
        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(live.uuid(),id);eq(live.ground(),false);
        eq(items.bodyRandomState(id).orElseThrow().seed(),Long.parseLong(nativeRow[19]));
        check(StockSavedOrbConstructor.canonicalLava(saved.getFirst()),"native cold surviving image");check(!StockSavedOrbConstructor.canonical(saved.getFirst()),"ordinary dry constructor gate not broadened");
    }
    static void run(long key,int health,boolean silent,boolean cold,boolean nog,List<String[]> rows,String control)throws Exception{
        var dir=Files.createTempDirectory("stock-orb-lava");var time=new AtomicLong();var id=new UUID(1785,key);
        try{
            var terrain=new Columns(dir.resolve("region"),control);var disk=new ItemEntityAnvil(dir.resolve("entity"));
            var original=row(key,health,silent,nog,POS);
            var initial="peer".equals(control)?List.of(original,row(111,5,false,false,new Vec3(8.7,64.2,8.5))):List.of(original);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            for(int pass=0;pass<(cold?2:1);pass++){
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
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    if(pass==0&&"changed".equals(control))level.editable(COL).orElseThrow().world().setBlock(8,64,8,0);
                    if("player".equals(control))items.orbViewer(new ExperienceOrb.Player(99,55,POS,1.62F,false,false));
                    int first=pass==0?1:2,last=control!=null?1:cold&&pass==0?1:rows.size();
                    var before=items.bodyRandomState(id);
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        if(control==null){try{compare(rows.get(tick-1),disk,items,sounds,id);}catch(AssertionError e){throw new AssertionError(String.join(" ",rows.get(tick-1)),e);}}
                        else{
                            eq(sounds,List.of());var actual=disk.read(COL).entities();
                            if("flowing".equals(control)){
                                eq(actual.getFirst().children().get("Health"),new ShortTag((short)health));eq(actual.getFirst().children().get("Fire"),new ShortTag((short)-1));
                            }else{eq(actual,initial);eq(items.bodyRandomState(id),before);}
                        }
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockOrbLavaOwnerTest.class.getResourceAsStream("stock-orb-lava-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),72);int routes=0;
        for(long key:List.of(1L,33L,99L))for(int health:List.of(1,3,5))for(boolean silent:List.of(false,true))for(boolean cold:List.of(false,true))for(boolean nog:List.of(false,true)){
            if(cold&&health!=5)continue;
            var wanted=rows.stream().filter(r->Long.parseLong(r[0])==key&&Integer.parseInt(r[1])==health&&Boolean.parseBoolean(r[2])==silent&&Boolean.parseBoolean(r[3])==cold&&Boolean.parseBoolean(r[4])==nog).toList();
            eq(wanted.size(),health==5?2:1);run(key,health,silent,cold,nog,wanted,null);routes++;
        }
        for(String control:List.of("flowing","peer","player","changed"))run(1,5,false,false,false,List.of(),control);
        System.out.println(routes+" actual source-lava orb routes, 72 native bob/drag/fall/hurt/fire/age/sound/removal rows, 12 cold Health1 Fire300 roots, all Value7 Count2 conservation, silent/gravity and four refusal controls");
    }
    static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final String control;Columns(Path dir,String control)throws IOException{this.dir=Files.createDirectories(dir);this.control=control;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var lava=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){floor.set(x,15,z,STONE);for(int y=0;y<=2;y++)lava.set(x,y,z,LAVA);}
                if(p.equals(COL)&&"flowing".equals(control))lava.set(8,0,8,R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lava"),"properties",new CompoundTag(Map.of("level",new StringTag("1")))))));
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),floor)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),lava));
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
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
