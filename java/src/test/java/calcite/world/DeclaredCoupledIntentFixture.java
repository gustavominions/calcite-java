package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.runtime.PlayerSaveFiles;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.*;

/** Inspect the actual durable candidate images, not synthetic JSON or a mocked writer. */
public final class DeclaredCoupledIntentFixture {
    private DeclaredCoupledIntentFixture(){}
    public static void assertCandidate(Path root,GeneratedBlockRegistry registry,UUID player,
            CompoundTag expectedPlayer,ChunkPos center,int x,int y,int z,int expectedState)throws Exception{
        var receipt=DeclaredCoupledIntent.inspect(root);
        if(!receipt.player().player().equals(player))throw new AssertionError("coupled UUID differs");
        var candidate=NbtCodec.readCompressedNamed(new ByteArrayInputStream(receipt.player().next()),NbtCodec.DEFAULT_LIMITS);
        if(!candidate.tag().equals(expectedPlayer))throw new AssertionError("ordinary inventory consumption candidate differs");
        var row=receipt.terrain().stream().filter(r->r.at().equals(center)).findFirst().orElseThrow();
        var doc=ChunkNbtDocument.read(AnvilCompression.fromId(row.codec()).decompress(row.after()));
        var section=doc.section(y>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()).orElseThrow();
        if(section.get(x&15,y&15,z&15)!=expectedState)throw new AssertionError("coupled actual typed terrain target differs");
        var vanilla=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var retained=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()).orElseThrow();
        if(retained.get(1,0,1)<vanilla)throw new AssertionError("coupled named state erased");
    }
    public static void interruptAfterTerrain(Path root,calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws Exception{
        SavedWorldStart.recoverDeclaredSurvivalIntent(root,epoch,cut->{
            if(cut==DeclaredCoupledIntent.Cut.AFTER_TERRAIN)throw new java.io.IOException("fixture cut after durable terrain family");
        });
        throw new AssertionError("missed terrain fault cut");
    }
    public static void interruptAfterPlayer(Path root,calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws Exception{
        SavedWorldStart.recoverDeclaredSurvivalIntent(root,epoch,cut->{
            if(cut==DeclaredCoupledIntent.Cut.AFTER_PLAYER)throw new java.io.IOException("fixture cut after durable player family");
        });
        throw new AssertionError("missed player fault cut");
    }
    public static void interruptAfterEntity(Path root,calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws Exception{
        SavedWorldStart.recoverDeclaredSurvivalIntent(root,epoch,cut->{
            if(cut==DeclaredCoupledIntent.Cut.AFTER_ENTITY)throw new java.io.IOException("fixture cut after durable entity family");
        });
        throw new AssertionError("missed entity fault cut");
    }
    public static void interruptAfterStatistics(Path root,calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws Exception{
        SavedWorldStart.recoverDeclaredSurvivalIntent(root,epoch,cut->{
            if(cut==DeclaredCoupledIntent.Cut.AFTER_STATISTICS)throw new java.io.IOException("fixture cut after durable statistic family");
        });
        throw new AssertionError("missed statistic fault cut");
    }
    public static void assertBreakEntityPhase(Path root,Path folder,boolean after)throws Exception{
        var row=DeclaredCoupledIntent.inspect(root).drop();
        if(new ItemEntityAnvil(folder).coupledPhase(row)!=(after?ItemEntityAnvil.DropPhase.AFTER:ItemEntityAnvil.DropPhase.BEFORE))
            throw new AssertionError("coupled entity phase differs");
    }
    public static void interruptLivePickupAfterEntity(DeclaredBlockStorage storage)throws Exception{
        storage.observeCoupledPickup(cut->{if(cut==DeclaredCoupledIntent.Cut.AFTER_ENTITY)
            throw new java.io.IOException("fixture actual live pickup cut after entity clear");});
    }
    public static void assertPickupCleared(Path root,Path folder)throws Exception{
        var receipt=DeclaredCoupledIntent.inspect(root);
        if(receipt.pickup()==null||new ItemEntityAnvil(folder).pickupPhase(receipt.pickup())!=ItemEntityAnvil.DropPhase.AFTER)
            throw new AssertionError("physical pickup clear missing");
    }
    public static void assertTerrainAfter(Path root,Path region)throws Exception{
        var receipt=DeclaredCoupledIntent.inspect(root);
        for(var row:receipt.terrain())try(var file=AnvilRegionFile.openReadOnly(region,row.at().regionX(),row.at().regionZ())){
            if(file.timestamp(row.at())!=row.afterTimestamp()||
                    !Arrays.equals(file.readInlineRecord(row.at()).orElseThrow(),row.afterInline()))
                throw new AssertionError("coupled terrain physical replay differs "+row.at());
        }
    }
    public static void assertPlayerAfter(Path root)throws Exception{
        var player=DeclaredCoupledIntent.inspect(root).player();
        var folder=root.resolve("players/data");
        if(!Arrays.equals(java.nio.file.Files.readAllBytes(folder.resolve(player.player()+".dat")),player.next())||
                !Arrays.equals(java.nio.file.Files.readAllBytes(folder.resolve(player.player()+".dat_old")),player.primary()))
            throw new AssertionError("coupled ordinary player pair after image differs");
    }
}
