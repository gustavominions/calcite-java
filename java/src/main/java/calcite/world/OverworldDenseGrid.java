package calcite.world;

import java.util.List;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** Exact fast route for the pinned Overworld and Amplified final dense-volume graphs. */
final class OverworldDenseGrid {
    record Plan(int root,int main,int trigger,int gap,int a,int b,float min,float max,float inside,float gain) {}
    @FunctionalInterface interface Corner { float sample(int node,int x,int y,int z); }
    private OverworldDenseGrid() {}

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

    static float[] sample(Plan plan,TerrainNoise.Volume v,Corner sample) {
        var main=new Lattice(v,plan.main(),sample);
        var trigger=new Lattice(v,plan.trigger(),sample);
        var gap=new Lattice(v,plan.gap(),sample);
        var a=new Lattice(v,plan.a(),sample);
        var b=new Lattice(v,plan.b(),sample);
        float[] out=new float[v.size()];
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
        return out;
    }

    static boolean columnEligible(TerrainNoise.Volume v) {
        return v.width()==1&&v.depth()==1&&v.stepX()==1&&v.stepY()==1&&v.stepZ()==1
                && v.height()>=16&&v.height()<=384&&(v.height()&7)==0&&(v.y()&7)==0
                && v.y()>=-64&&v.y()+v.height()<=320
                && v.x()>=-30_000_000&&v.z()>=-30_000_000&&v.x()<=29_999_984&&v.z()<=29_999_984;
    }

