package calcite.world;

import calcite.game.MovementShapeCatalog;
import java.io.IOException;
import java.util.Map;
import calcite.wire.NbtCodec;
import java.util.Optional;

/** Original dry static subset of Calcite's anchor_stand_up_position (MIT). */
public final class SavedAnchorDismount {
    private static final String ANCHOR="minecraft:respawn_anchor";
    private static final int[][] AROUND={{0,-1},{-1,0},{0,1},{1,0},{-1,-1},{1,-1},{-1,1},{1,1}};
    public record Stand(SavedBedDismount.Stand landing,int before,int after){}
    private SavedAnchorDismount(){}

    public static Optional<Stand> select(SavedBedDismount.States states,MovementShapeCatalog shapes,
                                  SavedBedDismount.Border border,BlockPos p)throws IOException{
        var registry=VanillaWorldRegistries.v26_4_1();
        int before=states.at(p.x(),p.y(),p.z());
        var block=registry.blockAt(before);
        if(!block.name().equals(ANCHOR)){
            if(!safeStatic(block.name()))throw new IOException("unsupported saved respawn block at recorded anchor");
            return Optional.empty();
        }
        int charges=Integer.parseInt(SavedBedDismount.property(block,before,"charges"));
        if(charges==0)return Optional.empty();
        int after=registry.blockStates().decode(new NbtCodec.CompoundTag(Map.of("id",new NbtCodec.StringTag(ANCHOR), "properties",new NbtCodec.CompoundTag(Map.of("charges",new NbtCodec.StringTag(Integer.toString(charges-1)))))));
        if(after<0)throw new IOException("pinned anchor charge state is missing");
        for(int x=p.x()-3;x<=p.x()+3;x++)for(int z=p.z()-3;z<=p.z()+3;z++)
            for(int y=p.y()-3;y<=p.y()+4;y++){
                if(x==p.x()&&y==p.y()&&z==p.z())continue;
                int id=states.at(x,y,z);var name=registry.blockAt(id).name();
                if(ChunkProperties.vanilla26_4_1().fluid(id)||!safeStatic(name))
                    throw new IOException("unsupported saved anchor collision state: "+name);
            }
        for(boolean avoidDanger:new boolean[]{true,false}){
            for(int dy:new int[]{0,-1,1})for(var step:AROUND){
                var safe=SavedBedDismount.safe(states,shapes,border,p,p.x()+step[0],p.y()+dy,p.z()+step[1],avoidDanger);
                if(safe.isPresent())return Optional.of(new Stand(safe.orElseThrow(),before,after));
            }
            var above=SavedBedDismount.safe(states,shapes,border,p,p.x(),p.y()+1,p.z(),avoidDanger);
            if(above.isPresent())return Optional.of(new Stand(above.orElseThrow(),before,after));
        }
        return Optional.empty();
    }
    private static boolean safeStatic(String name){
        return SavedBedDismount.dryStatic(name)||name.equals("minecraft:netherrack")||
                name.equals("minecraft:basalt")||name.equals("minecraft:blackstone");
    }
}
