package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.HashSet;
import java.util.Set;

/** Ground replacement and vegetation placement for the stock patch features. */
final class VegetationPatch {
    private static final int[][] SIDES={{0,0,-1},{1,0,0},{0,0,1},{-1,0,0},{0,-1,0}};
    private final Set<String> replaceable;
    private final FeatureProviders.Provider ground;
    private final PlacedBlockFeature vegetation;
    private final CarverProviders.IntDraw depth,radius;
    private final int inward,vertical;
    private final float extraBottom,chance,extraEdge;
    private final boolean waterlogged;

    VegetationPatch(java.util.Map<?,?> config,FeatureFacts facts,FeatureProviders providers,
                    PlacedBlockFeature vegetation,boolean waterlogged) {
        replaceable=Set.copyOf(facts.resolve("block",config.get("replaceable")));
        ground=providers.read(config.get("ground_state"));
        this.vegetation=vegetation;this.waterlogged=waterlogged;
        depth=CarverProviders.integer(config.get("depth"),1,128).sample();
        radius=CarverProviders.integer(config.get("xz_radius"),Integer.MIN_VALUE,Integer.MAX_VALUE).sample();
        inward=switch(SurfaceAssets.text(config.get("surface"))) {
            case "floor" -> -1;case "ceiling" -> 1;
            default -> throw new IllegalArgumentException("unknown patch surface");
        };
        vertical=CarverProviders.intField(config,"vertical_range",1,256);
        extraBottom=CarverProviders.probability(config,"extra_bottom_block_chance");
        chance=CarverProviders.probability(config,"vegetation_chance");
        extraEdge=CarverProviders.probability(config,"extra_edge_column_chance");
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos origin) {
        long rangeX=(long)radius.draw(random)+1,rangeZ=(long)radius.draw(random)+1;
        if(rangeX<0||rangeZ<0)return false;
        world.checkPlacementArea(2*rangeX+1,2*rangeZ+1);
        int xr=(int)rangeX,zr=(int)rangeZ;
        var surface=new HashSet<BlockPos>();
        FeatureProviders.GroundColumn scratch=null;
        for(int dx=-xr;dx<=xr;dx++) for(int dz=-zr;dz<=zr;dz++) {
            world.placementStep();
            boolean xe=dx==-xr||dx==xr,ze=dz==-zr||dz==zr;
            if(xe&&ze)continue;
            if((xe||ze)&&(extraEdge==0||random.nextFloat()>extraEdge))continue;
            int y=origin.y(),x=origin.x()+dx,z=origin.z()+dz;
            for(int i=0;i<vertical&&air(world,new Pos(x,y,z));i++) y+=inward;
            for(int i=0;i<vertical&&!air(world,new Pos(x,y,z));i++) y-=inward;
            Pos top=new Pos(x,y,z),below=top.move(0,inward,0);
            int face=inward<0?1:0;
            if(!air(world,top)||!world.facts().sturdy(world.state(below),face))continue;
            int count=depth.draw(random)+(extraBottom>0&&random.nextFloat()<extraBottom?1:0);
            if(scratch==null&&count>=2&&count<=32&&ground.hasGroundColumn())scratch=new FeatureProviders.GroundColumn();
            if(placeGround(world,random,below,count,scratch))surface.add(new BlockPos(x,below.y(),z));
        }
        if(waterlogged) {
            var water=new HashSet<BlockPos>();
            for(var b:surface) if(!exposed(world,new Pos(b.x(),b.y(),b.z())))water.add(b);
            for(var b:water)world.set(new Pos(b.x(),b.y(),b.z()),SurfaceAssets.state("minecraft:water"),2);
            surface=water;
        }
        for(var b:surface) if(chance>0&&random.nextFloat()<chance) {
            Pos p=new Pos(b.x(),b.y(),b.z());
            if(waterlogged) {
                if(vegetation.place(world,random,p.move(0,-1-inward,0))) {
                    int state=world.state(p),wet=FeatureFacts.property(state,"waterlogged","true");
                    if(wet>=0&&wet!=state)world.set(p,wet,2);
                }
            } else vegetation.place(world,random,p.move(0,-inward,0));
        }
        return !surface.isEmpty();
    }

    private boolean placeGround(FeatureRegion w,WorldgenRandom r,Pos p,int count,FeatureProviders.GroundColumn scratch) {
        int need=0;
        boolean have=false;
        if(scratch!=null&&count>=2&&count<=32){
            // Native prefix scan: only pure providers can precompute, and
            // only the prefix that may actually consume distinct positions.
            for(int i=0;i<count;i++){
                int old=w.state(p.move(0,i*inward,0)),block=FeatureFacts.blockId(old);
                var match=ground.groundMatch(block);
                if(match==FeatureProviders.GroundMatch.RANDOM){need=0;break;}
                if(match==FeatureProviders.GroundMatch.ALL){if(i==0)return true;break;}
                boolean canReplace=replaceable.contains(FeatureFacts.block(old));
                if(match==FeatureProviders.GroundMatch.NONE&&!canReplace){if(i==0)return false;break;}
                need++;
                if(!canReplace)break;
            }
            if(need>=2)have=ground.groundColumn(p,inward,need,scratch);
        }
        int columnIndex=0;
        for(int i=0;i<count;i++) {
            int old=w.state(p),block=FeatureFacts.blockId(old);
            if(have&&columnIndex<need){
                int next=scratch.states[columnIndex];
                if(FeatureFacts.blockId(next)==block)return true;
                if(!replaceable.contains(FeatureFacts.block(old)))return i!=0;
                w.set(p,next,2);p=p.move(0,inward,0);columnIndex++;
                continue;
            }
            var match=ground.groundMatch(block);
            if(match==FeatureProviders.GroundMatch.ALL)return true;
            boolean canReplace=replaceable.contains(FeatureFacts.block(old));
            if(match==FeatureProviders.GroundMatch.NONE&&!canReplace)return i!=0;
            int next=ground.state(w,r,p);
            if(FeatureFacts.blockId(next)==block) {
                if(match!=FeatureProviders.GroundMatch.RANDOM)return true;
            } else {
                if(!canReplace)return i!=0;
                w.set(p,next,2);p=p.move(0,inward,0);
            }
        }
        return true;
    }
    private static boolean air(FeatureRegion w,Pos p) { return ChunkProperties.vanilla26_4_1().air(w.state(p)); }
    private static boolean exposed(FeatureRegion w,Pos p) {
        for(int i=0;i<SIDES.length;i++) {
            var s=SIDES[i];int face=switch(i){case 0->3;case 1->4;case 2->2;case 3->5;default->1;};
            if(!w.facts().sturdy(w.state(p.move(s[0],s[1],s[2])),face))return true;
        }
        return false;
    }
}
