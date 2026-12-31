package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.PlayDiggingBinding;
import calcite.game.EntityUuids;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native authored loot, registered held trial reward turns and actual cold Anvil roots. */
public final class StockTrialRewardOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld",BASE="minecraft:trial_chamber/melee/zombie/";
    private static final Map<String,String[]> ROWS=new LinkedHashMap<>();
    private static String[] END;
    private static BlockPos pos(int id){return new BlockPos(3+id%3*4,5,3+id/3*4);}
    private static boolean omen(int id){return id>=3;}
    private static int state(boolean omen){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:trial_spawner"),"properties",
                new CompoundTag(Map.of("trial_spawner_state",new StringTag("ejecting_reward"),"ominous",new StringTag(""+omen))))));
    }
    private static CompoundTag initial(int id){
        var p=pos(id);var f=new HashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:trial_spawner"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));f.put("normal_config",new StringTag(BASE+"normal"));f.put("ominous_config",new StringTag(BASE+"ominous"));
        var profile=StockTrialSpawnerProfile.named(new CompoundTag(f));
        f.put("spawn_data",profile.spawnAt(omen(id),0));f.put("cooldown_ends_at",new LongTag(37000));
        f.put("registered_players",new ListTag(11,List.of(new IntArrayTag(new int[]{0,0,0,1}),new IntArrayTag(new int[]{0,0,0,2}))));
        if(id%3!=0)f.put("ejecting_loot_table",new StringTag((omen(id)?StockTrialRewards.OMEN:StockTrialRewards.NORMAL)+(id%3==1?"key":"consumables")));
        return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String hash(CompoundTag raw)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(raw)));
    }
    private static void sequence(SavedRandomSequences seq,String table,String lo,String hi){
        var rows=(CompoundTag)seq.packed().children().get("sequences");var entry=(CompoundTag)rows.children().get(table);
        check(entry!=null,"existing native sequence "+table);var bits=((LongArrayTag)entry.children().get("source")).value();
        eq(bits[0],Long.parseLong(lo));eq(bits[1],Long.parseLong(hi));
    }
    private static void direct(StockBlockLoot base)throws Exception{
        int count=0;
        for(var row:ROWS.values())if(row[0].equals("roll")){
            var seq=SavedRandomSequences.load(Long.parseLong(row[2]),Optional.empty());
            var loot=base.withSequences(()->seq);check(loot.stockTrialRewardReady(),"four authored reward tables");
            var before=seq.packed();boolean dirty=seq.dirty();var preview=loot.previewStockTrialReward(row[1]);
            eq(seq.packed(),before);eq(seq.dirty(),dirty);check(preview.current(),"valid detached source");
            eq(hash(StockItemData.toSavedPlay(preview.result())),row[3]);
            preview.commit();check(!preview.current(),"single use");sequence(seq,row[1],row[4],row[5]);count++;
        }
        eq(count,256);
    }
    private static void cuts(LivePlayWorld world,Columns disk,ItemEntityAnvil entities,LiveItemEntities items,
                             StockLevelRandom random,SavedRandomSequences seq,LiveBlockPublications pubs,
                             int pass,long now)throws Exception{
        var physical=disk.read(COL).orElseThrow();
        var rows=((ListTag)physical.tag().children().get("block_entities")).elements();
        var saved=new HashMap<UUID,CompoundTag>();for(var tag:entities.read(COL).entities())saved.put(EntityUuids.read(tag.children().get("UUID")),tag);
        var views=new HashMap<Integer,LiveItemEntities.View>();for(var i:items.views())views.put(i.entity(),i);
        eq(saved.size(),6*(pass+1));eq(views.size(),saved.size());
        for(int id=0;id<6;id++){
            var ref=ROWS.get("eject/"+now+"/"+id);var expected=ref[4];
            var actual=world.blockEntity(pos(id)).orElseThrow();eq(world.state(pos(id)).orElseThrow(),state(omen(id)));
            check(hash(actual).equals(expected),"trial Packed "+id+" "+actual+" "+hash(actual)+" != "+expected);eq(hash((CompoundTag)rows.get(id)),expected);
            var view=views.get(Integer.parseInt(ref[6]));check(view!=null,"actual admitted reward "+ref[6]);
            eq(hash(StockItemData.toSavedPlay(view.stack())),ref[5]);
            var savedBody=saved.get(view.uuid());check(savedBody!=null,"native reward saved UUID");
            check(savedBody.equals(NbtCodec.readNetwork(HexFormat.of().parseHex(ref[13]))),"complete native ItemEntity.save "+id);
            check(Arrays.equals(NbtCodec.writeNetwork(savedBody),HexFormat.of().parseHex(ref[13])),"native ItemEntity.save raw order "+id+" "+hash(savedBody)+" != "+ref[8]);
        }
        eq(random.snapshot().seed(),Long.parseLong(ROWS.get("eject/"+now+"/5")[9]));
        var last=new HashMap<String,String[]>();for(int id=0;id<6;id++){var ref=ROWS.get("eject/"+now+"/"+id);last.put(ref[3],ref);}
        for(var ref:last.values())sequence(seq,ref[3],ref[10],ref[11]);
        var events=pubs.drain();eq(events.size(),6);
        for(int id=0;id<6;id++){var e=events.get(id);check(e.effect()!=null&&!e.light()&&Arrays.equals(e.body(),PlayDiggingBinding.levelEvent(3014,pos(id),0,false)),"only native reward event");}
    }
    private static void run(StockBlockLoot base,StockFluidFacts facts)throws Exception{
        var folder=Files.createTempDirectory("stock-trial-reward");var wd=Files.createDirectory(folder.resolve("world"));SavedWorldStartTest.setUp(wd);
        var disk=new Columns(Files.createDirectory(folder.resolve("terrain")));var entityDir=folder.resolve("entities");
        var age=new AtomicLong(999);var levelRng=new StockLevelRandom(9123);var ids=new StockEntityIds();var counter=new RegionCounters.Seeds(null,0);
        var reservations=new StockConstructorReservations(counter,1234);
        try(var savedWorld=SavedWorldStart.open(wd)){
            var persisted=savedWorld.prepareStockRandomSequences();var sequences=persisted.values();var loot=base.withSequences(persisted::values);
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var station=new LiveStockStations[1];var trial=new LiveStockTrialSpawners[1];
            var pubs=new LiveBlockPublications();
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{station[0].tick(cols,null,null,null,null,null,null,trial[0]);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)pubs.sink(DIM).accept(e);bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unowned trial drop");}
                    public void event(BlockPos p,int id,int data){throw new AssertionError("unowned trial event");}
                    public void sound(BlockPos p,String id){throw new AssertionError("unowned trial sound");}
                    public void blockChanged(BlockPos p){}
                },levelRng,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32);
                var entityDisk=new ItemEntityAnvil(entityDir);
                var items=new LiveItemEntities(physics,entityDisk,ids,()->{throw new AssertionError("trial reward has no live UUID");});
                items.bindNativeSavedConstructorReservations(reservations);
                station[0]=new LiveStockStations(world,level,blocks,null);
                trial[0]=new LiveStockTrialSpawners(world,level,blocks,fluids,()->true,pubs,DIM);
                trial[0].dispensing(loot,()->42);trial[0].rewardItems(items);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                // Due but missing already-listed receiver: no sequence, RNG, row, ID or output.
                var start=levelRng.snapshot();var seed0=counter.snapshot();var bank=sequences.packed();
                age.set(1000);sim.tickAt(true,1000,0);
                eq(levelRng.snapshot(),start);eq(counter.snapshot(),seed0);eq(sequences.packed(),bank);eq(pubs.drain(),List.of());
                for(int id=0;id<6;id++)eq(world.blockEntity(pos(id)).orElseThrow(),initial(id));
                items.activate(COL);
                for(int pass=0;pass<2;pass++){
                    long now=1000+30L*pass;age.set(now);sim.tickAt(true,now,0);items.flush(17,()->{});
                    cuts(world,disk,entityDisk,items,levelRng,sequences,pubs,pass,now);
                    // Non-ejection tick must preserve the exact physical row and all per-source streams.
                    var before=levelRng.snapshot();var next=counter.snapshot();var packed=sequences.packed();var physical=disk.read(COL).orElseThrow().bytes();var saved=entityDisk.read(COL);
                    age.set(now+1);sim.tickAt(true,now+1,0);
                    eq(levelRng.snapshot(),before);eq(counter.snapshot(),next);eq(sequences.packed(),packed);eq(pubs.drain(),List.of());
                    check(Arrays.equals(physical,disk.read(COL).orElseThrow().bytes()),"quiet physical row");eq(entityDisk.read(COL),saved);
                }
                eq(levelRng.snapshot().seed(),Long.parseLong(END[1]));
                eq(ids.previewNextStockTrial().orElseThrow(),Integer.parseInt(END[2])+1);eq(counter.snapshot().next(),Long.parseLong(END[3]));
                persisted.checkpoint();check(!sequences.dirty(),"native named reward bank persisted");
            }
        }
        try(var reopened=SavedWorldStart.open(wd)){
            var seq=reopened.prepareStockRandomSequences().values();for(var ref:ROWS.values())if(ref[0].equals("sequence"))sequence(seq,ref[1],ref[2],ref[3]);
            var cold=new ItemEntityAnvil(entityDir).read(COL);eq(cold.entities().size(),12);
            var hashes=new HashSet<String>();for(var tag:cold.entities())hashes.add(hash(tag));eq(hashes.size(),12);
            var physical=new Columns(disk.dir).read(COL).orElseThrow();var rows=((ListTag)physical.tag().children().get("block_entities")).elements();
            for(int id=0;id<6;id++){eq(hash((CompoundTag)rows.get(id)),ROWS.get("eject/1030/"+id)[4]);
                for(long now:new long[]{1000,1030})check(hashes.contains(ROWS.get("eject/"+now+"/"+id)[8]),"all cold body bytes");}
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path jar=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SERVER_JAR")));
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var base=StockBlockLoot.load(jar,registry);
        for(String line:Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-trial-reward-native.tsv"))){
            var row=line.split("[|]");switch(row[0]){
                case "roll"->ROWS.put("roll/"+row[1]+"/"+row[2],row);
                case "eject"->ROWS.put("eject/"+row[1]+"/"+row[2],row);
                case "sequence"->ROWS.put("sequence/"+row[1],row);
                case "end"->END=row;
                default->throw new AssertionError(line);
            }
        }
        direct(base);run(base,StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz")));
        System.out.println("256 exact authored loot and sequence rolls; 12 real held trial reward ejections, 12 physical cold native ItemEntity roots, 12 native Packed rows and ordered world events; absent receiver and non-due refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException e){return Optional.empty();}}
        void write(ChunkNbtDocument d)throws IOException{var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0)for(int n=0;n<6;n++){
                        var at=pos(n);palette.set(at.x(),at.y()&15,at.z(),state(omen(n)));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));}
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){var rows=new ArrayList<Tag>();for(int n=0;n<6;n++)rows.add(initial(n));f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical trial display compare");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