    /** Exact bulkGrid column path: aligned X/Z select one corner, not a weighted zero. */
    static float[] sampleColumn(Plan plan,TerrainNoise.Volume v,Corner sample) {
        var main=new ColumnLattice(v,plan.main(),sample);
        var trigger=new ColumnLattice(v,plan.trigger(),sample);
        var gap=new ColumnLattice(v,plan.gap(),sample);
        var a=new ColumnLattice(v,plan.a(),sample);
        var b=new ColumnLattice(v,plan.b(),sample);
        float[] out=new float[v.height()];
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
        return out;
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

    enum Kind { UNKNOWN, SOLID, SKY, RESOLVED }
    private static final double PROOF_MARGIN = 0.0001;

    /** Native-style 4x8x4 cell classifications. Exact densities exist only for UNKNOWN
     * cells; the material route does not synthesize scalar values for known tiles. */
    static final class MaterialVolume {
        private final int layers;
        private final Kind[] kinds;
        private final int[] offsets;
        private final float[] exact;
        private final int[] resolved;
        MaterialVolume(int layers,Kind[] kinds,int[] offsets,int unknown,int[] resolved) {
            this.layers=layers;this.kinds=kinds;this.offsets=offsets;exact=new float[unknown*128];this.resolved=resolved;
        }
        int state(int x,int y,int z) {
            int i=tile(x,y,z);
            if(kinds[i]!=Kind.RESOLVED)throw new IllegalStateException("tile has no aquifer material proof");
            return resolved[i*8+(y&7)];
        }
        private int tile(int x,int y,int z) { return ((x>>2)*4+(z>>2))*layers+(y>>3); }
        Kind kind(int x,int y,int z) { return kinds[tile(x,y,z)]; }
        int layers() { return layers; }
        int columnOffset(int x,int y,int z) {
            int i=tile(x,y,z);
            if(kinds[i]!=Kind.UNKNOWN)throw new IllegalStateException("proved material tile has no scalar density");
            return offsets[i]+((x&3)*4+(z&3))*8;
        }
        float exactAt(int at) { return exact[at]; }
        float density(int x,int y,int z) {
            int i=tile(x,y,z);
            if(kinds[i]!=Kind.UNKNOWN)throw new IllegalStateException("proved material tile has no scalar density");
            return exact[offsets[i]+((x&3)*4+(z&3))*8+(y&7)];
        }
    }

    /** Widen the exact retained 8-corner hull by the native interval margin, using
     * the larger absolute endpoint for both sides to also cover the F32 lerp
     * operations even when opposite corners have very different magnitudes. */
    private record Hull(double lo,double hi) {}
    private static double widen(double x) { return Math.abs(x)*1.0e-5+1.0e-6; }
    private static double squeeze(double x) {
        double c=Math.clamp(x,-1.0,1.0);
        return c/2.0-c*c*c/24.0;
    }
    private static Kind prove(Plan plan,Lattice main,Lattice trigger,int p,int bottom,int skyFloor,
                              TerrainAquifer aquatic,int tile,int x,int z,int[] resolved) {
        Hull m=main.hull(p);
        if(m==null)return Kind.UNKNOWN;
        double hi=squeeze(m.hi),lo=squeeze(m.lo);
        // Above the actual aquifer skip plane and sea, MIN of a nonpositive
        // main and any noodle branch cannot enter the positive-solid branch.
        // No magnitude or scheduling rule consumes the density there.
        if(hi+widen(hi)<-PROOF_MARGIN) {
            if(bottom>=skyFloor)return Kind.SKY;
            if(aquatic!=null) {
                var box=aquatic.proveBox(x,bottom,z,x+3,bottom+7,z+3);
                if(box!=null) {
                    for(int row=0;row<8;row++) {
                        int id=aquatic.resolveNonPositive(box,bottom+row);
                        if(id<0)return Kind.UNKNOWN;
                        resolved[tile*8+row]=id;
                    }
                    return Kind.RESOLVED;
                }
            }
        }
        if(lo-widen(lo)<=PROOF_MARGIN||plan.inside()!=64f)return Kind.UNKNOWN;
        Hull t=trigger.hull(p);
        // Range's lower bound is inclusive and upper bound exclusive.
        if(t!=null&&t.lo>=plan.min()&&t.hi<plan.max())return Kind.SOLID;
        return Kind.UNKNOWN;
    }

    /**
     * Stock Overworld main prefix 542 is quarterNegative((gradient7 + XZ
     * offset527 + XZ jagged533) * XZ factor539) * 4. Gradient7 decreases
     * with Y; for nonnegative finite factors the prefix is nonincreasing.
     * The existing pinned table gate is required by the caller.
     */
    static int monotoneSkyFloor(TerrainNoise.Volume v,int skyFloor,Corner sample) {
        int end=v.y()+v.height(),start=Math.max(v.y(),Math.max(skyFloor,-40));
        if(start>end-8)return Integer.MAX_VALUE;
        start=(start+7)&~7;
        if(start>end-8)return Integer.MAX_VALUE;
        // Upper plane checks the range selector's lower endpoint for every
        // lower proved plane. Finiteness and the monotonic factor are explicit.
        for(int dx=0;dx<=16;dx+=4)for(int dz=0;dz<=16;dz+=4) {
            int x=v.x()+dx,z=v.z()+dz;
            float factor=sample.sample(539,x,end,z);
            float prefix=sample.sample(542,x,end,z);
            if(!Float.isFinite(factor)||factor<0f||!Float.isFinite(prefix)||prefix<=-999997f||prefix>=-2.01f)
                return Integer.MAX_VALUE;
        }
        // Find the first shifted plane for which all 25 corners are below the
        // conservative old-noise radius; later planes are no greater.
        boolean first=true;
        outer:for(int dx=0;dx<=16;dx+=4)for(int dz=0;dz<=16;dz+=4){
            float value=sample.sample(542,v.x()+dx,start,v.z()+dz);
            if(!Float.isFinite(value)||value>=-2.01f){first=false;break outer;}
        }
        if(first)return start;
        int lo=(start-v.y())/8+1,hi=v.height()/8;
        while(lo<hi){
            int mid=(lo+hi)>>>1,y=v.y()+mid*8;boolean good=true;
            outer:for(int dx=0;dx<=16;dx+=4)for(int dz=0;dz<=16;dz+=4){
                float value=sample.sample(542,v.x()+dx,y,v.z()+dz);
                if(!Float.isFinite(value)||value>=-2.01f){good=false;break outer;}
            }
            if(good)hi=mid;else lo=mid+1;
        }
        return v.y()+lo*8;
    }

    /** Standalone base column samples only its incident corners (aligned axes do not blend). */
    static int columnSkyPrefix(TerrainNoise.Volume v,int skyFloor,Corner corner) {
        int x0=v.x()&~3,z0=v.z()&~3;
        int nx=(v.x()&3)==0?1:2,nz=(v.z()&3)==0?1:2;
        int end=v.y()+v.height(),start=(Math.max(v.y(),Math.max(skyFloor,-40))+7)&~7;
        if(skyFloor>end-8||start>end-8)return v.height();
        for(int ix=0;ix<nx;ix++)for(int iz=0;iz<nz;iz++) {
            int x=x0+4*ix,z=z0+4*iz;
            float factor=corner.sample(539,x,end,z);
            float prefix=corner.sample(542,x,end,z);
            if(!Float.isFinite(factor)||factor<0f||!Float.isFinite(prefix)
                    ||prefix<=-999997f||prefix>=-2.01f)return v.height();
        }
        int lo=(start-v.y())>>3,hi=v.height()>>3;
        while(lo<hi) {
            int mid=(lo+hi)>>>1,y=v.y()+(mid<<3);
            boolean sky=true;
            outer:for(int ix=0;ix<nx;ix++)for(int iz=0;iz<nz;iz++){
                float prefix=corner.sample(542,x0+4*ix,y,z0+4*iz);
                if(!Float.isFinite(prefix)||prefix>=-2.01f){sky=false;break outer;}
            }
            if(sky)hi=mid;else lo=mid+1;
        }
        return lo<<3;
    }

    static MaterialVolume materials(Plan plan,TerrainNoise.Volume v,int skyFloor,Corner sample) {
        return materials(plan,v,skyFloor,null,sample);
    }
    static MaterialVolume materials(Plan plan,TerrainNoise.Volume v,int skyFloor,TerrainAquifer aquatic,Corner sample) {
        return materials(plan,v,skyFloor,aquatic,Integer.MAX_VALUE,sample);
    }
    static MaterialVolume materials(Plan plan,TerrainNoise.Volume v,int skyFloor,TerrainAquifer aquatic,int provedSky,Corner sample) {
        // Both exact pinned graphs share the same range branch; a different
        // graph is never a material proof even if it happens to be a similar shape.
        if(plan.inside()!=64f||plan.min()!=-1_000_000f||plan.max()!=0f)return null;
        var main=new Lattice(v,plan.main(),sample);
        var trigger=new Lattice(v,plan.trigger(),sample);
        var gap=new Lattice(v,plan.gap(),sample);
        var a=new Lattice(v,plan.a(),sample);
        var b=new Lattice(v,plan.b(),sample);
        int layers=main.planes-1,unknown=0;
        Kind[] kinds=new Kind[16*layers];
        int[] offsets=new int[kinds.length];
        int[] resolved=aquatic==null?null:new int[kinds.length*8];
        for(int tx=0;tx<4;tx++)for(int tz=0;tz<4;tz++)for(int ly=0;ly<layers;ly++){
            int i=(tx*4+tz)*layers+ly,p=(tx*5+tz)*main.planes+ly;
            int bottom=v.y()+ly*8;
            Kind kind=bottom>=provedSky?Kind.SKY:prove(plan,main,trigger,p,bottom,skyFloor,aquatic,i,v.x()+tx*4,v.z()+tz*4,resolved);
            kinds[i]=kind;
            if(kind==Kind.UNKNOWN)offsets[i]=unknown++*128;
        }
        var result=new MaterialVolume(layers,kinds,offsets,unknown,resolved);
        // Only uncertain tiles retain the original per-block math, in the
        // same X/Z/Y sample order. Lattice corners are shared with the proof.
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            int base=((x>>2)*5+(z>>2))*main.planes;
            int cell=((x>>2)*4+(z>>2))*layers;
            float fx=(x&3)*0.25f,fz=(z&3)*0.25f;
            float m0=0f,t0=0f;
            boolean previous=false;
            for(int ly=0;ly<layers;ly++){
                int i=cell+ly;
                if(kinds[i]!=Kind.UNKNOWN){previous=false;continue;}
                int p=base+ly,q=p+1;
                if(!previous){m0=main.plane(p,fx,fz);t0=trigger.plane(p,fx,fz);}
                float m1=main.plane(q,fx,fz),t1=trigger.plane(q,fx,fz);
                float ms=(m1-m0)*0.125f,ts=(t1-t0)*0.125f;
                boolean branch=false;
                float g0=0f,gs=0f,a0=0f,as=0f,b0=0f,bs=0f;
                int at=offsets[i]+((x&3)*4+(z&3))*8;
                for(int dy=0;dy<8;dy++){
                    float solid=DensityUnary.SQUEEZE.sample(m0+ms*dy);
                    float decision=t0+ts*dy;
                    float noodle=plan.inside();
                    if(!DensitySelector.inRange(decision,plan.min(),plan.max())){
                        if(!branch){
                            g0=gap.plane(p,fx,fz);gs=(gap.plane(q,fx,fz)-g0)*0.125f;
                            a0=a.plane(p,fx,fz);as=(a.plane(q,fx,fz)-a0)*0.125f;
                            b0=b.plane(p,fx,fz);bs=(b.plane(q,fx,fz)-b0)*0.125f;
                            branch=true;
                        }
                        float peak=Math.max(Math.abs(a0+as*dy),Math.abs(b0+bs*dy));
                        noodle=(g0+gs*dy)+(peak==0f?0f:peak*plan.gain());
                    }
                    result.exact[at+dy]=Math.min(solid,noodle)+0f;
                }
                m0=m1;t0=t1;previous=true;
            }
        }
        return result;
    }

