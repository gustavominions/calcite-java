package calcite.world;

import java.util.List;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** The native stock five-grid final density expression, evaluated per
 * vertical cell. Unlike the generic masked DAG, the static topology
 * needs no instruction dispatch or lane mask scratch. No density sign,
 * interval approximation or aquifer shortcut is inferred. */
final class StockFiveGrid {
    record Plan(int root,int main,int trigger,int gap,int a,int b,float min,float max,float inside,float gain) {}
    @FunctionalInterface interface Corner { float sample(int node,int x,int y,int z); }
    @FunctionalInterface interface MainVolume { void fill(int node,TerrainNoise.Volume v,float[] values,boolean[] present); }
    private static final boolean PREPARED_COLUMN=Boolean.getBoolean("calcite.referencePreparedStockColumn");
    private StockFiveGrid() {}

    static Plan plan(List<?> nodes,int root) {
        try {
            var add=op(nodes,root,"add",3);
            float zero=constant(nodes,integer(add.get(2)));
            if(Float.floatToRawIntBits(zero)!=0)return null;
            var min=op(nodes,integer(add.get(1)),"min",3);
            var squeeze=op(nodes,integer(min.get(1)),"squeeze",2);
            int main=grid(nodes,integer(squeeze.get(1)));
            var noodle=op(nodes,integer(min.get(2)),"range",6);
            int trigger=grid(nodes,integer(noodle.get(1)));
            float inside=constant(nodes,integer(noodle.get(4)));
            var outside=op(nodes,integer(noodle.get(5)),"add",3);
            int gap=grid(nodes,integer(outside.get(1)));
            var mul=op(nodes,integer(outside.get(2)),"mul",3);
            float gain=constant(nodes,integer(mul.get(2)));
            var max=op(nodes,integer(mul.get(1)),"max",3);
            int a=grid(nodes,integer(op(nodes,integer(max.get(1)),"abs",2).get(1)));
            int b=grid(nodes,integer(op(nodes,integer(max.get(2)),"abs",2).get(1)));
            return new Plan(root,main,trigger,gap,a,b,floating(noodle,2),floating(noodle,3),inside,gain);
        } catch (IllegalArgumentException|IndexOutOfBoundsException|ClassCastException changed) {
            return null;
        }
    }

    private static List<?> op(List<?> nodes,int id,String type,int size) {
        var n=list(nodes.get(id));
        if(n.size()!=size||!type.equals(n.getFirst()))throw new IllegalArgumentException("different stock graph");
        return n;
    }
    private static float constant(List<?> nodes,int id) { return floating(op(nodes,id,"v",2),1); }
    private static float floating(List<?> n,int i) {
        if(n.get(i) instanceof Number number)return number.floatValue();
        throw new IllegalArgumentException("different stock constant");
    }
    private static int grid(List<?> nodes,int id) {
        var n=op(nodes,id,"grid",5);
        if(integer(n.get(2))!=4||integer(n.get(3))!=8||integer(n.get(4))!=4)
            throw new IllegalArgumentException("different stock grid");
        return integer(n.get(1));
    }

    static boolean eligible(TerrainNoise.Volume v) {
        return v.width()==16&&v.depth()==16&&v.stepX()==1&&v.stepY()==1&&v.stepZ()==1
                && v.height()>=16&&v.height()<=192&&(v.height()&7)==0&&(v.y()&7)==0
                && (v.x()&15)==0&&(v.z()&15)==0&&v.y()>=-64&&v.y()+v.height()<=320
                && v.x()>=-30_000_000&&v.z()>=-30_000_000&&v.x()<=29_999_984&&v.z()<=29_999_984;
    }

