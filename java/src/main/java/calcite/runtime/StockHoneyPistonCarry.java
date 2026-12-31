package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Native moving honey's moveStuckEntities, restricted to an isolated
 * existing grounded ordinary item on its actual horizontal surface.
 * The ordinary collision-push phase must have no recipient. */
final class StockHoneyPistonCarry {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int HONEY=R.blockStates().decode(new StringTag("minecraft:honey_block"));
    private static final Aabb BOX=new Aabb(.0625,0,.0625,.9375,.9375,.9375);
    private static final Set<String> FIELDS=Set.of("id","x","y","z","blockState","facing","progress","extending","source");
    private static final String[] DIRECTION={"down","up","north","south","west","east"};
    private StockHoneyPistonCarry(){}
    record Surface(Aabb shape,Aabb collision,Aabb stuck,int axis,int sign){}
    record Limit(Vec3 accumulated,Vec3 applied){}
    static boolean eligible(ResidentPistonShape m){
        return m.moved()==HONEY&&!m.source()&&m.facing()>=2&&m.facing()<=5&&(Float.floatToRawIntBits(m.progress())==0||m.progress()==.5F);
    }
    /** The current Java moving-block owner has a canonical typed row
     * with Name-form state and int-facing, the same resolved native
     * honey shape. Do not admit permissive defaults, foreign fields or
     * a moving block whose current palette facing disagrees. */
    static boolean row(BlockPos source,int state,CompoundTag row,ResidentPistonShape m){
        if(!eligible(m)||!ResidentPistonShape.moving(state))return false;
        var f=row.children();
        if(!f.keySet().equals(FIELDS)||!new StringTag("minecraft:piston").equals(f.get("id"))
                ||!new IntTag(source.x()).equals(f.get("x"))||!new IntTag(source.y()).equals(f.get("y"))||!new IntTag(source.z()).equals(f.get("z"))
                ||!new CompoundTag(Map.of("Name",new StringTag("minecraft:honey_block"))).equals(f.get("blockState"))
                ||!new IntTag(m.facing()).equals(f.get("facing"))||!new FloatTag(m.progress()).equals(f.get("progress"))
                ||!new ByteTag((byte)(m.extending()?1:0)).equals(f.get("extending"))||!new ByteTag((byte)0).equals(f.get("source")))return false;
        var text=R.commandText(state);
        return text.equals("minecraft:moving_piston[facing="+DIRECTION[m.facing()]+",type=normal]");
    }
    static Surface surface(BlockPos p,ResidentPistonShape m,List<Aabb> local){
        if(!eligible(m)||!local.equals(List.of(BOX)))return null;
        int move=m.extending()?m.facing():m.facing()^1,axis=move<4?2:0,sign=(move&1)==0?-1:1;
        float t=m.extending()?m.progress()-1F:1F-m.progress();
        double x=(double)p.x()+(m.facing()==5?1:m.facing()==4?-1:0)*t;
        double z=(double)p.z()+(m.facing()==3?1:m.facing()==2?-1:0)*t;
        var shape=BOX.move(x,p.y(),z);
        var collision=shape.sweep(axis==0?sign*.5:0,0,axis==2?sign*.5:0);
        var stuck=new Aabb(x,p.y()+BOX.maxY(),z,x+1,p.y()+1.5000010000000001,z+1);
        return new Surface(shape,collision,stuck,axis,sign);
    }
    static boolean carries(Surface s,Aabb body,Vec3 feet,boolean ground){
        // Native grounded + center over full area OR support-source.
        // This stronger surface lane proves center actually above the
        // inset honey top and never uses a guessed support-source OR.
        return ground&&feet.y()==s.shape().maxY()&&s.stuck().intersects(body)&&!s.collision().intersects(body)
                &&feet.x()>=s.shape().minX()&&feet.x()<=s.shape().maxX()
                &&feet.z()>=s.shape().minZ()&&feet.z()<=s.shape().maxZ()
                &&feet.x()>=s.stuck().minX()&&feet.x()<=s.stuck().maxX()
                &&feet.z()>=s.stuck().minZ()&&feet.z()<=s.stuck().maxZ();
    }
    static Limit limit(Surface surface,Vec3 prior,long previous,long now){
        if(previous!=now)prior=SavedBodyMotion.REST;
        int axis=surface.axis();double had=axis==0?prior.x():prior.z();
        double most=Math.clamp(had+surface.sign()*.5,-.51,.51),delta=most-had;
        var accumulated=axis==0?new Vec3(most,prior.y(),prior.z()):new Vec3(prior.x(),prior.y(),most);
        var applied=Math.abs(delta)<=(double)1e-5F?SavedBodyMotion.REST:
                axis==0?new Vec3(delta,0,0):new Vec3(0,0,delta);
        return new Limit(accumulated,applied);
    }
}
