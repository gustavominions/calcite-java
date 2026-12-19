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
    static boolean spike(FeatureRegion w,WorldgenRandom r,Pos p,int material,
                         FeaturePredicates.Test on,FeaturePredicates.Test replace) {
        int y=p.y();
        while(air(w,new Pos(p.x(),y,p.z()))&&y>w.level().minY()+2)y--;
        if(!on.at(w,new Pos(p.x(),y,p.z())))return false;
        y+=r.nextInt(4);
        int height=r.nextInt(4)+7,width=height/4+r.nextInt(2);
        if(width>1&&r.nextInt(60)==0)y+=10+r.nextInt(30);
        for(int dy=0;dy<height;dy++) {
            float scale=(1f-(float)dy/height)*width;
            int span=(int)Math.ceil(scale);
            for(int dx=-span;dx<=span;dx++)for(int dz=-span;dz<=span;dz++) {
                float ax=Math.abs(dx)-.25f,az=Math.abs(dz)-.25f;
                if(!(dx==0&&dz==0)&&ax*ax+az*az>scale*scale)continue;
                boolean edge=dx== -span||dx==span||dz== -span||dz==span;
                if(edge&&r.nextFloat()>.75f)continue;
                Pos at=new Pos(p.x()+dx,y+dy,p.z()+dz);
                if(air(w,at)||replace.at(w,at))w.set(at,material,3);
                if(dy!=0&&span>1) {
                    Pos lower=new Pos(at.x(),y-dy,at.z());
                    if(air(w,lower)||replace.at(w,lower))w.set(lower,material,3);
                }
            }
        }
        int pillar=Math.clamp(width-1,0,1);
        for(int dx=-pillar;dx<=pillar;dx++)for(int dz=-pillar;dz<=pillar;dz++) {
            int cy=y-1,run=Math.abs(dx)==1&&Math.abs(dz)==1?r.nextInt(5):50;
            while(cy>50) {
                Pos at=new Pos(p.x()+dx,cy,p.z()+dz);
                if(!air(w,at)&&!replace.at(w,at)&&w.state(at)!=material)break;
                w.set(at,material,3);cy--;
                if(--run<=0) { cy-=r.nextInt(5)+1;run=r.nextInt(5); }
            }
        }
        return true;
    }
}
