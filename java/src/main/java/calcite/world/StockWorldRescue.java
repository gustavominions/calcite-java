package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** An exclusive world lease owns this format-2 journal and its recovery directory. */
final class StockWorldRescue implements AutoCloseable {
    private final Path world;
    private final String level;
    private final Path journalDirectory;
    private final RescueJournalRotation rotation;
    private volatile long tick;
    private long generation; // serial journal owner; advances on an accepted large metadata/selected epoch base

    private StockWorldRescue(Path world, Path journalDirectory,String level, RescueJournalRotation rotation) {
        this.world = world;
        this.journalDirectory=journalDirectory;
        this.level = level;
        this.rotation = rotation;
    }

    /** Replay before the world reads any metadata or opens its stores. */
    static StockWorldRescue open(Path world, Path directory, String level, long maxBytes, FileLock lease)
            throws IOException {
        return recover(world,directory,level,maxBytes,lease).start();
    }

    /** Reconcile earlier logs before loading world metadata, but do not name a
     * new writer's level identity until the initial current-version write. */
    static Recovered recover(Path world,Path directory,String level,long maxBytes,FileLock lease)throws IOException {
        directory = directory.toAbsolutePath().normalize();
        if (maxBytes <= 0 || level.isEmpty() || directory.startsWith(world) || world.startsWith(directory))
            throw new IOException("choose a separate rescue directory, level name and positive size");
        if (!lease.isValid() || lease.isShared()) throw new IOException("rescue requires an exclusive world lease");
        for (Path p = directory; p != null; p = p.getParent()) {
            if (Files.exists(p, NOFOLLOW_LINKS) && !Files.readAttributes(p, BasicFileAttributes.class, NOFOLLOW_LINKS).isDirectory())
                throw new IOException("rescue path is not a real directory: " + p);
        }
        // Wait only while the exclusive owner is still validating level
        // metadata and has not created or changed any journal/attempt.
        // Legacy migration remains a separate open before rescue starts.
        var fallback=RescueLevelIdentity.startup(world,directory,lease);
        Files.createDirectories(directory);
        RescuePastMarks.beforeRetirement(world,directory);
        RescueRetirement.resume(directory,level,lease);
        NativeRecoveryAttempt.resume(world,directory,level,lease);
        // A rotation may briefly leave the previous and replacement files together.
        var journals = OfflineWorldRecovery.journals(directory,768 << 20);
        boolean separate=journals.keySet().stream().anyMatch(name->!name.matches("journal-[0-9]+\\.bin"));
        if (!journals.isEmpty() && !NativeRecoveryAttempt.begin(world,directory,level,lease,journals)) {
            if(separate)throw new IOException("separate rescue journals require a retained changing attempt");
            StockRescueReplay.applyOwned(world, lease, level, journals, (int) java.time.Instant.now().getEpochSecond());
            // A no-op recovery may still need the native level loader's
            // fallback. Publish its known previous metadata before starting
            // retirement, so that cut cannot strand the missing primary.
            RescueLevelIdentity.finishFallback(world,fallback,lease);
            RescueRetirement.retire(directory,level,lease,journals);
        }
        RescueLevelIdentity.finishFallback(world,fallback,lease);
        return new Recovered(world,directory,level,maxBytes,lease);
    }

    static final class Recovered {
        private final Path world,directory;
        private final String level;
        private final long maxBytes;
        private final FileLock lease;
        private boolean used;
        private Recovered(Path world,Path directory,String level,long maxBytes,FileLock lease){
            this.world=world;this.directory=directory;this.level=level;this.maxBytes=maxBytes;this.lease=lease;
        }

        synchronized StockWorldRescue start()throws IOException{return start(null);}

        synchronized StockWorldRescue start(String firstLevelHash)throws IOException{
            if(used||!lease.isValid()||lease.isShared())throw new IOException("recovered journal start no longer owned");
            used=true;
            for(Path p=directory;p!=null;p=p.getParent())
                if(!Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                    throw new IOException("rescue path changed before first level writer");
            if(!OfflineWorldRecovery.journals(directory,768<<20).isEmpty())
                throw new IOException("rescue journal appeared after completed recovery");
            String id = UUID.randomUUID().toString().replace("-", "");
            var headers = new RescueJournalRotation.HeaderSource() {
                private boolean first=true;
                private final Path path=world.resolve("level.dat");

                @Override public RescueJournalFrames.Header current() throws IOException {
                    if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
                        throw new IOException("expected a regular level.dat");
                    byte[] bytes;
                    try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                        bytes = AnvilCompression.readBounded(input, AnvilCompression.MAX_COMPRESSED_BYTES);
                    }
                    String hash=SavedWorldWritePlan.digest(bytes);
                    if(first&&firstLevelHash!=null&&!firstLevelHash.equals(hash))
                        throw new IOException("level.dat changed before the first rescue journal header");
                    first=false;
                    return new RescueJournalFrames.Header(level, MinecraftProtocol.DATA_VERSION, id,
                            hash, System.currentTimeMillis());
                }

                @Override public boolean temporarilyHeld(IOException denied) {
                    // Only a held input on this actual stock header reader.
                    // A missing/unparseable/unexpected path or an initial
                    // header has no safe previously named journal to keep.
                    return !first && lease.isValid() && !lease.isShared()
                            && denied instanceof java.nio.file.FileSystemException file
                            && path.toString().equals(file.getFile())
                            && RescueLevelIdentity.retryableStartupRead(world,denied,
                                System.getProperty("os.name","").startsWith("Windows"));
                }
            };
            var rotation = RescueJournalRotation.open(directory, "journal", maxBytes, headers);
            return new StockWorldRescue(world,directory,level,rotation);
        }
    }

    synchronized void tick(long tick) { this.tick = tick; }
    /** Capture the world owner's turn without waiting for asynchronous journal IO. */
    long capturedTick() { return tick; }

    synchronized void file(String key, byte[] bytes) throws IOException {
        append(List.of(new RescueJournalFrames.Record(1, tick, key, bytes)));
    }

