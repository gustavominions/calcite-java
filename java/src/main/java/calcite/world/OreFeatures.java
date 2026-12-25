package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;

/** Exact section-writing ore vein, scattered ore and single-block replacement. */
final class OreFeatures {
    @FunctionalInterface private interface Rule { boolean accepts(int state,int y,WorldgenRandom r); }
    private record Target(Rule rule,int state) {}
    /** Owned by one detached feature region; a vein never calls another placer while borrowing it. */
    static final class Workspace {
        // Radii are scanned without the other attributes during the containment pass.
        double[] spheres=new double[0];
        int[] columns=new int[0];
        void prepare(int size,int area) {
            if(spheres.length<4*size)spheres=new double[4*size];
            if(columns.length<2*area)columns=new int[2*area];
            Arrays.fill(columns,0,area,Integer.MAX_VALUE);
            Arrays.fill(columns,area,2*area,Integer.MIN_VALUE);
        }
    }
    private static final int[][] SIDES={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final float PI=3.1415927f;
    private static final double TRIG=10430.378350470453;
    private static final float[] SINE=table();
    private final Target[] targets;
    private final int size;
    private final float discard;

    OreFeatures(Map<?,?> config,FeatureFacts facts) {
        var parsed=new ArrayList<Target>();
        for(var item:ClimateRouter.list(config.get("targets"))) {
            var t=SurfaceAssets.map(item);
            parsed.add(new Target(read(t.get("target"),facts,0),SurfaceAssets.state(t.get("state"))));
        }
        targets=parsed.toArray(Target[]::new);
        size=config.containsKey("size")?SurfaceAssets.i(config.get("size")):0;
        discard=config.containsKey("discard_chance_on_air_exposure")?(float)SurfaceAssets.number(config.get("discard_chance_on_air_exposure")):0f;
        if(size<0||size>64||discard<0f||discard>1f) throw new IllegalArgumentException("invalid ore configuration");
    }

    private static Rule read(Object raw,FeatureFacts facts,int depth) {
        if(depth>48) throw new IllegalArgumentException("ore rule depth");
        var m=SurfaceAssets.map(raw);
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("predicate_type")));
        return switch(type) {
            case "minecraft:always_true" -> (s,y,r)->true;
            case "minecraft:block_match","minecraft:random_block_match" -> {
                int required=FeatureFacts.blockId(SurfaceAssets.state(m.get("block")));
                boolean draws=type.contains("random_");
                float chance=draws?(float)SurfaceAssets.number(m.get("probability")):1f;
                yield (s,y,r)->FeatureFacts.blockId(s)==required&&(!draws||r.nextFloat()<chance);
            }
            case "minecraft:blockstate_match","minecraft:random_blockstate_match" -> {
                int required=SurfaceAssets.state(m.get("block_state"));
                boolean draws=type.contains("random_");
                float chance=draws?(float)SurfaceAssets.number(m.get("probability")):1f;
                yield (s,y,r)->s==required&&(!draws||r.nextFloat()<chance);
            }
            case "minecraft:tag_match" -> {
                var allowed=new BitSet();
                var registry=VanillaWorldRegistries.v26_4_1();
                for(String block:facts.resolve("block","#"+SurfaceAssets.text(m.get("tag")))) {
                    int id=registry.blockTypeId(block);
                    if(id>=0)allowed.set(id);
                }
                yield (s,y,r)->allowed.get(FeatureFacts.blockId(s));
            }
            case "minecraft:height_match" -> {
                int low=SurfaceAssets.i(m.get("min_inclusive")),high=SurfaceAssets.i(m.get("max_inclusive"));
                yield (s,y,r)->low<=y&&y<=high;
            }
            case "minecraft:all_of","minecraft:any_of" -> {
                var list=ClimateRouter.list(m.get("rules")).stream().map(v->read(v,facts,depth+1)).toList();
                boolean all=type.endsWith("all_of");
                yield (s,y,r)->{
                    for(var rule:list) if(rule.accepts(s,y,r)!=all) return !all;
                    return all;
                };
            }
            case "minecraft:not" -> {
                var inner=read(m.get("rule"),facts,depth+1);
                yield (s,y,r)->!inner.accepts(s,y,r);
            }
            default -> throw new UnsupportedOperationException("ore rule not yet ported: "+type);
        };
    }

    boolean replace(FeatureRegion w,WorldgenRandom r,Pos p) { at(w,r,p,false); return true; }

    boolean scatter(FeatureRegion w,WorldgenRandom r,Pos p) {
        for(int i=0,n=r.nextInt(size+1);i<n;i++) {
            float reach=Math.min(i,7);
            int ox=Math.round((r.nextFloat()-r.nextFloat())*reach);
            int oy=Math.round((r.nextFloat()-r.nextFloat())*reach);
            int oz=Math.round((r.nextFloat()-r.nextFloat())*reach);
            at(w,r,p.x()+ox,p.y()+oy,p.z()+oz,false);
        }
        return true;
    }

    boolean vein(FeatureRegion w,WorldgenRandom r,Pos p) {
        float theta=r.nextFloat()*PI, spread=size/8f;
        int pad=(int)Math.ceil((size/16f*2f+1f)/2f),width=pad+(int)Math.ceil(spread);
        int side=2*width,bx=p.x()-width,by=p.y()-2-pad,bz=p.z()-width;
        double a=Math.sin(theta)*(double)spread,b=Math.cos(theta)*(double)spread;
        double x0=p.x()+a,x1=p.x()-a,z0=p.z()+b,z1=p.z()-b,y0=p.y()+r.nextInt(3)-2,y1=p.y()+r.nextInt(3)-2;
        boolean inGround=false;
        for(int x=bx;x<bx+side&&!inGround;x++) for(int z=bz;z<bz+side;z++)
            if(by<=w.height(WorldChunk.Heightmap.OCEAN_FLOOR_WG,x,z)) { inGround=true; break; }
        if(!inGround||size==0) return false;
        int area=side*side;
        var work=w.oreWorkspace();
        work.prepare(size,area);
        double[] spheres=work.spheres;
        double max=0d;
        for(int i=0;i<size;i++) {
            float age=(float)i/(float)size,fAngle=PI*age;
            double scale=r.nextDouble()*(double)size/16d;
            float sin=SINE[(int)((long)(fAngle*TRIG+.5d)&65535)];
            double radius=((double)(sin+1f)*scale+1d)/2d;
            spheres[i]=radius;
            spheres[size+i]=x0+age*(x1-x0);
            spheres[2*size+i]=y0+age*(y1-y0);
            spheres[3*size+i]=z0+age*(z1-z0);
            max=Math.max(max,radius);
        }
        double dx=x1-x0,dy=y1-y0,dz=z1-z0,step=Math.sqrt(dx*dx+dy*dy+dz*dz)/size;
        for(int i=0;i<size-1;i++) {
            double first=spheres[i]; if(first==0d) continue;
            for(int j=i+1;j<size;j++) {
                double next=spheres[j]; if(next==0d) continue;
                double distance=(j-i)*step,delta=first-next;
                if(delta*delta>distance*distance) {
                    if(delta<=0d) { spheres[i]=0d; break; }
                    spheres[j]=0d;
                }
                if(distance>max) break;
            }
        }
        int[] columns=work.columns;
        for(int sphere=0;sphere<size;sphere++) {
            double radius=spheres[sphere];
            if(radius==0d)continue; // Every generated radius is at least 0.5.
            double sx=spheres[size+sphere],sy=spheres[2*size+sphere],sz=spheres[3*size+sphere];
            int xMin=Math.max(bx,(int)Math.floor(sx-radius)),zMin=Math.max(bz,(int)Math.floor(sz-radius));
            int xMax=Math.min(bx+side-1,Math.max(xMin,(int)Math.floor(sx+radius)));
            int zMax=Math.min(bz+side-1,Math.max(zMin,(int)Math.floor(sz+radius)));
            for(int x=xMin;x<=xMax;x++) for(int z=zMin;z<=zMax;z++) {
                double ddx=x+.5d-sx,ddz=z+.5d-sz,v=radius*radius-ddx*ddx-ddz*ddz;
                if(v<=0d) continue;
                double half=Math.sqrt(v);
                int lo=Math.max(w.level().minY(),(int)Math.floor((sy-.5d)-half)+1);
                int hi=Math.min(w.level().topExclusive()-1,(int)Math.ceil((sy-.5d)+half)-1);
                if(lo>hi) continue;
                int i=(x-bx)*side+z-bz;
                columns[i]=Math.min(columns[i],lo); columns[area+i]=Math.max(columns[area+i],hi);
            }
        }
        boolean placed=false;
        for(int x=0;x<side;x++) for(int z=0;z<side;z++) {
            int i=x*side+z;
            if(columns[i]==Integer.MAX_VALUE) continue;
            for(int y=columns[i];y<=columns[area+i];y++) {
                int px=bx+x,pz=bz+z;
                if(w.canWrite(px,y,pz)&&at(w,r,px,y,pz,true)) placed=true;
            }
        }
        return placed;
    }

    private boolean at(FeatureRegion w,WorldgenRandom r,Pos p,boolean direct) {
        return at(w,r,p.x(),p.y(),p.z(),direct);
    }

    private boolean at(FeatureRegion w,WorldgenRandom r,int x,int y,int z,boolean direct) {
        int before=direct?w.section(x,y,z):w.state(x,y,z);
        for(var t:targets) if(t.rule.accepts(before,y,r)) {
            if(discard>0f&&!(discard<1f&&r.nextFloat()>=discard))
                for(var offset:SIDES) {
                    int ax=x+offset[0],ay=y+offset[1],az=z+offset[2];
                    if(PROPERTIES.air(direct?w.section(ax,ay,az):w.state(ax,ay,az))) return false;
                }
            var at=new Pos(x,y,z);
            if(direct) w.direct(at,t.state);
            else w.set(at,t.state,2);
            return true;
        }
        return false;
    }

    private static float[] table() {
        var result=new float[65536];
        for(int i=0;i<result.length;i++) result[i]=(float)StrictMath.sin(i/TRIG);
        result[0]=result[32768]=0f; result[16384]=1f; result[49152]=-1f;
        return result;
    }
}
