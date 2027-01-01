package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Source-only, bounded ordinary FULL read proof for active-roster POI
 * repairs. Actual POI repair ownership still comes from the original load.
 * Hold the exact inline terrain descriptor through the shared generation,
 * not a detached reconstruction or a checksum-only source. */
final class StockActivePoiTerrainCut implements AutoCloseable {
    private static final int MAX_RECORD=128<<10,MAX_REGIONS=16;
    private static final long MAX_BYTES=8L<<20;
    private StockActivePoiTerrainCut(){}
    static final class Source {
        final Path directory;
        final ChunkPos at;
        final List<StockPoiPeriodicCut.Identity> parents;
        final StockPoiPeriodicCut.Identity identity;
        private final byte[] record;
        private Source(Path directory,ChunkPos at,List<StockPoiPeriodicCut.Identity> parents,
                StockPoiPeriodicCut.Identity identity,byte[] record){
            this.directory=directory;this.at=at;this.parents=parents;this.identity=identity;this.record=record;
        }
        private void verifyParents()throws IOException{
            for(var parent:parents)parent.verify();identity.verify();
        }
        private void verify(AnvilRegionFile file)throws IOException{
            verifyParents();
            if(!file.diagnostics().isEmpty()||!file.currentReadSlot(at)||!file.hasChunk(at)||file.isExternal(at)||
                    !Files.notExists(directory.resolve(at.externalFilename()),NOFOLLOW_LINKS)||
                    !Arrays.equals(record,file.readInlineRecord(at).orElse(null))||!file.currentReadSlot(at))
                throw new IOException("active POI original FULL terrain source changed: "+at);
            verifyParents();
        }
    }

    /** Bound exact bytes from the actual ordinary FULL reader, without
     * altering the scalar POI plan or reading a normalized/proto source. */
    static Source capture(Path world,Path directory,ChunkPos at,byte[] loadedRaw){
        if(loadedRaw==null||loadedRaw.length>(2L<<20))return null;
        try{
            var parents=StockPoiPeriodicCut.parents(world,directory);
            var identity=StockPoiPeriodicCut.Identity.capture(directory.resolve(at.regionFilename()),false);
            if(parents==null||identity==null)return null;
            try(var file=AnvilRegionFile.openReadOnly(directory,at.regionX(),at.regionZ())){
                identity.verify();
                if(!file.diagnostics().isEmpty()||!file.currentReadSlot(at)||!file.hasChunk(at)||file.isExternal(at)||
                        !Files.notExists(directory.resolve(at.externalFilename()),NOFOLLOW_LINKS))return null;
                var record=file.readInlineRecord(at).orElse(null);
                if(record==null||record.length>MAX_RECORD)return null;
                var raw=AnvilCompression.fromId(Byte.toUnsignedInt(record[4])).decompress(Arrays.copyOfRange(record,5,record.length));
                if(!Arrays.equals(loadedRaw,raw)||!file.currentReadSlot(at)||
                        !Files.notExists(directory.resolve(at.externalFilename()),NOFOLLOW_LINKS))return null;
                var source=new Source(directory,at,parents,identity,record);
                source.verifyParents();return source;
            }
        }catch(IOException unavailable){return null;}
    }

    private static final class Held {
        final StockPoiPeriodicCut.Identity identity;
        final AnvilRegionFile file;
        Held(StockPoiPeriodicCut.Identity identity,AnvilRegionFile file){this.identity=identity;this.file=file;}
    }
    private final Map<Path,Held> regions=new LinkedHashMap<>();
    private final Map<StockPoiUpdates.Plan,Held> rows=new IdentityHashMap<>();
    private final List<StockPoiUpdates.Plan> order=new ArrayList<>();
    private final Set<Object> identities=new HashSet<>();
    private boolean closed;
    static StockActivePoiTerrainCut prepare(Map<Path,List<StockPoiUpdates.Plan>> selected)throws IOException{
        var cut=new StockActivePoiTerrainCut();boolean retained=false;long bytes=0;
        try{
            for(var entry:selected.entrySet())for(var plan:entry.getValue()){
                var source=plan.activeTerrain();
                if(source==null||!source.at.equals(plan.pos())||!source.directory.equals(entry.getKey())||
                        (bytes+=source.record.length)>MAX_BYTES)return null;
                source.verifyParents();
                var path=source.identity.path();var region=cut.regions.get(path);
                if(region==null){
                    if(cut.regions.size()>=MAX_REGIONS||!cut.identities.add(source.identity.key()))return null;
                    var file=AnvilRegionFile.openReadOnly(source.directory,source.at.regionX(),source.at.regionZ());
                    region=new Held(source.identity,file);cut.regions.put(path,region);
                }
                if(!region.identity.equals(source.identity)||cut.rows.put(plan,region)!=null)return null;
                cut.order.add(plan);source.verify(region.file);
            }
            retained=true;return cut;
        }catch(IOException stale){return null;}
        finally{if(!retained)cut.close();}
    }
    boolean disjoint(Set<Object> writableIdentities){return Collections.disjoint(identities,writableIdentities);}
    /** A terrain queue may use the same real region for a different
     * selected slot. Never admit an alias path or overlap a repair slot. */
    boolean compatible(StockTerrainPeriodicCut.MixedReady terrain){
        if(!identities.contains(terrain.identity()))return true;
        for(var plan:order){
            var source=plan.activeTerrain();
            if(!source.identity.key().equals(terrain.identity()))continue;
            if(!source.identity.path().equals(terrain.physicalPath())||terrain.contains(source.at))return false;
        }
        return true;
    }
    void verifyAll()throws IOException{verify(order);}
    void verify(List<StockPoiUpdates.Plan> selected)throws IOException{
        if(closed)throw new IOException("active POI terrain proof retired");
        for(var plan:selected){
            var region=rows.get(plan);var source=plan.activeTerrain();
            if(region==null||source==null||!region.identity.equals(source.identity))
                throw new IOException("foreign active POI source receipt");
            source.verify(region.file);
        }
    }
    @Override public void close()throws IOException{
        if(closed)return;closed=true;IOException failure=null;
        for(var region:regions.values())try{region.file.close();}
        catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
        if(failure!=null)throw failure;
    }
}
