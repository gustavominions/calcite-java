package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Actual ordinary POI ready-prefix barrier under the exclusive world
 * owner. All selected canonical spatial rows are journaled before any
 * body. Each original existing inline descriptor is then explicitly
 * forced and closed before the caller retires the prefix. */
final class StockJournaledPoiCut {
    private static final int MAX_ROWS=128,MAX_REGION_ROWS=32,MAX_REGIONS=16;
    private static final long MAX_BYTES=16L<<20,MAX_REGION_BYTES=4L<<20;
    private StockJournaledPoiCut(){}
    static final class Ready implements StockWorldRescue.OrdinarySpatialReady {
        private final StockWorldRescue.OrdinarySpatialCapture source;
        private final Held held;
        private Ready(StockWorldRescue.OrdinarySpatialCapture source,Held held){this.source=source;this.held=held;}
        public StockWorldRescue.OrdinarySpatialCapture source(){return source;}
        void verify()throws IOException{
            held.verifyParents();
            for(var region:held.regions)if(!region.rows.isEmpty()){
                region.verifySources();
                for(var row:region.rows){
                    region.file.checkReplacePreflight(row.plan.pos());
                    region.file.checkEncodedReplacePreflight(row.plan.pos(),row.body.packed().length,AnvilCompression.DEFLATE);
                }
            }
        }
        java.util.Set<Object> identities(){return java.util.Set.copyOf(held.physical);}
    }
    private record Source(StockPoiUpdates.Plan plan,AnvilRegionFile.EncodedChunk body,byte[] before,byte[] after){
        Source(StockPoiUpdates.Plan plan,AnvilRegionFile.EncodedChunk body,boolean freeze){
            this(plan,body,freeze?plan.before().clone():null,freeze?plan.after().clone():null);
        }
        boolean unchanged(){return before==null||(Arrays.equals(before,plan.before())&&Arrays.equals(after,plan.after()));}
    }
    private static final class Region {
        final Path path;
        final StockPoiPeriodicCut.Identity identity;
        final AnvilRegionFile file;
        final List<Source> rows=new ArrayList<>();
        long bytes;boolean closed;
        void close()throws IOException{if(!closed){closed=true;file.close();}}
        Region(Path path,StockPoiPeriodicCut.Identity identity,AnvilRegionFile file){
            this.path=path;this.identity=identity;this.file=file;
        }
        boolean source(StockPoiUpdates.Plan plan)throws IOException{
            var pos=plan.pos();
            return file.hasChunk(pos)&&!file.isExternal(pos)
                    &&Files.notExists(plan.directory().resolve(pos.externalFilename()),NOFOLLOW_LINKS)
                    &&Arrays.equals(file.read(pos).orElse(null),plan.before());
        }
        void verifySources()throws IOException{
            identity.verify();
            for(var row:rows)if(!row.unchanged()||!source(row.plan))
                throw new IOException("ordinary POI repair source changed: "+row.plan.pos());
        }
        List<AnvilRegionFile.EncodedChunk> bodies(){
            return rows.stream().map(Source::body).toList();
        }
    }

    private static final class Held implements AutoCloseable {
        final List<StockPoiPeriodicCut.Identity> parents;
        final List<Region> regions=new ArrayList<>();
        final HashSet<Object> physical=new HashSet<>();
        final HashSet<ChunkPos> positions=new HashSet<>();
        boolean published;
        Held(List<StockPoiPeriodicCut.Identity> parents){this.parents=parents;}
        void verifyParents()throws IOException{for(var p:parents)p.verify();}
        Region open(StockPoiUpdates.Plan plan)throws IOException{
            Path path=plan.directory().resolve(plan.pos().regionFilename());
            var prior=regions.isEmpty()?null:regions.getLast();
            if(prior!=null&&prior.path.equals(path))return prior;
            // Do not reorder a later noncontiguous dirty-region run.
            if(regions.size()>=MAX_REGIONS||regions.stream().anyMatch(r->r.path.equals(path)))return null;
            var identity=StockPoiPeriodicCut.Identity.capture(path,false);
            if(identity==null||!physical.add(identity.key()))return null;
            var file=AnvilRegionFile.openExistingInlineDeferred(plan.directory(),plan.pos().regionX(),plan.pos().regionZ());
            var region=new Region(path,identity,file);
            regions.add(region);
            identity.verify();
            return file.diagnostics().isEmpty()?region:null;
        }
        @Override public void close()throws IOException{
            IOException failure=null;
            for(var region:regions)try{region.close();}
            catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
            if(failure!=null)throw failure;
            if(published){
                verifyParents();
                for(var region:regions)if(!region.rows.isEmpty())region.identity.verify();
            }
        }
    }

