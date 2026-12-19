package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;

final class WorldIceAndVines {
    private static final int[][] DIR={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private WorldIceAndVines() {}
    private static Pos step(Pos p,int d) { var v=DIR[d];return p.move(v[0],v[1],v[2]); }
    private static boolean block(FeatureRegion w,Pos p,String name) { return FeatureFacts.block(w.state(p)).equals("minecraft:"+name); }
    private static boolean air(FeatureRegion w,Pos p) { return ChunkProperties.vanilla26_4_1().air(w.state(p)); }

    static boolean vine(FeatureRegion w,WorldgenRandom r,Pos p) {
        if(!air(w,p))return false;
        for(int d=1;d<6;d++) {
            int n=w.state(step(p,d));
            if(w.facts().sturdy(n,d^1)||w.facts().collisionFace(n,d^1)) {
                int state=SurfaceAssets.state(Map.of("id","minecraft:vine","properties",Map.of(FeaturePredicates.direction(d),"true")));
                w.set(p,state,2);return true;
            }
        }
        return false;
    }
    static boolean blueIce(FeatureRegion w,WorldgenRandom r,Pos p) {
        if(p.y()>w.seaLevel()-1||!(block(w,p,"water")||block(w,step(p,0),"water")))return false;
        boolean packed=false;
        for(int d=1;d<6;d++) if(block(w,step(p,d),"packed_ice")) { packed=true;break; }
        if(!packed)return false;
        int ice=SurfaceAssets.state("minecraft:blue_ice");
        w.set(p,ice,2);
        for(int i=0;i<200;i++) {
            int dy=r.nextInt(5)-r.nextInt(6),range=3;
            if(dy<2)range+=dy/2;
            if(range<1)continue;
            Pos at=p.move(r.nextInt(range)-r.nextInt(range),dy,r.nextInt(range)-r.nextInt(range));
            if(!(air(w,at)||block(w,at,"water")||block(w,at,"packed_ice")||block(w,at,"ice")))continue;
            for(int d=0;d<6;d++) if(block(w,step(at,d),"blue_ice")) { w.set(at,ice,2);break; }
        }
        return true;
    }
}
