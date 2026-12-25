package calcite.runtime;

import calcite.command.CommandLocalCoordinates;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import java.util.UUID;

/** Existing block command input consumes true local coordinates, not axis-aligned offsets. */
public final class StockLocalCommandInputTest {
    static PreparedCohortService.Player player(Vec3 p,float yaw,float pitch){
        var zero=new Vec3(0,0,0);
        var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(yaw,pitch),AuthoritativeMovement.Profile.SURVIVAL,
                p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Steve",1,"minecraft:overworld",motion);
    }
    private static void check(PreparedCohortService.Player p,String input,BlockPos expected){
        var got=new StockCommandInput(input).position(p);
        if(!got.equals(expected))throw new AssertionError(input+" -> "+got+" != "+expected);
    }
    public static void main(String[] args){
        var p=player(new Vec3(5.5,64,-2.5),0,0);
        check(p,"^ ^ ^",new BlockPos(5,64,-3));
        check(p,"^1 ^2 ^3",new BlockPos(6,66,0));
        check(player(new Vec3(5.5,64,-2.5),90,0),"^1 ^2 ^3",new BlockPos(2,66,-2));
        check(player(new Vec3(5.5,64,-2.5),0,90),"^ ^1 ^2",new BlockPos(5,62,-2));
        check(p,"~1 ~-0.5 ~2",new BlockPos(6,63,-1));
        for(String invalid:new String[]{"^ ~ ^","^NaN ^ ^","^ ^ ^1e400"}){
            try {new StockCommandInput(invalid).position(p);}
            catch(IllegalArgumentException rejected){continue;}
            throw new AssertionError("accepted invalid local input "+invalid);
        }
        Vec3 origin=new Vec3(10,64,-3);
        Vec3 placed=CommandLocalCoordinates.position(origin,25,40,1.5,.75,-2);
        if(Double.doubleToRawLongBits(placed.x())!=0x4028388f2fdf01d7L
                ||Double.doubleToRawLongBits(placed.y())!=0x40506198cdce5dc9L
                ||Double.doubleToRawLongBits(placed.z())!=0xc00973c1b47003fcL)
            throw new AssertionError("native local transform differs: "+placed);
        System.out.println("local/world mixed guards, orientation and floor verified");
    }
}
