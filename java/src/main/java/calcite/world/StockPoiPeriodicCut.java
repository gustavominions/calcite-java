package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The ordinary POI-only periodic cut. Each physical region's completion
 * is a barrier for direct accesses to the same MCA. The disk worker uses
 * no mutable world data and never waits on the world monitor. */
final class StockPoiPeriodicCut {
    private static final int MAX_ROWS=128,MAX_BATCH=32;
    private static final long MAX_BYTES=16L<<20,BATCH_BYTES=4L<<20;
    record Key(String dimension,int rx,int rz){}
    record Source(String dimension,Path directory,List<StockPoiUpdates.Plan> plans){}
    @FunctionalInterface interface Lease {void verify()throws IOException;}

    private record Identity(Path path,Object key,boolean directory){
        static Identity capture(Path path,boolean directory)throws IOException{
            var a=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(a.fileKey()==null||(directory?!a.isDirectory():!a.isRegularFile()))return null;
            if(!directory){
                try{
                    if(!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))return null;
                }catch(UnsupportedOperationException|IllegalArgumentException unsupported){return null;}
            }
            return new Identity(path,a.fileKey(),directory);
        }
        void verify()throws IOException{
            if(!equals(capture(path,directory)))throw new IOException("POI checkpoint physical identity changed: "+path);
        }
    }
    private static List<Identity> parents(Path root,Path directory)throws IOException{
        var held=new ArrayList<Identity>();
        for(Path p=directory;;p=p.getParent()){
            if(!p.startsWith(root))return null;
            var identity=Identity.capture(p,true);
            if(identity==null)return null;
            held.add(identity);
            if(p.equals(root))return List.copyOf(held);
        }
    }
    private static final class Region {
        final Key key;final Path directory;final Identity file;final List<Identity> parents;
        final CompletableFuture<Void> done=new CompletableFuture<>();
        int runs;
        Region(Key key,Path directory,Identity file,List<Identity> parents){
            this.key=key;this.directory=directory;this.file=file;this.parents=parents;
        }
        void verify()throws IOException{for(var p:parents)p.verify();file.verify();}
        void finished(){if(--runs==0)done.complete(null);}
    }
    private record Row(StockPoiUpdates.Plan plan,Region region,byte[] before,byte[] after){}
    private record Run(Region region,List<Row> rows){}
    private final Map<Key,Region> regions;
    private final List<Run> runs;
    private final List<Source> sources;
    private final Set<StockPoiUpdates.Plan> accepted=ConcurrentHashMap.newKeySet();

    static StockPoiPeriodicCut capture(Path root,List<Source> sources){
        var regions=new LinkedHashMap<Key,Region>();
        var physical=new HashSet<Object>();
        var runs=new ArrayList<Run>();
        var held=new ArrayList<Source>();
        int count=0;long bytes=0;
        try{
            for(var source:sources){
                if(source.plans.isEmpty())continue;
                var parents=parents(root,source.directory);
                if(parents==null)return null;
                var selected=new ArrayList<StockPoiUpdates.Plan>();
                Region group=null;var batch=new ArrayList<Row>();long batchBytes=0;
                for(var plan:source.plans){
                    if(!plan.ordinaryCheckpoint()||plan.before()==null||plan.after()==null||
                            !plan.directory().equals(source.directory))return null;
                    long size=plan.before().length+(long)plan.after().length;
                    if(++count>MAX_ROWS||(bytes+=size)>MAX_BYTES||size>BATCH_BYTES)return null;
                    var pos=plan.pos();var key=new Key(source.dimension,pos.regionX(),pos.regionZ());
                    var region=regions.get(key);
                    if(region==null){
                        var file=Identity.capture(source.directory.resolve(pos.regionFilename()),false);
                        if(file==null||!physical.add(file.key))return null;
                        region=new Region(key,source.directory,file,parents);
                        regions.put(key,region);
                    }
                    if(group!=null&&(group!=region||batch.size()>=MAX_BATCH||batchBytes+size>BATCH_BYTES)){
                        add(runs,group,batch);batch=new ArrayList<>();batchBytes=0;
                    }
                    group=region;batchBytes+=size;
                    batch.add(new Row(plan,region,plan.before().clone(),plan.after().clone()));
                    selected.add(plan);
                }
                if(group!=null)add(runs,group,batch);
                held.add(new Source(source.dimension,source.directory,List.copyOf(selected)));
            }
            return count==0?null:new StockPoiPeriodicCut(regions,List.copyOf(runs),List.copyOf(held));
        }catch(IOException unavailable){return null;}
    }
    private static void add(List<Run> runs,Region group,List<Row> batch){
        runs.add(new Run(group,List.copyOf(batch)));group.runs++;
    }
    private StockPoiPeriodicCut(Map<Key,Region> regions,List<Run> runs,List<Source> sources){
        this.regions=Collections.unmodifiableMap(regions);this.runs=runs;this.sources=sources;
    }
    List<Source> sources(){return sources;}
    boolean accepted(StockPoiUpdates.Plan plan){return plan!=null&&accepted.contains(plan);}

    /** A caller touching the same MCA may wait while holding the world's
     * current monitor. The disk worker never enters that monitor, so an
     * overlapping physical read cannot observe an intermediate header and
     * an independent tick needs no wait. */
    void awaitRegion(String dimension,ChunkPos pos){
        var region=regions.get(new Key(dimension,pos.regionX(),pos.regionZ()));
        if(region!=null)await(region.done);
    }
    void awaitPortal(String dimension,calcite.game.BlockPos origin,int radius){
        int minX=(origin.x()-radius)>>9,maxX=(origin.x()+radius)>>9;
        int minZ=(origin.z()-radius)>>9,maxZ=(origin.z()+radius)>>9;
        for(var region:regions.values()){
            var key=region.key;
            if(key.dimension.equals(dimension)&&key.rx>=minX&&key.rx<=maxX&&key.rz>=minZ&&key.rz<=maxZ)await(region.done);
        }
    }
    private static void await(CompletableFuture<Void> task){
        boolean interrupted=false;
        try{
            for(;;)try{task.get();return;}
            catch(InterruptedException waiting){interrupted=true;}
            catch(java.util.concurrent.ExecutionException impossible){throw new IllegalStateException(impossible);}
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }

    void write(int timestamp,Lease lease,Consumer<SavedWorldStart.PoiWait> progress,
            Consumer<Throwable> uncertain)throws IOException{
        var remaining=new HashMap<String,Integer>();
        for(var source:sources)remaining.put(source.dimension,source.plans.size());
        try{
            for(var run:runs){
                lease.verify();
                String dimension=run.region.key.dimension;
                progress.accept(new SavedWorldStart.PoiWait(dimension,remaining.get(dimension)));
                int written=writeRun(run,timestamp,lease,uncertain);
                remaining.compute(dimension,(unused,count)->count-written);
                run.region.finished();
            }
            lease.verify();
        }finally{
            progress.accept(null);
            // A clean refusal leaves its exact dirty suffix; an ambiguous
            // physical failure is installed before releasing any waiters.
            for(var region:regions.values())region.done.complete(null);
        }
    }
    private int writeRun(Run run,int timestamp,Lease lease,Consumer<Throwable> uncertain)throws IOException{
        Region region=run.region;
        var selected=new ArrayList<AnvilRegionFile.EncodedChunk>(run.rows.size());
        IOException refused=null;boolean writing=false;
        try{
            region.verify();
            try(var file=AnvilRegionFile.openExistingDurable(region.directory,region.key.rx,region.key.rz)){
                if(!file.diagnostics().isEmpty())throw new IOException("unsafe held POI region");
                for(var row:run.rows){
                    var at=row.plan.pos();
                    try{
                        if(!file.hasChunk(at)||file.isExternal(at)||
                                !Files.notExists(region.directory.resolve(at.externalFilename()),NOFOLLOW_LINKS)||
                                !Arrays.equals(file.read(at).orElse(null),row.before))
                            throw new IOException("POI checkpoint source changed: "+at);
                        byte[] body=AnvilCompression.DEFLATE.compress(row.after);
                        if((body.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)
                            throw new IOException("POI checkpoint inline body no longer fits");
                        file.checkEncodedReplacePreflight(at,body.length,AnvilCompression.DEFLATE);
                        selected.add(new AnvilRegionFile.EncodedChunk(at,body));
                    }catch(IOException stale){refused=stale;break;}
                }
                if(!selected.isEmpty()){
                    lease.verify();region.verify();writing=true;
                    if(selected.size()==1){
                        var row=selected.getFirst();file.writePreflightCompressed(row.position(),row.packed(),AnvilCompression.DEFLATE,timestamp);
                    }else file.writePreflightBatch(selected,AnvilCompression.DEFLATE,timestamp);
                }
            }
            region.verify();
        }catch(IOException|RuntimeException failure){
            if(writing)uncertain.accept(failure);throw failure;
        }catch(Error failure){
            if(writing)uncertain.accept(failure);throw failure;
        }
        // Only a definitive physical close under the exact region identity
        // authorizes a prefix. The tick owner alone retires it from live state.
        for(int i=0;i<selected.size();i++)accepted.add(run.rows.get(i).plan);
        if(refused!=null)throw refused;
        return selected.size();
    }
}
