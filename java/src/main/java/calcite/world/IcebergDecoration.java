package calcite.world;

import calcite.world.FeatureRegion.Pos;

/** Sea-level icebergs, including their submerged bodies and cutouts. */
final class IcebergDecoration {
    private final int material,snow=SurfaceAssets.state("minecraft:snow_block"),air=SurfaceAssets.state("minecraft:air"),
            water=SurfaceAssets.state("minecraft:water");
    private boolean snowTop,ellipse;
    private double angle;
    private int a,c,x,y,z;
    IcebergDecoration(int material) { this.material=material; }
    private static boolean named(int s,String id) { return FeatureFacts.block(s).equals("minecraft:"+id); }
    private static boolean air(int s) { return ChunkProperties.vanilla26_4_1().air(s); }
    private static boolean berg(int s) { return named(s,"packed_ice")||named(s,"snow_block")||named(s,"blue_ice"); }
    private static int ceil(float n) { return (int)Math.ceil(n); }
    private static int round(WorldgenRandom r,int off,int height,int width) {
        float k=3.5f-r.nextFloat();
        float scale=(1f-(float)(off*off)/(height*k))*width;
        if(height>15+r.nextInt(5)) {
            int t=off<3+r.nextInt(6)?off/2:off;
            scale=(1f-t/(height*k*.4f))*width;
        }
        return ceil(scale/2f);
    }
    private static int steep(WorldgenRandom r,int off,int height,int width) {
        return ceil((1f-off/(height*(1f+r.nextFloat()/2f)))*width/2f);
    }
    private static int elliptical(int off,int height,int width) { return ceil((1f-(float)(off*off)/height)*width/2f); }
    private int ellipseC(int off,int height) { return off>0&&height-off<=3?c-(4-(height-off)):c; }
    private static double distance(int x,int z,int ox,int oz,int a,int c,double angle) {
        double dx=x-ox,dz=z-oz,cos=Math.cos(angle),sin=Math.sin(angle);
        double p=(dx*cos-dz*sin)/a,q=(dx*sin+dz*cos)/c;
        return p*p+q*q-1;
    }
    private static boolean inside(double distance) {
        // a zero ellipse axis can produce nan; it never encloses that point
        return distance<0.0;
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos origin) {
        x=origin.x();y=w.seaLevel();z=origin.z();
        snowTop=r.nextDouble()>.7;angle=r.nextDouble()*Math.PI*2;
        a=11-r.nextInt(5);c=3+r.nextInt(3);ellipse=r.nextDouble()>.7;
        int over=ellipse?6+r.nextInt(6):3+r.nextInt(15);
        if(!ellipse&&r.nextDouble()>.9)over+=7+r.nextInt(19);
        int under=Math.min(over+r.nextInt(11),18),width=Math.min(over+r.nextInt(7)-r.nextInt(5),11);
        int span=ellipse?a:11;
        for(int dx=-span;dx<span;dx++)for(int dz=-span;dz<span;dz++)for(int dy=0;dy<over;dy++) {
            w.placementStep();
            int rad=ellipse?elliptical(dy,over,width):round(r,dy,over,width);
            if(ellipse||dx<rad)block(w,r,over,dx,dy,dz,rad,span);
        }
        smooth(w,width,over);
        for(int dx=-span;dx<span;dx++)for(int dz=-span;dz<span;dz++)for(int dy=-1;dy> -under;dy--) {
            w.placementStep();
            int na=ellipse?ceil(a*(1f-(float)(dy*dy)/(under*8f))):span;
            int rad=steep(r,-dy,under,width);
            if(dx<rad)block(w,r,under,dx,dy,dz,rad,na);
        }
        if(r.nextDouble()>(ellipse?.1:.7))cut(w,r,width,over);
        return true;
    }
    private void block(FeatureRegion w,WorldgenRandom r,int height,int dx,int dy,int dz,int rad,int span) {
        double d=ellipse?distance(dx,dz,0,0,span,ellipseC(dy,height),angle)
                :10f*Math.clamp(r.nextFloat(),.2f,.8f)/rad+(double)dx*dx+(double)dz*dz-(double)rad*rad;
        if(!inside(d))return;
        double compare=ellipse?-.5:-6-r.nextInt(3);
        if(d>compare&&r.nextDouble()>.9)return;
        Pos p=new Pos(x+dx,y+dy,z+dz);int s=w.state(p);boolean wet=named(s,"water");
        if(!(air(s)||named(s,"snow_block")||named(s,"ice")||wet))return;
        boolean randomness=!ellipse||r.nextDouble()>.05;
        boolean snowy=snowTop&&!wet&&height-dy<=r.nextInt(Math.max(1,height/(ellipse?3:2)))+height*.6&&randomness;
        w.set(p,snowy?snow:material,3);
    }
    private void smooth(FeatureRegion w,int width,int height) {
        int span=ellipse?a:width/2;
        for(int dx=-span;dx<=span;dx++)for(int dz=-span;dz<=span;dz++)for(int dy=0;dy<=height;dy++) {
            Pos p=new Pos(x+dx,y+dy,z+dz);int s=w.state(p);
            if(!berg(s)&&!named(s,"snow"))continue;
            if(air(w.state(p.move(0,-1,0)))) { w.set(p,air,3);w.set(p.move(0,1,0),air,3); }
            else if(berg(s)) {
                int open=0;
                for(int[] side:new int[][]{{-1,0},{1,0},{0,-1},{0,1}})
                    if(!berg(w.state(p.move(side[0],0,side[1]))))open++;
                if(open>=3)w.set(p,air,3);
            }
        }
    }
    private void cut(FeatureRegion w,WorldgenRandom r,int width,int height) {
        int sx=r.nextBoolean()?-1:1,sz=r.nextBoolean()?-1:1;
        int ox=r.nextInt(Math.max(1,width/2-2));
        if(r.nextBoolean())ox=width/2+1-r.nextInt(Math.max(1,width-width/2-1));
        int oz=r.nextInt(Math.max(1,width/2-2));
        if(r.nextBoolean())oz=width/2+1-r.nextInt(Math.max(1,width-width/2-1));
        if(ellipse) { ox=r.nextInt(Math.max(1,a-5));oz=ox; }
        ox*=sx;oz*=sz;
        double cutAngle=ellipse?angle+Math.PI/2:r.nextDouble()*2*Math.PI;
        for(int dy=0;dy<height-3;dy++)carve(w,round(r,dy,height,width),dy,false,cutAngle,ox,oz);
        for(int dy=-1;dy> -height+r.nextInt(5);dy--)
            carve(w,steep(r,-dy,height,width),dy,true,cutAngle,ox,oz);
    }
    private void carve(FeatureRegion w,int rad,int dy,boolean below,double ang,int ox,int oz) {
        int span=rad+1+a/3,minor=Math.min(rad-3,3)+c/2-1;
        for(int dx=-span;dx<span;dx++)for(int dz=-span;dz<span;dz++) {
            if(!inside(distance(dx,dz,ox,oz,span,minor,ang)))continue;
            Pos p=new Pos(x+dx,y+dy,z+dz);int s=w.state(p);
            if(berg(s)||named(s,"snow_block")) {
                w.set(p,below?water:air,3);
                if(!below&&named(w.state(p.move(0,1,0)),"snow"))w.set(p.move(0,1,0),air,3);
            }
        }
    }
}
