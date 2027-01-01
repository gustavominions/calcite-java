package calcite.world;

import calcite.runtime.TicketedStockChunks;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded existing-only ordinary periodic terrain physical writer. The
 * live ticket owner validates complete canonical documents and freezes
 * them before this class sees a row. Never read mutable holder state. */
final class StockTerrainPeriodicCut {
    private static final int MAX_ROWS=TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT,MAX_RUNS=8;
    private static final long MAX_BYTES=TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT;
    private static final int MAX_INLINE_PACKED=255*AnvilRegionFile.SECTOR_BYTES-5;
    record Row(TicketedStockChunks.Storage.SaveRequest request,byte[] before,byte[] after){}
    // Conservative reservation, not an estimate of the actual compressed
    // result. The worker independently enforces both exact limits. Larger
    // inputs keep the existing synchronous route instead of widening this
    // existing-only inline writer's physical eligibility.
    private static long packedReservation(int raw){
        return raw+(((long)raw+7)>>>3)+(((long)raw+63)>>>6)+64;
    }
    static long reserve(Row row){
        long packed=packedReservation(row.after.length);
        if(row.before.length==0||row.after.length==0||packed>MAX_INLINE_PACKED)return -1;
        return row.before.length+(long)row.after.length+packed;
    }
    static long reserveMixed(Row row){
        long raw=reserve(row);return raw<0?raw:raw+packedReservation(row.after.length)+5;
    }
    record Source(String dimension,Path directory,List<Row> rows){
        Source{rows=List.copyOf(rows);}
    }
    @FunctionalInterface interface Lease{void verify()throws IOException;}
    @FunctionalInterface interface ScopedLease{void verify(String dimension)throws IOException;}
    private record Identity(Path path,Object key,boolean directory){
        static Identity capture(Path path,boolean directory)throws IOException{
            var a=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.fileKey()==null||(directory?!a.isDirectory():!a.isRegularFile()))return null;
            if(!directory){
                try{if(!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))return null;}
                catch(UnsupportedOperationException|IllegalArgumentException unavailable){return null;}
            }
            return new Identity(path,a.fileKey(),directory);
        }
        void verify()throws IOException{
            if(!equals(capture(path,directory)))throw new IOException("periodic terrain physical identity changed: "+path);
        }
    }
    private static final class Region {
        final StockRegionInbox.Region key;final Path directory;final Identity file;final List<Identity> parents;
        final CompletableFuture<Void> done=new CompletableFuture<>();
        int runs;
        Region(StockRegionInbox.Region key,Path directory,Identity file,List<Identity> parents){
            this.key=key;this.directory=directory;this.file=file;this.parents=parents;
        }
        void verify()throws IOException{for(var p:parents)p.verify();file.verify();}
        void finished(){if(--runs==0)done.complete(null);}
    }
    private record Run(Region region,List<Row> rows){}
    private final Map<StockRegionInbox.Region,Region> regions;
    private final List<Run> runs;
    private final Set<TicketedStockChunks.Storage.SaveRequest> accepted=ConcurrentHashMap.newKeySet();
    private volatile Throwable ambiguous;

    static StockTerrainPeriodicCut capture(Path root,List<Source> sources){
        if(sources.isEmpty()||sources.size()>3)return null;
        try{
            var regions=new LinkedHashMap<StockRegionInbox.Region,Region>();
            var physical=new HashSet<Object>();var directories=new HashSet<Object>();var dimensions=new HashSet<String>();
            var runs=new ArrayList<Run>();long bytes=0;int count=0;
            for(var source:sources){
                if(source.rows.isEmpty()||!dimensions.add(source.dimension))return null;
                var parents=new ArrayList<Identity>();
                for(Path p=source.directory;;p=p.getParent()){
                    if(!p.startsWith(root))return null;
                    var id=Identity.capture(p,true);if(id==null)return null;
                    parents.add(id);if(p.equals(root))break;
                }
                if(!directories.add(parents.getFirst().key))return null;
                var positions=new HashSet<ChunkPos>();var batch=new ArrayList<Row>();Region group=null;
                for(var row:source.rows){
                    var at=row.request.position();long reserved=reserve(row);
                    if(++count>MAX_ROWS||!positions.add(at)||reserved<0||(bytes+=reserved)>MAX_BYTES)return null;
                    var key=new StockRegionInbox.Region(source.dimension,at.regionX(),at.regionZ());
                    var r=regions.get(key);
                    if(r==null){
                        var file=Identity.capture(source.directory.resolve(at.regionFilename()),false);
                        if(file==null||!physical.add(file.key))return null;
                        r=new Region(key,source.directory,file,List.copyOf(parents));regions.put(key,r);
                    }
                    if(group!=null&&(group!=r||batch.size()>=TicketedStockChunks.Storage.REGION_PASS_LIMIT)){
                        add(runs,group,batch);batch=new ArrayList<>();
                    }
                    group=r;batch.add(row);
                }
                if(group!=null)add(runs,group,batch);
                if(runs.size()>MAX_RUNS)return null;
            }
            // All dimensions' existing physical source rows are verified
            // before ANY worker handoff. The worker still rechecks each.
            for(var run:runs){
                var r=run.region;r.verify();
                try(var file=AnvilRegionFile.openReadOnly(r.directory,r.key.x(),r.key.z())){
                    if(!file.diagnostics().isEmpty())return null;
                    for(var row:run.rows)if(!matches(file,r,row))return null;
                }
            }
            return new StockTerrainPeriodicCut(regions,List.copyOf(runs));
        }catch(IOException unavailable){return null;}
    }
    private static void add(List<Run> runs,Region group,List<Row> batch){
        runs.add(new Run(group,List.copyOf(batch)));group.runs++;
    }
    private StockTerrainPeriodicCut(Map<StockRegionInbox.Region,Region> regions,List<Run> runs){
        this.regions=Collections.unmodifiableMap(regions);this.runs=runs;
    }
    Set<TicketedStockChunks.Storage.SaveRequest> accepted(){return Set.copyOf(accepted);}
    void awaitScope(StockRegionInbox.ReadScope scope){
        for(var region:regions.values())if(scope.includes(region.key))awaitRegion(region);
    }
    void awaitAll(){for(var region:regions.values())awaitRegion(region);}
    boolean pendingScope(StockRegionInbox.ReadScope scope){
        for(var region:regions.values())if(scope.includes(region.key)&&!region.done.isDone())return true;
        return false;
    }
    boolean pendingAll(){for(var region:regions.values())if(!region.done.isDone())return true;return false;}
    void releaseAll(){for(var region:regions.values())region.done.complete(null);}
    private static void awaitRegion(Region region){
        boolean interrupted=false;
        try{
            for(;;)try{region.done.get();break;}
            catch(InterruptedException waiting){interrupted=true;}
            catch(java.util.concurrent.ExecutionException impossible){throw new IllegalStateException(impossible);}
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    private static boolean matches(AnvilRegionFile file,Region region,Row row)throws IOException{
        var at=row.request.position();
        return row.request.permit().get()&&file.hasChunk(at)&&!file.isExternal(at)
                &&Files.notExists(region.directory.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                &&Arrays.equals(file.read(at).orElse(null),row.before);
    }

    private record EncodedRun(Run source,List<AnvilRegionFile.EncodedChunk> chunks){}
    /** Encode the complete immutable cut before opening the first physical
     * writer. A codec/size failure is a clean refusal, never an uncertain
     * publication and never a partially encoded physical cut. */
    private List<EncodedRun> encode(ScopedLease lease,Runnable encodingWitness)throws IOException{
        var all=new ArrayList<EncodedRun>(runs.size());long bytes=0;
        try(var deflate=new AnvilCompression.BoundedDeflate()){
            for(var run:runs){
                var packed=new ArrayList<AnvilRegionFile.EncodedChunk>(run.rows.size());
                for(var row:run.rows){
                    lease.verify(run.region.key.dimension());
                    if(!row.request.permit().get())throw new IOException("periodic terrain permit withdrawn before encoding");
                    if(encodingWitness!=null)encodingWitness.run();
                    int limit=(int)Math.min(MAX_INLINE_PACKED,packedReservation(row.after.length));
                    byte[] body=deflate.encode(row.after,limit);
                    if((bytes+=row.before.length+(long)row.after.length+body.length)>MAX_BYTES)
                        throw new IOException("periodic terrain encoded cut exceeds held-byte limit");
                    packed.add(new AnvilRegionFile.EncodedChunk(row.request.position(),body));
                }
                all.add(new EncodedRun(run,List.copyOf(packed)));
            }
        }
        return all;
    }
    /** Named grouped queue owner. The same immutable periodic raw cut,
     * bounded encoder, exact descriptor CAS, and accepted-request set
     * are used. Only complete existing 2..32-row inline region runs can
     * lend their preframed native journal bytes into the common append. */
    static final class MixedReady implements StockWorldRescue.OrdinarySpatialReady{
        private final PreparedMixed owner;private final EncodedRun run;
        private final StockWorldRescue.OrdinarySpatialCapture source;
        private MixedReady(PreparedMixed owner,EncodedRun run,StockWorldRescue.OrdinarySpatialCapture source){
            this.owner=owner;this.run=run;this.source=source;
        }
        public StockWorldRescue.OrdinarySpatialCapture source(){return source;}
        void verify()throws IOException{owner.verify(run);}
        Object identity(){return run.source.region.file.key;}
        Path physicalPath(){return run.source.region.file.path;}
        boolean contains(ChunkPos at){return run.source.rows.stream().anyMatch(row->row.request.position().equals(at));}
    }
    final class PreparedMixed implements AutoCloseable{
        private final List<EncodedRun> encoded;
        private final ScopedLease lease;
        private final Map<Region,AnvilRegionFile> files=new LinkedHashMap<>();
        private final List<MixedReady> ready=new ArrayList<>();
        private final Set<Region> closedFiles=new HashSet<>();
        private boolean closed,used;
        private PreparedMixed(List<EncodedRun> encoded,ScopedLease lease){this.encoded=encoded;this.lease=lease;}
        List<MixedReady> ready(){return List.copyOf(ready);}
        void verify(EncodedRun packed)throws IOException{
            var run=packed.source;var region=run.region;var file=files.get(region);
            if(closed||closedFiles.contains(region)||file==null)throw new IOException("mixed terrain descriptor retired");
            lease.verify(region.key.dimension());region.verify();
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe mixed terrain region");
            for(int i=0;i<run.rows.size();i++){
                var row=run.rows.get(i);
                if(!matches(file,region,row))throw new IOException("mixed terrain capture superseded "+row.request.position());
                file.checkReplacePreflight(row.request.position());
                file.checkEncodedReplacePreflight(row.request.position(),packed.chunks.get(i).packed().length,AnvilCompression.DEFLATE);
            }
            lease.verify(region.key.dimension());region.verify();
        }
        void publish(List<StockWorldRescue.OrdinarySpatialReceipt> receipts,int timestamp,Runnable physicalWitness,
                SavedWorldStart.OrdinaryRegionFenceWitness fence,Consumer<Throwable> uncertain)throws IOException{
            try{
                if(used||closed||receipts.size()!=ready.size())throw new IOException("mixed terrain receipt changed");
                used=true;
                for(int i=0;i<encoded.size();i++){
                    var packed=encoded.get(i);var run=packed.source;var region=run.region;var file=files.get(region);
                    receipts.get(i).require(ready.get(i));verify(packed);
                    if(physicalWitness!=null)physicalWitness.run();
                    fence.observe(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,file);verify(packed);
                    file.writePreflightBatch(packed.chunks,AnvilCompression.DEFLATE,timestamp);
                    fence.observe(SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,file);
                    file.force();region.verify();
                    fence.observe(SavedWorldStart.OrdinaryRegionFencePhase.SYNCED,file);
                    for(var body:packed.chunks){
                        var payload=body.packed();
                        var expected=java.nio.ByteBuffer.allocate(5+payload.length).putInt(payload.length+1).put((byte)2).put(payload).array();
                        if(!Arrays.equals(expected,file.readJournalRecord(body.position()).orElse(null)))
                            throw new IOException("mixed terrain physical receipt changed");
                    }
                    for(var row:run.rows)if(!row.request.permit().get())throw new IOException("mixed terrain permit withdrawn");
                    closedFiles.add(region);file.close();region.verify();
                    for(var row:run.rows)accepted.add(row.request);
                    region.finished();
                }
            }catch(IOException|RuntimeException|Error failure){
                // Install the uncertainty fence before releasing blocked
                // same-region readers of an incomplete durable mixed frame.
                uncertain.accept(failure);throw failure;
            }finally{releaseAll();}
        }
        @Override public void close()throws IOException{
            if(closed)return;closed=true;IOException failure=null;
            for(var entry:files.entrySet())if(closedFiles.add(entry.getKey()))try{entry.getValue().close();}
            catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }
    PreparedMixed prepareMixed(StockWorldRescue journal,long frameTick,long generation,ScopedLease lease,Runnable encodingWitness)throws IOException{
        // Every selected run must satisfy the previous named queue group
        // size and one region descriptor. A repeated/noncontiguous region
        // keeps the original scalar queue checkpoint route.
        var distinct=new HashSet<Region>();
        for(var run:runs)if(run.rows.size()<2||!distinct.add(run.region))return null;
        var packed=encode(lease,encodingWitness);var cut=new PreparedMixed(packed,lease);boolean retained=false;long bytes=0;
        try{
            for(var row:packed){
                var run=row.source;var region=run.region;region.verify();
                var file=AnvilRegionFile.openExistingInlineDeferred(region.directory,region.key.x(),region.key.z());
                cut.files.put(region,file);cut.verify(row);
                var images=new ArrayList<StockWorldRescue.TerrainImage>(run.rows.size());
                for(int i=0;i<run.rows.size();i++){
                    var raw=run.rows.get(i);var body=row.chunks.get(i);
                    if((bytes+=raw.before.length+(long)raw.after.length+2L*body.packed().length+5)>MAX_BYTES)return null;
                    images.add(new StockWorldRescue.TerrainImage(body.position(),raw.request.updated().tag(),body.packed()));
                }
                var intent=journal.stageOrdinaryQueue("dimensions/"+region.key.dimension().replace(':','/')+"/region",images,frameTick,generation);
                cut.ready.add(new MixedReady(cut,row,intent));
            }
            retained=true;return cut;
        }finally{if(!retained)cut.close();}
    }

    void write(int timestamp,ScopedLease lease,Consumer<Throwable> uncertain,Runnable encodingWitness,Runnable physicalWitness)throws IOException{
        IOException refused=null;
        try{
            for(var encoded:encode(lease,encodingWitness)){
                var run=encoded.source;
                try{lease.verify(run.region.key.dimension());writeRun(encoded,timestamp,lease,uncertain,physicalWitness);}
                catch(IOException failure){
                    if(ambiguous!=null)throw failure;
                    if(refused==null)refused=failure;else refused.addSuppressed(failure);
                }finally{run.region.finished();}
            }
            if(refused!=null)throw refused;
        }finally{
            for(var region:regions.values())region.done.complete(null);
        }
    }
    private void writeRun(EncodedRun encoded,int timestamp,ScopedLease lease,Consumer<Throwable> uncertain,Runnable physicalWitness)throws IOException{
        var run=encoded.source;var region=run.region;boolean writing=false;
        try{
            region.verify();
            try(var file=AnvilRegionFile.openExistingDurable(region.directory,region.key.x(),region.key.z())){
                if(physicalWitness!=null)physicalWitness.run();
                if(!file.diagnostics().isEmpty())throw new IOException("unsafe periodic terrain region");
                for(int i=0;i<run.rows.size();i++){
                    var row=run.rows.get(i);
                    if(!matches(file,region,row))throw new IOException("periodic terrain capture superseded: "+row.request.position());
                    file.checkEncodedReplacePreflight(row.request.position(),encoded.chunks.get(i).packed().length,AnvilCompression.DEFLATE);
                }
                lease.verify(region.key.dimension());region.verify();
                for(var row:run.rows)if(!row.request.permit().get())throw new IOException("periodic terrain permit withdrawn");
                writing=true;
                if(run.rows.size()==1){
                    var row=encoded.chunks.getFirst();
                    file.writePreflightCompressed(row.position(),row.packed(),AnvilCompression.DEFLATE,timestamp);
                }else file.writePreflightBatch(encoded.chunks,AnvilCompression.DEFLATE,timestamp);
                for(var row:run.rows)if(!row.request.permit().get())throw new IOException("periodic terrain permit withdrawn after write");
            }
            region.verify();
        }catch(IOException|RuntimeException|Error failure){
            if(writing){ambiguous=failure;uncertain.accept(failure);}
            throw failure;
        }
        for(var row:run.rows)accepted.add(row.request);
    }
}