    /** Exact ordinary random-sequence file already encoded/forced by its
     * sole stock owner. Force a fresh record, not a checksum-only dedup. */
    synchronized void randomSequenceFile(WorldTimeFiles.Staged stage,byte[] intended)throws IOException{
        ordinaryRetriableSavedData(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,stage,intended);
    }
    synchronized void ordinaryRetriableSavedData(WorldTimeFiles.RetrySavedKind kind,WorldTimeFiles.Staged stage,byte[] intended)throws IOException{
        final String key=kind.key();
        if(!stage.target().equals(world.resolve(key))||stage.temporary().equals(stage.target())
                ||!stage.target().getParent().equals(stage.temporary().getParent()))
            throw new IOException("random sequences journal target/staged directory differs");
        byte[] actual;
        try(var input=Files.newInputStream(stage.temporary(),NOFOLLOW_LINKS)){
            actual=AnvilCompression.readBounded(input,AnvilCompression.MAX_COMPRESSED_BYTES);
        }
        if(!java.util.Arrays.equals(actual,intended))throw new IOException("random sequences exact staged journal bytes differ");
        RescueJournalPlan.validateTimedFile(key,actual);
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,actual),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("random sequences durable journal receipt missing");
    }

    synchronized boolean ordinaryReadySavedData()throws IOException{
        return rotation.ordinaryReadySavedData();
    }

    /** Only a two- or three-row ordered subset of the three existing fixed
     * typed ordinary Save.Data images. All actual forced private stage
     * bytes are checked before one complete durable named receipt. */
    synchronized void ordinaryReadySavedData(List<WorldTimeFiles.OrdinaryReadySavedData> rows)throws IOException{
        var expected=List.of(WorldTimeFiles.RetrySavedKind.SCHEDULE,WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,
                WorldTimeFiles.RetrySavedKind.STOPWATCHES);
        if(rows.size()<2||rows.size()>expected.size()||!ordinaryReadySavedData())
            throw new IOException("ordinary ready saved-data journal owner changed");
        var entries=new ArrayList<RescueJournalRotation.Entry>(rows.size());int last=-1;
        for(var row:rows){
            var kind=row.kind();int selected=expected.indexOf(kind);var key=kind.key();var stage=row.intent();
            if(selected<=last||!stage.target().equals(world.resolve(key))||stage.temporary().equals(stage.target())
                    ||!stage.temporary().getParent().equals(stage.target().getParent()))
                throw new IOException("ordinary ready saved-data physical target differs");
            last=selected;row.verify();byte[] actual;
            try(var input=Files.newInputStream(stage.temporary(),NOFOLLOW_LINKS)){
                actual=AnvilCompression.readBounded(input,256*1024);
            }
            if(!java.util.Arrays.equals(actual,row.intended()))throw new IOException("ordinary ready exact staged bytes differ");
            RescueJournalPlan.validateTimedFile(key,actual);
            entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,actual),generation,true));
        }
        if(!rotation.append(tick,entries))throw new IOException("ordinary ready saved-data durable journal receipt missing");
    }

    // Selected native save_level order. Unsupported sidecars, duplicates,
    // and missing level or ancillary rows do not enter this route.
    private List<RescueJournalFrames.Record> ordinaryMixedRecords(Map<Path,byte[]> metadata,
            List<WorldTimeFiles.OrdinaryReadySavedData> rows,List<WorldTimeFiles.PreparedFixedOrdinary<?>> fixed,
            List<StockJournaledPoiCut.Ready> pois,List<StockTerrainPeriodicCut.MixedReady> terrain,List<ItemEntityAnvil.PreparedMixed> entities,
            List<OrdinaryEntityIntent> intents,long capturedTick,boolean matchingPlayers)throws IOException{
        if((rows.size()<(matchingPlayers?1:2)&&fixed.isEmpty()&&pois.isEmpty()&&terrain.isEmpty()&&entities.isEmpty())||rows.size()>3||fixed.size()>6||pois.size()>3||
                terrain.size()>8||entities.size()>3||capturedTick!=tick)
            throw new IOException("ordinary mixed owner/tick changed");
        var clocks="data/minecraft/world_clocks.dat";var rules="data/minecraft/game_rules.dat";
        var keys=List.of(StockEmptyRaidsData.key("minecraft:overworld"),StockEmptyRaidsData.key("minecraft:the_end"),
                StockEmptyRaidsData.key("minecraft:the_nether"),"level.dat",clocks,"data/minecraft/wandering_trader.dat",
                WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES.key(),"data/minecraft/scoreboard.dat",
                WorldTimeFiles.RetrySavedKind.SCHEDULE.key(),StockPlainBossBarsData.KEY,rules,
                WorldTimeFiles.RetrySavedKind.STOPWATCHES.key());
        var payloads=new java.util.LinkedHashMap<String,byte[]>();
        for(var image:metadata.entrySet()){
            if(!image.getKey().startsWith(world))throw new IOException("foreign ordinary mixed metadata");
            String key=world.relativize(image.getKey()).toString().replace('\\','/');
            if(key.equals("level.dat_old"))continue;
            if(!key.equals("level.dat")&&!key.equals(clocks)&&!key.equals(rules))return List.of();
            if(payloads.put(key,image.getValue())!=null)throw new IOException("duplicate ordinary mixed metadata");
        }
        if(!payloads.containsKey("level.dat"))throw new IOException("ordinary mixed level image missing");
        for(var row:rows){
            row.verify();var stage=row.intent();var key=row.kind().key();
            if(!stage.target().equals(world.resolve(key))||stage.temporary().equals(stage.target())||
                    !stage.target().getParent().equals(stage.temporary().getParent()))
                throw new IOException("ordinary mixed ancillary physical target differs");
            byte[] actual;
            try(var input=Files.newInputStream(stage.temporary(),NOFOLLOW_LINKS)){
                actual=AnvilCompression.readBounded(input,256*1024);
            }
            if(!java.util.Arrays.equals(row.intended(),actual)||payloads.put(key,actual)!=null)
                throw new IOException("ordinary mixed staged source differs");
        }
        for(var row:fixed){
            var witness=row.intent();if(witness==null)continue;
            var source=row.source();var key=world.relativize(witness.target()).toString().replace('\\','/');
            var family=RescueJournalRotation.OrdinaryFile.fixed(key);
            if(!witness.target().startsWith(world)||!witness.physical().getParent().equals(witness.target().getParent())||
                    witness.alreadyNamed()!=witness.physical().equals(witness.target())||
                    !source.image().path().equals(witness.target())||
                    witness.alreadyNamed()&&family!=RescueJournalRotation.OrdinaryFile.BOSS)
                throw new IOException("mixed fixed physical source changed");
            var image=WorldTimeFiles.Image.capture(witness.physical());byte[] raw=image.bytes();
            if(raw==null||!java.util.Arrays.equals(raw,row.exact())||payloads.put(key,raw)!=null)
                throw new IOException("mixed fixed staged source changed");
            switch(family){
                case TRADER->{if(!(source instanceof WorldTimeFiles.OrdinaryTraderSource))throw new IOException("foreign trader cut");StockWanderingTraderData.canonical(image);}
                case SCOREBOARD->{if(!(source instanceof WorldTimeFiles.OrdinaryInitialScoreSource))throw new IOException("foreign scoreboard cut");
                    var data=WorldTimeFiles.canonicalInitialScoreData(image);
                    if(!calcite.runtime.StockInitialScoreboardData.packed(data).equals(data))throw new IOException("mixed scoreboard not packed");}
                case BOSS->{if(!(source instanceof WorldTimeFiles.OrdinaryPlainBossSource))throw new IOException("foreign boss cut");StockPlainBossBarsData.canonical(image);}
                case OVERWORLD_RAIDS,END_RAIDS,NETHER_RAIDS->{if(!(source instanceof WorldTimeFiles.OrdinaryEmptyRaidSource))throw new IOException("foreign raids cut");StockEmptyRaidsData.canonical(image);}
                default->throw new IOException("nonfixed mixed row");
            }
        }
        var spatial=new java.util.LinkedHashMap<String,List<RescueJournalFrames.Record>>();
        var identities=new java.util.HashSet<Object>();var spatialKeys=new java.util.HashSet<String>();
        int spatialCount=0;
        for(var ready:pois){
            var cut=ready.source();
            try{ready.verify();}catch(IOException changed){return List.of();}
            if(cut.owner!=this||cut.issued||cut.kind!=OrdinarySpatialCapture.Kind.POI||
                    cut.baseGeneration!=generation||cut.frameTick!=capturedTick||cut.rows.isEmpty())
                throw new IOException("stale mixed POI physical cut");
            for(var identity:ready.identities())if(!identities.add(identity))throw new IOException("aliased mixed POI region");
            String dim=null;
            for(var row:cut.rows){
                String match=null;
                for(var candidate:List.of("overworld","the_end","the_nether"))
                    if(row.key().startsWith("dimensions/minecraft/"+candidate+"/poi/"))match=candidate;
                if(match==null||dim!=null&&!dim.equals(match)||!spatialKeys.add(row.key())||row.tick()!=capturedTick||
                        ++spatialCount>128)throw new IOException("foreign/duplicate mixed POI row");
                dim=match;RescueJournalPlan.validateCheckpointRecord(1,row.key(),row.payload());
            }
            if(spatial.put(dim,cut.rows)!=null)throw new IOException("duplicate mixed POI dimension");
        }
        var terrainRows=new java.util.LinkedHashMap<String,List<RescueJournalFrames.Record>>();
        int terrainCount=0;
        for(var ready:terrain){
            var cut=ready.source();
            try{ready.verify();}catch(IOException changed){return List.of();}
            if(cut.owner!=this||cut.issued||cut.kind!=OrdinarySpatialCapture.Kind.QUEUE||
                    cut.baseGeneration!=generation||cut.frameTick!=capturedTick||cut.rows.size()<2||
                    !identities.add(ready.identity()))throw new IOException("stale/aliased mixed terrain cut");
            String dim=null;
            for(var row:cut.rows){
                String match=null;
                for(var candidate:List.of("overworld","the_end","the_nether"))
                    if(row.key().startsWith("dimensions/minecraft/"+candidate+"/region/"))match=candidate;
                if(match==null||dim!=null&&!dim.equals(match)||!spatialKeys.add(row.key())||++terrainCount>128)
                    throw new IOException("foreign or duplicate mixed terrain row");
                dim=match;
                // Terrain record time belongs to its exact native saved
                // LastUpdate, not the current common frame tick.
                RescueJournalPlan.validateCheckpointRecord(1,row.key(),row.payload());
            }
            terrainRows.computeIfAbsent(dim,ignored->new ArrayList<>()).addAll(cut.rows);
        }
        var entityRows=new java.util.LinkedHashMap<String,List<RescueJournalFrames.Record>>();
        int entityCount=0;
        for(var prepared:entities){
            final OrdinaryEntityIntent intent;
            try{intent=prepared.ready();}catch(IOException changed){return List.of();}
            if(intent==null||intent.issued||intent.journal.owner!=this)throw new IOException("foreign mixed entity intent");
            String dimension=null;
            for(var candidate:List.of("overworld","the_end","the_nether"))
                if(intent.journal.folder.equals("dimensions/minecraft/"+candidate+"/entities"))dimension=candidate;
            if(dimension==null)throw new IOException("unsupported mixed entity dimension");
            for(var identity:prepared.identities())if(!identities.add(identity))throw new IOException("aliased mixed entity region");
            var exact=intent.recordsAt(capturedTick);
            for(var record:exact){
                if(!record.key().startsWith(intent.journal.folder+"/")||!spatialKeys.add(record.key())||++entityCount>16)
                    throw new IOException("duplicate mixed entity record");
                RescueJournalPlan.validateCheckpointRecord(1,record.key(),record.payload());
            }
            if(exact.isEmpty()||entityRows.put(dimension,exact)!=null)throw new IOException("empty or duplicate mixed entity dimension");
            intents.add(intent);
        }
        var records=new ArrayList<RescueJournalFrames.Record>(payloads.size()+spatialCount+terrainCount+entityCount);
        for(var key:keys){
            if(payloads.containsKey(key)){
                var raw=payloads.get(key);RescueJournalPlan.validateCheckpointRecord(1,key,raw);
                records.add(new RescueJournalFrames.Record(1,capturedTick,key,raw));
            }
            // Native save_all traverses dimension saved data before its
            // chunk/POI flushes and only then saves the global level files.
            for(var dimension:List.of("overworld","the_end","the_nether"))
                if(key.equals(StockEmptyRaidsData.key("minecraft:"+dimension))){
                    records.addAll(spatial.getOrDefault(dimension,List.of()));
                    records.addAll(terrainRows.getOrDefault(dimension,List.of()));
                    records.addAll(entityRows.getOrDefault(dimension,List.of()));
                }
        }
        return records;
    }
    enum MixedFamily { PLAYER, POI, TERRAIN, ENTITIES, LEVEL, ANCILLARY }
    static final class MixedEpoch {
        private final StockWorldRescue owner;
        private final RescueJournalRotation.MetadataBase base;
        private final java.util.EnumSet<MixedFamily> accepted=java.util.EnumSet.noneOf(MixedFamily.class);
        private MixedEpoch(StockWorldRescue owner,RescueJournalRotation.MetadataBase base){this.owner=owner;this.base=base;}
    }
    private MixedEpoch activeMixedEpoch;
    private void requireMixedEpoch(MixedEpoch epoch)throws IOException{
        if(epoch==null||epoch.owner!=this||activeMixedEpoch!=epoch)throw new IOException("stale selected mixed epoch receipt");
    }
    synchronized void acceptMixedFamily(MixedEpoch epoch,MixedFamily family)throws IOException{
        if(epoch==null)return;
        requireMixedEpoch(epoch);
        if(!epoch.accepted.add(family))throw new IOException("selected mixed family already accepted");
    }
    synchronized void finishMixedEpoch(MixedEpoch epoch)throws IOException{
        if(epoch==null)return;
        requireMixedEpoch(epoch);
        if(epoch.accepted.size()!=MixedFamily.values().length)throw new IOException("selected mixed physical receipts are incomplete");
        rotation.endMixedBase(epoch.base);activeMixedEpoch=null;
    }
    synchronized boolean verifyMixedClockRules(MixedEpoch epoch,Map<Path,byte[]> images)throws IOException{
        requireMixedEpoch(epoch);
        return rotation.verifyMixedFiles(epoch.base,pendingClockRuleRows(images));
    }
    synchronized RescueJournalRotation.OrdinaryDebt retainMixedDebt(MixedEpoch epoch,RescueJournalRotation.OrdinaryFile family,
            RescueJournalRotation.OrdinaryDebt prior,byte[] intended)throws IOException{
        requireMixedEpoch(epoch);
        return rotation.retainMixedDebt(epoch.base,family,prior,intended);
    }
    record OrdinaryMixedReceipts(List<OrdinarySpatialReceipt> pois,List<OrdinarySpatialReceipt> terrain,List<OrdinaryEntityReceipt> entities,
            List<OrdinaryPlayerReceipt> players,MixedEpoch epoch){}
    synchronized OrdinaryMixedReceipts ordinaryMixedImages(Map<Path,byte[]> metadata,
            List<WorldTimeFiles.OrdinaryReadySavedData> rows,List<WorldTimeFiles.PreparedFixedOrdinary<?>> fixed,
            List<StockJournaledPoiCut.Ready> pois,List<StockTerrainPeriodicCut.MixedReady> terrain,
            List<ItemEntityAnvil.PreparedMixed> entities,long capturedTick,java.util.function.BooleanSupplier beforeAppend)throws IOException{
        return ordinaryMixedImages(metadata,rows,fixed,pois,terrain,entities,List.of(),capturedTick,beforeAppend);
    }
    synchronized OrdinaryMixedReceipts ordinaryMixedImages(Map<Path,byte[]> metadata,
            List<WorldTimeFiles.OrdinaryReadySavedData> rows,List<WorldTimeFiles.PreparedFixedOrdinary<?>> fixed,
            List<StockJournaledPoiCut.Ready> pois,List<StockTerrainPeriodicCut.MixedReady> terrain,
            List<ItemEntityAnvil.PreparedMixed> entities,List<OrdinaryPlayerSaveCut.JournalReady> players,long capturedTick,
            java.util.function.BooleanSupplier beforeAppend)throws IOException{
        if(players.size()>16||capturedTick!=tick)return null;
        var prefix=new ArrayList<RescueJournalFrames.Record>();var keys=new java.util.HashSet<String>();long bytes=0;
        for(var player:players){
            final List<RescueJournalFrames.Record> exact;
            try{exact=player.previewMixed(this,world,capturedTick);}catch(IOException changed){return null;}
            for(var row:exact){
                if(!keys.add(row.key())||(bytes+=row.payload().length)>(16L<<20))return null;
                RescueJournalPlan.validateCheckpointRecord(1,row.key(),row.payload());prefix.add(row);
            }
        }
        var intents=new ArrayList<OrdinaryEntityIntent>();
        var records=ordinaryMixedRecords(metadata,rows,fixed,pois,terrain,entities,intents,capturedTick,!players.isEmpty());
        if(records.isEmpty())return null;
        for(var row:records)if(!keys.add(row.key()))throw new IOException("duplicate mixed roster/world record");
        prefix.addAll(records);
        boolean epochOwner=!players.isEmpty();
        if(epochOwner?(activeMixedEpoch!=null||generation==Long.MAX_VALUE||!rotation.ordinaryMixedEpochRoom(prefix)):
                !rotation.ordinaryMixedRoom(prefix))return null;
        if(!beforeAppend.getAsBoolean())return null;
        for(var player:players)player.claim(this,world);
        for(var ready:pois)ready.source().issued=true;
        for(var ready:terrain)ready.source().issued=true;
        for(var intent:intents)intent.issued=true;
        long frameGeneration=generation;
        var entries=prefix.stream().map(r->new RescueJournalRotation.Entry(r,frameGeneration,true)).toList();
        MixedEpoch epoch=null;
        if(epochOwner){
            var levelImage=metadata.get(world.resolve("level.dat"));
            var base=rotation.appendOrdinaryMixedEpoch(capturedTick,entries,generation+1,SavedWorldWritePlan.digest(levelImage));
            if(base!=null){generation++;epoch=new MixedEpoch(this,base);activeMixedEpoch=epoch;}
        }else rotation.appendOrdinaryMixed(capturedTick,entries);
        var entityReceipts=new ArrayList<OrdinaryEntityReceipt>();
        for(var intent:intents)entityReceipts.add(new OrdinaryEntityReceipt(intent,frameGeneration,capturedTick,intent.recordsAt(capturedTick)));
        return new OrdinaryMixedReceipts(pois.stream().map(ready->new OrdinarySpatialReceipt(ready,capturedTick,ready.source().rows)).toList(),
                terrain.stream().map(ready->new OrdinarySpatialReceipt(ready,capturedTick,ready.source().rows)).toList(),List.copyOf(entityReceipts),
                players.stream().map(player->new OrdinaryPlayerReceipt(player,frameGeneration)).toList(),epoch);
    }
    synchronized RescueJournalRotation.OrdinaryDebt retainFixedDebt(RescueJournalRotation.OrdinaryFile family,
            RescueJournalRotation.OrdinaryDebt prior,byte[] exact)throws IOException{return rotation.retainFixedDebt(family,prior,exact);}
    synchronized boolean verifyFixedDebt(RescueJournalRotation.OrdinaryFile family,RescueJournalRotation.OrdinaryDebt debt,
            byte[] exact)throws IOException{return rotation.verifyFixedDebt(family,debt,exact);}

    synchronized List<RescueJournalRotation.OwedFamily> ordinaryOwedFamilies(){return rotation.owedFamilies();}
    synchronized RescueJournalRotation.OrdinaryDebt retainLevelDebt(RescueJournalRotation.OrdinaryDebt prior,
            RescueJournalRotation.MetadataBase base,byte[] exact)throws IOException{return rotation.retainLevelDebt(prior,base,exact);}
    synchronized boolean verifyLevelDebt(RescueJournalRotation.OrdinaryDebt debt,RescueJournalRotation.MetadataBase base,
            byte[] exact)throws IOException{return rotation.verifyLevelDebt(debt,base,exact);}
    synchronized RescueJournalRotation.OrdinaryDebt retainSavedDebt(WorldTimeFiles.RetrySavedKind kind,
            RescueJournalRotation.OrdinaryDebt prior,byte[] exact)throws IOException{return rotation.retainSavedDebt(kind,prior,exact);}
    synchronized boolean verifySavedDebt(WorldTimeFiles.RetrySavedKind kind,RescueJournalRotation.OrdinaryDebt debt,
            byte[] exact)throws IOException{return rotation.verifySavedDebt(kind,debt,exact);}
    synchronized void acceptOrdinaryDebt(RescueJournalRotation.OrdinaryFile family,RescueJournalRotation.OrdinaryDebt debt,
            WorldTimeFiles.Image accepted)throws IOException{
        var target=world.resolve(family.key);
        if(!accepted.path().equals(target)||accepted.bytes()==null)
            throw new IOException("ordinary debt accepted a different physical target");
        var physical=WorldTimeFiles.Image.capture(target);
        if(!java.util.Arrays.equals(physical.bytes(),accepted.bytes()))
            throw new IOException("ordinary debt physical receipt changed");
        rotation.acceptDebt(family,debt,physical.bytes());
    }
    /** Append only the proved previous receipt's newest typed replacement;
     * an existing exact held base stays unnamed until physical acceptance. */
    synchronized void pendingLevelImage(RescueJournalRotation.MetadataBase base,byte[] previous,byte[] intended,long capturedTick)throws IOException{
        RescueJournalPlan.validateTimedFile("level.dat",intended);
        if(base!=null){
            var record=new RescueJournalFrames.Record(1,capturedTick,"level.dat",intended);
            rotation.appendHeldPendingLevel(base,capturedTick,new RescueJournalRotation.Entry(record,generation,true),previous);
            return;
        }
        if(!rotation.verifyPendingLevel(previous))throw new IOException("pending level cannot cross held journal base");
        if(!java.util.Arrays.equals(previous,intended)){
            var record=new RescueJournalFrames.Record(1,capturedTick,"level.dat",intended);
            if(!rotation.append(capturedTick,List.of(new RescueJournalRotation.Entry(record,generation,true))))
                throw new IOException("newest pending level journal receipt missing");
        }
        if(!rotation.verifyPendingLevel(intended))throw new IOException("newest pending level source cannot cross held journal base");
    }

    private Map<String,byte[]> pendingClockRuleRows(Map<Path,byte[]> images)throws IOException{
        var rows=new java.util.LinkedHashMap<String,byte[]>();
        for(var image:images.entrySet()){
            if(image.getKey().equals(world.resolve("level.dat_old")))continue;
            if(!image.getKey().startsWith(world))throw new IOException("pending named metadata target outside world");
            String key=world.relativize(image.getKey()).toString().replace('\\','/');
            if(!key.equals("level.dat")&&!key.equals("data/minecraft/world_clocks.dat")&&!key.equals("data/minecraft/game_rules.dat"))
                throw new IOException("unsupported pending named metadata target");
            RescueJournalPlan.validateTimedFile(key,image.getValue());
            rows.put(key,image.getValue());
        }
        if(rows.size()<2||rows.size()>3||!rows.containsKey("level.dat")||!images.containsKey(world.resolve("level.dat_old")))
            throw new IOException("incomplete pending named metadata cut");
        return rows;
    }

    synchronized void pendingClockRuleImages(byte[] previous,Map<Path,byte[]> images,long capturedTick)throws IOException{
        var rows=pendingClockRuleRows(images);
        if(!rotation.verifyPendingLevel(previous))throw new IOException("pending named clock/rule cut cannot cross a held base");
        var entries=new ArrayList<RescueJournalRotation.Entry>(rows.size());
        rows.forEach((key,raw)->entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,capturedTick,key,raw),generation,true)));
        if(!rotation.append(capturedTick,List.copyOf(entries))||!rotation.verifyPendingClockRules(rows))
            throw new IOException("newest pending named clock/rule receipt missing");
    }

    synchronized boolean verifyPendingClockRuleImages(Map<Path,byte[]> images)throws IOException{
        return rotation.verifyPendingClockRules(pendingClockRuleRows(images));
    }

    /** Exact typed ordinary player family. Only the actual held primary
     * stage can issue Ready; CRC-only duplicate metadata is not a durable
     * receipt for its exact family. No mixed save or player admission here. */
    static final class OrdinaryPlayerReceipt {
        private final OrdinaryPlayerSaveCut.JournalReady ready;
        private final long generation;
        private OrdinaryPlayerReceipt(OrdinaryPlayerSaveCut.JournalReady ready,long generation){
            this.ready=ready;this.generation=generation;
        }
        void require(OrdinaryPlayerSaveCut.JournalReady expected)throws IOException{
            if(ready!=expected)throw new IOException("ordinary player durable journal receipt belongs to another cut");
        }
        long generation(){return generation;}
    }
    synchronized OrdinaryPlayerReceipt appendOrdinaryPlayer(OrdinaryPlayerSaveCut.JournalReady ready)throws IOException{
        var records=ready.claim(this,world);
        var at=generation;
        if(!rotation.append(ready.tick(),records.stream().map(r->new RescueJournalRotation.Entry(r,at,true)).toList()))
            throw new IOException("ordinary player durable journal receipt missing");
        return new OrdinaryPlayerReceipt(ready,at);
    }

    /** Current already-reserved ordinary players and selected ordinary
     * level files. In this separate active-roster cut no peer-free owner
     * is borrowed. Each family lends its actual held physical stage. */
    synchronized List<OrdinaryPlayerReceipt> ordinaryMixedPlayers(List<OrdinaryPlayerSaveCut.JournalReady> players,
            Map<Path,byte[]> metadata,long savedTick,Runnable beforeAppend)throws IOException{
        if(players.isEmpty()||players.size()>16||savedTick!=tick)return null;
        var rows=new ArrayList<RescueJournalFrames.Record>();var seen=new java.util.HashSet<String>();
        long bytes=0;
        for(var player:players){
            final List<RescueJournalFrames.Record> exact;
            try{exact=player.previewMixed(this,world,savedTick);}catch(IOException stale){return null;}
            for(var row:exact){
                if(!seen.add(row.key())||(bytes+=row.payload().length)>(16L<<20))return null;
                RescueJournalPlan.validateCheckpointRecord(1,row.key(),row.payload());rows.add(row);
            }
        }
        var level=new java.util.LinkedHashMap<String,byte[]>();
        for(var image:metadata.entrySet()){
            if(!image.getKey().startsWith(world))return null;
            var key=world.relativize(image.getKey()).toString().replace('\\','/');
            if(key.equals("level.dat_old"))continue;
            if(!List.of("level.dat","data/minecraft/world_clocks.dat","data/minecraft/game_rules.dat").contains(key))return null;
            level.put(key,image.getValue());
        }
        if(!level.containsKey("level.dat"))return null;
        for(var key:List.of("level.dat","data/minecraft/world_clocks.dat","data/minecraft/game_rules.dat"))if(level.containsKey(key)){
            var raw=level.get(key);RescueJournalPlan.validateCheckpointRecord(1,key,raw);
            rows.add(new RescueJournalFrames.Record(1,savedTick,key,raw));
        }
        if(!rotation.ordinaryMixedRoom(rows))return null;
        beforeAppend.run();for(var player:players)player.claim(this,world);
        rotation.appendOrdinaryMixed(savedTick,rows.stream().map(r->new RescueJournalRotation.Entry(r,generation,true)).toList());
        return players.stream().map(player->new OrdinaryPlayerReceipt(player,generation)).toList();
    }

    /** The saver keeps a player's NBT, statistics and advancements together, in this order. */
    synchronized void playerCheckpoint(UUID id,byte[] nbt,byte[] statistics,byte[] advancements,long savedTick)throws IOException{
        var records=new ArrayList<RescueJournalFrames.Record>(3);
        records.add(new RescueJournalFrames.Record(1,savedTick,"players/data/"+id+".dat",nbt));
        if(statistics!=null)records.add(new RescueJournalFrames.Record(1,savedTick,"players/stats/"+id+".json",statistics));
        if(advancements!=null)records.add(new RescueJournalFrames.Record(1,savedTick,"players/advancements/"+id+".json",advancements));
        append(savedTick,records);
    }

    synchronized void files(List<WorldTimeFiles.Staged> staged) throws IOException {
        var records=new ArrayList<RescueJournalFrames.Record>();
        for(var file:staged) {
            if(!file.target().startsWith(world))throw new IOException("journal target outside world");
            String key=world.relativize(file.target()).toString().replace('\\','/');
            if(!key.equals("level.dat") && !((key.startsWith("data/")||key.startsWith("dimensions/"))
                    &&key.endsWith(".dat")))continue;
            byte[] bytes;
            try(var in=Files.newInputStream(file.temporary(),NOFOLLOW_LINKS)) {
                bytes=AnvilCompression.readBounded(in,AnvilCompression.MAX_COMPRESSED_BYTES);
            }
            records.add(new RescueJournalFrames.Record(1,tick,key,bytes));
        }
        append(records);
    }

    // Journal the already captured immutable metadata images before the
    // target writer is allowed to advance. Only the owned world paths qualify.
    synchronized RescueJournalRotation.MetadataBase metadataImages(java.util.Map<Path,byte[]> images,long capturedTick)throws IOException {
        return metadataImages(images,capturedTick,false);
    }
    synchronized RescueJournalRotation.MetadataBase metadataImages(java.util.Map<Path,byte[]> images,long capturedTick,boolean exactOrdinaryLevel)throws IOException {
        var records=new ArrayList<RescueJournalFrames.Record>();
        String levelHash=null;
        for(var image:images.entrySet()){
            if(!image.getKey().startsWith(world))throw new IOException("journal target outside world");
            String key=world.relativize(image.getKey()).toString().replace('\\','/');
            if(!key.equals("level.dat")&&!((key.startsWith("data/")||key.startsWith("dimensions/"))&&key.endsWith(".dat")))continue;
            if(key.equals("level.dat"))levelHash=SavedWorldWritePlan.digest(image.getValue());
            records.add(new RescueJournalFrames.Record(1,capturedTick,key,image.getValue()));
        }
        if(generation==Long.MAX_VALUE)throw new IOException("stock rescue generation exhausted");
        var base=rotation.appendMetadataBase(capturedTick,records.stream()
                .map(r->new RescueJournalRotation.Entry(r,generation,false)).toList(),generation+1,levelHash,exactOrdinaryLevel);
        if(base!=null)generation++;
        return base;
    }

    synchronized void endMetadataBase(RescueJournalRotation.MetadataBase base)throws IOException{
        rotation.endMetadataBase(base);
    }

    synchronized void terrain(String folder, ChunkPos pos, NbtCodec.CompoundTag root, byte[] bytes) throws IOException {
        long savedTick=RescueJournalPlan.terrainTime(pos,root.children());
        var payload = compressed(AnvilCompression.DEFLATE.compress(bytes));
        append(List.of(new RescueJournalFrames.Record(1, savedTick, spatial(folder, pos), payload)));
    }

    record TerrainImage(ChunkPos position,NbtCodec.CompoundTag root,byte[] deflate){
        TerrainImage {deflate=deflate.clone();}
        @Override public byte[] deflate(){return deflate.clone();}
    }

    String managedJournalIdentity(){return SavedWorldWritePlan.digest(journalDirectory.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}

    /** A same-region managed Anvil cut, forced as one durable journal batch before
     * any physical publication. No provider call, arbitrary path, or silent dedup. */
    synchronized void managedTerrainBatch(Path region,List<TerrainImage> images,long savedTick)throws IOException{
        if(!region.startsWith(world)||!region.getFileName().toString().equals("region")||
                !world.relativize(region).startsWith("dimensions")||images.size()!=1&&images.size()!=9)
            throw new IOException("invalid managed terrain journal batch");
        var records=new ArrayList<RescueJournalRotation.Entry>();
        var seen=new java.util.HashSet<ChunkPos>();
        for(var image:images){
            if(!seen.add(image.position))throw new IOException("duplicate managed terrain journal row");
            var status=image.root.children().get("status");
            if(!new NbtCodec.StringTag(images.size()==1?"minecraft:full":"minecraft:initialize_light").equals(status))
                throw new IOException("unexpected managed terrain journal stage");
            long at=RescueJournalPlan.terrainTime(image.position,image.root.children());
            var key=spatial(world.relativize(region).toString().replace('\\','/'),image.position);
            var payload=compressed(image.deflate);
            RescueJournalPlan.validateCheckpointRecord(1,key,payload);
            records.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,at,key,payload),generation,true));
        }
        if(!rotation.append(savedTick,records))throw new IOException("managed terrain journal durable receipt missing");
    }

    /** One exact private resident checkpoint: native local saved clock
     * and its one entity image become durable together before either file.
     * The managed owner validates its precise namespace, roster and clock. */
    synchronized void managedResidentCheckpoint(String folder,ChunkPos position,byte[] entity,byte[] clock,long savedTick)throws IOException{
        if(!folder.startsWith("dimensions/")||entity==null||clock==null)
            throw new IOException("invalid managed resident metadata batch");
        String entityKey=spatial(folder+"/entities",position),clockKey=folder+"/data/minecraft/world_border.dat";
        byte[] encoded=compressed(entity);
        RescueJournalPlan.validateCheckpointRecord(1,entityKey,encoded);
        RescueJournalPlan.validateCheckpointRecord(1,clockKey,clock);
        var entries=List.of(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,savedTick,entityKey,encoded),generation,true),
                new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,savedTick,clockKey,clock),generation,true));
        if(!rotation.append(savedTick,entries))throw new IOException("managed resident clock checkpoint lacks durable receipt");
    }

    /** Native ordinary managed entity-storage batch, including exact
     * cleared slots and optional local clock; all records forced together. */
    synchronized void managedOrdinaryCheckpoint(String folder,Map<ChunkPos,byte[]> images,byte[] clock,long savedTick)throws IOException{
        managedOrdinaryCheckpoint(folder,images,clock,Map.of(),savedTick);
    }
    synchronized void managedOrdinaryCheckpoint(String folder,Map<ChunkPos,byte[]> images,byte[] clock,Map<ChunkPos,TerrainImage> terrain,long savedTick)throws IOException{
        if(!folder.startsWith("dimensions/")||images.isEmpty()&&clock==null&&terrain.isEmpty())throw new IOException("invalid ordinary managed checkpoint");
        var entries=new ArrayList<RescueJournalRotation.Entry>();
        for(var row:terrain.entrySet()){
            var image=row.getValue();if(!row.getKey().equals(image.position())||!new NbtCodec.StringTag("minecraft:full").equals(image.root().children().get("status")))
                throw new IOException("invalid adopted terrain checkpoint");
            String key=spatial(folder+"/region",row.getKey());byte[] payload=compressed(image.deflate());
            long time=RescueJournalPlan.terrainTime(row.getKey(),image.root().children());
            RescueJournalPlan.validateCheckpointRecord(1,key,payload);
            entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,time,key,payload),generation,true));
        }
        for(var image:images.entrySet()){
            String key=spatial(folder+"/entities",image.getKey());
            byte[] payload=image.getValue()==null?new byte[0]:compressed(image.getValue());
            RescueJournalPlan.validateCheckpointRecord(1,key,payload);
            entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,savedTick,key,payload),generation,true));
        }
        if(clock!=null){
            String key=folder+"/data/minecraft/world_border.dat";RescueJournalPlan.validateCheckpointRecord(1,key,clock);
            entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,savedTick,key,clock),generation,true));
        }
        if(!rotation.append(savedTick,entries))throw new IOException("ordinary managed checkpoint lacks durable receipt");
    }
    synchronized long captureTerrainGeneration(){return generation;}

    /** The exact already encoded ordinary region batch, before its actual
     * header/body commit. A held worker cannot cross a newer journal base. */
    record TerrainBatchReceipt(long generation,List<RescueJournalFrames.Record> records){
        TerrainBatchReceipt{records=List.copyOf(records);}
    }

    synchronized TerrainBatchReceipt terrainBatch(String folder,List<TerrainImage> images,long savedTick,long acceptedGeneration)throws IOException{
        if(generation!=acceptedGeneration)throw new IOException("staged terrain region crossed a rescue base");
        var records=new ArrayList<RescueJournalFrames.Record>(images.size());
        for(var image:images)records.add(new RescueJournalFrames.Record(1,RescueJournalPlan.terrainTime(image.position,image.root.children()),
                spatial(folder,image.position),compressed(image.deflate)));
        append(savedTick,records);
        return new TerrainBatchReceipt(acceptedGeneration,records);
    }

    /**
     * Exact pre-append native spatial source. Rows and their payloads are
     * immutable; no file, MCA descriptor, holder or dirty state is acquired
     * here. This is a journal source only, never a physical write receipt.
     * Only the current scalar writers can dispatch it, under the original
     * physical preflight and this journal's monitor. A later coordinated
     * saver can inspect the rows but cannot publish an old cut by itself.
     */
    static final class OrdinarySpatialCapture {
        private enum Kind { QUEUE, POI }
        private final StockWorldRescue owner;
        private final Kind kind;
        private final long frameTick,baseGeneration;
        private final List<RescueJournalFrames.Record> rows;
        private boolean issued;
        private OrdinarySpatialCapture(StockWorldRescue owner,Kind kind,long frameTick,List<RescueJournalFrames.Record> rows){
            this.owner=owner;this.kind=kind;this.frameTick=frameTick;
            this.baseGeneration=owner.generation;this.rows=List.copyOf(rows);
        }
        long frameTick(){return frameTick;}
        long baseGeneration(){return baseGeneration;}
        List<RescueJournalFrames.Record> records(){return rows;}
    }

    /** Only the two actual physical owners can make these witnesses. An
     * inspection-only captured prefix is never sufficient to append it. */
    sealed interface OrdinarySpatialReady permits SavedWorldStart.QueueJournalReady,StockJournaledPoiCut.Ready,StockTerrainPeriodicCut.MixedReady {
        OrdinarySpatialCapture source();
    }
    static final class OrdinarySpatialReceipt {
        private final OrdinarySpatialReady ready;
        private final long tick;
        private final List<RescueJournalFrames.Record> rows;
        private OrdinarySpatialReceipt(OrdinarySpatialReady ready,long tick,List<RescueJournalFrames.Record> rows){
            this.ready=ready;this.tick=tick;this.rows=rows;
        }
        void require(OrdinarySpatialReady expected)throws IOException{
            if(ready!=expected)throw new IOException("ordinary spatial receipt belongs to another physical cut");
        }
        TerrainBatchReceipt terrain(SavedWorldStart.QueueJournalReady expected)throws IOException{
            require(expected);return new TerrainBatchReceipt(ready.source().baseGeneration,rows);
        }
        long frameTick(){return tick;}
    }

    synchronized OrdinarySpatialReceipt appendOrdinarySpatial(OrdinarySpatialReady ready)throws IOException{
        var cut=ready.source();
        if(ready instanceof StockTerrainPeriodicCut.MixedReady)throw new IOException("mixed terrain requires its common frame");
        boolean poi=ready instanceof StockJournaledPoiCut.Ready;
        if(cut.owner!=this||cut.issued||cut.baseGeneration!=generation
                ||poi!=(cut.kind==OrdinarySpatialCapture.Kind.POI))
            throw new IOException("stale, foreign or issued ordinary spatial journal cut");
        cut.issued=true; // never retry an uncertain write from this physical witness
        // Queue frame time is the staged save tick; each row owns its own
        // LastUpdate. POIs have no terrain clock: native Save.Poi uses
        // the actual journal operation's tick for both frame and rows.
        long frame=poi?tick:cut.frameTick;
        var rows=poi&&frame!=cut.frameTick?cut.rows.stream().map(r->
                new RescueJournalFrames.Record(1,frame,r.key(),r.payload())).toList():cut.rows;
        // Queue compression/NBT validation stays on the physical worker,
        // not the live holder thread which sealed the already encoded bytes.
        if(!poi)for(var r:rows)RescueJournalPlan.validateCheckpointRecord(1,r.key(),r.payload());
        if(!rotation.append(frame,rows.stream().map(r->new RescueJournalRotation.Entry(r,generation,true)).toList()))
            throw new IOException("ordinary spatial durable journal receipt missing");
        return new OrdinarySpatialReceipt(ready,frame,rows);
    }

    synchronized OrdinarySpatialCapture captureOrdinaryQueue(String folder,List<TerrainImage> images,long savedTick,long acceptedGeneration)throws IOException{
        var cut=stageOrdinaryQueue(folder,images,savedTick,acceptedGeneration);
        for(var r:cut.rows)RescueJournalPlan.validateCheckpointRecord(1,r.key(),r.payload());
        return cut;
    }

    /** Freeze the existing canonical scheduled-queue batch on its owner.
     * No second compress/decode, append, or physical acceptance here. */
    synchronized OrdinarySpatialCapture stageOrdinaryQueue(String folder,List<TerrainImage> images,long savedTick,long acceptedGeneration)throws IOException{
        if(generation!=acceptedGeneration||!java.util.Set.of("dimensions/minecraft/overworld/region",
                "dimensions/minecraft/the_nether/region","dimensions/minecraft/the_end/region").contains(folder)
                ||images.size()<2||images.size()>calcite.runtime.TicketedStockChunks.Storage.REGION_PASS_LIMIT)
            throw new IOException("invalid ordinary stock queue journal family");
        var first=images.getFirst().position();var seen=new java.util.HashSet<ChunkPos>();
        var records=new ArrayList<RescueJournalFrames.Record>(images.size());long bytes=0;
        for(var image:images){
            var at=image.position();var packed=image.deflate;
            if(at.regionX()!=first.regionX()||at.regionZ()!=first.regionZ()||!seen.add(at)||packed.length==0
                    ||(packed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256
                    ||(bytes+=packed.length)>(16L<<20))throw new IOException("invalid ordinary queue journal row");
            var key=spatial(folder,at);var payload=compressed(packed);
            records.add(new RescueJournalFrames.Record(1,RescueJournalPlan.terrainTime(at,image.root.children()),key,payload));
        }
        return new OrdinarySpatialCapture(this,OrdinarySpatialCapture.Kind.QUEUE,savedTick,records);
    }

    synchronized void generated(String folder, ChunkPos pos, ChunkNbtDocument document, byte[] bytes,
                                List<NbtCodec.CompoundTag> entities) throws IOException {
        long savedTick=RescueJournalPlan.terrainTime(pos,document.tag().children());
        var records = new ArrayList<RescueJournalFrames.Record>();
        records.add(new RescueJournalFrames.Record(1, savedTick, spatial(folder+"/region",pos),
                compressed(AnvilCompression.DEFLATE.compress(bytes))));
        if (!entities.isEmpty()) {
            var root=EntityChunkData.writeCurrent(pos,entities);
            byte[] nbt=NbtCodec.writeNamed(new NbtCodec.Named("",root));
            records.add(new RescueJournalFrames.Record(1, savedTick, spatial(folder+"/entities",pos),
                    compressed(AnvilCompression.DEFLATE.compress(nbt))));
        }
        append(records);
    }

    /** Commit the exact two preflighted replacement images in one checksummed journal frame. */
    synchronized void finishProto(String folder,ChunkPos pos,NbtCodec.CompoundTag terrain,byte[] terrainDeflate,
                                  byte[] entityDeflate)throws IOException {
        long savedTick=RescueJournalPlan.terrainTime(pos,terrain.children());
        append(List.of(new RescueJournalFrames.Record(1,savedTick,spatial(folder+"/region",pos),compressed(terrainDeflate)),
                new RescueJournalFrames.Record(1,tick,spatial(folder+"/entities",pos),compressed(entityDeflate))));
    }

    /** Native Save.Data of the canonical ordinary peer-free trader bank. */
    synchronized void ordinaryTraderData(WorldTimeFiles.Staged stage,byte[] exact)throws IOException{
        String key="data/minecraft/wandering_trader.dat";Path expected=world.resolve(key);
        if(!stage.target().equals(expected)||stage.temporary().equals(expected)
                ||!stage.temporary().getParent().equals(expected.getParent()))
            throw new IOException("ordinary wandering trader journal target changed");
        var image=WorldTimeFiles.Image.capture(stage.temporary());
        if(image.bytes()==null||!java.util.Arrays.equals(image.bytes(),exact))
            throw new IOException("ordinary wandering trader exact staged source differs");
        StockWanderingTraderData.canonical(image);
        RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("ordinary wandering trader durable journal receipt missing");
    }

    /** Native Save.DimensionData of an actual canonical empty raids bank. */
    synchronized void ordinaryEmptyRaids(String dimension,WorldTimeFiles.Staged stage,byte[] exact)throws IOException{
        String key=StockEmptyRaidsData.key(dimension);Path expected=world.resolve(key);
        if(!stage.target().equals(expected)||stage.temporary().equals(expected)
                ||!stage.temporary().getParent().equals(expected.getParent()))
            throw new IOException("empty raids journal target changed");
        var image=WorldTimeFiles.Image.capture(stage.temporary());
        if(image.bytes()==null||!java.util.Arrays.equals(image.bytes(),exact))
            throw new IOException("empty raids exact staged source differs");
        StockEmptyRaidsData.canonical(image);
        RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("empty raids durable journal receipt missing");
    }

    /** Native Save.Data only for the exact canonical plaintext boss bank. */
    synchronized void ordinaryPlainBossData(WorldTimeFiles.OrdinaryPlainBossWitness witness,byte[] exact)throws IOException{
        String key=StockPlainBossBarsData.KEY;Path expected=world.resolve(key);
        if(!witness.target().equals(expected)||!witness.physical().getParent().equals(expected.getParent())
                ||witness.alreadyNamed()!=witness.physical().equals(expected))
            throw new IOException("plaintext boss journal target changed");
        var image=WorldTimeFiles.Image.capture(witness.physical());
        if(image.bytes()==null||!java.util.Arrays.equals(image.bytes(),exact))
            throw new IOException("plaintext boss exact physical source differs");
        StockPlainBossBarsData.canonical(image);
        RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("plaintext boss durable journal receipt missing");
    }

    /** Native Save.Data of only the bounded initial dummy scoreboard. */
    synchronized void ordinaryInitialScoreboard(WorldTimeFiles.Staged stage,byte[] exact)throws IOException{
        String key="data/minecraft/scoreboard.dat";Path expected=world.resolve(key);
        if(!stage.target().equals(expected)||stage.temporary().equals(expected)
                ||!stage.temporary().getParent().equals(expected.getParent()))
            throw new IOException("initial scoreboard journal target changed");
        var image=WorldTimeFiles.Image.capture(stage.temporary());
        if(image.bytes()==null||!java.util.Arrays.equals(image.bytes(),exact))
            throw new IOException("initial scoreboard exact stage differs");
        var data=WorldTimeFiles.canonicalInitialScoreData(image);
        if(!calcite.runtime.StockInitialScoreboardData.packed(data).equals(data))
            throw new IOException("initial scoreboard stage is not native packed");
        RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("initial scoreboard durable journal receipt missing");
    }

    /** Native Save.DimensionData of only the exact existing terminal
     * forced/portal bank. Never a new ticket or an alternative path. */
    synchronized void ordinaryClosingTickets(String dimension,WorldTimeFiles.Staged stage,byte[] exact)throws IOException{
        String key=StockClosingTicketData.key(dimension);Path expected=world.resolve(key);
        if(!stage.target().equals(expected)||stage.temporary().equals(expected)
                ||!stage.temporary().getParent().equals(expected.getParent()))
            throw new IOException("closing ticket journal target changed");
        var image=WorldTimeFiles.Image.capture(stage.temporary());
        if(image.bytes()==null||!java.util.Arrays.equals(image.bytes(),exact))
            throw new IOException("closing ticket exact staged bytes differ");
        StockClosingTicketData.canonical(image);
        RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true);
        if(!rotation.append(tick,List.of(entry)))throw new IOException("closing ticket durable journal receipt missing");
    }

    /** Exact ordinary already-owned canonical map files, not allocation,
     * provider records or a generic saved-data path. The actual forced stage
     * images of the whole captured dirty prefix are the durable intent. */
    synchronized void ordinaryMapBatch(List<WorldTimeFiles.Image> images)throws IOException{
        if(images.isEmpty()||images.size()>32)throw new IOException("invalid ordinary stock map journal family");
        var directory=world.resolve("data/minecraft/maps");var keys=new java.util.HashSet<String>();
        var entries=new ArrayList<RescueJournalRotation.Entry>(images.size());long bytes=0;
        for(var image:images){
            if(!directory.equals(image.path().getParent())||image.bytes()==null
                    ||!image.path().getFileName().toString().matches("(0|[1-9][0-9]{0,9})\\.dat")
                    ||(bytes+=image.bytes().length)>(8L<<20))throw new IOException("invalid ordinary stock map journal row");
            String name=image.path().getFileName().toString();
            try{Integer.parseInt(name.substring(0,name.length()-4));}
            catch(NumberFormatException invalid){throw new IOException("ordinary stock map ID outside range",invalid);}
            String key="data/minecraft/maps/"+name;
            if(!keys.add(key))throw new IOException("duplicate ordinary stock map journal row");
            RescueJournalPlan.validateCheckpointRecord(1,key,image.bytes());
            entries.add(new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key,image.bytes()),generation,true));
        }
        if(!rotation.append(tick,entries))throw new IOException("ordinary map durable journal receipt missing");
    }

    /** Native Save.Poi: the actual bounded ordinary validated repair cut
     * hands its exact already packed spatial rows before any region write. */
    synchronized OrdinarySpatialCapture captureOrdinaryPoi(String folder,List<AnvilRegionFile.EncodedChunk> rows)throws IOException{
        if(!java.util.Set.of("dimensions/minecraft/overworld/poi","dimensions/minecraft/the_nether/poi",
                "dimensions/minecraft/the_end/poi").contains(folder)||rows.isEmpty()||rows.size()>128)
            throw new IOException("invalid ordinary stock POI journal family");
        var seen=new java.util.HashSet<ChunkPos>();var records=new ArrayList<RescueJournalFrames.Record>(rows.size());
        long bytes=0;
        for(var row:rows){
            if(row.packed().length==0||(row.packed().length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256
                    ||!seen.add(row.position())||(bytes+=row.packed().length)>(16L<<20))
                throw new IOException("invalid ordinary stock POI journal row");
            var key=spatial(folder,row.position());var payload=compressed(row.packed());
            RescueJournalPlan.validateCheckpointRecord(1,key,payload);
            // Do not infer a complete source from CRC-only duplicate metadata.
            // Strictly require the durable receipt of this entire captured cut.
            records.add(new RescueJournalFrames.Record(1,tick,key,payload));
        }
        return new OrdinarySpatialCapture(this,OrdinarySpatialCapture.Kind.POI,tick,records);
    }

    /** Actual already-owned direct workstation insertion. Same stock
     * terrain and POI spatial codecs in one exact durable receipt, before
     * either existing inline file publishes; no arbitrary mixed family. */
    synchronized void ordinaryWorkstationAddition(String folder,ChunkPos pos,NbtCodec.CompoundTag root,
                                                  byte[] terrain,byte[] poi)throws IOException{
        if(!java.util.Set.of("dimensions/minecraft/overworld","dimensions/minecraft/the_nether",
                "dimensions/minecraft/the_end").contains(folder)
                ||terrain.length==0||poi.length==0
                ||(terrain.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256
                ||(poi.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)
            throw new IOException("invalid ordinary workstation journal family");
        var terrainKey=spatial(folder+"/region",pos);
        var poiKey=spatial(folder+"/poi",pos);
        var terrainPayload=compressed(terrain);var poiPayload=compressed(poi);
        RescueJournalPlan.validateCheckpointRecord(1,terrainKey,terrainPayload);
        RescueJournalPlan.validateCheckpointRecord(1,poiKey,poiPayload);
        var records=List.of(
                new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,
                        RescueJournalPlan.terrainTime(pos,root.children()),terrainKey,terrainPayload),generation,true),
                new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,poiKey,poiPayload),generation,true));
        if(!rotation.append(tick,records))throw new IOException("ordinary workstation durable journal receipt missing");
    }

    /** One typed ordinary stock chest consumption. Its complete held
     * same-MCA source/receiver terrain/queue rows, and where zero-seed
     * the exact forced named RNG stage, form one recoverable frame. */
    synchronized boolean ordinaryPendingChestColumns(String folder,List<TerrainImage> terrain,
            WorldTimeFiles.PendingChestSequenceStage rng,long savedTick,long acceptedGeneration,
            Runnable beforeAppend)throws IOException{
        if(!java.util.Set.of("dimensions/minecraft/overworld","dimensions/minecraft/the_nether",
                "dimensions/minecraft/the_end").contains(folder)||terrain.isEmpty()||terrain.size()>3||
                rng==null&&terrain.size()<2||savedTick!=tick||acceptedGeneration!=generation)
            throw new IOException("foreign stock pending chest frame");
        var rows=new ArrayList<RescueJournalFrames.Record>();
        var first=terrain.getFirst().position();
        var positions=new java.util.HashSet<ChunkPos>();
        for(var row:terrain){
            var at=row.position();var data=row.deflate();
            if(!positions.add(at)||at.regionX()!=first.regionX()||at.regionZ()!=first.regionZ()||data.length==0||
                    (data.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)
                throw new IOException("foreign chest receiver region");
            var key=spatial(folder+"/region",at);var packed=compressed(data);
            RescueJournalPlan.validateCheckpointRecord(1,key,packed);
            rows.add(new RescueJournalFrames.Record(1,RescueJournalPlan.terrainTime(at,row.root().children()),key,packed));
        }
        if(rng!=null){
            var intent=rng.intent();var key=WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES.key();
            if(!intent.target().equals(world.resolve(key))||intent.temporary().equals(intent.target())||
                    !intent.temporary().getParent().equals(intent.target().getParent()))
                throw new IOException("stock pending chest sequence physical target differs");
            rng.verify();byte[] raw;
            try(var in=Files.newInputStream(intent.temporary(),NOFOLLOW_LINKS)){raw=AnvilCompression.readBounded(in,256*1024);}
            if(!java.util.Arrays.equals(raw,rng.intended()))throw new IOException("stock pending chest staged sequence differs");
            RescueJournalPlan.validateCheckpointRecord(1,key,raw);
            rows.add(new RescueJournalFrames.Record(1,savedTick,key,raw));
        }
        if(!rotation.ordinaryMixedRoom(rows))return false;
        beforeAppend.run();
        rotation.appendOrdinaryMixed(savedTick,rows.stream().map(record->new RescueJournalRotation.Entry(record,generation,true)).toList());
        return true;
    }

    /**
     * This typed journal belongs only to the ordinary stock entity store.
     * Private managed/coupled saves and caller-supplied callbacks retain
     * their existing separate publication paths.
     */
    OrdinaryEntityJournal ordinaryEntityJournal(String folder) {
        if(!java.util.Set.of("dimensions/minecraft/overworld/entities","dimensions/minecraft/the_nether/entities",
                "dimensions/minecraft/the_end/entities").contains(folder))
            throw new IllegalArgumentException("not an ordinary stock entity journal family");
        return new OrdinaryEntityJournal(this,folder);
    }

    /** A private immutable framed body, not yet assigned a save tick/base.
     * A clear is a zero-length native rescue payload, not empty encoded NBT. */
    private record EntityJournalRow(String key,byte[] payload) {}

    static final class OrdinaryEntityIntent {
        private final OrdinaryEntityJournal journal;
        private final List<EntityJournalRow> rows;
        private boolean issued;
        private OrdinaryEntityIntent(OrdinaryEntityJournal journal,Map<ChunkPos,byte[]> images){
            this.journal=journal;
            var exact=new ArrayList<EntityJournalRow>(images.size());
            for(var row:images.entrySet())
                exact.add(new EntityJournalRow(spatial(journal.folder,row.getKey()),
                        row.getValue()==null?new byte[0]:compressed(row.getValue())));
            rows=List.copyOf(exact);
        }
        /** Only immutable record metadata is rebound; neither framing,
         * NBT nor compression is recomputed by the physical writer. */
        List<RescueJournalFrames.Record> recordsAt(long savedTick){
            return rows.stream().map(row->new RescueJournalFrames.Record(1,savedTick,row.key,row.payload)).toList();
        }
    }

    static final class OrdinaryEntityReceipt {
        private final OrdinaryEntityIntent intent;
        private final long generation,frameTick;
        private final List<RescueJournalFrames.Record> records;
        private OrdinaryEntityReceipt(OrdinaryEntityIntent intent,long generation,long frameTick,List<RescueJournalFrames.Record> records){
            this.intent=intent;this.generation=generation;this.frameTick=frameTick;this.records=List.copyOf(records);
        }
        boolean matches(OrdinaryEntityIntent expected){return intent==expected;}
        long generation(){return generation;}
        long frameTick(){return frameTick;}
        List<RescueJournalFrames.Record> records(){return records;}
    }

    static final class OrdinaryEntityJournal implements ItemEntityAnvil.Journal {
        private final StockWorldRescue owner;
        private final String folder;
        private OrdinaryEntityJournal(StockWorldRescue owner,String folder){this.owner=owner;this.folder=folder;}
        OrdinaryEntityIntent capture(Map<ChunkPos,byte[]> images){
            if(images.isEmpty())throw new IllegalArgumentException("empty ordinary entity journal intent");
            return new OrdinaryEntityIntent(this,images);
        }
        /** The ordinary scalar route binds the original current tick and
         * journal generation only after its complete physical preflight.
         * Every entity record, including identical bytes, is appended by
         * rotation (entity records are exempt from its deduplication).
         * A positive receipt can only come from the real durable append. */
        OrdinaryEntityReceipt append(OrdinaryEntityIntent intent)throws IOException{
            synchronized(owner){
                if(intent.journal!=this||intent.issued)
                    throw new IOException("foreign or already issued ordinary entity journal intent");
                intent.issued=true;
                long tick=owner.tick,generation=owner.generation;
                var exact=intent.recordsAt(tick);
                if(!owner.rotation.append(tick,exact.stream()
                        .map(r->new RescueJournalRotation.Entry(r,generation,false)).toList()))
                    throw new IOException("ordinary entity durable journal receipt missing");
                return new OrdinaryEntityReceipt(intent,generation,tick,exact);
            }
        }
        /** Compatibility for the existing separate compound callback
         * route. The normal bound store consumes its exact captured intent. */
        @Override public void beforeWrite(Map<ChunkPos,byte[]> images)throws IOException{
            if(!images.isEmpty())append(capture(images));
        }
    }

    synchronized void entities(String folder, java.util.Map<ChunkPos, byte[]> compressed) throws IOException {
        var records = new ArrayList<RescueJournalFrames.Record>();
        for (var row : compressed.entrySet()) {
            byte[] bytes = row.getValue();
            records.add(new RescueJournalFrames.Record(1, tick, spatial(folder, row.getKey()),
                    bytes == null ? new byte[0] : compressed(bytes)));
        }
        append(records);
    }

    /** Native save-before-drop departure cut: one forced durable checksummed
     * frame joins the exact player primary with the already preflighted entity row. */
    synchronized void guestDeparture(UUID id,byte[] player,String folder,ChunkPos pos,byte[] entity,long savedTick)throws IOException{
        if(player==null||entity==null||!folder.endsWith("/entities"))throw new IOException("invalid guest departure journal family");
        var records=List.of(new RescueJournalFrames.Record(1,savedTick,"players/data/"+id+".dat",player),
                new RescueJournalFrames.Record(1,savedTick,spatial(folder,pos),compressed(entity)));
        var forced=records.stream().map(r->new RescueJournalRotation.Entry(r,generation,true)).toList();
        if(!rotation.append(savedTick,forced))throw new IOException("guest departure durable journal frame missing");
    }

    private static String spatial(String folder, ChunkPos pos) {
        return folder + "/c." + pos.x() + "." + pos.z() + ".chunk";
    }

    private static byte[] compressed(byte[] bytes) {
        return ByteBuffer.allocate(Math.addExact(bytes.length, 5)).putInt(bytes.length + 1)
                .put((byte) AnvilCompression.DEFLATE.id()).put(bytes).array();
    }

    private void append(List<RescueJournalFrames.Record> records) throws IOException {
        append(tick,records);
    }

    private void append(long savedTick,List<RescueJournalFrames.Record> records)throws IOException{
        rotation.append(savedTick,records.stream().map(r->new RescueJournalRotation.Entry(r,generation,false)).toList());
    }

    synchronized boolean verifyIsolatedPlayerDrain(TerrainBatchReceipt receipt)throws IOException{
        return receipt.generation()==generation&&rotation.verifyOrdinaryDrainSource(receipt.records());
    }

    synchronized boolean finishFullSave(FileLock lease)throws IOException {
        if(rotation.hasOwedFiles())return false;
        // Replay owns the general large-journal path. Never allocate the heap needed by such a journal on stop.
        long budget=Math.min(32L<<20,Runtime.getRuntime().maxMemory()/32);
        var snapshot=rotation.checkpointImage(budget);
        if(snapshot.isEmpty()){
            if(generation==Long.MAX_VALUE)return false;
            return rotation.checkpointStreamed(world,lease,level,budget,generation+1);
        }
        if(!StockRescueReplay.durableCheckpoint(world,lease,level,snapshot))return false;
        // Every exact record of this writer just passed the full drained
        // physical barrier, including those of later staged generations.
        if(generation==Long.MAX_VALUE)return false;
        rotation.pruneCheckpoint(snapshot,generation+1);
        return true;
    }

    /** A failed journal writer may already have published a complete or partial pending batch. */
    Throwable failure(){return rotation.failure();}

    @Override public void close() throws IOException { rotation.close(); }
}
