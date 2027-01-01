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
        private Ready(StockWorldRescue.OrdinarySpatialCapture source){this.source=source;}
        public StockWorldRescue.OrdinarySpatialCapture source(){return source;}
    }
    private record Source(StockPoiUpdates.Plan plan,AnvilRegionFile.EncodedChunk body){}
    private static final class Region {
        final Path path;
        final StockPoiPeriodicCut.Identity identity;
        final AnvilRegionFile file;
        final List<Source> rows=new ArrayList<>();
        long bytes;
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
            for(var row:rows)if(!source(row.plan))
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
            for(var region:regions)try{region.file.close();}
            catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
            if(failure!=null)throw failure;
            if(published){
                verifyParents();
                for(var region:regions)if(!region.rows.isEmpty())region.identity.verify();
            }
        }
    }

    static int checkpointPrefix(Path world,Path directory,String folder,Iterator<StockPoiUpdates.Plan> pending,
            int timestamp,StockWorldRescue journal,Runnable beginWrite,SavedWorldStart.OrdinaryRegionFenceWitness witness)throws IOException{
        final List<StockPoiPeriodicCut.Identity> parents;
        try{parents=StockPoiPeriodicCut.parents(world,directory);}
        catch(IOException unavailable){return 0;}
        if(parents==null)return 0;
        try(var held=new Held(parents)){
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
                // Preserve the same canonical exact before-image and
                // stale-prefix boundary of the existing ordinary POI owner.
                try{
                    if(!region.source(plan))break;
                    region.file.checkReplacePreflight(plan.pos());
                    region.file.checkEncodedReplacePreflight(plan.pos(),pack.length,AnvilCompression.DEFLATE);
                }catch(IOException unreadable){break;}
                var body=new AnvilRegionFile.EncodedChunk(plan.pos(),pack);
                encoded.add(body);region.rows.add(new Source(plan,body));region.bytes+=size;bytes+=size;
            }
            if(encoded.isEmpty())return 0;
            var cut=journal.captureOrdinaryPoi(folder,encoded);
            held.verifyParents();
            for(var region:held.regions)if(!region.rows.isEmpty())region.verifySources();
            // An append or later write failure may have published an exact
            // source. The existing POI uncertainty fence must retain it.
            beginWrite.run();held.published=true;
            var ready=new Ready(cut);
            journal.appendOrdinarySpatial(ready).require(ready);
            for(var region:held.regions){
                if(region.rows.isEmpty())continue;
                held.verifyParents();region.verifySources();
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,region.file);
                region.file.writePreflightBatch(region.bodies(),AnvilCompression.DEFLATE,timestamp);
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,region.file);
                region.file.force();
                held.verifyParents();region.identity.verify();
                witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.SYNCED,region.file);
            }
            return encoded.size();
        }
    }
}
