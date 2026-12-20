package calcite.world;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import static calcite.world.CarverProviders.f;
import static calcite.world.CarverProviders.i;

/** Deterministic cave and canyon geometry, with no world writes or material selection. */
public final class CarvingGeometry {
    private static final int RANGE=8, DISTANCE=112, PROTECTED_ON_TOP=7;
    private static final int MAX_STEPS=2_000_000;
    private static final float TURN=6.2831855f, HALF_TURN=3.1415927f, QUARTER_TURN=1.5707964f;
    private static final double SIN_SCALE=10430.378350470453;
    private static final float[] SINE=table();
    private CarvingGeometry() {}

    @FunctionalInterface interface Nearby { List<Carver> at(int chunkX,int chunkZ); }
    sealed interface Carver permits Cave,Canyon {
        float probability();
        void run(WorldgenRandom random,Path path,int sx,int sz);
    }

    public static final class Mask {
        private final int levelMin,levelHeight;
        private final BitSet cells;
        private Mask(int levelMin,int levelHeight) {
            this.levelMin=levelMin; this.levelHeight=levelHeight;
            cells=new BitSet(256*levelHeight);
        }
        private Mask(int levelMin,int levelHeight,BitSet cells) {
            this.levelMin=levelMin; this.levelHeight=levelHeight; this.cells=cells;
        }
        private void add(int x,int y,int z) { cells.set(index(x,y,z)); }
        Mask filtered(LegacyCarvingFilter filter) {
            if(filter==null) return this;
            var kept=(BitSet)cells.clone();
            for(int bit=kept.nextSetBit(0);bit>=0;bit=kept.nextSetBit(bit+1)) {
                int x=bit&15,z=(bit>>4)&15,y=levelMin+(bit>>8);
                if(!filter.carves(x,y,z)) kept.clear(bit);
            }
            return new Mask(levelMin,levelHeight,kept);
        }
        public boolean carved(int x,int y,int z) {
            return x>=0&&x<16&&z>=0&&z<16&&y>=levelMin&&y<levelMin+levelHeight&&cells.get(index(x,y,z));
        }
        public int size() { return cells.cardinality(); }
        public long[] words() { return cells.toLongArray(); }
        private int index(int x,int y,int z) { return ((y-levelMin)<<8)|(z<<4)|x; }
    }

    record Cave(float probability,CarverProviders.Height y,CarverProviders.IntegerRange count,
                CarverProviders.FloatRange thickness,boolean weird,CarverProviders.FloatRange room,
                CarverProviders.FloatRange horizontal,CarverProviders.FloatRange vertical,
                CarverProviders.FloatRange startVertical,CarverProviders.FloatRange floor) implements Carver {
        @Override public void run(WorldgenRandom r,Path path,int sx,int sz) {
            int n=count.sample().draw(r);
            if(n>MAX_STEPS) throw new IllegalArgumentException("carver cave budget exceeded");
            for(int i=0;i<n;i++) {
                path.consume();
                double x=(sx<<4)+r.nextInt(16), y=this.y.draw(r,path.gen), z=(sz<<4)+r.nextInt(16);
                double horizontal=this.horizontal.sample().draw(r), vertical=this.vertical.sample().draw(r);
                double ys=startVertical.sample().draw(r), floor=this.floor.sample().draw(r);
                int tunnels=1;
                if(r.nextInt(4)==0) {
                    double roomY=room.sample().draw(r);
                    float thickness=1.0f+r.nextFloat()*6.0f;
                    double radius=1.5+(double)(sin(QUARTER_TURN)*thickness);
                    path.ellipsoid(x+1.0,y,z,radius,radius*roomY,floor,null);
                    tunnels+=r.nextInt(4);
                }
                for(int j=0;j<tunnels;j++) {
                    float yaw=r.nextFloat()*TURN, pitch=(r.nextFloat()-0.5f)/4.0f;
                    float thick=thickness.sample().draw(r);
                    if(weird&&r.nextInt(10)==0) thick*=r.nextFloat()*r.nextFloat()*3.0f+1.0f;
                    int distance=DISTANCE-r.nextInt(DISTANCE/4);
                    path.tunnel(r.nextLong(),x,y,z,horizontal,vertical,thick,yaw,pitch,0,distance,ys,floor);
                }
            }
        }
    }

