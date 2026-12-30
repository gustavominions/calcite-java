package calcite.world;

import java.util.BitSet;
import java.util.Arrays;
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
            p.beginPath(distance,thickness,0.0,widths);
            try {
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
            }finally{p.endPath();}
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
        return generate(seed,cx,cz,level,gen,upgrading,nearby,null);
    }

    private static Mask generate(long seed,int cx,int cz,NoiseTerrain.Level level,CarverProviders.Bounds gen,
                                 boolean upgrading,Nearby nearby,RecordedPaths recorded){
        var mask=new Mask(level.minY(),level.height());
        int low=Math.max(gen.minY(),level.minY())+1;
        int high=Math.min(gen.minY()+gen.height()-1,level.topExclusive()-1)-(upgrading?0:PROTECTED_ON_TOP);
        if(high<low)return mask;
        var path=new Path(cx,cz,low,high,gen,mask,null);
        var r=WorldgenRandom.legacy(0L);
        for(int dx=-RANGE;dx<=RANGE;dx++)for(int dz=-RANGE;dz<=RANGE;dz++){
            int sx=cx+dx,sz=cz+dz;
            var slot=recorded==null?null:recorded.at(sx,sz,cx,cz);
            if(slot==null)start(seed,sx,sz,nearby.at(sx,sz),r,path);
            else{
                // Conservatively charge all recorded steps. If that would
                // reach the old work limit, retry the entire private mask
                // with the scalar caller's original exact budget accounting.
                if(slot.work>path.budget)throw new RecordingLimit();
                path.budget-=slot.work;slot.replay(path,cx,cz);
            }
        }
        return mask;
    }

    private static void start(long seed,int sx,int sz,List<Carver> carvers,WorldgenRandom r,Path path){
        int index=0;for(var carver:carvers){
            r.setLargeFeatureSeed(seed+index++,sx,sz);
            if(r.nextFloat()<=carver.probability())carver.run(r,path,sx,sz);
        }
    }

    /** Native Corners recording window, bound to one immutable stock seed,
     * vertical anchors and biome-selection owner. No target mask is shared.
     * The explicit CPU reference opts in; ordinary short-lived and
     * explicitly written carver requests remain scalar. */
    static final class RecordedPaths{
        private static final int SIDE=32,ELL_BUDGET=32768,BYTE_BUDGET=4<<20;
        private final long seed;
        private final CarverProviders.Bounds gen;
        private final Nearby nearby;
        private final long[] keys=new long[SIDE*SIDE];
        private final RecordedSlot[] slots=new RecordedSlot[keys.length];
        private int retainedElls,retainedBytes;
        RecordedPaths(long seed,CarverProviders.Bounds gen,Nearby nearby){this.seed=seed;this.gen=gen;this.nearby=nearby;}
        Mask generate(int cx,int cz,NoiseTerrain.Level level,boolean upgrading){
            if(Math.abs((long)cx)>1875000||Math.abs((long)cz)>1875000)
                return CarvingGeometry.generate(seed,cx,cz,level,gen,upgrading,nearby);
            try{return CarvingGeometry.generate(seed,cx,cz,level,gen,upgrading,nearby,this);}
            catch(RecordingLimit limit){return CarvingGeometry.generate(seed,cx,cz,level,gen,upgrading,nearby);}
        }
        private void drop(int index){
            var slot=slots[index];if(slot==null)return;
            retainedElls-=slot.steps.length;retainedBytes-=slot.bytes;slots[index]=null;
        }
        private void trim(int cx,int cz){
            for(int i=0;i<slots.length;i++)if(slots[i]!=null){
                long key=keys[i];
                if(Math.abs((long)(int)key-cx)>RANGE||Math.abs((long)(int)(key>>>32)-cz)>RANGE)drop(i);
            }
        }
        private RecordedSlot at(int x,int z,int cx,int cz){
            long key=(x&0xffffffffL)|((long)z<<32);
            int i=(x&(SIDE-1))|((z&(SIDE-1))*SIDE);
            if(slots[i]!=null&&keys[i]==key)return slots[i];
            drop(i);
            var recorder=new Recorder();
            var path=new Path(0,0,0,0,gen,null,recorder);
            try{start(seed,x,z,nearby.at(x,z),WorldgenRandom.legacy(0L),path);}
            catch(RecordingLimit limit){return null;}
            var slot=recorder.finish(MAX_STEPS-path.budget);
            if(retainedElls+slot.steps.length>ELL_BUDGET||retainedBytes+slot.bytes>BYTE_BUDGET)trim(cx,cz);
            if(retainedElls+slot.steps.length<=ELL_BUDGET&&retainedBytes+slot.bytes<=BYTE_BUDGET){
                keys[i]=key;slots[i]=slot;retainedElls+=slot.steps.length;retainedBytes+=slot.bytes;
            }
            return slot;
        }
        int retainedEllipsoids(){return retainedElls;}
        int retainedBytes(){return retainedBytes;}
    }

    private static final class RecordingLimit extends RuntimeException{
        RecordingLimit(){super(null,null,false,false);}
    }
    // Per tunnel: conservative chunk bounds, distance, thickness bits, first
    // ellipsoid, count, two branch indices, and parent. The five doubles per
    // ellipsoid and its step are the native flat replay layout.
    private static final int STRIDE=11,MIN_X=0,MAX_X=1,MIN_Z=2,MAX_Z=3,DIST=4,THICK=5,
            FIRST=6,COUNT=7,LEFT=8,RIGHT=9,PARENT=10,MAX_RECORD=16384;
    private static final class Recorder{
        double[] ellipsoids=new double[80],floors=new double[4];
        int[] steps=new int[16],tunnels=new int[4*STRIDE];
        float[][] widths=new float[4][];
        int nEll,nTun,current=-1,step=-1;
        void begin(int distance,float thick,double floor,float[] width){
            if(nTun>=MAX_RECORD)throw new RecordingLimit();
            if(nTun==floors.length){int n=floors.length*2;floors=Arrays.copyOf(floors,n);widths=Arrays.copyOf(widths,n);tunnels=Arrays.copyOf(tunnels,n*STRIDE);}
            int parent=current,index=nTun++,t=index*STRIDE;
            tunnels[t+MIN_X]=tunnels[t+MIN_Z]=Integer.MAX_VALUE;
            tunnels[t+MAX_X]=tunnels[t+MAX_Z]=Integer.MIN_VALUE;
            tunnels[t+DIST]=distance;tunnels[t+THICK]=Float.floatToRawIntBits(thick);tunnels[t+FIRST]=nEll;
            tunnels[t+LEFT]=tunnels[t+RIGHT]=-1;tunnels[t+PARENT]=parent;
            floors[index]=floor;widths[index]=width;
            if(parent>=0){
                int at=parent*STRIDE;int child=tunnels[at+LEFT]==-1?LEFT:RIGHT;
                if(tunnels[at+child]!=-1)throw new RecordingLimit();
                tunnels[at+child]=index;
            }
            current=index;step=-1;
        }
        void end(){
            int t=current*STRIDE,parent=tunnels[t+PARENT];current=parent;
            if(parent>=0)include(parent*STRIDE,tunnels[t+MIN_X],tunnels[t+MAX_X],tunnels[t+MIN_Z],tunnels[t+MAX_Z]);
        }
        private void include(int t,int loX,int hiX,int loZ,int hiZ){
            tunnels[t+MIN_X]=Math.min(tunnels[t+MIN_X],loX);tunnels[t+MAX_X]=Math.max(tunnels[t+MAX_X],hiX);
            tunnels[t+MIN_Z]=Math.min(tunnels[t+MIN_Z],loZ);tunnels[t+MAX_Z]=Math.max(tunnels[t+MAX_Z],hiZ);
        }
        void append(double x,double y,double z,double h,double v,double floor,float[] width){
            boolean room=current<0;if(room)begin(0,0,floor,width);
            if(nEll>=MAX_RECORD)throw new RecordingLimit();
            if(nEll==steps.length){int n=steps.length*2;steps=Arrays.copyOf(steps,n);ellipsoids=Arrays.copyOf(ellipsoids,5*n);}
            int i=5*nEll,t=current*STRIDE;
            ellipsoids[i]=x;ellipsoids[i+1]=y;ellipsoids[i+2]=z;ellipsoids[i+3]=h;ellipsoids[i+4]=v;steps[nEll++]=step;
            tunnels[t+COUNT]++;
            double a=Math.abs(h);
            include(t,((int)Math.floor(x-a)-1)>>4,(int)Math.floor(x+a)>>4,
                    ((int)Math.floor(z-a)-1)>>4,(int)Math.floor(z+a)>>4);
            if(room)end();
        }
        RecordedSlot finish(int work){
            if(current!=-1)throw new IllegalStateException("unclosed stock carver path");
            return new RecordedSlot(Arrays.copyOf(ellipsoids,nEll*5),Arrays.copyOf(steps,nEll),
                    Arrays.copyOf(tunnels,nTun*STRIDE),Arrays.copyOf(floors,nTun),Arrays.copyOf(widths,nTun),work);
        }
    }

    private static final class RecordedSlot{
        final double[] ellipsoids,floors;
        final int[] steps,tunnels;
        final float[][] widths;
        final int work,bytes,loX,hiX,loZ,hiZ;
        RecordedSlot(double[] ellipsoids,int[] steps,int[] tunnels,double[] floors,float[][] widths,int work){
            this.ellipsoids=ellipsoids;this.steps=steps;this.tunnels=tunnels;this.floors=floors;this.widths=widths;this.work=work;
            int bytes=128+ellipsoids.length*8+steps.length*4+tunnels.length*4+floors.length*16;
            for(float[] w:widths)if(w!=null)bytes+=16+w.length*4;
            this.bytes=bytes;
            int a=Integer.MAX_VALUE,b=Integer.MIN_VALUE,c=a,d=b;
            for(int t=0;t<tunnels.length;t+=STRIDE)if(tunnels[t+PARENT]<0){
                a=Math.min(a,tunnels[t+MIN_X]);b=Math.max(b,tunnels[t+MAX_X]);
                c=Math.min(c,tunnels[t+MIN_Z]);d=Math.max(d,tunnels[t+MAX_Z]);
            }
            loX=a;hiX=b;loZ=c;hiZ=d;
        }
        void replay(Path path,int cx,int cz){
            if(cx<loX||cx>hiX||cz<loZ||cz>hiZ)return;
            for(int t=0;t<tunnels.length;t+=STRIDE)if(tunnels[t+PARENT]<0)replay(path,cx,cz,t/STRIDE);
        }
        private void replay(Path path,int cx,int cz,int index){
            int t=index*STRIDE;
            if(cx<tunnels[t+MIN_X]||cx>tunnels[t+MAX_X]||cz<tunnels[t+MIN_Z]||cz>tunnels[t+MAX_Z])return;
            int end=tunnels[t+FIRST]+tunnels[t+COUNT],distance=tunnels[t+DIST];
            float thick=Float.intBitsToFloat(tunnels[t+THICK]);float[] width=widths[index];double floor=floors[index];
            for(int i=tunnels[t+FIRST];i<end;i++){
                int q=i*5;double x=ellipsoids[q],z=ellipsoids[q+2];
                // It is essential to stop the whole parent (including its
                // children), not merely skip the unreachable ellipsoid.
                if(steps[i]>=0&&!path.reaches(x,z,steps[i],distance,thick))return;
                path.ellipsoid(x,ellipsoids[q+1],z,ellipsoids[q+3],ellipsoids[q+4],floor,width);
            }
            int left=tunnels[t+LEFT],right=tunnels[t+RIGHT];
            if(left>=0)replay(path,cx,cz,left);if(right>=0)replay(path,cx,cz,right);
        }
    }

    private static final class Path {
        final int baseX,baseZ,low,high;
        final CarverProviders.Bounds gen;
        final Mask mask;
        final Recorder recorder;
        int budget=MAX_STEPS;
        Path(int cx,int cz,int low,int high,CarverProviders.Bounds gen,Mask mask,Recorder recorder) {
            baseX=cx<<4; baseZ=cz<<4; this.low=low; this.high=high; this.gen=gen; this.mask=mask;this.recorder=recorder;
        }
        void beginPath(int distance,float thickness,double floor,float[] widths){if(recorder!=null)recorder.begin(distance,thickness,floor,widths);}
        void endPath(){if(recorder!=null)recorder.end();}
        void consume() {
            if(--budget<0){
                if(recorder!=null)throw new RecordingLimit();
                throw new IllegalArgumentException("carver step budget exceeded");
            }
        }
        boolean reaches(double x,double z,int step,int distance,float thickness) {
            if(recorder!=null){recorder.step=step;return true;}
            double dx=x-(baseX+8),dz=z-(baseZ+8),remain=distance-step,r=thickness+2.0f+16.0f;
            return dx*dx+dz*dz-remain*remain<=r*r;
        }
        void tunnel(long seed,double x,double y,double z,double h,double v,float thickness,float yaw,float pitch,
                    int start,int distance,double yScale,double floor) {
            beginPath(distance,thickness,floor,null);
            try {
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
            }finally{endPath();}
        }
        void ellipsoid(double x,double y,double z,double h,double v,double floor,float[] widths) {
            if(recorder!=null){recorder.append(x,y,z,h,v,floor,widths);return;}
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
