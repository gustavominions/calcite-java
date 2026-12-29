package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** CAL-1521: actual Entities.fireball_tick's height discard before movement,
 * along with the held owner's known above-build air, native raw motion and
 * cold MCA outcomes in the two stock dimension-height families. */
public final class StockSmallFireballHeightOwnerTest {
    private static final ChunkPos IDLE=new ChunkPos(1,0);
    private static final UUID OWNER=new UUID(1,1521);
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds;
        Store(Path dir,SavedChunkFeed.Dimension bounds)throws IOException{this.dir=Files.createDirectories(dir);this.bounds=bounds;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var r=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(r,p);}
            catch(NoSuchFileException absent){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var r=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,bounds.minY()/16);var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical before image");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("no generation");}
    }
    private static CompoundTag row(int top,int id){
        double threshold=top+31.,y=switch(id){
            case 1->Math.nextDown(threshold);case 2->threshold;case 3->threshold+1.5;
            case 4,5->threshold-.05;case 6->threshold+.25;case 7->top+.9;case 8->threshold+.1;
            default->throw new AssertionError(id);
        };
        double vy=switch(id){case 2->-.5;case 4,7->.2;case 5->-.2;default->0.;};
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:small_fireball"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1521,id)));
        f.put("Pos",vec(new Vec3(id==8?18.5:1.5+1.5*(id-1),y,8.5)));f.put("Motion",vec(new Vec3(0,vy,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("HasBeenShot",new ByteTag((byte)(id==6?0:1)));f.put("LeftOwner",new ByteTag((byte)1));
        if(id==6)f.put("Owner",LiveItemEntities.uuidTag(OWNER));
        f.put("Fire",new ShortTag((short)20));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(0));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("acceleration_power",new DoubleTag(.1));
        return new CompoundTag(f);
    }
    private record Case(int top,boolean cold,int turn){}
    private static Map<Integer,CompoundTag> rows(ItemEntityAnvil disk)throws IOException{
        var out=new LinkedHashMap<Integer,CompoundTag>();
        for(var col:List.of(COL,IDLE))for(var r:disk.read(col).entities()){
            int id=Math.toIntExact(LiveItemEntities.uuid(r.children().get("UUID")).getLeastSignificantBits());eq(out.put(id,r),null);
        }
        return out;
    }
    private static void verify(Map<Integer,CompoundTag> actual,Map<Integer,String[]> ref,Case scene){
        if(!actual.keySet().equals(ref.keySet()))throw new AssertionError(scene+" survivors "+actual.keySet()+" != "+ref.keySet());
        for(var entry:actual.entrySet()){
            var a=ref.get(entry.getKey());var f=entry.getValue().children();
            for(int i=0;i<6;i++){
                var values=((ListTag)f.get(i<3?"Pos":"Motion")).elements();
                double x=((DoubleTag)values.get(i%3)).value();
                if(bits(x)!=Long.parseUnsignedLong(a[5+i]))throw new AssertionError(scene+" body="+entry.getKey()+" axis="+i+" actual="+x);
            }
            var rotation=((ListTag)f.get("Rotation")).elements();
            for(int i=0;i<2;i++)eq(Float.floatToRawIntBits(((FloatTag)rotation.get(i)).value()),Integer.parseUnsignedInt(a[11+i]));
        }
    }
    private static void run(int top,boolean cold,Map<Case,Map<Integer,String[]>> expected,Map<Case,List<Integer>> gone)throws Exception{
        var bounds=top==319?new SavedChunkFeed.Dimension(-64,24,true):new SavedChunkFeed.Dimension(0,16,false);
        var dir=Files.createTempDirectory("stock-small-fireball-height");var time=new AtomicLong();
        try{
            var terrain=new Store(dir.resolve("region"),bounds);
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var original=new ArrayList<CompoundTag>();
            for(int id=1;id<=7;id++)original.add(row(top,id));
            disk.initializeIfAbsent(COL,original,0,()->{});disk.initializeIfAbsent(IDLE,List.of(row(top,8)),0,()->{});
            for(int pass=0;pass<(cold?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)throw new AssertionError("unexpected block impact");});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,bounds.minY(),bounds.maxY(),play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    physics.nativeGroundPosts(e->{throw new AssertionError("no physical impact at height: "+e);});
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);items.bindResidentIdleAmbient(sounds::add);
                    items.activate(COL);items.activate(IDLE);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    // The high air receipt is neither a loading path nor an
                    // unfamiliar column's positive collision projection.
                    var demand=Set.copyOf(level.fullDemand());
                    var far=new Vec3(1000.5,top+10.,1000.5);
                    check(!physics.traceSmallFireball(far,new Vec3(far.x()+.2,far.y(),far.z())).missed(),"unheld high block remains unknown solid");
                    eq(Set.copyOf(level.fullDemand()),demand);
                    int first=pass==0?1:2,last=cold&&pass==0?1:4;
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);
                        var before=rows(disk).keySet();items.tick(tick>=3?List.of(COL,IDLE):List.of(COL),tick,2);items.flush(tick,()->{});
                        var scene=new Case(top,cold,tick);var actual=rows(disk);verify(actual,expected.get(scene),scene);
                        var removed=new HashSet<>(before);removed.removeAll(actual.keySet());eq(removed,Set.copyOf(gone.get(scene)));
                        eq(items.blazeFireballViews().size(),actual.size());eq(items.blazeFireballShots(),List.of());eq(sounds,List.of());
                        check(!items.projectileGoneContact(new UUID(1521,6),OWNER,null,tick,false),"silent discard cannot grant a physical hit receipt");
                        var source=items.responsibleSmallFireballSources(tick,Set.of(OWNER));
                        if(pass==0){eq(source.stream().map(s->s.uuid()).toList(),List.of(new UUID(1521,6)));}
                        else eq(source,List.of());
                    }
                    if(pass==0){
                        eq(items.responsibleSmallFireballSources(100,Set.of(OWNER)).size(),1);
                        eq(items.responsibleSmallFireballSources(101,Set.of(OWNER)),List.of());
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String...args)throws Exception{
        var expected=new HashMap<Case,Map<Integer,String[]>>();var gone=new HashMap<Case,List<Integer>>();
        try(var in=Objects.requireNonNull(StockSmallFireballHeightOwnerTest.class.getResourceAsStream("stock-small-fireball-height-source.tsv"))){
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var a=line.split(" ");var scene=new Case(Integer.parseInt(a[1]),Boolean.parseBoolean(a[2]),Integer.parseInt(a[3]));
                if(a[0].equals("g")){eq(a[4],"0");eq(a[5],"0");gone.put(scene,Arrays.stream(a).skip(6).map(Integer::parseInt).toList());}
                else expected.computeIfAbsent(scene,k->new LinkedHashMap<>()).put(Integer.parseInt(a[4]),a);
            }
        }
        eq(expected.values().stream().mapToInt(Map::size).sum(),60);eq(gone.values().stream().mapToInt(List::size).sum(),20);
        for(int top:List.of(319,255))for(boolean cold:List.of(false,true))run(top,cold,expected,gone);
        System.out.println("60 exact native physical small-fireball survivor frames, twenty height retirements, two cold MCA reopens, Overworld and 256-block dimension bounds, no hit/burst/sound/new ticket");
    }
}