    @FunctionalInterface interface Accepted {void accept(List<StockPoiUpdates.Plan> plans)throws IOException;}
    @FunctionalInterface interface TerrainCheck {void verify(List<StockPoiUpdates.Plan> plans)throws IOException;}
    static final class Prepared implements AutoCloseable{
        private final Held held;
        private final Ready ready;
        private final int count;
        private boolean used,closed;
        Prepared(Held held,Ready ready,int count){this.held=held;this.ready=ready;this.count=count;}
        int count(){return count;}
        List<StockPoiUpdates.Plan> plans(){return held.regions.stream().flatMap(region->region.rows.stream()).map(Source::plan).toList();}
        Ready ready(){return ready;}
        int publish(StockWorldRescue.OrdinarySpatialReceipt receipt,int timestamp,
                SavedWorldStart.OrdinaryRegionFenceWitness witness,Accepted accepted)throws IOException{
            return publish(receipt,timestamp,witness,accepted,null);
        }
        int publish(StockWorldRescue.OrdinarySpatialReceipt receipt,int timestamp,
                SavedWorldStart.OrdinaryRegionFenceWitness witness,Accepted accepted,TerrainCheck terrain)throws IOException{
            if(used)throw new IOException("ordinary POI physical cut already used");
            used=true;receipt.require(ready);
            held.published=true;
            for(var region:held.regions){
                if(region.rows.isEmpty())continue;
                held.verifyParents();region.verifySources();
                var plans=terrain==null?null:region.rows.stream().map(Source::plan).toList();
                if(terrain!=null)terrain.verify(plans);
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,region.file);
                if(accepted!=null){held.verifyParents();region.verifySources();}
                if(terrain!=null)terrain.verify(plans);
                region.file.writePreflightBatch(region.bodies(),AnvilCompression.DEFLATE,timestamp);
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,region.file);
                region.file.force();
                held.verifyParents();region.identity.verify();
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.SYNCED,region.file);
                if(accepted!=null){
                    // No per-region mixed acknowledgement until the actual
                    // descriptor has closed and the original path is still owned.
                    for(var row:region.rows){
                        var packed=row.body.packed();
                        var expected=java.nio.ByteBuffer.allocate(5+packed.length).putInt(packed.length+1)
                                .put((byte)2).put(packed).array();
                        if(!Arrays.equals(expected,region.file.readJournalRecord(row.plan.pos()).orElse(null)))
                            throw new IOException("mixed POI physical receipt bytes changed");
                    }
                    region.close();held.verifyParents();region.identity.verify();
                    if(region.rows.stream().anyMatch(row->!row.unchanged()))throw new IOException("mixed POI live plan bytes changed");
                    if(terrain!=null)terrain.verify(plans);
                    accepted.accept(region.rows.stream().map(Source::plan).toList());
                }
            }
            return count;
        }
        @Override public void close()throws IOException{if(!closed){closed=true;held.close();}}
    }

    static Prepared preparePrefix(Path world,Path directory,String folder,Iterator<StockPoiUpdates.Plan> pending,
            StockWorldRescue journal,boolean freeze)throws IOException{
        final List<StockPoiPeriodicCut.Identity> parents;
        try{parents=StockPoiPeriodicCut.parents(world,directory);}
        catch(IOException unavailable){return null;}
        if(parents==null)return null;
        var held=new Held(parents);boolean retained=false;
        try{
            var encoded=new ArrayList<AnvilRegionFile.EncodedChunk>();
            long bytes=0;
            while(pending.hasNext()&&encoded.size()<MAX_ROWS){
                var plan=pending.next();
                if(!plan.ordinaryCheckpoint()||plan.before()==null||plan.after()==null||!directory.equals(plan.directory()))break;
                long size=plan.before().length+(long)plan.after().length;
                if(bytes+size>MAX_BYTES||size>MAX_REGION_BYTES||!held.positions.add(plan.pos()))break;
                Region region;
                try{region=held.open(plan);}
                catch(IOException unavailable){break;}
                if(region==null||region.rows.size()>=MAX_REGION_ROWS||region.bytes+size>MAX_REGION_BYTES)break;
                var pack=AnvilCompression.DEFLATE.compress(plan.after());
                if((pack.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)break;
                try{
                    if(!region.source(plan))break;
                    region.file.checkReplacePreflight(plan.pos());
                    region.file.checkEncodedReplacePreflight(plan.pos(),pack.length,AnvilCompression.DEFLATE);
                }catch(IOException unreadable){break;}
                var body=new AnvilRegionFile.EncodedChunk(plan.pos(),pack);
                encoded.add(body);region.rows.add(new Source(plan,body,freeze));region.bytes+=size;bytes+=size;
            }
            if(encoded.isEmpty())return null;
            var ready=new Ready(journal.captureOrdinaryPoi(folder,encoded),held);
            ready.verify();var out=new Prepared(held,ready,encoded.size());retained=true;return out;
        }finally{if(!retained)held.close();}
    }

    static int checkpointPrefix(Path world,Path directory,String folder,Iterator<StockPoiUpdates.Plan> pending,
            int timestamp,StockWorldRescue journal,Runnable beginWrite,SavedWorldStart.OrdinaryRegionFenceWitness witness)throws IOException{
        try(var prepared=preparePrefix(world,directory,folder,pending,journal,false)){
            if(prepared==null)return 0;
            beginWrite.run();prepared.held.published=true;
            return prepared.publish(journal.appendOrdinarySpatial(prepared.ready()),timestamp,witness,null);
        }
    }
}