    record Canyon(float probability,CarverProviders.Height y,CarverProviders.FloatRange verticalRotation,
                  CarverProviders.FloatRange distanceFactor,CarverProviders.FloatRange thickness,int smooth,
                  CarverProviders.FloatRange horizontalFactor,float verticalDefault,float verticalCenter,
                  CarverProviders.FloatRange yScale) implements Carver {
        @Override public void run(WorldgenRandom r,Path p,int sx,int sz) {
            double x=(sx<<4)+r.nextInt(16), y=this.y.draw(r,p.gen), z=(sz<<4)+r.nextInt(16);
            float yaw=r.nextFloat()*TURN,pitch=verticalRotation.sample().draw(r);
            double ys=yScale.sample().draw(r);
            float thickness=this.thickness.sample().draw(r);
            int distance=(int)((float)DISTANCE*distanceFactor.sample().draw(r));
            var local=new WorldgenRandom.Legacy(r.nextLong());
            float[] widths=new float[p.gen.height()];
            float factor=1f;
            for(int i=0;i<widths.length;i++) {
                if(i==0||local.nextInt(smooth)==0) factor=1f+local.nextFloat()*local.nextFloat();
                widths[i]=factor*factor;
            }

            float xRota=0f,yRota=0f;
            for(int step=0;step<distance;step++) {
                p.consume();
                double radius=1.5+(double)(sin((float)step*HALF_TURN/(float)distance)*thickness);
                double verticalRadius=radius*ys;
                radius*=horizontalFactor.sample().draw(local);
                float multiplier=1f-Math.abs(0.5f-(float)step/(float)distance)*2f;
                float v=verticalDefault+verticalCenter*multiplier;
                float between=local.nextFloat()*0.25f+0.75f;
                verticalRadius=(double)v*verticalRadius*(double)between;

                float xc=cos(pitch), xs=sin(pitch);
                x+=(double)(cos(yaw)*xc); y+=(double)xs; z+=(double)(sin(yaw)*xc);
                pitch*=0.7f; pitch+=xRota*0.05f; yaw+=yRota*0.05f;
                xRota*=0.8f; yRota*=0.5f;
                xRota+=(local.nextFloat()-local.nextFloat())*local.nextFloat()*2.0f;
                yRota+=(local.nextFloat()-local.nextFloat())*local.nextFloat()*4.0f;
                if(local.nextInt(4)!=0) {
                    if(!p.reaches(x,z,step,distance,thickness)) return;
                    p.ellipsoid(x,y,z,radius,verticalRadius,0.0,widths);
                }
            }
        }
    }

    static Carver parse(Object json) {
        var args=SurfaceAssets.map(json);
        float probability=f(args.get("probability"));
        if(Float.compare(probability,0.0f)<0||probability>1f) throw new IllegalArgumentException("carver probability");
        var y=CarverProviders.height(args.get("y"));
        return switch(ClimateRouter.qualified(SurfaceAssets.text(args.get("type")))) {
            case "minecraft:cave" -> new Cave(probability,y,CarverProviders.integer(args.get("count"),0,Integer.MAX_VALUE),
                CarverProviders.floating(args.get("thickness"),0f,Float.POSITIVE_INFINITY),
                args.get("weird_thickness_bias")!=null&&codecBool(args.get("weird_thickness_bias")),
                floats(args,"room_vertical_radius_multiplier"),floats(args,"horizontal_radius_multiplier"),
                floats(args,"vertical_radius_multiplier"),args.get("start_vertical_radius_multiplier")!=null
                    ?floats(args,"start_vertical_radius_multiplier"):CarverProviders.floatProvider(1f),
                CarverProviders.floating(args.get("floor_level"),-1f,1f));
            case "minecraft:canyon" -> {
                var s=SurfaceAssets.map(args.get("shape"));
                int smooth=i(s.get("width_smoothness"));
                if(smooth<=0) throw new IllegalArgumentException("canyon width_smoothness");
                yield new Canyon(probability,y,floats(args,"vertical_rotation"),floats(s,"distance_factor"),floats(s,"thickness"),
                        smooth,floats(s,"horizontal_radius_factor"),f(s.get("vertical_radius_default_factor")),
                        f(s.get("vertical_radius_center_factor")),floats(s,"y_scale"));
            }
            default -> throw new IllegalArgumentException("unknown carver");
        };
    }

    static Mask generate(long seed,int cx,int cz,NoiseTerrain.Level level,CarverProviders.Bounds gen,
                         boolean upgrading,Nearby nearby) {
        var mask=new Mask(level.minY(),level.height());
        int low=Math.max(gen.minY(),level.minY())+1;
        int high=Math.min(gen.minY()+gen.height()-1,level.topExclusive()-1)-(upgrading?0:PROTECTED_ON_TOP);
        if(high<low) return mask;
        var path=new Path(cx,cz,low,high,gen,mask);
        var r=WorldgenRandom.legacy(0L);
        for(int dx=-RANGE;dx<=RANGE;dx++) for(int dz=-RANGE;dz<=RANGE;dz++) {
            int sx=cx+dx,sz=cz+dz,index=0;
            for(var carver:nearby.at(sx,sz)) {
                r.setLargeFeatureSeed(seed+index++,sx,sz);
                if(r.nextFloat()<=carver.probability()) carver.run(r,path,sx,sz);
            }
        }
        return mask;
    }