    static void sample(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out) {
        sample(plan,v,sample,out,null);
    }
    static void sample(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out,StockCornerFaces faces) {
        var main=new Lattice(v,plan.main(),sample,faces);
        var trigger=new Lattice(v,plan.trigger(),sample,faces);
        var gap=new Lattice(v,plan.gap(),sample,faces);
        var a=new Lattice(v,plan.a(),sample,faces);
        var b=new Lattice(v,plan.b(),sample,faces);
        int at=0;
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            int base=((x>>2)*5+(z>>2))*main.planes;
            float fx=(x&3)*0.25f,fz=(z&3)*0.25f;
            float m0=main.plane(base,fx,fz),t0=trigger.plane(base,fx,fz);
            for(int plane=1;plane<main.planes;plane++) {
                float m1=main.plane(base+plane,fx,fz),t1=trigger.plane(base+plane,fx,fz);
                float ms=(m1-m0)*0.125f,ts=(t1-t0)*0.125f;
                boolean branch=false;
                float g0=0f,gs=0f,a0=0f,as=0f,b0=0f,bs=0f;
                for(int dy=0;dy<8;dy++) {
                    float solid=DensityUnary.SQUEEZE.sample(m0+ms*dy);
                    float decision=t0+ts*dy;
                    // Native range includes its lower bound but excludes its upper bound.
                    // The other branch is loaded only where selected in the original graph.
                    float noodle=plan.inside();
                    if(!DensitySelector.inRange(decision,plan.min(),plan.max())) {
                        if(!branch) {
                            int p=base+plane-1,q=p+1;
                            g0=gap.plane(p,fx,fz);gs=(gap.plane(q,fx,fz)-g0)*0.125f;
                            a0=a.plane(p,fx,fz);as=(a.plane(q,fx,fz)-a0)*0.125f;
                            b0=b.plane(p,fx,fz);bs=(b.plane(q,fx,fz)-b0)*0.125f;
                            branch=true;
                        }
                        float peak=Math.max(Math.abs(a0+as*dy),Math.abs(b0+bs*dy));
                        noodle=(g0+gs*dy)+(peak==0f?0f:peak*plan.gain());
                    }
                    out[at++]=Math.min(solid,noodle)+0f;
                }
                m0=m1;t0=t1;
            }
        }
        if(faces!=null){main.retain(v);trigger.retain(v);gap.retain(v);a.retain(v);b.retain(v);}
    }

    record EarlyStats(int solid,int negative,int filled){}
    // Native FastMemo's data is a contiguous f64 bank, with a low
    // vector and high vector per live slot. The fixed selected graph
    // has only four live vector slots; recycle them at last use and
    // retain scalar inside bounds and one byte of choice state per box.
    // This bank belongs only to one existing sampling context.
    static final class BoundMemo{
        private static final int MAX_BOXES=15*48,MAIN=0,NOODLE=1,PEAK=2,OTHER=3;
        private static final byte INSIDE=1,OUTSIDE=2,BOTH=3;
        private int count;
        private double[] data;
        private byte[] side;
        private double insideLo,insideHi;
        void begin(int boxes,float inside){
            if(boxes<=0||boxes>MAX_BOXES)throw new IllegalArgumentException("outside stock tile bound memo");
            count=boxes;
            int words=boxes*8;
            if(data==null||data.length<words)data=new double[words];
            if(side==null||side.length<boxes)side=new byte[boxes];
            insideLo=lower(inside);insideHi=upper(inside);
        }
        private int at(int slot,int box){return slot*2*count+box;}
        double lo(int slot,int box){return data[at(slot,box)];}
        double hi(int slot,int box){return data[at(slot,box)+count];}
        void set(int slot,int box,double lo,double hi){
            int i=at(slot,box);data[i]=lo;data[i+count]=hi;
        }
        void unbounded(int slot,int box){set(slot,box,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY);}
        // Native sampler_ops.corner_bounds aligned cell returns exact
        // f32 extrema; widen only at the arithmetic operations.
        private static double lower(double v){return Math.abs(v)>1e30?Double.NEGATIVE_INFINITY:v-(Math.abs(v)*1e-5+1e-6);}
        private static double upper(double v){return Math.abs(v)>1e30?Double.POSITIVE_INFINITY:v+(Math.abs(v)*1e-5+1e-6);}
        private void widen(int slot,int box,double lo,double hi){
            if(Double.isNaN(lo)||Double.isNaN(hi))unbounded(slot,box);
            else set(slot,box,lower(lo),upper(hi));
        }
        private void abs(int slot,int box){
            double lo=lo(slot,box),hi=hi(slot,box);
            if(lo>=0)return;if(hi<=0)set(slot,box,-hi,-lo);else set(slot,box,0,Math.max(-lo,hi));
        }
        private void max(int slot,int other,int box){
            set(slot,box,Math.max(lo(slot,box),lo(other,box)),Math.max(hi(slot,box),hi(other,box)));
        }
        private void add(int slot,int other,int box){widen(slot,box,lo(slot,box)+lo(other,box),hi(slot,box)+hi(other,box));}
        private void mul(int slot,int box,double gain){
            double a=lo(slot,box)*gain,b=hi(slot,box)*gain;
            widen(slot,box,Math.min(a,b),Math.max(a,b));
        }
        private void squeeze(int slot,int box){widen(slot,box,squeezed(lo(slot,box)),squeezed(hi(slot,box)));}
        private static double squeezed(double v){
            double c=Math.clamp(v,-1.0,1.0);return c/2.0-c*c*c/24.0;
        }
        private void choice(int box,float low,float high){
            double a=lo(NOODLE,box),b=hi(NOODLE,box);
            side[box]=a>=low&&b<high?INSIDE:b<low||a>=high?OUTSIDE:BOTH;
        }
        private void unionInside(int box){set(NOODLE,box,Math.min(insideLo,lo(NOODLE,box)),Math.max(insideHi,hi(NOODLE,box)));}
        private void finish(int box){
            // Native final minimum then add Beard(0) with the same
            // f64 widen_pair operation.
            widen(MAIN,box,Math.min(lo(MAIN,box),lo(NOODLE,box))+0.0,Math.min(hi(MAIN,box),hi(NOODLE,box))+0.0);
        }
    }

    /** Native prove over the authenticated stock DAG. The first filled
     * tile retains its actually-used grids. Missing noodle grids are
     * unbounded for the proof; they remain lazy for the exact fallback. */
    static EarlyStats earlyFill(Plan plan,int bx,int by,int bz,int height,Corner source,float[][] out,int[] rows,TerrainAquifer aq,BoundMemo memo,MainVolume mainVolume,StockEarlyDensity compact){
        var main=new Lattice(bx,by,bz,height,plan.main(),source);
        var trigger=new Lattice(bx,by,bz,height,plan.trigger(),source);
        var gap=new Lattice(bx,by,bz,height,plan.gap(),source);
        var a=new Lattice(bx,by,bz,height,plan.a(),source);
        var b=new Lattice(bx,by,bz,height,plan.b(),source);
        java.util.Arrays.fill(rows,TerrainAquifer.UNKNOWN_ROW);
        int layers=height>>3,solid=0,negative=0;
        // The first tile is filled without density bounds, as native.
        fillTile(plan,main,trigger,gap,a,b,0,0,height,out,rows,compact);
        boolean noodleKept=gap.hasSamples()&&a.hasSamples()&&b.hasSamples();
        // The native proof visits every remaining main corner; preserve
        // the original first tile and only prepare not-yet-read lanes.
        if(mainVolume!=null)mainVolume.fill(plan.main(),new TerrainNoise.Volume(5,main.planes,5,bx,by,bz,4,8,4),main.values,main.present);
        // Native FastMemo first evaluates primitive vectors over the
        // remaining boxes. All used slots in the active prefix are
        // overwritten; no earlier chunk result survives in a proof.
        memo.begin(15*layers,plan.inside());
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tile=tz*4+tx;if(tile==0)continue;
            int base=(tx*5+tz)*main.planes;
            for(int layer=0;layer<layers;layer++){
                int p=base+layer,box=(tile-1)*layers+layer;
                main.hull(p,memo,BoundMemo.MAIN,box);memo.squeeze(BoundMemo.MAIN,box);
                trigger.hull(p,memo,BoundMemo.NOODLE,box);memo.choice(box,plan.min(),plan.max());
            }
        }
        // The fixed graph's choice needs the noodle subtree only in
        // its reachable outside/mixed boxes. Its vector slots die at
        // the final minimum and can be recycled for the next cut.
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tile=tz*4+tx;if(tile==0)continue;
            int base=(tx*5+tz)*main.planes;
            for(int layer=0;layer<layers;layer++){
                int p=base+layer,box=(tile-1)*layers+layer;
                if(memo.side[box]==BoundMemo.INSIDE)memo.set(BoundMemo.NOODLE,box,memo.insideLo,memo.insideHi);
                else{
                    if(noodleKept){
                        a.hull(p,memo,BoundMemo.PEAK,box);memo.abs(BoundMemo.PEAK,box);
                        b.hull(p,memo,BoundMemo.OTHER,box);memo.abs(BoundMemo.OTHER,box);
                        memo.max(BoundMemo.PEAK,BoundMemo.OTHER,box);memo.mul(BoundMemo.PEAK,box,plan.gain());
                        gap.hull(p,memo,BoundMemo.NOODLE,box);memo.add(BoundMemo.NOODLE,BoundMemo.PEAK,box);
                    }else memo.unbounded(BoundMemo.NOODLE,box);
                    if(memo.side[box]==BoundMemo.BOTH)memo.unionInside(box);
                }
                memo.finish(box);
            }
        }
        // Native prove consumes finished bounds in Z, X, Y order.
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tile=tz*4+tx;if(tile==0)continue;
            for(int layer=0;layer<layers;layer++){
                int box=(tile-1)*layers+layer,at=tile*height+(layer<<3),y=by+(layer<<3);
                if(memo.lo(BoundMemo.MAIN,box)>0.0001){
                    java.util.Arrays.fill(rows,at,at+8,TerrainAquifer.SOLID_ROW);solid++;
                }else if(memo.hi(BoundMemo.MAIN,box)< -0.0001&&aq.proveEarlyNegative(rows,at,bx+tx*4,y,bz+tz*4,y+8))negative++;
            }
        }
        // Only unknown positive/negative runs have real densities; no
        // synthetic values are written for a proved solid or fluid row.
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++)
            if(tx!=0||tz!=0)fillTile(plan,main,trigger,gap,a,b,tx,tz,height,out,rows,compact);
        return new EarlyStats(solid,negative,16*layers-solid-negative);
    }

    private static void fillTile(Plan plan,Lattice main,Lattice trigger,Lattice gap,Lattice a,Lattice b,
                                 int tx,int tz,int height,float[][] out,int[] rows,StockEarlyDensity compact){
        int tileId=tz*4+tx,tile=tileId*height,base=(tx*5+tz)*main.planes;
        float[] tileData=compact==null?null:compact.prepare(tileId,rows);
        for(int x=tx*4;x<tx*4+4;x++)for(int z=tz*4;z<tz*4+4;z++){
            float fx=(x&3)*.25f,fz=(z&3)*.25f,m0=0,t0=0,m1=0,t1=0;
            int previous=-2;
            for(int layer=0;layer<(height>>3);layer++){
                int local=layer<<3;
                if(TerrainAquifer.earlyRow(rows[tile+local]))continue;
                int p=base+layer;
                m0=layer==previous+1?m1:main.plane(p,fx,fz);
                t0=layer==previous+1?t1:trigger.plane(p,fx,fz);
                m1=main.plane(p+1,fx,fz);t1=trigger.plane(p+1,fx,fz);previous=layer;
                float ms=(m1-m0)*.125f,ts=(t1-t0)*.125f;
                boolean branch=false;float g0=0,gs=0,a0=0,as=0,b0=0,bs=0;
                int part=local/192,n=Math.min(192,height-part*192);
                int off=compact==null?(x*16+z)*n+local%192:compact.cellOffset(tileId,local)+((((z&3)<<2)|(x&3))<<3);
                float[] dst=compact==null?out[part]:tileData;
                for(int dy=0;dy<8;dy++){
                    float solid=DensityUnary.SQUEEZE.sample(m0+ms*dy),decision=t0+ts*dy;
                    float noodle=plan.inside();
                    if(!DensitySelector.inRange(decision,plan.min(),plan.max())){
                        if(!branch){
                            g0=gap.plane(p,fx,fz);gs=(gap.plane(p+1,fx,fz)-g0)*.125f;
                            a0=a.plane(p,fx,fz);as=(a.plane(p+1,fx,fz)-a0)*.125f;
                            b0=b.plane(p,fx,fz);bs=(b.plane(p+1,fx,fz)-b0)*.125f;
                            branch=true;
                        }
                        float peak=Math.max(Math.abs(a0+as*dy),Math.abs(b0+bs*dy));
                        noodle=(g0+gs*dy)+(peak==0f?0f:peak*plan.gain());
                    }
                    dst[off+dy]=Math.min(solid,noodle)+0f;
                }
            }
        }
    }

    static boolean columnEligible(TerrainNoise.Volume v) {
        return v.width()==1&&v.depth()==1&&v.stepX()==1&&v.stepY()==1&&v.stepZ()==1
                && v.height()>=16&&v.height()<=384&&(v.height()&7)==0&&(v.y()&7)==0
                && v.y()>=-64&&v.y()+v.height()<=320
                && v.x()>=-30_000_000&&v.z()>=-30_000_000&&v.x()<=29_999_984&&v.z()<=29_999_984;
    }

    /** Exact bulkGrid column path: aligned X/Z select one corner, not a weighted zero. */
    static void sampleColumn(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out) {
        sampleColumn(plan,v,sample,out,v.height());
    }
    /** Prefix ends at a proved full interpolation cell. Keep the
     * original whole-column lattice even when zero cells remain. */
    static void sampleColumnPrefix(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out){
        if(out.length>v.height()||(out.length&7)!=0)throw new IllegalArgumentException("invalid stock column prefix");
        if(out.length!=0)sampleColumn(plan,v,sample,out,out.length);
    }
    private static void sampleColumn(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out,int height){
        if(PREPARED_COLUMN&&columnEligible(v))sampleColumnPrepared(plan,v,sample,out,height);
        else sampleColumnScalar(plan,v,sample,out,height);
    }

    // Keep the scalar reference independently executable for the ordered
    // Corner tape and raw-bit proof. No change to chunk or generic density.
    static void sampleColumnScalar(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out,int height){
        var main=new ColumnLattice(v,plan.main(),sample);
        var trigger=new ColumnLattice(v,plan.trigger(),sample);
        var gap=new ColumnLattice(v,plan.gap(),sample);
        var a=new ColumnLattice(v,plan.a(),sample);
        var b=new ColumnLattice(v,plan.b(),sample);
        int at=0;
        for(int p=0;p<height/8;p++) {
            float m0=main.plane(p),ms=(main.plane(p+1)-m0)*0.125f;
            float t0=trigger.plane(p),ts=(trigger.plane(p+1)-t0)*0.125f;
            boolean branch=false;
            float g0=0f,gs=0f,a0=0f,as=0f,b0=0f,bs=0f;
            for(int dy=0;dy<8;dy++) {
                float solid=DensityUnary.SQUEEZE.sample(m0+ms*dy);
                float decision=t0+ts*dy;
                float noodle=plan.inside();
                if(!DensitySelector.inRange(decision,plan.min(),plan.max())) {
                    if(!branch) {
                        g0=gap.plane(p);gs=(gap.plane(p+1)-g0)*0.125f;
                        a0=a.plane(p);as=(a.plane(p+1)-a0)*0.125f;
                        b0=b.plane(p);bs=(b.plane(p+1)-b0)*0.125f;
                        branch=true;
                    }
                    float peak=Math.max(Math.abs(a0+as*dy),Math.abs(b0+bs*dy));
                    noodle=(g0+gs*dy)+(peak==0f?0f:peak*plan.gain());
                }
                out[at++]=Math.min(solid,noodle)+0f;
            }
        }
    }

    /** One original whole-column lattice; the five native grid roles are
     * contiguous and only selected gap/a/b planes become present. The
     * mask records the original range decisions, not a density approximation. */
    private record PreparedColumn(int planes,float[] values,byte[] outside){}

    static void sampleColumnPrepared(Plan plan,TerrainNoise.Volume v,Corner sample,float[] out,int height){
        if(!columnEligible(v)||height<0||height>v.height()||(height&7)!=0||out.length<height)
            throw new IllegalArgumentException("invalid prepared stock column");
        if(height!=0)writePreparedColumn(plan,prepareColumn(plan,v,sample,height),out);
    }

    private static PreparedColumn prepareColumn(Plan plan,TerrainNoise.Volume v,Corner sample,int height){
        int planes=(v.height()>>3)+1;
        var values=new float[5*planes];
        var outside=new byte[height>>3];
        var ready=new long[5]; // bounded by columnEligible: at most 49 planes
        int[] nodes={plan.main(),plan.trigger(),plan.gap(),plan.a(),plan.b()};
        int dx=Math.floorMod(v.x(),4),dz=Math.floorMod(v.z(),4);
        int x0=v.x()-dx,z0=v.z()-dz;
        float u=dx*0.25f,w=dz*0.25f;
        for(int p=0;p<outside.length;p++){
            // Exactly the old main p,p+1; trigger p,p+1; and, only for
            // an outside decision, gap/a/b p,p+1 first-touch tape.
            for(int lane=0;lane<5;lane++){
                if(lane==2){
                    float t0=values[planes+p],ts=(values[planes+p+1]-t0)*0.125f;
                    int mask=0;
                    for(int dy=0;dy<8;dy++)if(!DensitySelector.inRange(t0+ts*dy,plan.min(),plan.max()))mask|=1<<dy;
                    outside[p]=(byte)mask;
                    if(mask==0)break;
                }
                int node=nodes[lane],base=lane*planes;
                for(int plane=p;plane<=p+1;plane++){
                    long bit=1L<<plane;
                    if((ready[lane]&bit)==0){
                        values[base+plane]=columnPlane(sample,node,x0,v.y()+8*plane,z0,u,w);
                        ready[lane]|=bit;
                    }
                }
            }
        }
        return new PreparedColumn(planes,values,outside);
    }

    /** At most four native X/Z corners with one callback callsite. This
     * is the original x interpolation *then* z interpolation, with
     * aligned axes selecting the value directly instead of weighting zero. */
    private static float columnPlane(Corner sample,int node,int x0,int y,int z0,float u,float w){
        int nx=u==0f?1:2,nz=w==0f?1:2;
        float result=0f;
        for(int iz=0;iz<nz;iz++){
            float row=0f;
            for(int ix=0;ix<nx;ix++){
                float value=sample.sample(node,x0+4*ix,y,z0+4*iz);
                row=ix==0?value:(1f-u)*row+u*value;
            }
            result=iz==0?row:(1f-w)*result+w*row;
        }
        return result;
    }

    /** No Corner callback or context reads in this output loop. All
     * subtraction, multiplication, addition, squeeze and endpoint
     * decisions retain their original f32 order and lazy branch values. */
    private static void writePreparedColumn(Plan plan,PreparedColumn prepared,float[] out){
        int planes=prepared.planes(),at=0;
        float[] values=prepared.values();byte[] outside=prepared.outside();
        for(int p=0;p<outside.length;p++){
            float m0=values[p],ms=(values[p+1]-m0)*0.125f;
            int mask=outside[p]&255;
            float g0=0f,gs=0f,a0=0f,as=0f,b0=0f,bs=0f;
            if(mask!=0){
                int q=2*planes+p;
                g0=values[q];gs=(values[q+1]-g0)*0.125f;
                q+=planes;a0=values[q];as=(values[q+1]-a0)*0.125f;
                q+=planes;b0=values[q];bs=(values[q+1]-b0)*0.125f;
            }
            for(int dy=0;dy<8;dy++){
                float solid=DensityUnary.SQUEEZE.sample(m0+ms*dy);
                float noodle=plan.inside();
                if((mask&(1<<dy))!=0){
                    float peak=Math.max(Math.abs(a0+as*dy),Math.abs(b0+bs*dy));
                    noodle=(g0+gs*dy)+(peak==0f?0f:peak*plan.gain());
                }
                out[at++]=Math.min(solid,noodle)+0f;
            }
        }
    }

    private static final class ColumnLattice {
        final int x0,y0,z0,node;
        final float u,w;
        final float[] values;
        final boolean[] present;
        final Corner sample;
        ColumnLattice(TerrainNoise.Volume v,int node,Corner sample) {
            int dx=Math.floorMod(v.x(),4),dz=Math.floorMod(v.z(),4);
            x0=v.x()-dx;z0=v.z()-dz;y0=v.y();u=dx*0.25f;w=dz*0.25f;
            this.node=node;this.sample=sample;
            values=new float[(v.height()>>3)+1];present=new boolean[values.length];
        }
        float plane(int p) {
            if(!present[p]) {
                int y=y0+8*p;
                float a=sample.sample(node,x0,y,z0);
                if(u!=0f)a=(1f-u)*a+u*sample.sample(node,x0+4,y,z0);
                if(w!=0f) {
                    float b=sample.sample(node,x0,y,z0+4);
                    if(u!=0f)b=(1f-u)*b+u*sample.sample(node,x0+4,y,z0+4);
                    a=(1f-w)*a+w*b;
                }
                values[p]=a;present[p]=true;
            }
            return values[p];
        }
    }

    /** At most 25 X/Z corner columns; Y-contiguous and lazily marked. */
    private static final class Lattice {
        final int planes,bx,by,bz,node;
        final Corner sample;
        final float[] values;
        final boolean[] present;
        final StockCornerFaces.Table face;
        Lattice(TerrainNoise.Volume v,int node,Corner sample,StockCornerFaces faces) {
            planes=(v.height()>>3)+1;
            bx=v.x();by=v.y();bz=v.z();
            this.node=node;this.sample=sample;
            values=new float[25*planes];present=new boolean[25*planes];
            face=faces==null?null:faces.table(node);
            if(face!=null)face.read(v,values,present);
        }
        Lattice(int bx,int by,int bz,int height,int node,Corner sample){
            this.bx=bx;this.by=by;this.bz=bz;this.node=node;this.sample=sample;
            planes=(height>>3)+1;values=new float[25*planes];present=new boolean[25*planes];face=null;
        }
        boolean hasSamples(){for(boolean live:present)if(live)return true;return false;}
        void hull(int p,BoundMemo memo,int slot,int box){
            double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
            for(int dx=0;dx<2;dx++)for(int dz=0;dz<2;dz++)for(int dy=0;dy<2;dy++){
                float v=corner(p+(dx*5+dz)*planes+dy);
                if(!Float.isFinite(v)){memo.unbounded(slot,box);return;}
                lo=Math.min(lo,v);hi=Math.max(hi,v);
            }
            memo.set(slot,box,lo,hi);
        }
        void retain(TerrainNoise.Volume v){face.write(v,values,present);}

        float plane(int p,float fx,float fz) {
            float a=(1f-fx)*corner(p)+fx*corner(p+5*planes);
            float b=(1f-fx)*corner(p+planes)+fx*corner(p+6*planes);
            return (1f-fz)*a+fz*b;
        }

        private float corner(int p) {
            if(!present[p]) {
                int col=p/planes,y=p-col*planes;
                values[p]=sample.sample(node,bx+(col/5)*4,by+y*8,bz+(col%5)*4);
                present[p]=true;
            }
            return values[p];
        }
    }
}
