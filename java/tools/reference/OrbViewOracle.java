package calcite.rig.vanilla;

import calcite.runtime.ExperienceOrbTracking;
import calcite.runtime.PlayerChunkView;
import calcite.world.ChunkPos;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.resources.Identifier;

/** Independent official chunk-view membership and experience-orb type parameters. */
public final class OrbViewOracle {
    public static void main(String[] args) {
        var output=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var orb=BuiltInRegistries.ENTITY_TYPE.get(Identifier.parse("minecraft:experience_orb")).orElseThrow().value();
        if(BuiltInRegistries.ENTITY_TYPE.getId(orb)!=50
                || orb.clientTrackingRange()!=ExperienceOrbTracking.RANGE_CHUNKS
                || orb.updateInterval()!=ExperienceOrbTracking.UPDATE_INTERVAL || !orb.trackDeltas())
            throw new AssertionError("official orb type/interval/range/delta mismatch");
        int n=0;
        for(var center:new ChunkPos[]{new ChunkPos(0,0),new ChunkPos(-34,123),new ChunkPos(1_875_000,-1_875_000)}) {
            for(int radius=2;radius<=32;radius++) {
                var javaView=new PlayerChunkView.View(center,radius);
                var mojangView=ChunkTrackingView.of(new net.minecraft.world.level.ChunkPos(center.x(),center.z()),radius);
                for(int dx=-radius-3;dx<=radius+3;dx++) for(int dz=-radius-3;dz<=radius+3;dz++) {
                    int x=center.x()+dx,z=center.z()+dz;
                    if(javaView.sees(new ChunkPos(x,z))!=mojangView.contains(x,z))
                        throw new AssertionError("official chunk view mismatch for "+center+" at "+x+","+z+" radius "+radius);
                    n++;
                }
            }
        }
        output.println("Official XP-orb type 50, range 6, interval 20 and velocity tracking; "+n+" official chunk-view memberships exact");
    }
}
