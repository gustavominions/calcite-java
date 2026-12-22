package calcite.world;

import calcite.game.BlockPos;
import calcite.game.EntityNumbers;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;

/** Saved Mob.isWithinHome bounds used by target selection. */
public record StockMobHome(BlockPos center,int radius) {
    public static StockMobHome read(CompoundTag saved){
        int radius=EntityNumbers.intOr(saved.children().get("home_radius"),-1);
        if(radius<0)return null;
        var tag=saved.children().get("home_pos");
        var xyz=tag==null?null:ChunkSidecarNbt.fixedInts(tag,3).numbers();
        return new StockMobHome(xyz==null?new BlockPos(0,0,0):new BlockPos(xyz[0],xyz[1],xyz[2]),radius);
    }
    public boolean contains(Vec3 feet){
        double dx=center.x()-(int)Math.floor(feet.x()),dy=center.y()-(int)Math.floor(feet.y()),dz=center.z()-(int)Math.floor(feet.z());
        return dx*dx+dy*dy+dz*dz<(double)(radius*radius);
    }
}