    /** At most 25 X/Z corner columns; Y-contiguous and lazily marked. */
    private static final class Lattice {
        final int planes,bx,by,bz,node;
        final Corner sample;
        final float[] values;
        final boolean[] present;
        Lattice(TerrainNoise.Volume v,int node,Corner sample) {
            planes=(v.height()>>3)+1;
            bx=v.x();by=v.y();bz=v.z();
            this.node=node;this.sample=sample;
            values=new float[25*planes];present=new boolean[25*planes];
        }

        float plane(int p,float fx,float fz) {
            float a=(1f-fx)*corner(p)+fx*corner(p+5*planes);
            float b=(1f-fx)*corner(p+planes)+fx*corner(p+6*planes);
            return (1f-fz)*a+fz*b;
        }

        Hull hull(int p) {
            float lo=Float.POSITIVE_INFINITY,hi=Float.NEGATIVE_INFINITY;
            for(int dx=0;dx<=1;dx++)for(int dz=0;dz<=1;dz++)for(int dy=0;dy<=1;dy++){
                float value=corner(p+(dx*5+dz)*planes+dy);
                if(!Float.isFinite(value)||Math.abs((double)value)>1.0e30)return null;
                lo=Math.min(lo,value);hi=Math.max(hi,value);
            }
            double pad=widen(Math.max(Math.abs((double)lo),Math.abs((double)hi)));
            return new Hull((double)lo-pad,(double)hi+pad);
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
