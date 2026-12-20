package calcite.world;

import calcite.game.BlockPos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

/** Read-only POI region search. No terrain tickets or region creation are performed here. */
final class PortalPoiSearch {
    private PortalPoiSearch() {}
    @FunctionalInterface interface Pending { Optional<calcite.wire.NbtCodec.CompoundTag> get(ChunkPos pos)throws IOException; }

    static Optional<BlockPos> find(Path directory,int minSection,int sections,BlockPos origin,int radius,
                                   Set<BlockPos> rejected,Pending pending)throws IOException {
        BlockPos best=null;
        double bestDistance=Double.POSITIVE_INFINITY;
        int minX=(origin.x()-radius)>>4,maxX=(origin.x()+radius)>>4;
        int minZ=(origin.z()-radius)>>4,maxZ=(origin.z()+radius)>>4;
        for(int rx=minX>>5;rx<=maxX>>5;rx++)for(int rz=minZ>>5;rz<=maxZ>>5;rz++){
            Path file=directory.resolve("r."+rx+"."+rz+".mca");
            boolean exists=Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS);
            try(var region=exists?AnvilRegionFile.openReadOnly(directory,rx,rz):null) {
                for(int cx=Math.max(minX,rx<<5);cx<=Math.min(maxX,(rx<<5)+31);cx++)
                    for(int cz=Math.max(minZ,rz<<5);cz<=Math.min(maxZ,(rz<<5)+31);cz++){
                        var pos=new ChunkPos(cx,cz);
                        var root=pending.get(pos);
                        if(root.isEmpty()&&region!=null){
                            var data=region.read(pos);
                            if(data.isPresent())root=Optional.of(ChunkSidecarNbt.read(data.orElseThrow()));
                        }
                        if(root.isEmpty())continue;
                        var decoded=PoiChunkData.readCurrent(minSection,sections,PoiChunkData.upgrade(root.orElseThrow()));
                        for(var section:decoded.chunk().sections().values())for(var poi:section.records()){
                            if(!poi.type().equals("minecraft:nether_portal")||poi.x()>>4!=cx||poi.z()>>4!=cz
                                    ||Math.abs((long)poi.x()-origin.x())>radius||Math.abs((long)poi.z()-origin.z())>radius)continue;
                            var candidate=new BlockPos(poi.x(),poi.y(),poi.z());
                            if(rejected.contains(candidate))continue;
                            double dx=(double)poi.x()-origin.x(),dy=(double)poi.y()-origin.y(),dz=(double)poi.z()-origin.z();
                            double d=dx*dx+dy*dy+dz*dz;
                            if(d<bestDistance||(d==bestDistance&&(best==null||poi.y()<best.y()))){
                                best=candidate;bestDistance=d;
                            }
                        }
                    }
            }
        }
        return Optional.ofNullable(best);
    }
}
