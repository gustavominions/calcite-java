package calcite.game;

import java.util.List;

public final class LargeEntitySectionCollisionTest {
    private static final Vec3 ZERO=new Vec3(0,0,0);

    public static void main(String[] args) {
        // Native cal_3059.searched(), exact coordinates and half-open edges.
        var big=new Aabb(11.5,-54,4.5,19.5,-46,12.5);
        require(big.foundFrom(at(17.9,-46.5,8)),"just within adjacent horizontal section");
        require(!big.foundFrom(at(18,-46.5,8)),"2-block horizontal limit");
        require(big.foundFrom(at(17,-44.1,8)),"just within vertical section");
        require(!big.foundFrom(at(17,-44,8)),"4-block vertical limit");
        require(!big.foundFrom(at(17,-65,8)),"below owner section");
        require(big.foundFrom(at(-2.5,-50,8))&&!big.foundFrom(at(-2.6,-50,8)),"negative X section edge");
        require(big.foundFrom(at(12,-50,-2.5))&&!big.foundFrom(at(12,-50,-2.6)),"negative Z section edge");
        var boat=new Aabb(15,-54,4.5,16.375,-53.4375,5.875);
        require(boat.foundFrom(at(90,0,90)),"small boxes don't require section filter");
        // Exactly 4 in all dimensions is the native fast admission threshold.
        require(new Aabb(0,0,0,4,4,4).foundFrom(at(90,90,90)),"4 blocks inclusive");
        require(!new Aabb(0,0,0,4,4.000001,4).foundFrom(at(90,90,90)),"one oversized dimension");

        // Native held_up scene's two feet sections, six-block-high scaled collider:
        // one head stops a falling body, the next lets it pass despite overlapping.
        var holds=new Aabb(7,-48,7,10,-42,10);
        var misses=new Aabb(23,-49,7,26,-43,10);
        var a=fall(new Vec3(8.5,-41.5,8.5),holds);
        var b=fall(new Vec3(24.5,-42.5,8.5),misses);
        eq(-.5,a.displacement().y(),"reachable oversized collider clips fall");
        require(a.verticalBelow()&&a.onGround(),"reachable body landed");
        eq(-1,b.displacement().y(),"out-of-section collider doesn't clip");
        require(!b.verticalBelow()&&!b.onGround(),"unreachable body continues falling");

        // Actual MovementCollisionWorld hard-contact query.
        var nearArea=new Aabb(7.9,-42.25,7.9,8.4,-41.75,8.4);
        var farArea=new Aabb(23.9,-43.25,7.9,24.4,-42.75,8.4);
        require(!new MovementCollisionWorld(geometry(holds)).boxFree(snapshot(nearArea.center()),nearArea),
                "hard collider in its visible section");
        require(new MovementCollisionWorld(geometry(misses)).boxFree(snapshot(farArea.center()),farArea),
                "hard collider not in visible feet section");

        // Orb current contact shouldn't suppress gravity when its overlapping
        // large collider isn't in the sections searched by native.
        var orb=new ExperienceOrb(7,148,new Vec3(24.5,-43.1,8.5),3);
        orb.setVelocity(ZERO);
        orb.tick(orbWorld(misses),1,List.of(),List.of());
        eq(-43.1-.03,orb.position().y(),"orb gravity not suppressed by unreachable collider");
        var stopped=new ExperienceOrb(8,149,new Vec3(8.5,-42.1,8.5),3);
        stopped.setVelocity(ZERO);
        stopped.tick(orbWorld(holds),1,List.of(),List.of());
        eq(-42.1,stopped.position().y(),"reachable hard contact suppresses gravity");
        System.out.println("CAL-3059: native section edges, 2 falling bodies, hard-collider lookups and orb gravity");
    }

    private static BodyKinematics.Move fall(Vec3 feet,Aabb collider){
        var body=new Aabb(feet.x()-.49,feet.y(),feet.z()-.49,feet.x()+.49,feet.y()+.98,feet.z()+.49);
        return BodyKinematics.resolve(area->List.of(),List.of(collider),body,feet,new Vec3(0,-1,0),0,
                false,true,false,false,false,false,null);
    }
    private static MovementCollisionWorld.Geometry geometry(Aabb box){
        return new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb a,MovementCollisionWorld.Query q){return List.of();}
            public List<Aabb> entities(AuthoritativeMovement.Snapshot s,Aabb a){return box.intersects(a)?List.of(box):List.of();}
            public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos p){return true;}
        };
    }
    private static ExperienceOrb.World orbWorld(Aabb box){
        return new ExperienceOrb.World(){
            public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
            public List<Aabb> collisionEntities(ExperienceOrb orb){return List.of(box);}
        };
    }
    private static AuthoritativeMovement.Snapshot snapshot(Vec3 p){
        var motion=new AuthoritativeMovement.Physics(p,ZERO,false,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(motion,new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,
                p,p,ZERO,1,0,0,false,0,true,false);
    }
    private static Aabb at(double x,double y,double z){return new Aabb(x,y,z,x+.5,y+.5,z+.5);}
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(double want,double got,String why){if(Double.doubleToRawLongBits(want)!=Double.doubleToRawLongBits(got))throw new AssertionError(why+": "+got+" != "+want);}
}
