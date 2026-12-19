package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Set;

/** Solid-boundary dungeon placement and detached chest/spawner initialization. */
final class DungeonDecoration {
    private static final int CHEST=SurfaceAssets.state("minecraft:chest"),SPAWNER=SurfaceAssets.state("minecraft:spawner"),
            COBBLESTONE=SurfaceAssets.state("minecraft:cobblestone"),MOSSY=SurfaceAssets.state("minecraft:mossy_cobblestone"),
            CAVE_AIR=SurfaceAssets.state("minecraft:cave_air");
    private static final int[] WALL_DIRECTIONS={2,5,3,4};
    private static final String[] MOBS={"minecraft:skeleton","minecraft:zombie","minecraft:zombie","minecraft:spider"};
    private final Set<String> protectedBlocks;

    DungeonDecoration(FeatureFacts facts) {
        protectedBlocks=Set.copyOf(facts.resolve("block","#minecraft:features_cannot_replace"));
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos origin) {
        var facts=world.facts();
        int xRadius=random.nextInt(2)+2,zRadius=random.nextInt(2)+2;
        int xEdge=xRadius+1,zEdge=zRadius+1,holes=0;
        for(int x=-xEdge;x<=xEdge;x++) for(int y=-1;y<=4;y++) for(int z=-zEdge;z<=zEdge;z++) {
            var at=origin.move(x,y,z);
            if((y==-1||y==4)&&!facts.solid(world.state(at))) return false;
            if(y==0&&(Math.abs(x)==xEdge||Math.abs(z)==zEdge)&&NetherDecoration.air(world,at)
                    &&NetherDecoration.air(world,at.move(0,1,0))) holes++;
        }
        if(holes<1||holes>5) return false;
        for(int x=-xEdge;x<=xEdge;x++) for(int y=3;y>=-1;y--) for(int z=-zEdge;z<=zEdge;z++) {
            var at=origin.move(x,y,z); int wall=world.state(at);
            if(Math.abs(x)==xEdge||y==-1||Math.abs(z)==zEdge) {
                if(at.y()>=world.level().minY()&&!facts.solid(world.state(at.move(0,-1,0)))) world.set(at,CAVE_AIR,2);
                else if(facts.solid(wall)&&!same(wall,CHEST))
                    safe(world,at,y==-1&&random.nextInt(4)!=0?MOSSY:COBBLESTONE,protectedBlocks);
            } else if(!same(wall,CHEST)&&!same(wall,SPAWNER)) safe(world,at,CAVE_AIR,protectedBlocks);
        }
        for(int chest=0;chest<2;chest++) for(int attempt=0;attempt<3;attempt++) {
            var at=origin.move(random.nextInt(xRadius*2+1)-xRadius,0,random.nextInt(zRadius*2+1)-zRadius);
            if(!NetherDecoration.air(world,at)) continue;
            int walls=0;
            for(int side:WALL_DIRECTIONS) if(facts.solid(world.state(move(at,side)))) walls++;
            if(walls==1) {
                safe(world,at,reorient(world,at),protectedBlocks);
                if(world.blockEntity(at,"minecraft:chest")) world.chestLoot(at,random.nextLong());
                break;
            }
        }
        safe(world,origin,SPAWNER,protectedBlocks);
        if(world.blockEntity(origin,"minecraft:spawner")) world.spawner(origin,MOBS[random.nextInt(MOBS.length)]);
        return true;
    }

    private static boolean same(int state,int other) { return FeatureFacts.blockId(state)==FeatureFacts.blockId(other); }
    private static Pos move(Pos p,int d) { return NetherDecoration.moved(p,NetherDecoration.SIDES[d]); }

    private static void safe(FeatureRegion world,Pos at,int state,Set<String> protectedBlocks) {
        if(!protectedBlocks.contains(FeatureFacts.block(world.state(at)))) world.set(at,state,2);
    }

    private static int reorient(FeatureRegion world,Pos p) {
        var facts=world.facts(); int wall=-1;
        for(int side:WALL_DIRECTIONS) {
            int state=world.state(move(p,side));
            if(same(state,CHEST)) return CHEST;
            if(facts.solidRender(state)) {
                if(wall!=-1) { wall=-1; break; }
                wall=side;
            }
        }
        int direction;
        if(wall!=-1) direction=wall^1;
        else {
            direction=2;
            for(int side:WALL_DIRECTIONS) if(FeatureFacts.property(CHEST,"facing",FeaturePredicates.direction(side))==CHEST) direction=side;
            if(facts.solidRender(world.state(move(p,direction)))) direction^=1;
            if(facts.solidRender(world.state(move(p,direction)))) direction=switch(direction) {
                case 2 -> 5; case 5 -> 3; case 3 -> 4; default -> 2;
            };
            if(facts.solidRender(world.state(move(p,direction)))) direction^=1;
        }
        return FeatureFacts.property(CHEST,"facing",FeaturePredicates.direction(direction));
    }
}
