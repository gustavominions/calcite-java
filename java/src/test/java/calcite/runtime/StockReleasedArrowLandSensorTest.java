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

/** Native physical released arrow LAND + actual held sensor and quiet headless shrieker. */
public final class StockReleasedArrowLandSensorTest {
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
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    static CompoundTag arrow(boolean owned){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,owned?OWNER:null,POS,50,7).children());
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(135F),new FloatTag(25F))));return new CompoundTag(f);
    }
    static int sensor(String phase,int power){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
        "properties",new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));}
    static int shrieker(){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),
        "properties",new CompoundTag(Map.of("shrieking",new StringTag("false"),"can_summon",new StringTag("false"),"waterlogged",new StringTag("false"))))));}
    static CompoundTag row(BlockPos pos,boolean sensor,CompoundTag listener,int number){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(sensor?"sculk_sensor":"sculk_shrieker")),
        "x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"listener",listener,sensor?"last_vibration_frequency":"warning_level",new IntTag(number)));}
    static CompoundTag event(String[] nativeEvent){
        var f=new LinkedHashMap<String,Tag>();f.put("game_event",new StringTag(nativeEvent[4]));
        f.put("pos",vec(new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(nativeEvent[5])),Double.longBitsToDouble(Long.parseUnsignedLong(nativeEvent[6])),Double.longBitsToDouble(Long.parseUnsignedLong(nativeEvent[7])))));
        f.put("source",LiveItemEntities.uuidTag(new UUID(Long.parseLong(nativeEvent[8]),Long.parseLong(nativeEvent[9]))));
        if(Boolean.parseBoolean(nativeEvent[1]))f.put("projectile_owner",LiveItemEntities.uuidTag(new UUID(Long.parseLong(nativeEvent[10]),Long.parseLong(nativeEvent[11]))));
        f.put("distance",new FloatTag(3));return new CompoundTag(f);
    }
    static CompoundTag selected(CompoundTag event,long tick){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",event,"tick",new LongTag(tick))),"event_delay",new IntTag(0)));}
    static CompoundTag carried(CompoundTag event,int ticks){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event",event,"event_delay",new IntTag(ticks)));}
    static void run(String[] nativeEvent,List<String[]> trajectory,boolean pair,boolean fail)throws Exception{
        int floor=Integer.parseInt(nativeEvent[0]),land=Integer.parseInt(nativeEvent[3]),power=Integer.parseInt(nativeEvent[12]);
        boolean owned=Boolean.parseBoolean(nativeEvent[1]),cold=Boolean.parseBoolean(nativeEvent[2]);
        var source=event(nativeEvent);var sensorAt=new BlockPos(11,floor,8);var shriekerAt=new BlockPos(13,floor,8);
        var inactive=row(sensorAt,true,EMPTY,5);var chosen=row(sensorAt,true,selected(source,land),5);var quiet=row(shriekerAt,false,EMPTY,3);
        var dir=Files.createTempDirectory("stock-arrow-release-land");var time=new AtomicLong();
        try{
            var terrain=new Columns(dir.resolve("region"),floor,pair,chosen);var disk=new ItemEntityAnvil(dir.resolve("entity"));
            var original=arrow(owned);disk.initializeIfAbsent(COL,List.of(original),0,()->{});
            var sounds=new ArrayList<Float>();var clicks=new ArrayList<String>();var impacts=new AtomicInteger();var particles=new ArrayList<Integer>();
            int passes=cold?3:2;
            for(int pass=0;pass<passes;pass++){
                boolean receptors=pass==passes-1;
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("no headless player responsibility");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved direct sound");}
                        public void stockSound(BlockPos p,String sound,float volume,float pitch){eq(p,sensorAt);clicks.add(sound.endsWith("_stop")?"stop":"click");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);vref[0]=vibrations;
                    vibrations.feedback((from,to,ticks)->{eq(to,sensorAt);particles.add(ticks);return true;});
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,play,false,true);
                    physics.ordinaryArrowLand(vibrations::prepareArrowLand,vibrations::commitArrowLand);physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.ordinaryArrowSound((at,pitch)->{eq(at,new Vec3(8.5,floor+1+(double).05F,8.5));sounds.add(pitch);});
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    // Production can admit a cold airborne root before the next
                    // complete roster observation. No native tick/receipt until it arrives.
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    eq(items.embeddedArrowViews().size(),1);
                    items.projectileImpact(hit->{eq(hit.projectileUuid(),ARROW);eq(hit.block(),new BlockPos(8,floor,8));impacts.incrementAndGet();return true;});
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    if(pass==0){
                        check(physics.embeddedArrowContact(POS),"actual original stone");
                        check(play.replace(SUPPORT,0,3).isPresent(),"physical remove support");play.flush();
                        check(!physics.embeddedArrowContact(POS),"removed");
                        var before=items.bodyRandomState(ARROW);
                        items.tick(List.of(COL),0,2);items.flush(0,()->{});eq(items.bodyRandomState(ARROW),before);
                        eq(disk.read(COL).entities(),List.of(original));
                    }
                    // Deliberately never enable arrowFlightPlayers. Only the
                    // complete production release roster is supplied here.
                    items.arrowReleasePlayers(Set.of());vibrations.productionArrowSources(items,Set.of());
                    if(!receptors){
                        int first=pass==0?1:4,last=cold&&pass==0?3:land;
                        for(int tick=first;tick<=last;tick++){
                            time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);
                            if(tick==land){
                                check(items.pendingArrowLand(),"actual landing waiting on durable source");eq(sounds,List.of());
                                eq(play.blockEntity(sensorAt),Optional.of(inactive));
                                if(fail){
                                    terrain.refuse.set(true);
                                    try{items.flush(tick,()->{});throw new AssertionError("expected physical selector refusal");}
                                    catch(IOException e){check(e.getMessage().contains("arrow selector physical refusal"),"actual write refusal");}
                                    check(items.pendingArrowLand(),"retained continuation");eq(sounds,List.of());
                                    eq(disk.read(COL).entities().getFirst().children().get("inGround"),new ByteTag((byte)1));
                                    var afterHit=items.bodyRandomState(ARROW);terrain.refuse.set(false);items.flush(tick,()->{});eq(items.bodyRandomState(ARROW),afterHit);
                                }else items.flush(tick,()->{});
                                eq(items.pendingArrowLand(),false);eq(sounds.size(),1);
                                eq(Float.floatToRawIntBits(sounds.getFirst()),Integer.parseUnsignedInt(nativeEvent[13]));
                                eq(play.blockEntity(sensorAt),Optional.of(chosen));
                                eq(terrain.read(COL).orElseThrow().tag().children().get("block_entities"),new ListTag(10,pair?List.of(chosen,quiet):List.of(chosen)));
                                items.flush(tick,()->{});eq(sounds.size(),1);
                            }else items.flush(tick,()->{});
                            var physical=disk.read(COL).entities().getFirst();
                            StockArrowSupportFallTest.compare(trajectory.get(tick-1),physical,items,sounds,tick);
                            eq(physical.children().get("Owner"),owned?LiveItemEntities.uuidTag(OWNER):null);
                        }
                    }else{
                        eq(play.blockEntity(sensorAt),Optional.of(chosen));eq(items.embeddedArrowViews().getFirst().position(),new Vec3(8.5,floor+1+(double).05F,8.5));
                        eq(items.responsibleArrowSources(land,Set.of(OWNER)).size(),owned?1:0);
                        eq(items.embeddedArrowSourceContact(ARROW,new Vec3(8.5,floor+.5,8.5),land),true);
                        for(int tick=land+1;tick<=land+3;tick++){
                            time.set(tick);sim.tickAt(true,tick,0);items.tick(List.of(COL),tick,2);
                            if(tick<land+3)eq(play.blockEntity(sensorAt),Optional.of(row(sensorAt,true,carried(source,land+3-tick),5)));
                            if(pair)eq(play.blockEntity(shriekerAt),Optional.of(quiet));
                        }
                        eq(play.state(sensorAt).orElseThrow(),sensor("active",power));eq(play.blockEntity(sensorAt),Optional.of(row(sensorAt,true,EMPTY,2)));
                        eq(particles,List.of(3,3));eq(clicks,List.of("click"));
                        time.set(land+33);sim.tickAt(true,time.get(),0);eq(play.state(sensorAt).orElseThrow(),sensor("cooldown",0));
                        time.set(land+43);sim.tickAt(true,time.get(),0);eq(play.state(sensorAt).orElseThrow(),sensor("inactive",0));eq(clicks,List.of("click","stop"));
                        if(pair)eq(play.blockEntity(shriekerAt),Optional.of(quiet));
                        items.flush(Math.toIntExact(time.get()),()->{});
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            eq(impacts.get(),1);eq(sounds.size(),1);
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> events,trajectory;
        try(var in=Objects.requireNonNull(StockReleasedArrowLandSensorTest.class.getResourceAsStream("stock-released-arrow-land-source.tsv"))){
            events=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        try(var in=Objects.requireNonNull(StockReleasedArrowLandSensorTest.class.getResourceAsStream("stock-arrow-support-fall-source.tsv"))){
            trajectory=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(events.size(),12);int count=0;
        for(var event:events)for(boolean pair:List.of(false,true)){
            var wanted=trajectory.stream().filter(r->r[0].equals(event[0])&&r[1].equals("135")&&r[2].equals(event[2])).toList();eq(wanted.size(),21);
            run(event,wanted,pair,event[0].equals("6")&&event[1].equals("true")&&event[2].equals("true")&&pair);count++;
        }
        System.out.println(count+" actual released-arrow land routes, native projectile UUID/offline owner/block/pitch, 12 cold airborne + 24 cold physical source listener reopens, exact sensor 3/30/10 and quiet headless shrieker, durable refused selector retry once; production release roster only");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int floor;final boolean pair;final CompoundTag chosen;final AtomicBoolean refuse=new AtomicBoolean();
        Columns(Path dir,int floor,boolean pair,CompoundTag chosen)throws IOException{this.dir=Files.createDirectories(dir);this.floor=floor;this.pair=pair;this.chosen=chosen;}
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
                    if(p.equals(COL)&&y==0){palette.set(8,10,8,STONE);palette.set(8,floor,8,STONE);palette.set(11,floor,8,sensor("inactive",0));if(pair)palette.set(13,floor,8,shrieker());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){var rows=new ArrayList<Tag>();rows.add(row(new BlockPos(11,floor,8),true,EMPTY,5));if(pair)rows.add(row(new BlockPos(13,floor,8),false,EMPTY,3));tags.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical before image");
            if(refuse.get()&&after.tag().children().get("block_entities") instanceof ListTag rows&&rows.elements().contains(chosen))throw new IOException("arrow selector physical refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
