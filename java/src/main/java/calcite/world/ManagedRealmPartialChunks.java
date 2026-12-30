package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Cold, physically owned managed Anvil INITIALIZE_LIGHT cut and exact retained-body FULL completion.
 * Journal mode gives the nine generated rows and later FULL body to the actual stock rescue
 * writer first. Native external-provider acknowledgements and guest/world registration are absent. */
public final class ManagedRealmPartialChunks {
    private ManagedRealmPartialChunks(){}
    public record Result(ChunkPos center,int columns,long bytes,boolean finished,boolean journalAppended){
        public Result(ChunkPos center,int columns,long bytes,boolean finished){this(center,columns,bytes,finished,false);}
    }
    @FunctionalInterface interface JournalCut {void appended(boolean full)throws IOException;}
    private static String digest(byte[] b){return SavedWorldWritePlan.digest(b);}
    private static String digest(Path path)throws IOException{
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>64L*1024*1024)
            throw new IOException("managed chunk file is not a bounded real file");
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var md=MessageDigest.getInstance("SHA-256");byte[] buf=new byte[65536];long size=0;
            for(int n;(n=in.read(buf))!=-1;){if((size+=n)>64L*1024*1024)throw new IOException("managed chunk file grew");md.update(buf,0,n);}
            return HexFormat.of().formatHex(md.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void empty(Path folder)throws IOException{
        if(!Files.isDirectory(folder,NOFOLLOW_LINKS))throw new IOException("managed storage folder missing");
        try(var paths=Files.list(folder)){if(paths.findAny().isPresent())throw new IOException("managed partial stage needs empty owned storage");}
    }
    private static List<ChunkPos> neighborhood(ChunkPos center)throws IOException{
        int bound=30_000_000>>4;
        if(center.x()<-bound+2||center.x()>=bound-2||center.z()<-bound+2||center.z()>=bound-2)
            throw new IOException("managed center outside supported world bounds");
        var rows=new ArrayList<ChunkPos>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var pos=new ChunkPos(center.x()+dx,center.z()+dz);
            if(pos.regionX()!=center.regionX()||pos.regionZ()!=center.regionZ())
                throw new IOException("managed partial neighborhood must fit one Anvil region");
            rows.add(pos);
        }
        return List.copyOf(rows);
    }
    private static void emptySidecars(Path folder)throws IOException{empty(folder.resolve("entities"));empty(folder.resolve("poi"));}
    private static Path receiptRoot(Path root,boolean finish)throws IOException{
        Path dir=root.resolve(".calcite-java-managed-stages");
        if(finish){if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("managed stage receipt directory missing");return dir;}
        try{Files.createDirectory(dir);RescueFilesystem.syncDirectory(root);}
        catch(FileAlreadyExistsException e){if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("invalid stage receipt directory",e);}
        return dir;
    }
    private record Receipt(String descriptor,long time,ChunkPos center,String region,List<String> rows,String journal){
        byte[] bytes(){
            return ("calcite java managed stage v2\n"+descriptor+"\n"+time+"\n"+center.x()+" "+center.z()+"\n"+region+"\n"+
                    journal+"\n"+String.join("\n",rows)+"\n").getBytes(StandardCharsets.US_ASCII);
        }
    }
    private static byte[] small(Path file)throws IOException{
        if(!Files.isRegularFile(file,NOFOLLOW_LINKS)||Files.size(file)>2048)throw new IOException("missing or invalid managed stage receipt");
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
            var bytes=in.readNBytes(2049);if(bytes.length>2048)throw new IOException("managed stage receipt grew");return bytes;
        }
    }
    private static Receipt read(Path file)throws IOException{
        var words=new String(small(file),StandardCharsets.US_ASCII).split("\n",-1);
        boolean legacy=words.length==15&&words[0].equals("calcite java managed stage v1");
        if(!legacy&&(words.length!=16||!words[0].equals("calcite java managed stage v2")))throw new IOException("invalid managed stage receipt");
        int start=legacy?5:6;String journal=legacy?"none":words[5];
        if(!words[start+9].isEmpty()||!words[1].matches("[0-9a-f]{64}")||!words[4].matches("[0-9a-f]{64}")
                ||!journal.equals("none")&&!journal.matches("[0-9a-f]{64}"))throw new IOException("invalid managed stage receipt");
        try{
            String[] coordinates=words[3].split(" ",-1);if(coordinates.length!=2)throw new IOException("invalid managed stage center");
            var rows=List.of(Arrays.copyOfRange(words,start,start+9));
            if(rows.stream().anyMatch(s->!s.matches("[0-9a-f]{64}")))throw new IOException("invalid managed stage rows");
            return new Receipt(words[1],Long.parseLong(words[2]),new ChunkPos(Integer.parseInt(coordinates[0]),Integer.parseInt(coordinates[1])),words[4],rows,journal);
        }catch(NumberFormatException e){throw new IOException("invalid managed stage receipt",e);}
    }
    private static void force(Path file)throws IOException{
        try(var channel=java.nio.channels.FileChannel.open(file,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
    }
    private static void writeReceipt(Path path,byte[] image)throws IOException{
        Path tmp=Files.createTempFile(path.getParent(),".intent-",".tmp");
        try{
            Files.write(tmp,image,StandardOpenOption.WRITE,NOFOLLOW_LINKS);force(tmp);
            if(Files.exists(path,NOFOLLOW_LINKS))throw new IOException("managed stage receipt already exists");
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(path.getParent());
        }finally{Files.deleteIfExists(tmp);}
    }
    private record Reopened(Map<ChunkPos,FreshStockDecoration.Column> columns,long bytes,boolean full){}
    private static void verifyReceipt(Receipt receipt,String meta,String identity,ChunkPos center)throws IOException{
        if(!receipt.descriptor.equals(meta)||!receipt.center.equals(center)||!receipt.journal.equals(identity))
            throw new IOException("managed stage descriptor, center or journal differs");
    }
    /** Recovery chooses a different header write timestamp. Authenticate all logical rows,
     * all 1024 occupied slots and an optional exact FULL receipt, not an obsolete MCA timestamp. */
    private static Reopened reopen(Path region,Path target,ChunkPos center,List<ChunkPos> positions,
            SavedChunkFeed.Dimension bounds,Receipt saved,Path fullReceiptPath,Path stageReceiptPath,boolean normalNoise)throws IOException{
        boolean journaled=!saved.journal.equals("none");
        if(!journaled&&!saved.region.equals(digest(target)))throw new IOException("managed partial receipt stale or FULL already committed");
        try(var files=Files.list(region)){if(!files.toList().equals(List.of(target)))throw new IOException("managed stage region set changed");}
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();long bytes=0;boolean full=false;
        Set<ChunkPos> allowed=Set.copyOf(positions);
        try(var file=AnvilRegionFile.openReadOnly(region,center.regionX(),center.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("invalid managed region header");
            for(int x=0;x<32;x++)for(int z=0;z<32;z++){
                var at=new ChunkPos(center.regionX()*32+x,center.regionZ()*32+z);
                if(file.hasChunk(at)!=allowed.contains(at))throw new IOException("managed stage region occupied slot set changed");
            }
            int i=0;
            for(var pos:positions){
                byte[] row=file.read(pos).orElseThrow(()->new IOException("missing managed partial column"));bytes+=row.length;
                String hash=saved.rows.get(i++);var doc=ChunkNbtDocument.read(row);
                if(journaled&&pos.equals(center)&&doc.status().filter("minecraft:full"::equals).isPresent()){
                    String intent=digest(small(stageReceiptPath))+"\n"+digest(row)+"\n";
                    if(!Arrays.equals(small(fullReceiptPath),intent.getBytes(StandardCharsets.US_ASCII)))
                        throw new IOException("recovered FULL is not the exact intended managed body");
                    full=true;continue;
                }
                if(!digest(row).equals(hash))throw new IOException("managed partial row changed");
                if(!doc.position().equals(pos)||doc.status().filter("minecraft:initialize_light"::equals).isEmpty()
                        ||(normalNoise?doc.tag().children().containsKey("isLightOn"):!new ByteTag((byte)0).equals(doc.tag().children().get("isLightOn"))))
                    throw new IOException("unexpected managed partial column stage "+doc.status());
                var terrain=normalNoise?TerrainHandoff.retainedManagedPartWayForLighting(doc,bounds):TerrainHandoff.retainedForLighting(doc,bounds,true);
                var structures=(CompoundTag)doc.tag().children().get("structures");
                if(normalNoise&&!LegacyProtoCompletion.emptyStructures(structures))throw new IOException("managed noise partial has foreign structures");
                var waiting=normalNoise?ManagedPartialBlockEntities.cold(ManagedPartialBlockEntities.raw(doc),terrain):List.<CompoundTag>of();
                columns.put(pos,new FreshStockDecoration.Column(terrain,SavedChunkTicks.WORLDGEN.read(pos,doc.tag()),structures,waiting));
            }
        }
        return new Reopened(columns,bytes,full);
    }
    record JournalBinding(String name,CompoundTag descriptor,ChunkPos center,boolean finish){}
    private record JournalState(Receipt receipt,String fullHash,Map<String,byte[]> logs){}
    static void preflightJournal(Path root,Path journal,JournalBinding binding)throws IOException {
        captureJournal(root,journal,binding);
    }
    private static JournalState captureJournal(Path root,Path journal,JournalBinding binding)throws IOException {
        String name=binding.name();int colon=name.indexOf(':');
        if(colon<=0)throw new IOException("managed realm requires namespace");
        ManagedAnvilRealm.checkIdentity(name.substring(0,colon),name);
        ManagedRealmRollback.requireNoPending(root,name);
        ManagedRuntimeLease.requireAbsent(root,name);
        Path folder=root.resolve("dimensions/"+name.replace(':','/'));
        for(Path at=folder;!at.equals(root);at=at.getParent())
            if(!Files.isDirectory(at,NOFOLLOW_LINKS))throw new IOException("managed realm path not real");
        ManagedAnvilRealm.verify(root,folder,binding.descriptor);
        requireNegativeNoiseRoll(binding.descriptor(),binding.center());
        emptySidecars(folder);
        var positions=neighborhood(binding.center());
        Path receiptDir=root.resolve(".calcite-java-managed-stages");
        if(Files.exists(receiptDir,NOFOLLOW_LINKS)&&!Files.isDirectory(receiptDir,NOFOLLOW_LINKS))
            throw new IOException("invalid managed receipt directory");
        Path receipt=receiptDir.resolve(digest(name.getBytes(StandardCharsets.US_ASCII))+".txt");
        Path fullReceipt=receipt.resolveSibling(receipt.getFileName()+".full");
        Receipt saved=Files.exists(receipt,NOFOLLOW_LINKS)?read(receipt):null;
        String identity=digest(journal.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
        if(saved!=null)verifyReceipt(saved,digest(folder.resolve("calcite-world.dat")),identity,binding.center());
        if(saved==null&&binding.finish)throw new IOException("managed stage receipt missing before journal recovery");
        Path canonical=journal.toAbsolutePath().normalize();
        if(canonical.startsWith(root)||root.startsWith(canonical))throw new IOException("managed stage requires separate journal directory");
        for(Path at=canonical;at!=null;at=at.getParent())
            if(Files.exists(at,NOFOLLOW_LINKS)&&!Files.isDirectory(at,NOFOLLOW_LINKS))throw new IOException("journal path not real");
        if(!Files.exists(canonical,NOFOLLOW_LINKS))return new JournalState(saved,null,Map.of());
        var journals=OfflineWorldRecovery.journals(canonical,16<<20);
        var expected=new HashMap<String,String>();
        String prefix="dimensions/"+name.replace(':','/')+"/region/c.";
        for(int i=0;saved!=null&&i<positions.size();i++){
            var at=positions.get(i);expected.put(prefix+at.x()+"."+at.z()+".chunk",saved.rows.get(i));
        }
        String centerKey=prefix+binding.center.x()+"."+binding.center.z()+".chunk";
        String fullHash=null;
        if(Files.exists(fullReceipt,NOFOLLOW_LINKS)){
            var words=new String(small(fullReceipt),StandardCharsets.US_ASCII).split("\n",-1);
            if(saved==null||words.length!=3||!words[0].equals(digest(small(receipt)))||!words[1].matches("[0-9a-f]{64}")||!words[2].isEmpty())
                throw new IOException("invalid managed full receipt");
            fullHash=words[1];
        }
        boolean sawFullRecord=false;
        for(var image:journals.values()){
            var decoded=RescueJournalFrames.read(image);
            if(decoded.problem()!=null)throw new IOException("invalid managed journal frame");
            for(var batch:decoded.batches())for(var record:batch.records()){
                String wanted=expected.get(record.key());
                byte[] payload=record.payload();
                if(record.kind()!=1||wanted==null||payload.length<5||java.nio.ByteBuffer.wrap(payload).getInt()!=payload.length-4||
                        payload[4]!=(byte)AnvilCompression.DEFLATE.id())throw new IOException("foreign managed journal record refused");
                var raw=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
                String hash=digest(raw);
                if(record.key().equals(centerKey)&&hash.equals(fullHash))sawFullRecord=true;
                if(!wanted.equals(hash)&&!(record.key().equals(centerKey)&&hash.equals(fullHash)))
                    throw new IOException("managed journal row differs from exact stage/full intent");
            }
        }
        // If there is already a final FULL physical body, do not let a stale
        // journal containing only that center's earlier partial bytes replace it.
        var target=folder.resolve("region/r."+binding.center.regionX()+"."+binding.center.regionZ()+".mca");
        boolean physicalFull=false;
        if(fullHash!=null&&Files.isRegularFile(target,NOFOLLOW_LINKS)){
            try(var file=AnvilRegionFile.openReadOnly(folder.resolve("region"),binding.center.regionX(),binding.center.regionZ())){
                var current=file.read(binding.center).orElse(null);
                physicalFull=current!=null&&digest(current).equals(fullHash);
            }
        }
        if((physicalFull||sawFullRecord)&&!journals.isEmpty()){
            byte[] level;
            try(var input=Files.newInputStream(root.resolve("level.dat"),NOFOLLOW_LINKS)){
                level=AnvilCompression.readBounded(input,AnvilCompression.MAX_COMPRESSED_BYTES);
            }
            var plan=RescueJournalPlan.plan(root.getFileName().toString(),level,journals);
            boolean plannedFull=false;
            for(var region:plan.regions())for(var edit:region.edits())if(edit.position().equals(binding.center)){
                byte[] raw=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(edit.payload(),5,edit.payload().length));
                if(!digest(raw).equals(fullHash))throw new IOException("stale managed partial journal would regress FULL");
                plannedFull=true;
            }
            if(sawFullRecord&&!plannedFull)throw new IOException("managed journal lost exact FULL record");
        }
        return new JournalState(saved,fullHash,journals);
    }

    /** The native snapshot flushes its exact world before copying but passes no journal
     * retirement to the snapshot worker. Here the exclusive cold owner is sufficient;
     * do not open a rescue rotation (which would retire/rename the retained evidence).
     * Only the earlier verified nine-row managed End owner is supported. */
    static final class SnapshotJournal {
        private final Path root,journal;
        private final JournalBinding binding;
        private final JournalState source;
        private SnapshotJournal(Path root,Path journal,JournalBinding binding,JournalState source){
            this.root=root;this.journal=journal;this.binding=binding;this.source=source;
        }
        Path stageReceipt(){return root.resolve(".calcite-java-managed-stages").resolve(digest(binding.name.getBytes(StandardCharsets.US_ASCII))+".txt");}
        Path fullReceipt(){return stageReceipt().resolveSibling(stageReceipt().getFileName()+".full");}
        Map<String,byte[]> logs(){return Map.copyOf(source.logs);}
        boolean fullSnapshot(Path folder)throws IOException{
            emptySidecars(folder);
            var rows=snapshotRows(folder.resolve("region"),binding.center,source);
            if(rows.size()!=9)throw new IOException("snapshot missing exact managed stage rows");
            return source.fullHash!=null&&source.fullHash.equals(rows.get(binding.center));
        }
        void verify()throws IOException{
            var current=captureJournal(root,journal,binding);
            if(!Objects.equals(source.receipt,current.receipt)||!Objects.equals(source.fullHash,current.fullHash)
                    ||!source.logs.keySet().equals(current.logs.keySet()))
                throw new IOException("managed snapshot journal cut changed");
            for(var entry:source.logs.entrySet())if(!Arrays.equals(entry.getValue(),current.logs.get(entry.getKey())))
                throw new IOException("managed snapshot journal bytes changed");
        }
    }
    private static Map<ChunkPos,String> snapshotRows(Path region,ChunkPos center,JournalState state)throws IOException{
        var positions=neighborhood(center);
        Path target=region.resolve("r."+center.regionX()+"."+center.regionZ()+".mca");
        try(var files=Files.list(region)){
            var listed=files.toList();
            if(!listed.isEmpty()&&!listed.equals(List.of(target)))throw new IOException("managed snapshot region set changed");
        }
        if(!Files.exists(target,NOFOLLOW_LINKS))return Map.of();
        var hashes=new LinkedHashMap<ChunkPos,String>();
        try(var file=AnvilRegionFile.openReadOnly(region,center.regionX(),center.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("invalid managed snapshot region header");
            for(int x=0;x<32;x++)for(int z=0;z<32;z++){
                var at=new ChunkPos(center.regionX()*32+x,center.regionZ()*32+z);
                if(!file.hasChunk(at))continue;
                int slot=positions.indexOf(at);
                if(slot<0)throw new IOException("foreign physical managed snapshot slot");
                byte[] row=file.read(at).orElseThrow(()->new IOException("missing managed snapshot row"));
                String hash=digest(row);
                if(!hash.equals(state.receipt.rows.get(slot))&&!(at.equals(center)&&hash.equals(state.fullHash)))
                    throw new IOException("managed snapshot physical row differs from exact intent");
                hashes.put(at,hash);
            }
        }
        return hashes;
    }
    static SnapshotJournal flushForSnapshot(Path root,Path folder,String name,CompoundTag descriptor,Path rawJournal,
            ChunkPos center,java.nio.channels.FileLock lease)throws IOException{
        return flushForLifecycle(root,folder,name,descriptor,rawJournal,center,lease,false);
    }
    static SnapshotJournal flushForLifecycle(Path root,Path folder,String name,CompoundTag descriptor,Path rawJournal,
            ChunkPos center,java.nio.channels.FileLock lease,boolean allowEmpty)throws IOException{
        var journal=rawJournal.toAbsolutePath().normalize();
        if(!Files.isDirectory(journal,NOFOLLOW_LINKS))throw new IOException("managed snapshot journal must already exist");
        var binding=new JournalBinding(name,descriptor,center,true);
        var source=captureJournal(root,journal,binding);
        if(source.receipt==null||!allowEmpty&&source.logs.isEmpty())
            throw new IOException("managed snapshot requires its exact named journal and stage receipt");
        var cut=new SnapshotJournal(root,journal,binding,source);
        var before=snapshotRows(folder.resolve("region"),center,source);
        byte[] level;
        try(var input=Files.newInputStream(root.resolve("level.dat"),NOFOLLOW_LINKS)){
            level=AnvilCompression.readBounded(input,AnvilCompression.MAX_COMPRESSED_BYTES);
        }
        String levelName=root.getFileName().toString();
        if(source.logs.isEmpty()){
            if(before.size()!=9||source.fullHash!=null&&!source.fullHash.equals(before.get(center)))
                throw new IOException("managed lifecycle empty journal requires exact durable rows");
            cut.verify();return cut;
        }
        var plan=RescueJournalPlan.plan(levelName,level,source.logs);
        if(plan.markedPast()||plan.tornBytes()!=0||!plan.files().isEmpty()||!plan.oversizedTerrain().isEmpty()
                ||plan.regions().size()>1)throw new IOException("managed snapshot requires ordinary exact terrain journal");
        var expected=new LinkedHashMap<>(before);
        for(var region:plan.regions()){
            if(!region.folder().equals("dimensions/"+name.replace(':','/')+"/region")||region.entities())
                throw new IOException("managed snapshot journal owner differs");
            for(var edit:region.edits()){
                if(edit.delete()||!neighborhood(center).contains(edit.position())||edit.newestOversized())
                    throw new IOException("managed snapshot refuses unsupported journal edit");
                var payload=edit.payload();
                expected.put(edit.position(),digest(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length))));
            }
        }
        if(expected.size()!=9)throw new IOException("managed snapshot durable nine-row cut missing");
        if(source.fullHash!=null&&!source.fullHash.equals(expected.get(center)))
            throw new IOException("managed snapshot pending FULL intent is not durable");
        cut.verify();
        // Finish only the authenticated durable records, never retire the journal.
        if(!StockRescueReplay.durableCheckpoint(root,lease,levelName,source.logs)){
            StockRescueReplay.applyOwned(root,lease,levelName,source.logs,(int)java.time.Instant.now().getEpochSecond());
            if(!StockRescueReplay.durableCheckpoint(root,lease,levelName,source.logs))
                throw new IOException("managed snapshot durable flush not proven");
        }
        if(!expected.equals(snapshotRows(folder.resolve("region"),center,source)))
            throw new IOException("managed snapshot physical flush differs");
        cut.verify();
        return cut;
    }

    static boolean normalNoise(CompoundTag request){return new StringTag("minecraft:overworld").equals(request.children().get("dimension_type"))&&
            new StringTag("minecraft:overworld").equals(request.children().get("generator"));}
    static void requireNegativeNoiseRoll(CompoundTag request,ChunkPos center)throws IOException{
        if(normalNoise(request)&&(!(request.children().get("seed") instanceof LongTag seed)||
                !calcite.runtime.StockSpawnSettings.zeroInitialFarmRoll(seed.value(),center)))
            throw new IOException("managed partial normal noise requires exact native zero first farm roll");
    }
    static Result run(Path root,Path folder,String name,CompoundTag request,StockWorldGeneration generation,
            ChunkPos center,long gameTime,boolean finish,StockWorldRescue rescue,JournalCut witness,calcite.runtime.StockSpawnSettings normalFarm)throws IOException{
        boolean normalNoise=normalFarm!=null;
        if(normalNoise!=normalNoise(request)||normalNoise&&!generation.stockInitialFarmGeneration())throw new IOException("managed partial generation owner differs");
        requireNegativeNoiseRoll(request,center);
        var positions=neighborhood(center);
        for(Path parent=folder.getParent();!parent.equals(root);parent=parent.getParent())
            if(Files.exists(parent.resolve("calcite-world.dat"),NOFOLLOW_LINKS))throw new IOException("nested managed world");
        if(Files.size(folder.resolve("calcite-world-managed"))!=0)throw new IOException("native managed marker is not empty");
        Path region=folder.resolve("region"),descriptor=folder.resolve("calcite-world.dat");
        String meta=digest(descriptor),journal=rescue==null?"none":rescue.managedJournalIdentity();
        String regionName="r."+center.regionX()+"."+center.regionZ()+".mca";
        Path target=region.resolve(regionName);emptySidecars(folder);
        Path receiptDir=receiptRoot(root,finish),receipt=receiptDir.resolve(digest(name.getBytes(StandardCharsets.US_ASCII))+".txt");
        Path fullReceipt=receipt.resolveSibling(receipt.getFileName()+".full");
        var bounds=new SavedChunkFeed.Dimension(generation.level().minY(),generation.level().height()/16,generation.sky());
        Receipt existing=Files.exists(receipt,NOFOLLOW_LINKS)?read(receipt):null;
        if(existing!=null)verifyReceipt(existing,meta,journal,center);
        if(finish){
            if(existing==null)throw new IOException("missing managed stage receipt");
            var reopened=reopen(region,target,center,positions,bounds,existing,fullReceipt,receipt,normalNoise);
            if(reopened.full)return new Result(center,9,reopened.bytes,true);
            if(normalNoise&&!normalFarm.provesNoInitialFarm(generation.seed(),center,reopened.columns.get(center).terrain().column()))
                throw new IOException("cold managed partial lacks exact native zero-farm proof");
            var full=normalNoise?FreshStockLighting.finishManagedNoiseStorage(center,reopened.columns,generation.sky(),existing.time):
                    FreshStockLighting.finishStorage(center,reopened.columns,generation.sky(),SavedChunkTicks.WORLDGEN,existing.time,GeneratedBlockRegistry.stock());
            byte[] body=full.document().bytes();
            if(body.length>900000||!full.entities().isEmpty()||!full.pois().isEmpty())throw new IOException("managed FULL requires unsupported sidecar");
            ManagedAnvilRealm.verify(root,folder,request);emptySidecars(folder);
            if(!meta.equals(digest(descriptor)))throw new IOException("managed descriptor changed before FULL publication");
            // Revalidate rows immediately before any append/physical write.
            if(reopen(region,target,center,positions,bounds,existing,fullReceipt,receipt,normalNoise).full)
                throw new IOException("managed center already FULL");
            if(rescue!=null){
                byte[] intended=(digest(small(receipt))+"\n"+digest(body)+"\n").getBytes(StandardCharsets.US_ASCII);
                if(Files.exists(fullReceipt,NOFOLLOW_LINKS)){
                    if(!Arrays.equals(small(fullReceipt),intended))throw new IOException("managed FULL intent changed");
                }else writeReceipt(fullReceipt,intended);
                rescue.managedTerrainBatch(region,List.of(new StockWorldRescue.TerrainImage(center,full.document().tag(),AnvilCompression.DEFLATE.compress(body))),existing.time);
                if(witness!=null)witness.appended(true);
            }
            try(var file=AnvilRegionFile.openForReplay(region,center.regionX(),center.regionZ(),false)){
                full.document().writeTo(file,AnvilCompression.DEFLATE,1);file.force();
            }
            RescueFilesystem.syncDirectory(region);
            return new Result(center,9,reopened.bytes,true,rescue!=null);
        }
        if(existing!=null){
            if(rescue==null)throw new IOException("managed stage receipt already exists");
            if(Files.exists(target,NOFOLLOW_LINKS)){
                var reopened=reopen(region,target,center,positions,bounds,existing,fullReceipt,receipt,normalNoise);
                if(reopened.full)throw new IOException("managed center already FULL");
                return new Result(center,9,reopened.bytes,false);
            }
            if(Files.exists(fullReceipt,NOFOLLOW_LINKS))throw new IOException("managed prior FULL intent without physical region");
            gameTime=existing.time;
        }
        empty(region);
        var job=generation.begin(center);while(job.advance()){}
        if(normalNoise&&!(job instanceof FreshStockDecoration))throw new IOException("managed partial lacks fresh normal decoration owner");
        var generated=(normalNoise?((FreshStockDecoration)job).takeManagedPartWay():job.take())
                .orElseThrow(()->new IOException("generation did not produce managed neighborhood"));
        if(normalNoise&&!normalFarm.provesNoInitialFarm(generation.seed(),center,generated.get(center).terrain().column()))
            throw new IOException("managed partial lacks exact native zero-farm proof");
        var rows=new ArrayList<String>();var images=new ArrayList<StockWorldRescue.TerrainImage>();long bytes=0;
        Path stage=Files.createTempDirectory(receiptDir,".stage-");
        try{
            try(var file=AnvilRegionFile.open(stage,center.regionX(),center.regionZ(),true)){
                for(var pos:positions){
                    var column=Objects.requireNonNull(generated.get(pos));
                    var doc=normalNoise?FreshStockLighting.parkManagedNoiseInitializeLight(column,gameTime):FreshStockLighting.parkManagedInitializeLight(column,gameTime);
                    byte[] row=doc.bytes();if(row.length>900000)throw new IOException("managed partial requires external chunk storage");
                    rows.add(digest(row));bytes+=row.length;
                    if(rescue!=null)images.add(new StockWorldRescue.TerrainImage(pos,doc.tag(),AnvilCompression.DEFLATE.compress(row)));
                    doc.writeTo(file,AnvilCompression.DEFLATE,1);
                }
                file.force();
            }
            Path staged=stage.resolve(regionName);
            try(var files=Files.list(stage)){if(!files.toList().equals(List.of(staged)))throw new IOException("managed partial requires inline region records");}
            var captured=new Receipt(meta,gameTime,center,digest(staged),List.copyOf(rows),journal);
            RescueFilesystem.syncDirectory(stage);
            ManagedAnvilRealm.verify(root,folder,request);empty(region);emptySidecars(folder);
            if(!meta.equals(digest(descriptor)))throw new IOException("managed source changed before partial publication");
            if(rescue!=null){
                if(existing==null)writeReceipt(receipt,captured.bytes());
                else if(!existing.rows.equals(captured.rows))throw new IOException("recomputed managed stage differs from prior intent");
                rescue.managedTerrainBatch(region,images,gameTime);
                if(witness!=null)witness.appended(false);
            }
            Files.move(staged,target,StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(region);
            if(rescue==null)writeReceipt(receipt,captured.bytes());
            return new Result(center,9,bytes,false,rescue!=null);
        }finally{
            try(var files=Files.walk(stage)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    public static int run(String[] args){
        boolean journaled=args[0].endsWith("-journaled"),finish=args[0].startsWith("--finish");
        if(args.length!=(journaled?10:9)){System.err.println("Usage: --stage-managed-chunk|--finish-managed-chunk[-journaled] WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z [JOURNAL_DIR]");return 2;}
        try{
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed name requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            Path world=Path.of(args[1]);
            try(var save=journaled?SavedWorldStart.openManagedJournal(world,Path.of(args[9]),new JournalBinding(name,request,new ChunkPos(Integer.parseInt(args[7]),Integer.parseInt(args[8])),finish)):SavedWorldStart.open(world)){
                var result=save.managedChunk(name.substring(0,colon),name,request,new ChunkPos(Integer.parseInt(args[7]),Integer.parseInt(args[8])),Path.of(args[6]),finish);
                System.out.println("Managed chunk "+result.center()+" "+(result.finished()?"FULL":"INITIALIZE_LIGHT x9")+" ("+result.bytes()+" retained bytes).");
            }
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed chunk refused: "+failure.getMessage());return 1;}
    }
}
