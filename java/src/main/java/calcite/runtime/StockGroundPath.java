package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.game.MovementShapeCatalog;
import calcite.game.VanillaPathTerrain;
import calcite.game.Vec3;
import calcite.game.WalkNodeEvaluator;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Actual stock GroundPathNavigation search on the admitted held neutral
 * geometry; source WalkNodeEvaluator, not an inferred canStand graph. */
final class StockGroundPath {
    private StockGroundPath(){}
    static final class Unproved extends RuntimeException {
        static final Unproved INSTANCE=new Unproved();
        private Unproved(){super(null,null,false,false);}
    }
    private static final VanillaPathTerrain.States STATES=states();
    private static VanillaPathTerrain.States states(){
        try{return VanillaPathTerrain.States.builtin();}
        catch(IOException invalid){throw new ExceptionInInitializerError(invalid);}
    }
    static WalkNodeEvaluator.Type rawType(int state){return STATES.type(state);}
    static MobPathSearch.Path find(Vec3 feet,BlockPos goal,float width,float height,int minY,
                                   MovementShapeCatalog shapes,VanillaPathTerrain.Level held){
        return find(feet,goal,width,height,minY,shapes,held,16,1,true,3);
    }
    static MobPathSearch.Path find(Vec3 feet,BlockPos goal,float width,float height,int minY,
                                   MovementShapeCatalog shapes,VanillaPathTerrain.Level held,int range,int reach,boolean floats,int maxFall){
        return find(feet,goal,width,height,minY,shapes,held,range,reach,floats,maxFall,null);
    }
    static MobPathSearch.Path find(Vec3 feet,BlockPos goal,float width,float height,int minY,
                                   MovementShapeCatalog shapes,VanillaPathTerrain.Level held,int range,int reach,boolean floats,int maxFall,
                                   MobPathSearch.FarmScratch scratch){
        return find(feet,goal,width,height,minY,shapes,held,range,reach,floats,maxFall,scratch,null,false);
    }
    static MobPathSearch.Path findFloating(Vec3 feet,BlockPos goal,float width,float height,int minY,
            MovementShapeCatalog shapes,VanillaPathTerrain.Level held,java.util.function.IntPredicate water,
            MobPathSearch.FarmScratch scratch){
        return findWaterGeometry(feet,goal,width,height,minY,shapes,held,water,scratch,true);
    }
    static MobPathSearch.Path findWaterGeometry(Vec3 feet,BlockPos goal,float width,float height,int minY,
            MovementShapeCatalog shapes,VanillaPathTerrain.Level held,java.util.function.IntPredicate water,
            MobPathSearch.FarmScratch scratch,boolean floating){
        return find(feet,goal,width,height,minY,shapes,held,16,1,true,3,scratch,water,floating);
    }
    static VanillaPathTerrain rawTerrain(VanillaPathTerrain.Level held,int minY,MovementShapeCatalog shapes){
        return new VanillaPathTerrain(held,minY,STATES,shapes);
    }
    static VanillaPathTerrain rawTerrain(VanillaPathTerrain.Level held,int minY,MovementShapeCatalog shapes,VanillaPathTerrain.RawCache cache){
        return new VanillaPathTerrain(held,minY,STATES,shapes,cache);
    }
    private static MobPathSearch.Path find(Vec3 feet,BlockPos goal,float width,float height,int minY,
            MovementShapeCatalog shapes,VanillaPathTerrain.Level held,int range,int reach,boolean floats,int maxFall,
            MobPathSearch.FarmScratch scratch,java.util.function.IntPredicate water,boolean floating){
        double half=width/2.0;
        var bounds=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half);
        var terrain=new VanillaPathTerrain(held,minY,STATES,shapes)
                .forMob(new VanillaPathTerrain.Mob(feet,width,height,false,true,false,Map.of()));
        var mob=new WalkNodeEvaluator.Seeker(feet,bounds,width,height,.6F,maxFall,minY,false,floats,false);
        // Native getFloorLevel is half up a floatable cell, not its
        // empty collider top. MoveControl.getGroundY remains separate.
        var floors=water==null?terrain:new WalkNodeEvaluator.Terrain(){
            public WalkNodeEvaluator.Type at(BlockPos p){return terrain.at(p);}
            public double floor(BlockPos p){return water.test(held.state(p))?p.y()+.5:terrain.floor(p);}
            public boolean collides(Aabb box){return terrain.collides(box);}
        };
        var walk=new WalkNodeEvaluator(floors,mob,Map.of());
        // WalkNodeEvaluator.getStart: grounded at floor(y + .5), then
        // first viable corner of the actual body when its center rejects.
        int y=floor(feet.y()+.5);
        if(floating){
            // WalkNodeEvaluator.getStart: the last water cell, not the
            // first air of Navigation.getTempMobPos. Held reader bounds
            // the actual scan, and may refuse unknown source geometry.
            int x=floor(feet.x()),z=floor(feet.z());y=floor(feet.y());
            while(water.test(held.state(new BlockPos(x,y,z))))y++;
            y--;
        }
        var from=new BlockPos(floor(feet.x()),y,floor(feet.z()));
        var start=walk.candidate(from);
        if(!startable(start)){
            corners:for(double x:new double[]{bounds.minX(),bounds.maxX()})
                for(double z:new double[]{bounds.minZ(),bounds.maxZ()}){
                    var next=walk.candidate(new BlockPos(floor(x),y,floor(z)));
                    if(startable(next)){start=next;break corners;}
                }
        }
        // Farm moveTo(entity) reaches one block within follow base 16;
        // stock ZombieAttackGoal needs the actual goal block (reach=0)
        // over its unmodified follow base 35. Same finder, distinct bound.
        var limits=new MobPathSearch.Limits(range,reach,16*range,1,false,false);
        return (scratch==null?MobPathSearch.find(start,List.of(goal),walk,limits):scratch.find(start,goal,walk,limits)).orElse(null);
    }
    private static boolean startable(MobPathSearch.Candidate node){
        return node.kind()!=WalkNodeEvaluator.Type.OPEN.ordinal()&&node.malus()>=0;
    }
    private static int floor(double d){return (int)Math.floor(d);}
}
