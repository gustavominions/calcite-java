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
    // Native sampler_ops.corner_bounds: the aligned 4x8x4 cell's
    // eight-corner hull is exact f32->f64 without widening. Widen at
    // the arithmetic operations in sampler.calx, not at raw samples.
    private record Bound(double lo,double hi){
        static final Bound UNBOUNDED=new Bound(Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY);
        static Bound widen(double lo,double hi){
            if(Double.isNaN(lo)||Double.isNaN(hi))return UNBOUNDED;
            return new Bound(Math.abs(lo)>1e30?Double.NEGATIVE_INFINITY:lo-(Math.abs(lo)*1e-5+1e-6),
                    Math.abs(hi)>1e30?Double.POSITIVE_INFINITY:hi+(Math.abs(hi)*1e-5+1e-6));
        }
        Bound abs(){
            if(lo>=0)return this;
            if(hi<=0)return new Bound(-hi,-lo);
            return new Bound(0,Math.max(-lo,hi));
        }
        Bound max(Bound b){return new Bound(Math.max(lo,b.lo),Math.max(hi,b.hi));}
        Bound min(Bound b){return new Bound(Math.min(lo,b.lo),Math.min(hi,b.hi));}
        Bound add(Bound b){return widen(lo+b.lo,hi+b.hi);}
        Bound mul(double gain){
            double a=lo*gain,b=hi*gain;return widen(Math.min(a,b),Math.max(a,b));
        }
        Bound squeeze(){return widen(squeezed(lo),squeezed(hi));}
        private static double squeezed(double v){
            double c=Math.clamp(v,-1.0,1.0);return c/2.0-c*c*c/24.0;
        }
        Bound union(Bound b){return new Bound(Math.min(lo,b.lo),Math.max(hi,b.hi));}
    }

    /** Native prove over the authenticated stock DAG. The first filled
     * tile retains its actually-used grids. Missing noodle grids are
     * unbounded for the proof; they remain lazy for the exact fallback. */
    static EarlyStats earlyFill(Plan plan,int bx,int by,int bz,int height,Corner source,float[][] out,int[] rows,TerrainAquifer aq){
        var main=new Lattice(bx,by,bz,height,plan.main(),source);
        var trigger=new Lattice(bx,by,bz,height,plan.trigger(),source);
        var gap=new Lattice(bx,by,bz,height,plan.gap(),source);
        var a=new Lattice(bx,by,bz,height,plan.a(),source);
        var b=new Lattice(bx,by,bz,height,plan.b(),source);
        java.util.Arrays.fill(rows,TerrainAquifer.UNKNOWN_ROW);
        int layers=height>>3,solid=0,negative=0;
        // The first tile is filled without density bounds, as native.
        fillTile(plan,main,trigger,gap,a,b,0,0,height,out,rows);
        boolean noodleKept=gap.hasSamples()&&a.hasSamples()&&b.hasSamples();
        // Native prove visits the remaining tile boxes in Z, X, Y order.
        // Only branch-local complete bounds can skip actual f32 evaluation.
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tile=tz*4+tx;if(tile==0)continue;
            int base=(tx*5+tz)*main.planes;
            for(int layer=0;layer<layers;layer++){
                int p=base+layer,at=tile*height+(layer<<3),y=by+(layer<<3);
                Bound d=main.hull(p).squeeze(),tr=trigger.hull(p),noodle;
                Bound inside=Bound.widen(plan.inside(),plan.inside());
                // Native choice_side uses exclusive upper bound.
                if(tr.lo>=plan.min()&&tr.hi<plan.max())noodle=inside;
                else{
                    Bound outside=noodleKept?gap.hull(p).add(a.hull(p).abs().max(b.hull(p).abs()).mul(plan.gain())):Bound.UNBOUNDED;
                    noodle=tr.hi<plan.min()||tr.lo>=plan.max()?outside:inside.union(outside);
                }
                d=d.min(noodle).add(new Bound(0,0)); // native final beard zero
                if(d.lo>0.0001){
                    java.util.Arrays.fill(rows,at,at+8,TerrainAquifer.SOLID_ROW);solid++;
                }else if(d.hi< -0.0001&&aq.proveEarlyNegative(rows,at,bx+tx*4,y,bz+tz*4,y+8))negative++;
            }
        }
        // Only unknown positive/negative runs have real densities; no
        // synthetic values are written for a proved solid or fluid row.
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++)
            if(tx!=0||tz!=0)fillTile(plan,main,trigger,gap,a,b,tx,tz,height,out,rows);
        return new EarlyStats(solid,negative,16*layers-solid-negative);
    }

    private static void fillTile(Plan plan,Lattice main,Lattice trigger,Lattice gap,Lattice a,Lattice b,
                                 int tx,int tz,int height,float[][] out,int[] rows){
        int tile=(tz*4+tx)*height,base=(tx*5+tz)*main.planes;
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
                int part=local/192,n=Math.min(192,height-part*192),off=(x*16+z)*n+local%192;
                float[] dst=out[part];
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
        var main=new ColumnLattice(v,plan.main(),sample);
        var trigger=new ColumnLattice(v,plan.trigger(),sample);
        var gap=new ColumnLattice(v,plan.gap(),sample);
        var a=new ColumnLattice(v,plan.a(),sample);
        var b=new ColumnLattice(v,plan.b(),sample);
        int at=0;
        for(int p=0;p<v.height()/8;p++) {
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
        Bound hull(int p){
            double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
            for(int dx=0;dx<2;dx++)for(int dz=0;dz<2;dz++)for(int dy=0;dy<2;dy++){
                float v=corner(p+(dx*5+dz)*planes+dy);
                if(!Float.isFinite(v))return Bound.UNBOUNDED;
                lo=Math.min(lo,v);hi=Math.max(hi,v);
            }
            return new Bound(lo,hi);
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
