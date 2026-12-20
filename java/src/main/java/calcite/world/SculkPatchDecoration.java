package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/** World-generation sculk cursors, veins and growth. */
final class SculkPatchDecoration {
    private static final int[][] D={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final int[][] NEIGHBORS={{0,-1,-1},{-1,0,-1},{0,0,-1},{1,0,-1},{0,1,-1},
            {-1,-1,0},{0,-1,0},{1,-1,0},{-1,0,0},{1,0,0},{-1,1,0},{0,1,0},{1,1,0},
            {0,-1,1},{-1,0,1},{0,0,1},{1,0,1},{0,1,1}};
    private final int charges,amount,attempts,growth,spread,sculk,vein;
    private final Set<String> replaceable,worldgen,inhibitors,fire;
    private static final class Cursor {
        Pos p;int charge,delay,decay=1,faces=-1;
        Cursor(Pos p,int charge) { this.p=p;this.charge=charge; }
    }
    SculkPatchDecoration(Map<?,?> m,FeatureFacts facts) {
        charges=field(m,"charge_count");amount=field(m,"amount_per_charge");attempts=field(m,"spread_attempts");
        growth=field(m,"growth_rounds");spread=field(m,"spread_rounds");
        sculk=SurfaceAssets.state("minecraft:sculk");vein=SurfaceAssets.state("minecraft:sculk_vein");
        replaceable=tag(facts,"sculk_replaceable");worldgen=tag(facts,"sculk_replaceable_world_gen");
        inhibitors=tag(facts,"sculk_growth_inhibitors");fire=tag(facts,"fire");
    }
    private static Set<String> tag(FeatureFacts f,String name) {
        String id="minecraft:"+name;
        return f.hasTag("block",id)?Set.copyOf(f.resolve("block","#"+id)):Set.of();
    }
    private static int field(Map<?,?> m,String key) { return SurfaceAssets.i(m.get(key)); }
    private static Pos step(Pos p,int d) { var v=D[d];return p.move(v[0],v[1],v[2]); }
    private static boolean air(int s) { return ChunkProperties.vanilla26_4_1().air(s); }
    private static boolean named(int s,String id) { return FeatureFacts.block(s).equals("minecraft:"+id); }
    private static boolean face(int s,int d) { return FeatureFacts.property(s,FeaturePredicates.direction(d),"true")==s; }
    private int kind(int s) { return named(s,"sculk")?1:named(s,"sculk_vein")?2:0; }
    private static int[] order(int size,WorldgenRandom r) {
        int[] out=new int[size];for(int i=0;i<size;i++)out[i]=i;
        for(int i=size;i>1;i--) { int j=r.nextInt(i),t=out[i-1];out[i-1]=out[j];out[j]=t; }
        return out;
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos origin) {
        int s=w.state(origin);
        if(kind(s)==0) {
            if(!air(s)&&!(named(s,"water")&&w.facts().fluidSource(s)))return false;
            boolean support=false;for(int d=0;d<6;d++)if(w.facts().collisionFull(w.state(step(origin,d)))) { support=true;break; }
            if(!support)return false;
        }
        for(int round=0;round<spread+growth;round++) {
            var cursors=new ArrayList<Cursor>();
            for(int i=0;i<charges&&cursors.size()<32;i++)cursors.add(new Cursor(origin,amount));
            for(int a=0;a<attempts&&!cursors.isEmpty();a++) {
                var next=new ArrayList<Cursor>();
                for(var c:cursors) {
                    w.placementStep();
                    if(Math.max(Math.max(Math.abs(c.p.x()-origin.x()),Math.abs(c.p.y()-origin.y())),Math.abs(c.p.z()-origin.z()))>1024)continue;
                    update(w,r,c,origin,round<spread);
                    if(c.charge>0)next.add(c);
                }
                cursors=next;
            }
        }
        return true;
    }
    private void update(FeatureRegion w,WorldgenRandom r,Cursor c,Pos origin,boolean spreadVeins) {
        if(c.delay>0) { c.delay--;return; }
        int state=w.state(c.p),k=kind(state);
        if(spreadVeins) {
            if(k==0&&c.faces<0)spreadAll(w,c.p,state,true);
            else if(k==0&&c.faces!=0)regrow(w,c.p,state,c.faces);
            else spreadAll(w,c.p,state,false);
            state=w.state(c.p);k=kind(state);
        }
        c.charge=use(w,r,c,origin,k,spreadVeins);
        if(c.charge<=0) { discharge(w,c.p,state);return; }
        Pos dest=move(w,r,c.p,origin);
        discharge(w,c.p,state);
        if(dest==null) { c.charge=0;return; }
        c.p=dest;int after=w.state(dest);
        if(kind(after)!=0) {
            c.faces=0;
            if(kind(after)==2)for(int d=0;d<6;d++)if(face(after,d))c.faces|=1<<d;
        }
        c.decay=k==0?Math.max(0,c.decay-1):1;c.delay=1;
    }
    private int use(FeatureRegion w,WorldgenRandom r,Cursor c,Pos origin,int kind,boolean spreading) {
        int charge=c.charge;
        if(kind==0)return c.decay>0?charge:0;
        if(kind==2) {
            if(spreading&&convert(w,r,c.p))return charge-1;
            return r.nextInt(5)==0?charge/2:charge;
        }
        if(r.nextInt(5)!=0)return charge;
        int dx=c.p.x()-origin.x(),dy=c.p.y()-origin.y(),dz=c.p.z()-origin.z();
        boolean close=dx==0&&dy==0&&dz==0;
        if(!close&&canGrow(w,c.p)) {
            if(r.nextInt(50)<charge) {
                boolean shriek=r.nextInt(11)==0;Pos p=c.p.move(0,1,0);
                int block=SurfaceAssets.state(shriek?"minecraft:sculk_shrieker":"minecraft:sculk_sensor");
                if(shriek) { int summon=FeatureFacts.property(block,"can_summon","true");if(summon>=0)block=summon; }
                if(w.facts().fluid(w.state(p))==1) { int wet=FeatureFacts.property(block,"waterlogged","true");if(wet>=0)block=wet; }
                w.set(p,block,3);
            }
            return Math.max(0,charge-50);
        }
        if(r.nextInt(10)!=0)return charge;
        if(close)return charge-1;
        float outer=(float)Math.sqrt(dx*dx+dy*dy+dz*dz)-1f;
        return charge-Math.max(1,(int)(charge*Math.min(1f,outer*outer/529f)*.5f));
    }
    private boolean canGrow(FeatureRegion w,Pos p) {
        int above=w.state(step(p,1));
        if(!air(above)&&!(named(above,"water")&&w.facts().fluidSource(above)))return false;
        int count=0;
        for(int z=-4;z<=4;z++)for(int y=0;y<3;y++)for(int x=-4;x<=4;x++)
            if(inhibitors.contains(FeatureFacts.block(w.state(p.move(x,y,z))))&&++count>2)return false;
        return true;
    }
    private boolean attach(FeatureRegion w,Pos p,int d) {
        int s=w.state(step(p,d));return w.facts().sturdy(s,d^1)||w.facts().collisionFace(s,d^1);
    }
    private boolean regrow(FeatureRegion w,Pos p,int old,int mask) {
        if(!air(old)&&!(w.facts().fluid(old)==1&&w.facts().fluidSource(old)))return false;
        int s=vein;boolean any=false;
        for(int d=0;d<6;d++)if((mask&(1<<d))!=0&&attach(w,p,d)) { s=FeatureFacts.property(s,FeaturePredicates.direction(d),"true");any=true; }
        if(!any)return false;
        if(w.facts().fluid(old)!=0) { int wet=FeatureFacts.property(s,"waterlogged","true");if(wet>=0)s=wet; }
        w.set(p,s,3);return true;
    }
    private void spreadAll(FeatureRegion w,Pos p,int state,boolean same) {
        for(int from=0;from<6;from++)if(!named(state,"sculk_vein")||face(state,from))
            for(int d=0;d<6;d++)spreadToward(w,p,state,from,d,same);
    }
    private boolean spreadToward(FeatureRegion w,Pos p,int state,int from,int d,boolean same) {
        if((d>>1)==(from>>1)||named(state,"sculk_vein")&&(!face(state,from)||face(state,d)))return false;
        if(put(w,p,p,d))return true;
        if(same)return false;
        Pos side=step(p,d);
        return put(w,p,side,from)||put(w,p,step(side,from),d^1);
    }
    private boolean put(FeatureRegion w,Pos source,Pos target,int d) {
        int old=w.state(target);
        if(!air(old)&&!named(old,"sculk_vein")&&!(named(old,"water")&&w.facts().fluidSource(old))&&!w.facts().replaceable(old))return false;
        if(w.facts().fluid(old)!=0&&(w.facts().fluid(old)!=1||!w.facts().fluidSource(old))||fire.contains(FeatureFacts.block(old)))return false;
        int against=w.state(step(target,d));
        if(named(against,"sculk")||named(against,"sculk_catalyst")||named(against,"moving_piston"))return false;
        int distance=Math.abs(source.x()-target.x())+Math.abs(source.y()-target.y())+Math.abs(source.z()-target.z());
        if(distance==2&&w.facts().sturdy(w.state(step(source,d^1)),d))return false;
        if(named(old,"sculk_vein")&&face(old,d)||!attach(w,target,d))return false;
        int next=named(old,"sculk_vein")?old:vein;
        if(w.facts().fluid(old)==1) { int wet=FeatureFacts.property(next,"waterlogged","true");if(wet>=0)next=wet; }
        next=FeatureFacts.property(next,FeaturePredicates.direction(d),"true");
        w.mark(target);return next>=0&&w.set(target,next,2);
    }
    private boolean convert(FeatureRegion w,WorldgenRandom r,Pos p) {
        int s=w.state(p);
        for(int d:order(6,r))if(face(s,d)) {
            Pos target=step(p,d);
            if(!worldgen.contains(FeatureFacts.block(w.state(target))))continue;
            w.set(target,sculk,3);spreadAll(w,target,sculk,false);
            for(int side=0;side<6;side++)if(side!=(d^1)) {
                Pos n=step(target,side);int old=w.state(n);if(named(old,"sculk_vein"))discharge(w,n,old);
            }
            return true;
        }
        return false;
    }
    private void discharge(FeatureRegion w,Pos p,int s) {
        if(!named(s,"sculk_vein"))return;
        boolean any=false;
        for(int d=0;d<6;d++)if(face(s,d)) {
            if(named(w.state(step(p,d)),"sculk"))s=FeatureFacts.property(s,FeaturePredicates.direction(d),"false");
            else any=true;
        }
        if(!any)s=SurfaceAssets.state(w.facts().fluid(w.state(p))==0?"minecraft:air":"minecraft:water");
        w.set(p,s,3);
    }
    private Pos move(FeatureRegion w,WorldgenRandom r,Pos p,Pos origin) {
        Pos result=null;
        for(int i:order(18,r)) {
            int[] v=NEIGHBORS[i];Pos n=p.move(v[0],v[1],v[2]);
            int dx=n.x()-origin.x(),dz=n.z()-origin.z();
            if(dx*dx+dz*dz>144||kind(w.state(n))==0||!unobstructed(w,p,v))continue;
            result=n;int s=w.state(n);
            if(named(s,"sculk_vein"))for(int d=0;d<6;d++)
                if(face(s,d)&&replaceable.contains(FeatureFacts.block(w.state(step(n,d)))))return n;
        }
        return result;
    }
    private boolean unobstructed(FeatureRegion w,Pos p,int[] v) {
        if(Math.abs(v[0])+Math.abs(v[1])+Math.abs(v[2])==1)return true;
        int x=v[0]<0?4:5,y=v[1]<0?0:1,z=v[2]<0?2:3;
        if(v[0]==0)return openToward(w,p,y)||openToward(w,p,z);
        if(v[1]==0)return openToward(w,p,x)||openToward(w,p,z);
        return openToward(w,p,x)||openToward(w,p,y);
    }
    private boolean openToward(FeatureRegion w,Pos p,int d) { return !w.facts().sturdy(w.state(step(p,d)),d^1); }
}
