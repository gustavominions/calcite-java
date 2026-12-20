package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Two tapered surface branches, with liquid checks and sealed sides. */
final class CrevasseDecoration {
    private static final int[][] H={{0,-1},{1,0},{0,1},{-1,0}};
    private record XZ(int x,int z) {}
    private record Column(int x,int y,int z,int original,int depth) {
        boolean contains(int at) { return at>=y-depth&&at<=y; }
        XZ key() { return new XZ(x,z); }
    }
    private record Surface(int y,int state) {}
    private final int width,length,minimum,cursorSearch,columnSearch;
    private final float twist,taper,turn;
    private final CarverProviders.IntDraw carveDepth,fillDepth;
    private final FeatureProviders.Provider surface,fill;
    private final FeaturePredicates.Test carvable,barrier;

    CrevasseDecoration(Map<?,?> m,FeatureProviders providers,FeaturePredicates predicates) {
        width=CarverProviders.intField(m,"max_width",2,8);
        length=CarverProviders.intField(m,"max_length",4,16);
        minimum=CarverProviders.intField(m,"min_footprint",1,32);
        cursorSearch=CarverProviders.intField(m,"cursor_surface_search_range",1,Integer.MAX_VALUE);
        columnSearch=CarverProviders.intField(m,"column_surface_search_range",1,Integer.MAX_VALUE);
        twist=CarverProviders.floatField(m,"twistiness",0,16);
        taper=CarverProviders.floatField(m,"tapering",0,1);
        turn=CarverProviders.floatField(m,"turn_factor",0,1);
        carveDepth=CarverProviders.integer(m.get("carve_depth"),1,Integer.MAX_VALUE).sample();
        fillDepth=CarverProviders.integer(m.get("fill_depth"),1,Integer.MAX_VALUE).sample();
        surface=providers.read(m.get("surface_block"));fill=providers.read(m.get("fill_block"));
        carvable=predicates.read(m.get("carvable_blocks"));barrier=predicates.read(m.get("acceptable_barrier"));
    }
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private Surface find(FeatureRegion w,int x,int y,int z,int range) {
        long start=(long)y+range/2,min=Math.max(w.level().minY(),start-range);
        if(start>=Integer.MAX_VALUE)throw new IllegalArgumentException("crevasse surface search overflows");
        boolean above=PROPERTIES.air(w.state(new Pos(x,(int)start+1,z)));
        for(long py=start;py>=min;py--) {
            w.placementStep();
            Pos p=new Pos(x,(int)py,z);
            int state=w.state(p);
            if(carvable.at(w,p)&&above)return new Surface((int)py,state);
            above=PROPERTIES.air(state);
        }
        return null;
    }
    private void branch(FeatureRegion w,WorldgenRandom r,Map<XZ,Column> cols,Pos origin,int steps,int depth,float yaw) {
        double x=origin.x(),z=origin.z();int y=origin.y();float acc=0;
        for(int step=0;step<steps;step++) {
            x+=Math.cos(yaw);z+=Math.sin(yaw);
            float direction=(float)r.nextGaussian(),magnitude=r.nextFloat();
            acc=acc*.5f+direction*magnitude*twist;
            yaw+=acc*turn;
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            var s=find(w,bx,y,bz,cursorSearch);
            if(s==null)continue;
            float progress=(float)step/steps,shrink=1-progress*taper;
            float radius=Math.max(.5f,width*.5f*shrink);
            int maxDepth=Math.max(1,(int)(depth*shrink)),span=(int)Math.ceil(radius);
            for(int px=bx-span;px<=bx+span;px++)for(int pz=bz-span;pz<=bz+span;pz++) {
                w.placementStep();
                int dx=px-bx,dz=pz-bz;var key=new XZ(px,pz);
                if(dx*dx+dz*dz>radius*radius||cols.containsKey(key))continue;
                var at=find(w,px,s.y,pz,columnSearch);
                if(at==null)continue;
                int d=1;
                while(d<maxDepth&&carvable.at(w,new Pos(px,at.y-d,pz))) {
                    w.placementStep();
                    d++;
                }
                cols.put(key,new Column(px,at.y,pz,at.state,d-1));
            }
            y=s.y;
        }
    }
    private static boolean steep(Map<XZ,Column> cols,Column c) {
        for(var d:H) {
            var n=cols.get(new XZ(c.x+d[0],c.z+d[1]));
            if(n!=null&&Math.abs(c.y-n.y)>1)return true;
        }
        return false;
    }
    private static void connected(Map<XZ,Column> cols,Pos origin) {
        var key=new XZ(origin.x(),origin.z());var start=cols.get(key);
        if(start==null||steep(cols,start)) { cols.clear();return; }
        var queue=new ArrayDeque<Column>();var seen=new HashSet<XZ>();
        queue.add(start);seen.add(key);
        while(!queue.isEmpty()) {
            var c=queue.remove();
            for(var d:H) {
                var k=new XZ(c.x+d[0],c.z+d[1]);var n=cols.get(k);
                if(n!=null&&!seen.contains(k)&&!steep(cols,n)) { seen.add(k);queue.add(n); }
            }
        }
        cols.keySet().retainAll(seen);
    }
    private static boolean liquidBeside(FeatureRegion w,Pos p) {
        for(var d:H)if(w.facts().fluid(w.state(p.move(d[0],0,d[1])))!=0)return true;
        return false;
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos origin) {
        int depth=carveDepth.draw(r);
        if(origin.y()<=(long)w.level().minY()+depth)return false;
        float yaw=r.nextFloat()*6.2831855f;int fillDepthValue=fillDepth.draw(r);
        var cols=new HashMap<XZ,Column>();
        branch(w,r,cols,origin,length/2,depth,yaw);
        branch(w,r,cols,origin,length/2,depth,yaw+3.1415927f);
        connected(cols,origin);
        if(cols.size()<minimum)return false;
        var sorted=new ArrayList<>(cols.values());
        sorted.sort(Comparator.comparingInt(Column::x).thenComparingInt(Column::z));
        int lowest=sorted.stream().mapToInt(Column::y).min().orElseThrow();
        int fillLevel=Math.min(origin.y()-fillDepthValue,lowest-1),air=SurfaceAssets.state("minecraft:air");
        for(var col:sorted) {
            boolean carved=false;
            for(int y=col.y;y>=col.y-col.depth;y--) {
                w.placementStep();
                Pos p=new Pos(col.x,y,col.z);
                int fs=fill.get(w,r,p);
                boolean filling=fs>=0&&y<=fillLevel;
                if(!filling&&liquidBeside(w,p))break;
                int target=filling?fs:air;
                for(var d:H) {
                    Pos n=p.move(d[0],0,d[1]);
                    if(barrier.at(w,n))continue;
                    var neighbor=cols.get(new XZ(n.x(),n.z()));
                    if(neighbor!=null&&neighbor.contains(y))continue;
                    if(FeatureFacts.blockId(w.state(n))!=FeatureFacts.blockId(target))w.set(n,col.original,2);
                }
                w.set(p,target,2);
                if(filling&&y==col.y-col.depth) {
                    Pos bottom=p.move(0,-1,0);
                    if(!barrier.at(w,bottom)&&FeatureFacts.blockId(w.state(bottom))!=FeatureFacts.blockId(target))
                        w.set(bottom,col.original,2);
                }
                carved=true;
            }
            if(carved) {
                Pos p=new Pos(col.x,col.y,col.z);int state=surface.get(w,r,p);
                if(state>=0)w.set(p,state,2);
            }
        }
        return true;
    }
}