    private static final class Path {
        final int baseX,baseZ,low,high;
        final CarverProviders.Bounds gen;
        final Mask mask;
        int budget=MAX_STEPS;
        Path(int cx,int cz,int low,int high,CarverProviders.Bounds gen,Mask mask) {
            baseX=cx<<4; baseZ=cz<<4; this.low=low; this.high=high; this.gen=gen; this.mask=mask;
        }
        void consume() { if(--budget<0) throw new IllegalArgumentException("carver step budget exceeded"); }
        boolean reaches(double x,double z,int step,int distance,float thickness) {
            double dx=x-(baseX+8),dz=z-(baseZ+8),remain=distance-step,r=thickness+2.0f+16.0f;
            return dx*dx+dz*dz-remain*remain<=r*r;
        }
        void tunnel(long seed,double x,double y,double z,double h,double v,float thickness,float yaw,float pitch,
                    int start,int distance,double yScale,double floor) {
            var r=new WorldgenRandom.Legacy(seed);
            int split=r.nextInt(distance/2)+distance/4;
            boolean steep=r.nextInt(6)==0;
            float yRota=0f,xRota=0f;
            for(int step=start;step<distance;step++) {
                consume();
                double radius=1.5+(double)(sin(HALF_TURN*(float)step/(float)distance)*thickness);
                double vertical=radius*yScale;
                float xc=cos(pitch);
                x+=(double)(cos(yaw)*xc); y+=(double)sin(pitch); z+=(double)(sin(yaw)*xc);
                pitch*=steep?0.92f:0.7f;
                pitch+=xRota*0.1f; yaw+=yRota*0.1f;
                xRota*=0.9f; yRota*=0.75f;
                xRota+=(r.nextFloat()-r.nextFloat())*r.nextFloat()*2.0f;
                yRota+=(r.nextFloat()-r.nextFloat())*r.nextFloat()*4.0f;
                if(step==split&&thickness>1f) {
                    long leftSeed=r.nextLong();
                    float left=r.nextFloat()*0.5f+0.5f;
                    tunnel(leftSeed,x,y,z,h,v,left,yaw-QUARTER_TURN,pitch/3.0f,step,distance,1.0,floor);
                    long rightSeed=r.nextLong();
                    float right=r.nextFloat()*0.5f+0.5f;
                    tunnel(rightSeed,x,y,z,h,v,right,yaw+QUARTER_TURN,pitch/3.0f,step,distance,1.0,floor);
                    return;
                }
                if(r.nextInt(4)!=0) {
                    if(!reaches(x,z,step,distance,thickness)) return;
                    ellipsoid(x,y,z,radius*h,vertical*v,floor,null);
                }
            }
        }
        void ellipsoid(double x,double y,double z,double h,double v,double floor,float[] widths) {
            double maxDelta=16.0+h*2.0;
            if(Math.abs(x-(baseX+8))>maxDelta||Math.abs(z-(baseZ+8))>maxDelta) return;
            int ax=Math.max((int)Math.floor(x-h)-baseX-1,0), bx=Math.min((int)Math.floor(x+h)-baseX,15);
            int az=Math.max((int)Math.floor(z-h)-baseZ-1,0), bz=Math.min((int)Math.floor(z+h)-baseZ,15);
            int ay=Math.max((int)Math.floor(y-v)-1,low), by=Math.min((int)Math.floor(y+v)+1,high);
            for(int xi=ax;xi<=bx;xi++) {
                double dx=(baseX+xi+0.5-x)/h, dx2=dx*dx;
                if(!(dx2<1.0)) continue;
                for(int zi=az;zi<=bz;zi++) {
                    double dz=(baseZ+zi+0.5-z)/h, xz=dx2+dz*dz;
                    if(!(xz<1.0)) continue;
                    for(int yi=by;yi>ay;yi--) {
                        double yd=(yi-0.5-y)/v;
                        boolean hit=widths==null?yd>floor&&xz+yd*yd<1.0
                                :xz*(double)widths[yi-gen.minY()-1]+yd*yd/6.0<1.0;
                        if(hit) mask.add(xi,yi,zi);
                    }
                }
            }
        }
    }

    private static CarverProviders.FloatRange floats(Map<?,?> object,String key) {
        return CarverProviders.floatProvider(object.get(key));
    }
    private static boolean codecBool(Object value) {
        if(value instanceof Boolean b) return b;
        // The boolean codec also accepts numbers and tests their byte value.
        if(value instanceof Number n) return (n.intValue()&255)!=0;
        throw new IllegalArgumentException("expected carver boolean");
    }
    private static float[] table() {
        float[] a=new float[65536];
        for(int i=0;i<a.length;i++) a[i]=(float)StrictMath.sin(i/SIN_SCALE);
        a[0]=0f; a[16384]=1f; a[32768]=0f; a[49152]=-1f;
        return a;
    }
    static float sin(double angle) {
        if(angle>=0.0) return SINE[(int)((long)(angle*SIN_SCALE+0.5)&65535)];
        return -SINE[(int)((long)(-angle*SIN_SCALE+0.5)&65535)];
    }
    static float cos(double angle) {
        if(angle>=0.0) return SINE[(int)((long)(angle*SIN_SCALE+16384.0+0.5)&65535)];
        return SINE[(int)((long)(-angle*SIN_SCALE+16384.0+0.5)&65535)];
    }
}
