package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

/** Pointed dripstone growth and its surrounding base blocks. */
final class PointedCaveDecoration {
    private static final int[][] DIR={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final int[] HORIZONTAL={2,5,3,4};
    private final int base,pointed;
    private final Set<String> replaceable;
    private final float taller,directional,radius2,radius3;
    PointedCaveDecoration(Map<?,?> m,FeatureFacts facts) {
        base=SurfaceAssets.state(m.get("base_block"));pointed=SurfaceAssets.state(m.get("pointed_block"));
        replaceable=Set.copyOf(facts.resolve("block",m.get("replaceable_blocks")));
        taller=chance(m,"chance_of_taller_generation",.2f);
        directional=chance(m,"chance_of_directional_spread",.7f);
        radius2=chance(m,"chance_of_spread_radius2",.5f);
        radius3=chance(m,"chance_of_spread_radius3",.5f);
    }
    private static float chance(Map<?,?> m,String key,float fallback) {
        return m.containsKey(key)?(float)SurfaceAssets.number(m.get(key)):fallback;
    }
    private static Pos step(Pos p,int d) { var v=DIR[d];return p.move(v[0],v[1],v[2]); }
    private boolean isBase(int state) {
        return FeatureFacts.blockId(state)==FeatureFacts.blockId(base)||replaceable.contains(FeatureFacts.block(state));
    }
    private boolean putBase(FeatureRegion w,Pos p) {
        if(!replaceable.contains(FeatureFacts.block(w.state(p))))return false;
        w.set(p,base,2);return true;
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos p) {
        boolean above=isBase(w.state(step(p,1))),below=isBase(w.state(step(p,0)));
        int tip=1;
        if(above&&below)tip=r.nextBoolean()?0:1;
        else if(above)tip=0;
        else if(!below)return false;
        Pos root=step(p,tip^1);
        putBase(w,root);
        for(int d:HORIZONTAL) if(!(r.nextFloat()>directional)) {
            Pos first=step(root,d);putBase(w,first);
            if(!(r.nextFloat()>radius2)) {
                Pos second=step(first,r.nextInt(6));putBase(w,second);
                if(!(r.nextFloat()>radius3))putBase(w,step(second,r.nextInt(6)));
            }
        }
        int height=1;
        if(r.nextFloat()<taller&&emptyWater(w,w.state(step(p,tip))))height=2;
        grow(w,p,tip,height,false,false);
        return true;
    }
    private static boolean emptyWater(FeatureRegion w,int state) {
        return ChunkProperties.vanilla26_4_1().air(state)||FeatureFacts.block(state).equals("minecraft:water");
    }
    private void grow(FeatureRegion w,Pos p,int tip,int height,boolean merged,boolean attached) {
        if(height<=0||!isBase(w.state(step(p,tip^1))))return;
        String name=FeatureFacts.block(pointed);
        for(int remaining=height;remaining>0;remaining--,p=step(p,tip)) {
            String thickness=remaining==2?"frustum":remaining==1?(merged?"tip_merge":"tip"):remaining==height?"base":"middle";
            int state=SurfaceAssets.state(Map.of("id",name,"properties",Map.of(
                    "vertical_direction",FeaturePredicates.direction(tip),"thickness",thickness,
                    "waterlogged",Boolean.toString(w.facts().fluid(w.state(p))==1))));
            if(remaining==height&&attached) {
                int marked=FeatureFacts.property(state,"attached","true");
                if(marked>=0)state=marked;
            }
            w.set(p,state,2);
        }
    }

    static final class Cluster {
        private final PointedCaveDecoration shape;
        private final FeatureFacts facts;
        private final CarverProviders.IntDraw height,radius,thickness;
        private final CarverProviders.FloatDraw density,wetness;
        private final int search,difference,deviation,edgeDistance,centerDistance;
        private final float edgeChance;
        private final boolean floor,ceiling,attached,water;
        Cluster(Map<?,?> m,FeatureFacts facts) {
            this.facts=facts;shape=new PointedCaveDecoration(m,facts);
            height=CarverProviders.integer(m.get("height"),1,128).sample();
            radius=CarverProviders.integer(m.get("radius"),1,128).sample();
            thickness=CarverProviders.integer(m.get("speleothem_block_layer_thickness"),0,128).sample();
            density=CarverProviders.floating(m.get("density"),0,2).sample();
            wetness=CarverProviders.floating(m.get("wetness"),0,2).sample();
            search=SurfaceAssets.i(m.get("floor_to_ceiling_search_range"));
            difference=SurfaceAssets.i(m.get("max_stalagmite_stalactite_height_diff"));
            deviation=SurfaceAssets.i(m.get("height_deviation"));
            edgeDistance=SurfaceAssets.i(m.get("max_distance_from_edge_affecting_chance_of_speleothem"));
            centerDistance=SurfaceAssets.i(m.get("max_distance_from_center_affecting_height_bias"));
            edgeChance=(float)SurfaceAssets.number(m.get("chance_of_speleothem_at_max_distance_from_center"));
            var options=m.containsKey("placement_options")?SurfaceAssets.map(m.get("placement_options")):Map.of();
            String mode=options.containsKey("placement_mode")?SurfaceAssets.text(options.get("placement_mode")):"floor_and_ceiling";
            floor=!mode.equals("ceiling_only");ceiling=!mode.equals("floor_only");
            attached="set_attached".equals(options.get("base_block_transformer"));
            water=!options.containsKey("allow_water_placement")||SurfaceAssets.bool(options.get("allow_water_placement"));
        }
        boolean place(FeatureRegion w,WorldgenRandom r,Pos p) {
            if(!open(w.state(p)))return false;
            int h=height.draw(r);float wet=wetness.draw(r),den=density.draw(r);
            int xr=radius.draw(r),zr=radius.draw(r);
            for(int dx=-xr;dx<=xr;dx++)for(int dz=-zr;dz<=zr;dz++) {
                w.placementStep();
                int edge=Math.min(xr-Math.abs(dx),zr-Math.abs(dz));
                double chance=edgeChance+Math.min(1f,(float)edge/edgeDistance)*(1-edgeChance);
                column(w,r,p.move(dx,0,dz),dx,dz,h,wet,den,chance);
            }
            return true;
        }
        private boolean open(int s) {
            return ChunkProperties.vanilla26_4_1().air(s)||water&&FeatureFacts.block(s).equals("minecraft:water");
        }
        private Integer scan(FeatureRegion w,Pos p,int d) {
            for(int i=1;i<search&&open(w.state(p));i++)p=step(p,d);
            int s=w.state(p);
            return !ChunkProperties.vanilla26_4_1().air(s)&&!FeatureFacts.block(s).equals("minecraft:water")?p.y():null;
        }
        private int available(FeatureRegion w,Pos p,int d,int n) {
            int i=0;while(i<n&&open(w.state(p))) { i++;p=step(p,d); }return i;
        }
        private boolean pool(FeatureRegion w,Pos p) {
            int s=w.state(p);
            if(FeatureFacts.block(s).equals("minecraft:water")||FeatureFacts.blockId(s)==FeatureFacts.blockId(shape.base)
                    ||FeatureFacts.blockId(s)==FeatureFacts.blockId(shape.pointed)
                    ||FeatureFacts.block(w.state(step(p,1))).equals("minecraft:water"))return false;
            for(int d:HORIZONTAL)if(!beside(w.state(step(p,d))))return false;
            return beside(w.state(step(p,0)));
        }
        private boolean beside(int s) {
            String tag="minecraft:base_stone_overworld";
            return FeatureFacts.block(s).equals("minecraft:water")||facts.hasTag("block",tag)
                    &&facts.resolve("block","#"+tag).contains(FeatureFacts.block(s));
        }
        private void replace(FeatureRegion w,Pos p,int d,int n) {
            for(int i=0;i<n&&shape.putBase(w,p);i++,p=step(p,d)) {}
        }
        private int spikeHeight(WorldgenRandom r,int dx,int dz,float den,int max) {
            if(r.nextFloat()>den)return 0;
            double fraction=Math.min(1d,(double)(Math.abs(dx)+Math.abs(dz))/centerDistance);
            double half=max/2d;
            float mean=(float)(half+fraction*(0d-half));
            return (int)Math.clamp(mean+(float)r.nextGaussian()*deviation,0f,(float)Math.max(0,max));
        }
        private void column(FeatureRegion w,WorldgenRandom r,Pos p,int dx,int dz,int h,float wet,float den,double chance) {
            if(!open(w.state(p)))return;
            Integer top=scan(w,p,1),bottom=scan(w,p,0);
            Integer cy=ceiling?top:null,fy=floor?bottom:null;
            if(cy==null&&fy==null)return;
            if(r.nextFloat()<wet&&fy!=null) {
                Pos at=new Pos(p.x(),fy,p.z());
                if(pool(w,at)) { w.set(at,SurfaceAssets.state("minecraft:water"),2);fy--; }
            }
            int max=!(floor&&ceiling)&&top!=null&&bottom!=null?Math.min(h,top-bottom-1):h;
            int stalactite=0,stalagmite=0;
            if(r.nextDouble()<chance&&cy!=null&&w.facts().fluid(w.state(new Pos(p.x(),cy,p.z())))!=2) {
                replace(w,new Pos(p.x(),cy,p.z()),1,thickness.draw(r));
                stalactite=spikeHeight(r,dx,dz,den,fy==null?max:Math.min(h,cy-fy));
            }
            if(r.nextDouble()<chance&&fy!=null&&w.facts().fluid(w.state(new Pos(p.x(),fy,p.z())))!=2) {
                replace(w,new Pos(p.x(),fy,p.z()),0,thickness.draw(r));
                stalagmite=cy!=null?Math.max(0,stalactite+r.nextIntBetween(-difference,difference)):spikeHeight(r,dx,dz,den,max);
            }
            if(cy!=null&&fy!=null&&cy-stalactite<=fy+stalagmite) {
                int lo=Math.max(cy-stalactite,fy+1),hi=Math.min(fy+stalagmite,cy-1)+1;
                if(hi>=lo) { int split=r.nextIntBetween(lo,hi);stalactite=cy-split;stalagmite=split-1-fy; }
            }
            if(cy!=null)stalactite=available(w,new Pos(p.x(),cy-1,p.z()),0,stalactite);
            if(fy!=null)stalagmite=available(w,new Pos(p.x(),fy+1,p.z()),1,stalagmite);
            boolean merge=r.nextBoolean()&&stalactite>0&&stalagmite>0&&cy!=null&&fy!=null&&stalactite+stalagmite==cy-fy-1;
            if(cy!=null)shape.grow(w,new Pos(p.x(),cy-1,p.z()),0,stalactite,merge,attached);
            if(fy!=null)shape.grow(w,new Pos(p.x(),fy+1,p.z()),1,stalagmite,merge,attached);
        }
    }
}
