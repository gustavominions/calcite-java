package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One already-admitted healthy ordinary workstation edit with its exact
 * existing POI addition. Both existing inline descriptors and before-images
 * are held before the native spatial intents; original terrain-then-POI
 * publication order and an explicit same-handle force for each. */
final class StockJournaledPoiAddition implements AutoCloseable {
    private final ChunkPos at;
    private final Path terrainDir,poiDir;
    private final List<StockPoiPeriodicCut.Identity> terrainParents,poiParents;
    private final StockPoiPeriodicCut.Identity terrainIdentity,poiIdentity;
    private final AnvilRegionFile terrain,poi;
    private final byte[] terrainBefore,terrainPacked,poiBefore,poiPacked;
    private boolean journaled,terrainSynced,poiSynced;
    private StockJournaledPoiAddition(ChunkPos at,Path terrainDir,Path poiDir,
            List<StockPoiPeriodicCut.Identity> terrainParents,List<StockPoiPeriodicCut.Identity> poiParents,
            StockPoiPeriodicCut.Identity terrainIdentity,StockPoiPeriodicCut.Identity poiIdentity,
            AnvilRegionFile terrain,AnvilRegionFile poi,byte[] terrainBefore,byte[] terrainPacked,
            byte[] poiBefore,byte[] poiPacked){
        this.at=at;this.terrainDir=terrainDir;this.poiDir=poiDir;
        this.terrainParents=terrainParents;this.poiParents=poiParents;
        this.terrainIdentity=terrainIdentity;this.poiIdentity=poiIdentity;
        this.terrain=terrain;this.poi=poi;
        this.terrainBefore=terrainBefore;this.terrainPacked=terrainPacked;
        this.poiBefore=poiBefore;this.poiPacked=poiPacked;
    }

    static StockJournaledPoiAddition open(Path root,Path terrainDir,Path poiDir,ChunkPos at,
            byte[] terrainBefore,byte[] terrainPacked,StockPoiUpdates.Plan addition)throws IOException{
        if(!addition.ordinaryAddition()||!addition.pos().equals(at)||!addition.directory().equals(poiDir)
                ||addition.before()==null||!inline(terrainPacked))return null;
        var poiPacked=AnvilCompression.DEFLATE.compress(addition.after());
        if(!inline(poiPacked))return null;
        final List<StockPoiPeriodicCut.Identity> terrainParents,poiParents;
        final StockPoiPeriodicCut.Identity terrainIdentity,poiIdentity;
        try{
            terrainParents=StockPoiPeriodicCut.parents(root,terrainDir);
            poiParents=StockPoiPeriodicCut.parents(root,poiDir);
            terrainIdentity=StockPoiPeriodicCut.Identity.capture(terrainDir.resolve(at.regionFilename()),false);
            poiIdentity=StockPoiPeriodicCut.Identity.capture(poiDir.resolve(at.regionFilename()),false);
        }catch(IOException unavailable){return null;}
        if(terrainParents==null||poiParents==null||terrainIdentity==null||poiIdentity==null
                ||terrainIdentity.key().equals(poiIdentity.key()))return null;
        AnvilRegionFile terrain=null,poi=null;
        boolean keep=false;
        try{
            terrain=AnvilRegionFile.openExistingInlineDeferred(terrainDir,at.regionX(),at.regionZ());
            poi=AnvilRegionFile.openExistingInlineDeferred(poiDir,at.regionX(),at.regionZ());
            if(!terrain.diagnostics().isEmpty()||!poi.diagnostics().isEmpty())
                throw new IOException("unsafe existing workstation region");
            if(terrain.isExternal(at)||poi.isExternal(at)
                    ||!Files.notExists(terrainDir.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                    ||!Files.notExists(poiDir.resolve(at.externalFilename()),NOFOLLOW_LINKS))return null;
            var held=new StockJournaledPoiAddition(at,terrainDir,poiDir,terrainParents,poiParents,
                    terrainIdentity,poiIdentity,terrain,poi,terrainBefore,terrainPacked,addition.before(),poiPacked);
            held.verifyBoth();
            terrain.checkReplacePreflight(at);poi.checkReplacePreflight(at);
            terrain.checkEncodedReplacePreflight(at,terrainPacked.length,AnvilCompression.DEFLATE);
            poi.checkEncodedReplacePreflight(at,poiPacked.length,AnvilCompression.DEFLATE);
            keep=true;return held;
        }finally{if(!keep)closeBoth(terrain,poi);}
    }
    private static boolean inline(byte[] packed){
        return packed.length>0&&(packed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES<256;
    }
    private void identities()throws IOException{
        for(var p:terrainParents)p.verify();for(var p:poiParents)p.verify();
        terrainIdentity.verify();poiIdentity.verify();
    }
    private void before(AnvilRegionFile file,Path directory,byte[] expected)throws IOException{
        if(!file.hasChunk(at)||file.isExternal(at)||!Files.notExists(directory.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                ||!Arrays.equals(file.read(at).orElse(null),expected))
            throw new IOException("ordinary workstation checkpoint source changed at "+at);
    }
    private void verifyBoth()throws IOException{
        identities();before(terrain,terrainDir,terrainBefore);before(poi,poiDir,poiBefore);
    }
    void journal(StockWorldRescue rescue,String folder,CompoundTag updated,
                 SavedWorldStart.OrdinaryRegionFenceWitness witness)throws IOException{
        if(journaled)throw new IOException("workstation checkpoint already journaled");
        verifyBoth();
        rescue.ordinaryWorkstationAddition(folder,at,updated,terrainPacked,poiPacked);
        journaled=true;verifyBoth();
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,terrain);
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,poi);
    }
    void writeTerrain(int timestamp,SavedWorldStart.OrdinaryRegionFenceWitness witness)throws IOException{
        if(!journaled||terrainSynced)throw new IOException("workstation checkpoint terrain not awaiting durable journal");
        verifyBoth();
        terrain.writePreflightCompressed(at,terrainPacked,AnvilCompression.DEFLATE,timestamp);
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,terrain);
        terrain.force();identities();
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.SYNCED,terrain);
        terrainSynced=true;
    }
    void writePoi(int timestamp,SavedWorldStart.OrdinaryRegionFenceWitness witness)throws IOException{
        if(!journaled||!terrainSynced||poiSynced||terrain.late())
            throw new IOException("workstation checkpoint terrain not synced");
        identities();before(poi,poiDir,poiBefore);
        poi.writePreflightCompressed(at,poiPacked,AnvilCompression.DEFLATE,timestamp);
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,poi);
        poi.force();identities();
        witness.observe(SavedWorldStart.OrdinaryRegionFencePhase.SYNCED,poi);
        poiSynced=true;
    }
    private static void closeBoth(AnvilRegionFile terrain,AnvilRegionFile poi)throws IOException{
        IOException failure=null;
        if(terrain!=null)try{terrain.close();}catch(IOException e){failure=e;}
        if(poi!=null)try{poi.close();}catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        if(failure!=null)throw failure;
    }
    @Override public void close()throws IOException{
        closeBoth(terrain,poi);
        if(journaled)identities();
    }
}
