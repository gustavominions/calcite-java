package calcite;

import calcite.game.BlockPos;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.*;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.OnlineStockSavedDataCheckpointTest.*;

/** Actual periodic POI-only receipt; pinned native physical repaired rows,
 * same-region read and subsequent direct write, stale prefix and cold. */
public final class OnlineStockPoiCheckpointTest {
    static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/";
    record Row(ChunkPos at,byte[] before,byte[] after){}
    static List<Row> rows()throws IOException{
        try(var in=OnlineStockPoiCheckpointTest.class.getResourceAsStream("/calcite/world/stock-poi-checkpoint-native.tsv")){
            if(in==null)throw new IOException("pinned native POI images missing");
            var result=new ArrayList<Row>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");result.add(new Row(new ChunkPos(Integer.parseInt(f[0]),Integer.parseInt(f[1])),
                        HexFormat.of().parseHex(f[2]),HexFormat.of().parseHex(f[3])));
            }
            check(result.size()==16,"native POI row count");return List.copyOf(result);
        }
    }
    private static Path poi(Path world){return world.resolve(FOLDER+"poi");}
    private static ChunkNbtDocument terrain(ChunkPos at,boolean lodestone)throws Exception{
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        palette.set(2,3,4,states.decode(new StringTag(lodestone?"minecraft:lodestone":"minecraft:stone")));
        var bare=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(bare.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return bare.withTag(new CompoundTag(fields));
    }
    static void put(Path dir,ChunkPos at,byte[] body,int timestamp)throws Exception{
        try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){file.write(at,body,AnvilCompression.DEFLATE,timestamp);}
    }
    static byte[] read(Path dir,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    static int timestamp(Path dir,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return file.timestamp(at);}
    }
    static void fixture(Path world,Path assets,List<Row> rows)throws Exception{
        StockWorldInitializer.createFlat(world,assets,42);
        for(var row:rows){
            put(world.resolve(FOLDER+"region"),row.at(),terrain(row.at(),true).bytes(),42);
            put(poi(world),row.at(),row.before(),42);
        }
    }
    /** Borrow the exact existing storage already bound by OnlineWorldFactory,
     * not a second unowned region store and not synthetic dirty injection. */
    static TicketedStockChunks.Storage storage(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockBootstraps");field.setAccessible(true);
        var value=((Map<?,?>)field.get(save)).get(DIM);
        Method access=value.getClass().getDeclaredMethod("storage");access.setAccessible(true);
        return (TicketedStockChunks.Storage)access.invoke(value);
    }
    static void admit(SavedWorldStart save,TicketedStockChunks.Storage storage,List<Row> rows)throws Exception{
        for(var row:rows){
            check(storage.load(row.at()).isPresent(),"existing FULL load "+row.at());
            var pending=save.pendingStockPoi(DIM,row.at());
            check(pending.isPresent()&&pending.orElseThrow().equals(NbtCodec.readNamed(row.after(),NbtCodec.DEFAULT_LIMITS).tag()),
                    "pending exact POI "+row.at());
        }
    }
    static void compare(Path root,List<Row> rows,boolean repaired)throws Exception{
        for(var row:rows)check(Arrays.equals(read(poi(root),row.at()),repaired?row.after():row.before()),"native POI image "+row.at());
    }
    static void earlyMetadata(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
        var clock=(SavedWorldStart.StockClockSave)field.get(save);
        var inFlight=clock.getClass().getDeclaredField("inFlight");inFlight.setAccessible(true);
        var cut=(SavedWorldStart.StockClockSave.Checkpoint)inFlight.get(clock);
        check(cut!=null,"missing held metadata cut");
        try{cut.publish();throw new AssertionError("metadata overtook physical POI owner");}
        catch(IOException expected){check(expected.getMessage().contains("accepted POI"),expected.toString());}
    }
    static void clean(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Row> rows)throws Exception{
        fixture(root,assets,rows);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor();
                var readers=Executors.newFixedThreadPool(2)){
            var owner=open(save,lane,assets,registry,true);var store=storage(save);
            try{
                admit(save,store,rows);byte[] level=Files.readAllBytes(root.resolve("level.dat"));
                long captured=owner.gameTime();owner.changeDifficulty(Difficulty.HARD);
                Future<Optional<FreshStockLighting.Full>> sameRead;
                Future<Optional<BlockPos>> portal;
                try(var gate=new Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual POI-only periodic cut");
                    compare(root,rows,false);
                    try{save.close();throw new AssertionError("POI receipt let go of lease");}
                    catch(IOException expected){check(expected.getMessage().contains("POI checkpoint"),expected.toString());}
                    try{save.checkpointStockPois();throw new AssertionError("sync POI overtook receipt");}
                    catch(IOException expected){check(expected.getMessage().contains("POI checkpoint"),expected.toString());}
                    var entered=new CountDownLatch(2);var first=rows.getFirst().at();
                    sameRead=readers.submit(()->{entered.countDown();return store.load(first);});
                    portal=readers.submit(()->{entered.countDown();return save.findPortal(DIM,
                            new BlockPos(first.x()*16,66,first.z()*16),16,Set.of());});
                    check(entered.await(5,TimeUnit.SECONDS),"same-region readers not started");
                    step(owner);step(owner);
                    check(owner.gameTime()==captured+2,"unrelated ticks blocked by queued POI read");
                    check(!sameRead.isDone()&&!portal.isDone(),"same-region reader crossed outstanding MCA cut");
                    check(!owner.completedTick(6000),"unexpected second checkpoint");
                    compare(root,rows,false);
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"early metadata");
                }
                drain(lane);
                check(sameRead.get(10,TimeUnit.SECONDS).isPresent()&&portal.get(10,TimeUnit.SECONDS).isEmpty(),"safe same-region reads");
                compare(root,rows,true);earlyMetadata(save);
                check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"worker alone published metadata");
                // Real direct terrain edit after the POI move but before the
                // owner accepts that cut. Its new POI source is the durable
                // repair, not the pre-repair raw row.
                var at=rows.getFirst().at();var before=store.load(at).orElseThrow().document();
                var after=terrain(at,false);
                store.save(at,before,after,new AtomicBoolean(true));
                var younger=read(poi(root),at);
                check(!Arrays.equals(younger,rows.getFirst().before())&&!Arrays.equals(younger,rows.getFirst().after()),"younger POI direct edit absent");
                check(!owner.completedTick(6000),"collect POI owner");drain(lane);
                check(LevelDatFile.readCurrent(root).time()==captured&&Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat_old"))),"held metadata cut/backup");
                owner.checkpointLocalWorld();
                check(Arrays.equals(younger,read(poi(root),at)),"younger actual POI overwritten during collect");
                for(var row:rows.subList(1,rows.size()))check(Arrays.equals(read(poi(root),row.at()),row.after()),"other exact POI");
                owner.close();
            }catch(Throwable failure){try{owner.close();}catch(Throwable close){if(close!=failure)failure.addSuppressed(close);}throw failure;}
        }
        try(var cold=SavedWorldStart.open(root)){
            var raw=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
            var store=cold.openStockChunkStorage(DIM,(CompoundTag)raw.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            for(var row:rows){check(store.load(row.at()).isPresent()&&cold.pendingStockPoi(DIM,row.at()).isEmpty(),"cold dirty POI "+row.at());}
        }
        System.out.println("16 native exact physical repair rows, 2 later actual ticks, overlapping POI+portal read barriers, younger direct terrain/POI edit, accepted metadata/backup and 16 cold");
    }

    static void stale(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Row> rows)throws Exception{
        fixture(root,assets,rows);
        var save=SavedWorldStart.openWithPlayerPoseContinuity(root);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);var store=storage(save);
            admit(save,store,rows);byte[] level=Files.readAllBytes(root.resolve("level.dat"));
            var changed=rows.get(4);
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic source refusal");
                put(poi(root),changed.at(),changed.after(),43);
            }
            drain(lane);int acceptedStamp=timestamp(poi(root),rows.getFirst().at());
            for(int i=0;i<rows.size();i++){
                var row=rows.get(i);
                check(Arrays.equals(read(poi(root),row.at()),i<=4?row.after():row.before()),"refused exact prefix/suffix "+i);
            }
            try{owner.completedTick(6000);throw new AssertionError("changed POI source accepted");}
            catch(IOException expected){check(expected.getMessage().contains("source changed"),expected.toString());}
            check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"metadata after failed POI");
            put(poi(root),changed.at(),changed.before(),42);
            // Existing synchronous path safely retries only the dirty suffix.
            owner.checkpointLocalWorld();
            compare(root,rows,true);
            check(timestamp(poi(root),rows.getFirst().at())==acceptedStamp,"accepted prefix reissued");

            // A genuine on-disk allocation corruption after handoff must
            // never cause the new existing-only writer to repair the MCA.
            var first=rows.getFirst();put(poi(root),first.at(),first.before(),42);
            check(store.load(first.at()).isPresent()&&save.pendingStockPoi(DIM,first.at()).isPresent(),"new genuine POI repair");
            Path path=poi(root).resolve(first.at().regionFilename());byte[] good=Files.readAllBytes(path),bad=good.clone();
            java.nio.ByteBuffer.wrap(bad).putInt(first.at().regionIndex()*4,0x00000101);
            byte[] priorLevel=Files.readAllBytes(root.resolve("level.dat"));
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic corrupt header refusal");
                Files.write(path,bad);
            }
            drain(lane);
            try{owner.completedTick(6000);throw new AssertionError("corrupt MCA header accepted");}
            catch(IOException expected){check(expected.getMessage().contains("unsafe held POI region"),expected.toString());}
            check(Arrays.equals(bad,Files.readAllBytes(path))&&Arrays.equals(priorLevel,Files.readAllBytes(root.resolve("level.dat"))),
                    "corrupt header was silently repaired");
            Files.write(path,good);owner.checkpointLocalWorld();compare(root,rows,true);
            owner.close();
        }finally{save.close();}
        System.out.println("actual stale fifth POI body refused; four accepted rows retained, later untouched regions; actual corrupt allocation header untouched; exact source restored and suffix retried");
    }
    /** External test caller reduces only this disposable child process's
     * RLIMIT_FSIZE after the real periodic cut has been accepted. */
    static void faultWorker(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Row> rows)throws Exception{
        var save=SavedWorldStart.openWithPlayerPoseContinuity(root);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);var store=storage(save);
            admit(save,store,rows);
            Path first=poi(root).resolve(rows.getFirst().at().regionFilename());
            byte[] before=Files.readAllBytes(first),level=Files.readAllBytes(root.resolve("level.dat"));
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic fault cut");
                System.out.println("POI_CAP_READY "+ProcessHandle.current().pid()+" "+before.length);System.out.flush();
                check(System.in.read()>=0,"external kernel cap not installed");
            }
            drain(lane);
            try{store.load(rows.getFirst().at());throw new AssertionError("read crossed ambiguous POI failure before collection");}
            catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            try{owner.completedTick(6000);throw new AssertionError("capped physical POI write succeeded");}
            catch(SavedWorldStart.SaveWriteUncertain expected){
                check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.POI&&
                        String.valueOf(expected.getCause()).contains("File too large"),"not actual capped POI body refusal: "+expected.getCause());
            }
            check(Arrays.equals(before,Files.readAllBytes(first))&&Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"failed POI replaced header/body or metadata");
            compare(root,rows,false);
            try{save.checkpointStockPois();throw new AssertionError("sticky fence bypassed");}
            catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            try{owner.close();}catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
        }finally{save.close();}
        System.out.println("actual post-handoff kernel EFBIG, ambiguous POI fence visible before collector, exact old physical MCA/metadata, sticky refusal");
    }
    static void coldRetry(Path root,List<Row> rows)throws Exception{
        try(var cold=SavedWorldStart.open(root)){
            var raw=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
            var store=cold.openStockChunkStorage(DIM,(CompoundTag)raw.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            admit(cold,store,rows);cold.checkpointStockPois();
        }
        compare(root,rows,true);
        System.out.println("uncapped cold physical retry: 16 exact native POI rows");
    }

    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given);
        if(args.length==2){
            Path root=Path.of(args[1]);var rows=rows();
            switch(args[0]){
                case "--seed-fault"->fixture(root,assets,rows);
                case "--fault-worker"->faultWorker(root,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")),rows);
                case "--cold-retry"->coldRetry(root,rows);
                default->throw new IllegalArgumentException("unknown POI fixture mode");
            }
            return;
        }
        Path tmp=Files.createTempDirectory("stock-periodic-poi");
        try{
            if(!Files.getFileStore(tmp).supportsFileAttributeView("unix")){
                calcite.test.StandaloneSkip.missing("exclusive unix POI inode identity");return;
            }
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rows=rows();clean(tmp.resolve("clean"),assets,registry,rows);stale(tmp.resolve("stale"),assets,registry,rows);
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
