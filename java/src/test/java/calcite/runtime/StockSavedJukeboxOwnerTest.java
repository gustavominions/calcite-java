package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Verified metadata, actual saved block entity ticks and visual/stop control, no audio playback. */
public final class StockSavedJukeboxOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld";
    private static final BlockPos BOX=new BlockPos(7,6,7),COMP=new BlockPos(6,6,7),LAMP=new BlockPos(8,6,7),ABOVE=BOX.offset(0,1,0);
    private static final String NOTE0="31440000401e000000000000401cccccd0000000401e0000000000000000000000000000000000003f8000003f8000003f8000000000";
    private static final String NOTE3="31440000401e000000000000401cccccd0000000401e0000000000003e00000000000000000000003f8000003f8000003f8000000000";
    private static final String STOP="30000003f3000001c0000070060000000000";
    private static final String POSITIVE="minecraft:jukebox_playable",NEGATIVE="!minecraft:jukebox_playable";
    private static final CompoundTag CAT=record("music_disc_cat",Map.of());
    private static final CompoundTag PATCHED=record("stone",Map.of(POSITIVE,new StringTag("cat"),NEGATIVE,new CompoundTag(Map.of())));
    private static final CompoundTag REMOVED=record("music_disc_cat",Map.of(NEGATIVE,new CompoundTag(Map.of())));
    private static final CompoundTag BAD_NAME=record("music_disc_cat",Map.of(POSITIVE,new StringTag("BAD NAME")));
    private static final CompoundTag INLINE=record("music_disc_cat",Map.of(POSITIVE,new CompoundTag(Map.of("length_in_seconds",new FloatTag(1),"comparator_output",new IntTag(1)))));
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static int state(String name,String... p){
        var props=new LinkedHashMap<String,Tag>();for(int i=0;i<p.length;i+=2)props.put(p[i],new StringTag(p[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static int box(){return state("jukebox","has_record","true");}
    private static int comparator(boolean on){return state("comparator","facing","east","mode","compare","powered",""+on);}
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static CompoundTag record(String item,Map<String,Tag> patch){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+item));f.put("count",new IntTag(1));
        if(!patch.isEmpty())f.put("components",new CompoundTag(patch));return new CompoundTag(f);
    }
    private static CompoundTag positioned(BlockPos p,String id,Map<String,Tag> fields){
        var f=new LinkedHashMap<>(fields);f.put("id",new StringTag("minecraft:"+id));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);
    }
    private static CompoundTag jukebox(CompoundTag record,Long elapsed,boolean playlist){
        var fields=new LinkedHashMap<String,Tag>();fields.put("RecordItem",record);if(elapsed!=null)fields.put("ticks_since_song_started",new LongTag(elapsed));
        if(playlist)fields.put("playlist_position",new IntTag(2));return positioned(BOX,"jukebox",fields);
    }
    private static CompoundTag comp(int signal){return positioned(COMP,"comparator",Map.of("OutputSignal",new IntTag(signal)));}
    private static CompoundTag chest(){return positioned(ABOVE,"chest",Map.of("Items",new ListTag(0,List.of())));}
    private static ListTag rows(CompoundTag box,int output,boolean playlist){
        var all=new ArrayList<Tag>(List.of(box,comp(output)));if(playlist)all.add(chest());return new ListTag(10,all);
    }

    private static void signal(LiveBlockUpdates blocks,LivePlayWorld world,int expected,int output){
        check(blocks.source(box()),"stock jukebox source");
        for(var d:Direction.values()){
            check(blocks.weak(world.state(BOX).orElseThrow(),BOX,d,true)==expected,"native weak jukebox "+d);
            check(blocks.strong(world.state(BOX).orElseThrow(),BOX,d,true)==0,"native strong jukebox "+d);
        }
        check(world.blockEntity(COMP).orElseThrow().equals(comp(output))&&world.state(COMP).orElseThrow()==comparator(output>0),"actual comparator output "+world.blockEntity(COMP));
    }
    private static void held(LivePlayWorld world,CompoundTag record,Long elapsed,boolean playlist){
        check(world.state(BOX).orElseThrow()==box()&&world.blockEntity(BOX).orElseThrow().equals(jukebox(record,elapsed,playlist)),"exact held jukebox row "+world.blockEntity(BOX));
    }
    private static void turn(TicketedStockSimulation sim,AtomicLong age)throws IOException{age.incrementAndGet();sim.tickAt(true,age.get(),0);}
    private static void packets(LiveBlockPublications pubs,String... expected)throws IOException{
        var actual=pubs.drain().stream().map(p->HexFormat.of().formatHex(p.body())).toList();
        check(actual.equals(List.of(expected)),"non-audio native packet order "+actual);
    }

    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)throw new IllegalStateException("verified local CALCITE_TEST_JIGSAW_BUNDLE required");
        var environment=EnvironmentOracle.open(Path.of(bundle));
        if(args.length==1&&args[0].equals("--reference")){reference(environment);return;}
        var cat=environment.stockJukeboxSong(CAT).orElseThrow();
        check(cat.ticks()==3700&&cat.comparatorOutput()==2&&cat.endTick()==3720,"pinned known metadata");
        check(environment.stockJukeboxSong(PATCHED).orElseThrow().equals(cat)&&environment.stockJukeboxSong(REMOVED).isEmpty()&&environment.stockJukeboxSong(INLINE).isEmpty()&&environment.stockJukeboxSong(BAD_NAME).isEmpty(),"named override/removal/inline refusal");
        run(environment,"clock",CAT,0L,false);
        run(environment,"ending",CAT,3719L,false);
        run(environment,"coldLimit",CAT,3720L,false);
        run(environment,"coldPast",CAT,3721L,false);
        run(environment,"stoppedPatch",PATCHED,null,false);
        run(environment,"removed",REMOVED,0L,false);
        run(environment,"inline",INLINE,0L,false);
        run(environment,"badName",BAD_NAME,0L,false);
        run(environment,"playlist",CAT,0L,true);
        System.out.println("saved jukebox: 9 actual held/Anvil fixtures, stock comparator and weak/strong, exact two visual packets and one stop control, one refused clock save, cold limit silent, no song start/audio or playlist admission");
    }

    private static void run(EnvironmentOracle environment,String mode,CompoundTag record,Long start,boolean playlist)throws Exception{
        boolean clock=mode.equals("clock"),ending=mode.equals("ending"),cold=mode.startsWith("cold");
        boolean supported=!mode.equals("removed")&&!mode.equals("inline")&&!mode.equals("badName")&&!playlist;
        boolean playing=clock||ending;
        int target=supported?2:0;
        var age=new AtomicLong(0);var draws=new AtomicInteger();var dir=Files.createTempDirectory("saved-jukebox");
        var disk=new Columns(dir,jukebox(record,start,playlist),playlist,playing,clock);
        var pubs=new LiveBlockPublications();
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("no level long/audio draw");}
            public int nextInt(int bound){check(clock&&bound==4,"native visual color draw");return switch(draws.getAndIncrement()){case 0->0;case 1->3;default->throw new AssertionError("extra visual draw");};}
        };
        try{
            for(int pass=0;pass<(clock?3:ending?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var jref=new LiveSavedJukeboxes[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,null,jref[0]);}
                        public void beforeUnpack(BlockPos.ChunkPos p){jref[0].admit(p);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){jref[0].unload(p);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});
                    wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("no audio");}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){throw new AssertionError("no audio");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var jukeboxes=new LiveSavedJukeboxes(level,world,blocks,environment,pubs,DIM,random);jref[0]=jukeboxes;blocks.jukeboxes(jukeboxes);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        held(world,record,start,playlist);signal(blocks,world,playing?15:0,0);
                        if(clock){
                            try{turn(sim,age);throw new AssertionError("expected refused clock write");}
                            catch(IOException failure){check(failure.getMessage().contains("expected jukebox clock refusal"),"actual metadata refusal");}
                            held(world,record,0L,false);check(draws.get()==0,"no visual draw before durable update");packets(pubs);
                            // Failed owner turn is fenced; close then open the exact
                            // unadvanced physical clock on the next holder.
                        }else if(ending){
                            turn(sim,age);held(world,record,3720L,false);signal(blocks,world,15,2);packets(pubs);
                            turn(sim,age);held(world,record,null,false);signal(blocks,world,0,2);packets(pubs,STOP);
                            check(world.state(LAMP).orElseThrow()==lamp(true)&&world.hasBlockTick(state("redstone_lamp"),LAMP),"real neighbor lamp release queued");
                            age.addAndGet(4);sim.tickAt(true,age.get(),0);check(world.state(LAMP).orElseThrow()==lamp(false),"real lamp loses playback signal");
                            packets(pubs);
                        }else{
                            turn(sim,age);held(world,record,cold?null:start,playlist);signal(blocks,world,0,target);packets(pubs);
                        }
                    }else if(clock&&pass==1){
                        held(world,record,0L,false);signal(blocks,world,15,2);
                        turn(sim,age);held(world,record,1L,false);signal(blocks,world,15,2);packets(pubs,NOTE0);
                        for(int i=0;i<19;i++)turn(sim,age);
                        held(world,record,20L,false);packets(pubs);
                        turn(sim,age);held(world,record,21L,false);packets(pubs,NOTE3);check(draws.get()==2,"native two note colors only");
                    }else{
                        held(world,record,clock?21L:null,false);signal(blocks,world,clock?15:0,2);
                        turn(sim,age);held(world,record,clock?22L:null,false);packets(pubs);
                        check(draws.get()==(clock?2:0),"no restart playback after cold reopen");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                Long elapsed=clock?Long.valueOf(pass==0?0:pass==1?21:22):ending||cold?null:start;
                check(doc.tag().children().get("block_entities").equals(rows(jukebox(record,elapsed,playlist),target,playlist)),"exact physical record and clock + comparator row");
                check(TICKS.read(CENTER,doc.tag()).blocks().isEmpty(),"no stale saved comparator/lamp work");
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static void reference(EnvironmentOracle environment){
        var names=new ArrayList<>(environment.entryNames("minecraft:jukebox_song"));Collections.sort(names);
        for(String name:names){
            var song=environment.stockJukeboxSong(record("stone",Map.of(POSITIVE,new StringTag(name)))).orElseThrow();
            System.out.println("M|"+name+"|"+song.ticks()+"|"+song.comparatorOutput());
            for(long elapsed:new long[]{0,19,20,song.endTick()-1,song.endTick(),song.endTick()+1})
                System.out.println("T|"+name+"|"+elapsed+"|"+(song.playing(elapsed)?1:0)+"|"+(song.finished(elapsed)?1:0)+"|"+LiveSavedJukeboxes.action(song,elapsed));
        }
    }

    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final CompoundTag saved;private final boolean playlist,initialLamp;
        private boolean refuse;
        Columns(Path dir,CompoundTag saved,boolean playlist,boolean initialLamp,boolean refuse){this.dir=dir;this.saved=saved;this.playlist=playlist;this.initialLamp=initialLamp;this.refuse=refuse;}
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
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){
                        palette.set(BOX.x(),BOX.y(),BOX.z(),box());
                        palette.set(COMP.x(),COMP.y(),COMP.z(),comparator(false));
                        palette.set(COMP.x(),COMP.y()-1,COMP.z(),state("stone"));
                        palette.set(LAMP.x(),LAMP.y(),LAMP.z(),lamp(initialLamp));
                        if(playlist)palette.set(ABOVE.x(),ABOVE.y(),ABOVE.z(),state("chest","type","single"));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",rows(saved,0,playlist));
                    f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(state("comparator"),COMP,1,0)),List.of())).children());
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS before save");
            if(p.equals(CENTER)&&refuse&&after.tag().children().get("block_entities") instanceof ListTag list&&
                    list.elements().stream().anyMatch(t->t instanceof CompoundTag row&&new LongTag(1).equals(row.children().get("ticks_since_song_started")))){
                refuse=false;throw new IOException("expected jukebox clock refusal");
            }
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
