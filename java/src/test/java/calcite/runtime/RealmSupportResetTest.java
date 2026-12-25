package calcite.runtime;

import calcite.game.*;
import java.util.*;

public final class RealmSupportResetTest {
    private static final Vec3 FAR=new Vec3(1600.6,-60,1600.5),HERE=new Vec3(8.5,100,8.5),ZERO=new Vec3(0,0,0);
    private static final BlockPos OLD=new BlockPos(1600,-61,1600),NEW=new BlockPos(8,99,8);
    private static final AuthoritativeMovement.Angles LOOK=new AuthoritativeMovement.Angles(0,0);

    public static void main(String[] args){
        var source=new TraceGeometry();var destination=new TraceGeometry();
        var player=player(source);
        var warp=player.changeRealm(new MovementCollisionWorld(destination),HERE,LOOK);
        require(player.snapshot().physics().supportingBlock()==null,"old supporting block cleared before destination accept");
        require(StockLanding.onBlock(null,player.snapshot().position(),player.snapshot().physics().supportingBlock()).equals(NEW),"between arrival and accept uses local block below");
        // The actual movement owner consumes the client's ordinary absolute teleport accept.
        var result=player.acceptTeleport(warp.id(),HERE,LOOK,AuthoritativeMovement.Rules.DEFAULT,true);
        require(result.outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&!result.state().physics().onGround(),"zero-motion accept leaves airborne");
        require(result.state().physics().supportingBlock()==null&&!result.state().awaitingTeleport(),"old support not retained by accept");
        require(!destination.reads.isEmpty(),"destination world was consulted");
        for(var p:destination.reads)require(p.chunk().x()==0&&p.chunk().z()==0,
                "old coordinates read in new dimension: "+p);
        require(source.reads.isEmpty(),"source chunks not read while changing realm");
        var same=player(source);same.teleport(HERE,LOOK);
        require(OLD.equals(same.snapshot().physics().supportingBlock()),"same-dimension teleport unchanged");
        System.out.println("CAL-3249: existing realm reset keeps new block support and destination queries local; within-realm pre-accept support unchanged");
    }
    private static AuthoritativeMovement player(TraceGeometry g){
        var physics=new AuthoritativeMovement.Physics(FAR,ZERO,true,false,true,true,OLD,false);
        var p=new AuthoritativeMovement(new MovementCollisionWorld(g),physics,LOOK,AuthoritativeMovement.Profile.SURVIVAL);
        p.markLoaded();p.beginServerTick();return p;
    }
    private static final class TraceGeometry implements MovementCollisionWorld.Geometry{
        final List<BlockPos> reads=new ArrayList<>();
        public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb a,MovementCollisionWorld.Query q){
            reads.add(new BlockPos((int)Math.floor(a.minX()),(int)Math.floor(a.minY()),(int)Math.floor(a.minZ())));return List.of();
        }
        public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos p){reads.add(p);return true;}
        public float speedFactor(AuthoritativeMovement.Snapshot s,Vec3 feet,BlockPos support){
            reads.add(StockLanding.onBlock(null,feet,support));return 1;
        }
    }
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
}
