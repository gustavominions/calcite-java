package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.ShapeCollision;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.util.ArrayList;
import java.util.Objects;

/** Loose-item collision and fluid observations from the ticketed dimension. */
public final class LiveItemPhysics implements LiveItemEntities.World, calcite.game.ExperienceOrb.World {
    private final TicketedStockLevel level;
    private final MovementShapeCatalog shapes;
    private final int minY,maxY;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    public LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY){
        this.level=Objects.requireNonNull(level);this.shapes=Objects.requireNonNull(shapes);
        if(minY>=maxY)throw new IllegalArgumentException("invalid dimension bounds");
        this.minY=minY;this.maxY=maxY;
    }
    @Override public boolean available(ChunkPos column){return level.full(column).isPresent();}
    @Override public int minY(){return minY;}
    @Override public int minimumY(){return minY;}
    @Override public java.util.List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){
        var out=new ArrayList<calcite.game.BodyKinematics.Contact>();
        for(int y=floor(area.minY())-1;y<=floor(area.maxY());y++)for(int z=floor(area.minZ());z<=floor(area.maxZ());z++)
            for(int x=floor(area.minX());x<=floor(area.maxX());x++){
                if(y<minY||y>=maxY)continue;
                var pos=new BlockPos(x,y,z);var state=level.block(pos);
                var shape=state.isPresent()?shapes.byState(state.getAsInt()).move(x,y,z):
                        ShapeCollision.Shape.of(new Aabb(x,y,z,x+1,y+1,z+1));
                if(shape.boxes().stream().anyMatch(b->ShapeCollision.meets(b,area)))
                    out.add(new calcite.game.BodyKinematics.Contact(pos,shape));
            }
        return java.util.List.copyOf(out);
    }
    @Override public boolean underwaterEyes(calcite.game.ExperienceOrb orb){
        var p=orb.position();return fluid(new Vec3(p.x(),p.y()+calcite.game.ExperienceOrb.EYES-.125,p.z()))==LiveItemEntities.Fluid.WATER;
    }
    @Override public boolean inLavaBlock(calcite.game.ExperienceOrb orb){return fluid(orb.position())==LiveItemEntities.Fluid.LAVA;}
    @Override public float supportFriction(calcite.game.ExperienceOrb orb,BlockPos support){return (float)groundFriction(orb.position());}
    private static Aabb box(Vec3 p){return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);}
    private static int floor(double n){return (int)Math.floor(n);}
    @Override public LiveItemEntities.Move move(Vec3 position,Vec3 velocity){
        var body=box(position);
        var area=body.sweep(velocity.x(),velocity.y(),velocity.z()).inflate(1,1,1);
        var shapesHere=new ArrayList<ShapeCollision.Shape>();
        for(int y=floor(area.minY());y<=floor(area.maxY());y++)for(int z=floor(area.minZ());z<=floor(area.maxZ());z++)
            for(int x=floor(area.minX());x<=floor(area.maxX());x++){
                if(y<minY||y>=maxY)continue;
                var state=level.block(new BlockPos(x,y,z));
                var shape=state.isPresent()?shapes.byState(state.getAsInt()).move(x,y,z):
                        ShapeCollision.Shape.of(new Aabb(x,y,z,x+1,y+1,z+1));
                if(shape.boxes().stream().anyMatch(b->ShapeCollision.meets(b,area)))shapesHere.add(shape);
            }
        Vec3 moved=ShapeCollision.clip(shapesHere,body,velocity);
        boolean ground=velocity.y()<0&&Math.abs(moved.y()-velocity.y())>1.0e-7;
        double vx=Math.abs(moved.x()-velocity.x())>1.0e-7?0:velocity.x();
        double vy=ground?velocity.y():Math.abs(moved.y()-velocity.y())>1.0e-7?0:velocity.y();
        double vz=Math.abs(moved.z()-velocity.z())>1.0e-7?0:velocity.z();
        return new LiveItemEntities.Move(new Vec3(position.x()+moved.x(),position.y()+moved.y(),position.z()+moved.z()),
                new Vec3(vx,vy,vz),ground);
    }
    @Override public LiveItemEntities.Fluid fluid(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()+.125),floor(position.z())));
        if(state.isEmpty())return LiveItemEntities.Fluid.NONE;
        String text=registry.commandText(state.getAsInt());
        if(text.equals("minecraft:lava")||text.startsWith("minecraft:lava["))return LiveItemEntities.Fluid.LAVA;
        if(text.equals("minecraft:water")||text.startsWith("minecraft:water[")||text.contains("waterlogged=true")
                ||text.startsWith("minecraft:bubble_column"))return LiveItemEntities.Fluid.WATER;
        return LiveItemEntities.Fluid.NONE;
    }
    @Override public double groundFriction(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()-.01),floor(position.z())));
        if(state.isEmpty())return .6;
        String text=registry.commandText(state.getAsInt());
        if(text.startsWith("minecraft:blue_ice"))return .989;
        if(text.startsWith("minecraft:ice")||text.startsWith("minecraft:packed_ice")||text.startsWith("minecraft:frosted_ice"))return .98;
        if(text.startsWith("minecraft:slime_block"))return .8;
        return .6;
    }
}
