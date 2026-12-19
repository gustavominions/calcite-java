package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Checked sidecar evidence for precisely one orb in a detached, fully read saved neighborhood. */
final class OrdinaryOrbAnvil {
    private final Path directory;
    private final OrdinaryOrbSection.Orb orb;
    private final Map<ChunkPos,Optional<String>> before;

    private OrdinaryOrbAnvil(Path directory,OrdinaryOrbSection.Orb orb,Map<ChunkPos,Optional<String>> before){
        this.directory=directory;this.orb=orb;this.before=Map.copyOf(before);
    }

    static OrdinaryOrbAnvil read(Path directory,Set<ChunkPos> cohort,ChunkPos target)throws IOException{
        if(!cohort.contains(target))throw new IOException("orb section is outside the prepared neighborhood");
        OrdinaryOrbSection.Orb orb=null;
        var input=new HashMap<ChunkPos,Optional<String>>();
        for(var p:cohort.stream().sorted(java.util.Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList()){
            var bytes=read(directory,p);
            var parsed=bytes.isEmpty()?OrdinaryOrbSection.NoSection.ABSENT:
                    new OrdinaryOrbSection.SavedSection(ChunkSidecarNbt.read(bytes.orElseThrow()));
            var evidence=OrdinaryOrbSection.classify(p,parsed);
            if(p.equals(target)&&evidence instanceof OrdinaryOrbSection.Orb accepted)orb=accepted;
            else if(p.equals(target)||(evidence!=OrdinaryOrbSection.Status.ABSENT&&evidence!=OrdinaryOrbSection.Status.EMPTY))
                throw new IOException("invalid saved orb neighborhood at "+p+": "+evidence);
            input.put(p,bytes.map(OrdinaryOrbAnvil::digest));
        }
        return new OrdinaryOrbAnvil(directory,java.util.Objects.requireNonNull(orb),input);
    }

    private static Optional<byte[]> read(Path directory,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(directory,at.regionX(),at.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe entity region at "+at);
            return file.read(at);
        }catch(NoSuchFileException absent){
            // A missing external body is not an absent region.
            if(!Files.notExists(regionPath(directory,at),LinkOption.NOFOLLOW_LINKS))throw absent;
            return Optional.empty();
        }
    }

    OrdinaryOrbSection.Orb orb(){return orb;}

    record Write(OrdinaryOrbAnvil source,Optional<CompoundTag> entity){
        void publish(int timestamp,Runnable beginWrite)throws IOException{
            var position=source.orb.section();
            // Refuse newly arrived neighbors before touching the target or the player file.
            for(var key:source.before.keySet()){
                if(!source.before.get(key).equals(read(source.directory,key).map(OrdinaryOrbAnvil::digest)))
                    throw new IOException("saved orb neighborhood changed at "+key);
            }
            var path=regionPath(source.directory,position);
            if(!Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("saved orb region is not a regular file");
            byte[] payload=entity.isEmpty()?null:AnvilCompression.DEFLATE.compress(
                    ChunkSidecarNbt.write(EntityChunkData.writeCurrent(position,List.of(entity.orElseThrow()))));
            try(var file=AnvilRegionFile.open(source.directory,position.regionX(),position.regionZ(),true)){
                file.checkReplacePreflight(position);
                if(!source.before.get(position).equals(file.read(position).map(OrdinaryOrbAnvil::digest)))
                    throw new IOException("saved orb region changed before publication");
                if(payload!=null)file.checkEncodedReplacePreflight(position,payload.length,AnvilCompression.DEFLATE);
                beginWrite.run();
                if(payload==null)file.clear(position,timestamp);
                else file.writePreflightCompressed(position,payload,AnvilCompression.DEFLATE,timestamp);
            }
        }
    }

    private static Path regionPath(Path directory,ChunkPos p){return directory.resolve("r."+p.regionX()+"."+p.regionZ()+".mca");}

    private static String digest(byte[] bytes){
        try{return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException unavailable){throw new AssertionError(unavailable);}
    }
}
