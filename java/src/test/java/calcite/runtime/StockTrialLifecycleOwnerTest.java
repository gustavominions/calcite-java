package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native held named trial-spawner non-spawning lifecycle and physical cold reopen. */
public final class StockTrialLifecycleOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld",ROOT="minecraft:trial_chamber/melee/zombie/";
    private static final String WAIT="waiting_for_players",ACTIVE="active",REWARD="waiting_for_reward_ejection",
            EJECT="ejecting_reward",COOL="cooldown",INACTIVE="inactive";
    private static final CompoundTag SPAWN=new CompoundTag(Map.of("entity",new CompoundTag(Map.of("id",new StringTag("minecraft:zombie")))));
    private static final Map<String,String[]> EXPECTED=new HashMap<>();
    private static int nativeRows,nativeTimers;
    private static final String[] DATA={"registered_players","current_mobs","cooldown_ends_at","next_mob_spawns_at",
            "total_mobs_spawned","spawn_data","ejecting_loot_table"};
    private record Holder(int id,boolean omen,String phase,CompoundTag row){
        BlockPos pos(){return position(id);}
        int state(){return StockTrialLifecycleOwnerTest.state(phase,omen);}
    }
    private static BlockPos position(int n){return new BlockPos(3+(n%3)*4,5+(n/9)*6,3+(n%9/3)*4);}
    private static int state(String phase,boolean omen){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:trial_spawner"),"properties",
                new CompoundTag(Map.of("trial_spawner_state",new StringTag(phase),"ominous",new StringTag(""+omen))))));
    }
    private static ListTag players(int n){
        var out=new ArrayList<Tag>();for(int i=1;i<=n;i++)out.add(new IntArrayTag(new int[]{0,0,0,i}));
        return new ListTag(11,out);
    }
    private static CompoundTag row(int id,Map<String,Tag> data){
        var p=position(id);var f=new HashMap<String,Tag>();
        for(String key:DATA)if(data.containsKey(key))f.put(key,data.get(key));
        f.put("id",new StringTag("minecraft:trial_spawner"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));f.put("normal_config",new StringTag(ROOT+"normal"));
        f.put("ominous_config",new StringTag(ROOT+"ominous"));
        data.forEach((key,val)->{if(!List.of(DATA).contains(key))f.put(key,val);});
        return new CompoundTag(f);
    }
    private static CompoundTag expected(CompoundTag initial,Map<String,Tag> data){
        var f=new HashMap<String,Tag>();
        for(String key:DATA)if(data.containsKey(key))f.put(key,data.get(key));
        initial.children().forEach((key,value)->{if(!List.of(DATA).contains(key))f.put(key,value);});
        return new CompoundTag(f);
    }
    private static CompoundTag changed(CompoundTag initial,String... remove){
        var data=new LinkedHashMap<>(initial.children());for(String key:remove)data.remove(key);
        return expected(initial,data);
    }
    private static Map<String,Tag> stats(){return Map.of("registered_players",players(1),"total_mobs_spawned",new IntTag(8),
            "cooldown_ends_at",new LongTag(98),"next_mob_spawns_at",new LongTag(91),"spawn_data",SPAWN);}
    private static Map<String,Tag> reward(boolean omen){
        return Map.of("spawn_data",SPAWN,"cooldown_ends_at",new LongTag(37000),
                "ejecting_loot_table",new StringTag(omen?"minecraft:spawners/ominous/trial_chamber/key":"minecraft:spawners/trial_chamber/key"));
    }
    private static List<Holder> disabled(){
        var rows=new ArrayList<Holder>();
        for(boolean omen:new boolean[]{false,true}){
            int n=rows.size();rows.add(new Holder(n,omen,ACTIVE,row(n,stats())));
            n=rows.size();rows.add(new Holder(n,omen,WAIT,row(n,stats())));
            n=rows.size();rows.add(new Holder(n,omen,REWARD,row(n,reward(omen))));
        }
        int n=rows.size();var unknown=new HashMap<>(stats());unknown.put("normal_config",new StringTag("minecraft:foreign"));
        rows.add(new Holder(n,false,ACTIVE,row(n,unknown)));
        n=rows.size();var tracked=new HashMap<>(stats());tracked.put("current_mobs",players(1));rows.add(new Holder(n,false,ACTIVE,row(n,tracked)));
        n=rows.size();rows.add(new Holder(n,false,INACTIVE,row(n,Map.of())));
        n=rows.size();var arbitrary=new HashMap<>(stats());arbitrary.put("spawn_data",new CompoundTag(Map.of("entity",new CompoundTag(Map.of("id",new StringTag("minecraft:warden"))))));
        rows.add(new Holder(n,false,ACTIVE,row(n,arbitrary)));
        return List.copyOf(rows);
    }
    private static List<Holder> enabled(){
        var out=new ArrayList<Holder>();
        for(int n=0;n<6;n++){
            var data=new HashMap<>(stats());data.put("registered_players",players(n%3+1));data.put("total_mobs_spawned",new IntTag(n<3?100:1));
            if(n>=3)data.put("next_mob_spawns_at",new LongTag(1001));
            out.add(new Holder(n,false,ACTIVE,row(n,data)));
        }
        int n=out.size();var data=new HashMap<>(reward(false));data.put("registered_players",players(1));out.add(new Holder(n,false,EJECT,row(n,data)));
        return List.copyOf(out);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void exact(CompoundTag a,CompoundTag b)throws IOException{
        check(Arrays.equals(NbtCodec.writeNetwork(a),NbtCodec.writeNetwork(b)),"raw trial body "+a+" != "+b);
    }
    private static void at(LivePlayWorld w,Holder h,String phase,boolean omen,CompoundTag body)throws IOException{
        eq(w.state(h.pos()).orElseThrow(()->new AssertionError("missing held "+h.id()+" "+h.pos())),state(phase,omen));exact(w.blockEntity(h.pos()).orElseThrow(),body);
    }
    private static void cold(Columns d,Holder h,String phase,boolean omen,CompoundTag body)throws IOException{
        var doc=d.read(COL).orElseThrow();eq(SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(h.pos().x(),h.pos().y(),h.pos().z()),state(phase,omen));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();exact((CompoundTag)rows.get(h.id()),body);
    }
    private static void nativeRow(String cut,Holder h,String phase,boolean omen,CompoundTag actual)throws Exception{
        var row=EXPECTED.get(cut+"/"+h.id());if(row==null)throw new AssertionError("missing native cut "+cut+"/"+h.id());
        eq(row[2],phase);eq(row[3],""+omen);
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(actual))),row[4]);
        nativeRows++;
    }
    private static void loadNative(String[] args)throws Exception{
        try(var reader=args.length==0?new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockTrialLifecycleOwnerTest.class.getResourceAsStream("stock-trial-packed-lifecycle-native.tsv")))):
                Files.newBufferedReader(Path.of(args[0]))){
            for(String line;(line=reader.readLine())!=null;){
                var row=line.split("\t",-1);
                if(row[0].equals("timer")){
                    long base=Long.parseLong(row[1]),delta=Long.parseLong(row[2]);
                    eq(LiveStockTrialSpawners.readyToOpen(base+delta,base+36000),Boolean.parseBoolean(row[3]));
                    eq(LiveStockTrialSpawners.readyToEject(base+delta,base+36000),Boolean.parseBoolean(row[4]));nativeTimers++;
                }else EXPECTED.put(row[0]+"/"+row[1],row);
            }
        }
        eq(EXPECTED.size(),13);eq(nativeTimers,36);
    }
    private static void run(boolean enabled)throws Exception{
        var rows=enabled?enabled():disabled();
        var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        var folder=Files.createTempDirectory("stock-trial-lifecycle");var disk=new Columns(folder,rows);
        var age=new AtomicLong(999);var sounds=new ArrayList<String>();var changes=new ArrayList<Integer>();
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var station=new LiveStockStations[1];var trial=new LiveStockTrialSpawners[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{station[0].tick(cols,null,null,null,null,null,null,trial[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()!=null){changes.add(e.block().stateId());pubs.sink(DIM).accept(e);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var noRandom=new RandomGenerator(){public long nextLong(){throw new AssertionError("unowned trial random draw");}};
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unowned detection/reward event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("not typed stock sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){sounds.add(id);pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());}
                        public void blockChanged(BlockPos p){}
                    },noRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    station[0]=new LiveStockStations(world,level,blocks,null);
                    trial[0]=new LiveStockTrialSpawners(world,level,blocks,fluids,()->enabled,pubs,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(enabled){
                        if(pass==0){age.set(1000);sim.tickAt(true,1000,0);}
                        for(var h:rows){
                            if(h.id()<3){
                                var d=new LinkedHashMap<>(h.row().children());d.remove("total_mobs_spawned");d.remove("next_mob_spawns_at");d.put("cooldown_ends_at",new LongTag(37000));
                                var body=expected(h.row(),d);at(world,h,REWARD,false,body);cold(disk,h,REWARD,false,body);
                                if(pass==0)nativeRow("terminal",h,REWARD,false,world.blockEntity(h.pos()).orElseThrow());
                            }else{at(world,h,h.phase(),false,h.row());cold(disk,h,h.phase(),false,h.row());}
                        }
                        if(pass==0){age.set(1001);sim.tickAt(true,1001,0);}
                        if(pass==1){age.set(1060);sim.tickAt(true,1060,0); // registered reward remains fenced
                            at(world,rows.getLast(),EJECT,false,rows.getLast().row());
                            eq(sounds.size(),3);}
                    }else{
                        if(pass==0){
                            age.set(1000);sim.tickAt(true,1000,0);
                            for(var h:rows)if(h.id()<6&&h.id()%3!=2){
                                var body=changed(h.row(),"registered_players","total_mobs_spawned","cooldown_ends_at","next_mob_spawns_at");
                                at(world,h,WAIT,h.omen(),body);cold(disk,h,WAIT,h.omen(),body);
                                nativeRow("disabled",h,WAIT,h.omen(),world.blockEntity(h.pos()).orElseThrow());
                            }
                            age.set(1039);sim.tickAt(true,1039,0);
                            for(var h:rows)if(h.id()<6&&h.id()%3==2)at(world,h,REWARD,h.omen(),h.row());
                            eq(sounds,List.of());
                            age.set(1040);sim.tickAt(true,1040,0);
                            for(var h:rows)if(h.id()<6&&h.id()%3==2){at(world,h,EJECT,h.omen(),h.row());cold(disk,h,EJECT,h.omen(),h.row());nativeRow("opened",h,EJECT,h.omen(),world.blockEntity(h.pos()).orElseThrow());}
                            eq(sounds,List.of("minecraft:block.trial_spawner.open_shutter","minecraft:block.trial_spawner.open_shutter"));
                        }else{
                            for(var h:rows)if(h.id()<6&&h.id()%3==2)at(world,h,EJECT,h.omen(),h.row());
                            age.set(1059);sim.tickAt(true,1059,0);
                            age.set(1060);sim.tickAt(true,1060,0);
                            for(var h:rows)if(h.id()<6&&h.id()%3==2){
                                var body=changed(h.row(),"ejecting_loot_table");at(world,h,COOL,h.omen(),body);cold(disk,h,COOL,h.omen(),body);nativeRow("closed",h,COOL,h.omen(),world.blockEntity(h.pos()).orElseThrow());
                            }
                            eq(sounds.size(),4);
                            age.set(36999);sim.tickAt(true,36999,0);
                            age.set(37000);int earlier=changes.size();sim.tickAt(true,37000,0);
                            eq(changes.subList(earlier,changes.size()),List.of(state(WAIT,false),state(COOL,false),state(WAIT,false)));
                            for(var h:rows)if(h.id()<6&&h.id()%3==2){
                                var body=changed(h.row(),"ejecting_loot_table","cooldown_ends_at","spawn_data");
                                at(world,h,WAIT,false,body);cold(disk,h,WAIT,false,body);nativeRow("expired",h,WAIT,false,world.blockEntity(h.pos()).orElseThrow());
                            }
                        }
                        for(var h:rows)if(h.id()>=6){at(world,h,h.phase(),h.omen(),h.row());cold(disk,h,h.phase(),h.omen(),h.row());}
                    }
                    int packets=0;
                    for(var p:pubs.drain()){
                        if(p.light()||p.effect()!=null)continue;
                        try{
                            var packet=PlayBlockEntityDataPacket.decode(p.body());
                            eq(packet.type(),R.blockEntityType("minecraft:trial_spawner"));packets++;
                            var row=world.blockEntity(new BlockPos(packet.position().x(),packet.position().y(),packet.position().z())).orElseThrow();
                            var proj=FreshStockLighting.project(COL,row,false).orElseThrow();
                            exact(packet.updateTag(),proj.data() instanceof CompoundTag tag?tag:new CompoundTag(Map.of()));
                        }catch(IOException notEntity){/* block update/section packet */}
                    }
                    eq(packets,enabled?3:pass==0?4:2);
                }
            }
            check(!changes.isEmpty(),"actual held state transitions");
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        loadNative(args);run(false);run(true);eq(nativeRows,13);
        System.out.println("held stock trial spawner: 13 exact native Packed physical cuts, 36 native timer decisions, 12 actual state/BE packets, disabled ACTIVE/WAIT, 2 cold shutter/ejection/cooldown loops, 3 terminal active rows, no synthetic level RNG");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final List<Holder> rows;Columns(Path dir,List<Holder> rows){this.dir=dir;this.rows=rows;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL))for(var h:rows){var at=h.pos();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),h.state());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))f.put("block_entities",new ListTag(10,rows.stream().map(h->(Tag)h.row()).toList()));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual held physical trial compare");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
