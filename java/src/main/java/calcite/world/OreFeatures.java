package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exact section-writing ore vein, scattered ore and single-block replacement. */
final class OreFeatures {
    @FunctionalInterface private interface Rule { boolean accepts(int state,int y,WorldgenRandom r); }
    private record Target(Rule rule,int state) {}
    static final class Scratch {
        double[] spheres=new double[0];
        int[] lower=new int[0],upper=new int[0];

        void prepare(int count,int columns) {
            if(spheres.length<count*4) spheres=new double[count*4];
            if(lower.length<columns) { lower=new int[columns]; upper=new int[columns]; }
            Arrays.fill(lower,0,columns,Integer.MAX_VALUE);
            Arrays.fill(upper,0,columns,Integer.MIN_VALUE);
        }
    }
    private static final int[][] SIDES={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final float PI=3.1415927f;
    private static final double TRIG=10430.378350470453;
    private static final float[] SINE=table();
    private final List<Target> targets;
    private final int size;
    private final float discard;
    private final boolean allPure,anyAirTarget;
    private final StockDiscardOreColumns stockDiscard;

    OreFeatures(Map<?,?> config,FeatureFacts facts) {
        var parsed=new ArrayList<Target>();
        boolean pure=true;
        for(var item:ClimateRouter.list(config.get("targets"))) {
            var t=SurfaceAssets.map(item);
            Object rule=t.get("target");
            String type=ClimateRouter.qualified(SurfaceAssets.text(SurfaceAssets.map(rule).get("predicate_type")));
            pure&=switch(type){
                case "minecraft:always_true","minecraft:block_match","minecraft:blockstate_match","minecraft:tag_match" -> true;
                default -> false;
            };
            parsed.add(new Target(read(rule,facts,0),SurfaceAssets.state(t.get("state"))));
        }
        targets=List.copyOf(parsed);
        allPure=pure;
        boolean air=false;
        if(pure) {
            int cave=SurfaceAssets.state("minecraft:cave_air"),voidAir=FeatureRegion.VOID;
            for(var target:targets)
                air|=target.rule.accepts(FeatureRegion.AIR,0,null)||target.rule.accepts(cave,0,null)
                        ||target.rule.accepts(voidAir,0,null);
        }
        anyAirTarget=air;
        size=config.containsKey("size")?SurfaceAssets.i(config.get("size")):0;
        discard=config.containsKey("discard_chance_on_air_exposure")?(float)SurfaceAssets.number(config.get("discard_chance_on_air_exposure")):0f;
        if(size<0||size>64||discard<0f||discard>1f) throw new IllegalArgumentException("invalid ore configuration");
        stockDiscard=StockDiscardOreColumns.read(config,facts,discard);
    }

    private static Rule read(Object raw,FeatureFacts facts,int depth) {
        if(depth>48) throw new IllegalArgumentException("ore rule depth");
        var m=SurfaceAssets.map(raw);
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("predicate_type")));
        return switch(type) {
            case "minecraft:always_true" -> (s,y,r)->true;
            case "minecraft:block_match","minecraft:random_block_match" -> {
                String required=FeatureFacts.block(SurfaceAssets.state(m.get("block")));
                boolean draws=type.contains("random_");
                float chance=draws?(float)SurfaceAssets.number(m.get("probability")):1f;
                yield (s,y,r)->FeatureFacts.block(s).equals(required)&&(!draws||r.nextFloat()<chance);
            }
            case "minecraft:blockstate_match","minecraft:random_blockstate_match" -> {
                int required=SurfaceAssets.state(m.get("block_state"));
                boolean draws=type.contains("random_");
                float chance=draws?(float)SurfaceAssets.number(m.get("probability")):1f;
                yield (s,y,r)->s==required&&(!draws||r.nextFloat()<chance);
            }
            case "minecraft:tag_match" -> {
                var allowed=Set.copyOf(facts.resolve("block","#"+SurfaceAssets.text(m.get("tag"))));
                yield (s,y,r)->allowed.contains(FeatureFacts.block(s));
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
            at(w,r,p.move(ox,oy,oz),false);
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
        var scratch=w.oreScratch();
        scratch.prepare(size,side*side);
        double[] spheres=scratch.spheres;
        double max=0d;
        for(int i=0;i<size;i++) {
            float age=(float)i/(float)size,fAngle=PI*age;
            double scale=r.nextDouble()*(double)size/16d;
            float sin=SINE[(int)((long)(fAngle*TRIG+.5d)&65535)];
            double radius=((double)(sin+1f)*scale+1d)/2d;
            int index=i<<2;
            spheres[index]=x0+age*(x1-x0); spheres[index+1]=y0+age*(y1-y0);
            spheres[index+2]=z0+age*(z1-z0); spheres[index+3]=radius;
            max=Math.max(max,radius);
        }
        boolean stockInterval=stockDiscard!=null&&stockDiscard.eligible(w,r,p,bx,bz,side);
        long bounds=occupiedBounds(w,bx,bz,side,y0,y1,max,stockInterval);
        int lowY=(int)(bounds>>32),highY=(int)bounds;
        if(lowY>highY)return false;
        double dx=x1-x0,dy=y1-y0,dz=z1-z0,step=Math.sqrt(dx*dx+dy*dy+dz*dz)/size;
        prune(spheres,size,step,max);
        int[] lower=scratch.lower,upper=scratch.upper;
        int firstX=side,lastX=-1,firstZ=side,lastZ=-1;
        for(int at=0;at<size*4;at+=4) {
            double radius=spheres[at+3]; if(radius<0) continue;
            double sx=spheres[at],sy=spheres[at+1]-.5d,sz=spheres[at+2];
            if(sy+radius<=lowY||sy-radius>=highY)continue;
            int xMin=Math.max(bx,(int)Math.floor(sx-radius)),zMin=Math.max(bz,(int)Math.floor(sz-radius));
            int xMax=Math.min(bx+side-1,(int)Math.floor(sx+radius)),zMax=Math.min(bz+side-1,(int)Math.floor(sz+radius));
            if(xMin>xMax||zMin>zMax)continue;
            firstX=Math.min(firstX,xMin-bx); lastX=Math.max(lastX,xMax-bx);
            firstZ=Math.min(firstZ,zMin-bz); lastZ=Math.max(lastZ,zMax-bz);
            double squared=radius*radius,zBias=.5d-sz;
            for(int x=xMin;x<=xMax;x++) {
                double ddx=x+.5d-sx,remX=squared-ddx*ddx;
                if(remX<=0d)continue;
                int zLo=zMin,zHi=zMax;
                if(zMax-zMin>=8) {
                    double hz=Math.sqrt(remX);
                    zLo=Math.max(zLo,(int)Math.floor(sz-.5d-hz)-1);
                    zHi=Math.min(zHi,(int)Math.floor(sz-.5d+hz)+1);
                }
                for(int z=zLo;z<=zHi;z++) {
                    double ddz=z+zBias,v=remX-ddz*ddz;
                    if(v<=0d)continue;
                    int i=(x-bx)*side+z-bz;
                    if(lower[i]!=Integer.MAX_VALUE) {
                        double guard=v*1.000001d,dl=sy-(lower[i]-1),dh=upper[i]+1-sy;
                        if((lower[i]<=lowY||dl>0d&&dl*dl>guard)
                                &&(upper[i]>=highY||dh>0d&&dh*dh>guard))continue;
                    }
                    double half=Math.sqrt(v);
                    int lo=Math.max(lowY,(int)Math.floor(sy-half)+1);
                    int hi=Math.min(highY,(int)Math.ceil(sy+half)-1);
                    if(lo<=hi) { lower[i]=Math.min(lower[i],lo); upper[i]=Math.max(upper[i],hi); }
                }
            }
        }
        if(allPure&&discard<=0f)
            return placePureColumns(w,r,bx,bz,side,firstX,lastX,firstZ,lastZ,lower,upper);
        if(stockInterval)
            return placeStockDiscardColumns(w,r,bx,bz,side,firstX,lastX,firstZ,lastZ,lower,upper);
        return placeColumns(w,r,bx,bz,side,firstX,lastX,firstZ,lastZ,lower,upper);
    }

    /** Native can reject or tighten empty bands only after every sphere
     * radius draw and when stock no-air target ownership is proven. */
    private long occupiedBounds(FeatureRegion w,int bx,int bz,int side,double y0,double y1,double max,boolean stockInterval){
        int lowY=w.level().minY(),highY=w.level().topExclusive()-1;
        if((allPure&&!anyAirTarget||stockInterval)&&w.level().height()<=1024){
            int vyLo=Math.max(lowY,(int)Math.floor(Math.min(y0,y1)-max));
            int vyHi=Math.min(highY,(int)Math.floor(Math.max(y0,y1)+max)+1);
            if(vyLo>vyHi)return ((long)vyLo<<32)|(vyHi&0xffffffffL);
            long hit=w.oreSections(bx,bz,bx+side-1,bz+side-1,vyLo,vyHi);
            if(hit==0L)return 1L<<32;
            if(hit!=-1L){
                int bottom=lowY;
                lowY=Math.max(lowY,bottom+(Long.numberOfTrailingZeros(hit)<<4));
                highY=Math.min(highY,bottom+((63-Long.numberOfLeadingZeros(hit))<<4)+15);
            }
        }
        return ((long)lowY<<32)|(highY&0xffffffffL);
    }

    private boolean placeColumns(FeatureRegion w,WorldgenRandom r,int bx,int bz,int side,
                                 int firstX,int lastX,int firstZ,int lastZ,int[] lower,int[] upper){
        boolean placed=false;
        for(int x=firstX;x<=lastX;x++)for(int z=firstZ;z<=lastZ;z++){
            int i=x*side+z;
            if(lower[i]==Integer.MAX_VALUE)continue;
            for(int y=lower[i];y<=upper[i];y++){
                var site=new Pos(bx+x,y,bz+z);
                if(w.canWrite(site)&&at(w,r,site,true))placed=true;
            }
        }
        return placed;
    }

    /** Actual native non-pure authored height/tag + air-discard intervals. */
    private boolean placeStockDiscardColumns(FeatureRegion w,WorldgenRandom r,int bx,int bz,int side,
                                             int firstX,int lastX,int firstZ,int lastZ,int[] lower,int[] upper){
        boolean placed=false;
        for(int x=firstX;x<=lastX;x++)for(int z=firstZ;z<=lastZ;z++){
            int i=x*side+z;
            if(lower[i]==Integer.MAX_VALUE)continue;
            int wx=bx+x,wz=bz+z;
            int count=stockDiscard.placeColumn(w,r,wx,wz,lower[i],upper[i],discard);
            if(count>=0){placed|=count>0;continue;}
            for(int y=lower[i];y<=upper[i];y++){
                var site=new Pos(wx,y,wz);
                if(w.canWrite(site)&&at(w,r,site,true))placed=true;
            }
        }
        return placed;
    }

    /** Native narrow pure no-discard column application. Cache the exact
     * first matching rule and section-count delta on state transitions. */
    private boolean placePureColumns(FeatureRegion w,WorldgenRandom r,int bx,int bz,int side,
                                     int firstX,int lastX,int firstZ,int lastZ,int[] lower,int[] upper){
        boolean placed=false;
        int lastState=-1,lastTarget=-1,lastDelta=0,bottom=w.level().minY();
        for(int x=firstX;x<=lastX;x++)for(int z=firstZ;z<=lastZ;z++){
            int i=x*side+z;
            if(lower[i]==Integer.MAX_VALUE)continue;
            int wx=bx+x,wz=bz+z;
            var column=w.directOreColumn(wx,wz,lower[i],upper[i]);
            if(column==null){
                for(int y=lower[i];y<=upper[i];y++){
                    var site=new Pos(wx,y,wz);
                    if(w.canWrite(site)&&at(w,r,site,true))placed=true;
                }
                continue;
            }
            int y=lower[i]-bottom,end=upper[i]-bottom,offset=((wz&15)<<4)|(wx&15);
            while(y<=end){
                int section=y>>4,sectionEnd=Math.min(end,(section<<4)+15);
                int count=column.nonAir[section];
                if(!anyAirTarget&&count==0){y=sectionEnd+1;continue;}
                int index=(y<<8)|offset;
                boolean held=count>0||column.heldBlockSection(section);
                for(;y<=sectionEnd;y++,index+=256){
                    int before=held?column.presentBlock(index):column.rawBlock(index);
                    if(before!=lastState){
                        lastState=before;lastTarget=-1;
                        for(int ti=0;ti<targets.size();ti++){
                            var target=targets.get(ti);
                            if(target.rule.accepts(before,0,r)){lastTarget=target.state;break;}
                        }
                        if(lastTarget>=0)lastDelta=(PROPERTIES.air(lastTarget)?0:1)-(PROPERTIES.air(before)?0:1);
                    }
                    if(lastTarget>=0){
                        if(before!=lastTarget)column.writeRawBlock(index,lastTarget);
                        count+=lastDelta;
                        placed=true;
                    }
                }
                column.nonAir[section]=count;
            }
        }
        return placed;
    }

    // Collinear spheres: strict nesting is visible from their two endpoints.
    // Defer removals so a near-tie can fall back to the pairwise test.
    static void prune(double[] spheres,int size,double step,double max) {
        if(size<2)return;
        if(step==0) {
            for(int i=3;i<size*4;i+=4) if(spheres[i]<max)spheres[i]=-1;
            return;
        }
        double epsilon=1e-9*(max+size*step+1);
        long kill=0;
        boolean ambiguous=false;
        double right=Double.NEGATIVE_INFINITY;
        for(int i=0;i<size;i++) {
            double end=i*step+spheres[(i<<2)+3],diff=right-end;
            if(diff>epsilon)kill|=1L<<i;
            else if(diff< -epsilon)right=end;
            else { ambiguous=true; break; }
        }
        double left=Double.POSITIVE_INFINITY;
        for(int i=size-1;i>=0&&!ambiguous;i--) {
            double end=i*step-spheres[(i<<2)+3],diff=end-left;
            if(diff>epsilon)kill|=1L<<i;
            else if(diff< -epsilon)left=end;
            else ambiguous=true;
        }
        if(!ambiguous) {
            while(kill!=0) {
                spheres[(Long.numberOfTrailingZeros(kill)<<2)+3]=-1;
                kill&=kill-1;
            }
            return;
        }
        double inv=1d/step;
        for(int i=0;i<size-1;i++) {
            int a=(i<<2)+3;
            double ra=spheres[a]; if(ra<=0)continue;
            int limit=i+(int)Math.min(size-i,Math.floor(Math.max(ra,max-ra)*inv)+2);
            double distance=step;
            for(int j=i+1;j<limit;j++,distance+=step) {
                int b=(j<<2)+3;
                double rb=spheres[b]; if(rb<=0)continue;
                double delta=ra-rb;
                if(delta*delta>distance*distance) {
                    if(delta<=0) { spheres[a]=-1; break; }
                    spheres[b]=-1;
                }
            }
        }
    }

    private boolean at(FeatureRegion w,WorldgenRandom r,Pos p,boolean direct) {
        int before=direct?w.section(p):w.state(p);
        for(var t:targets) if(t.rule.accepts(before,p.y(),r)) {
            if(discard>0f&&!(discard<1f&&r.nextFloat()>=discard))
                for(var offset:SIDES) {
                    var at=p.move(offset[0],offset[1],offset[2]);
                    if(PROPERTIES.air(direct?w.section(at):w.state(at))) return false;
                }
            if(direct) w.direct(p,t.state);
            else w.set(p,t.state,2);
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
