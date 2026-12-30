package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.game.Vec3;
import java.util.*;

/** Ground navigation over held columns, using the shared weighted path search. */
final class LiveMobNavigation {
    private final LiveItemEntities.World world;
    private static final int[][] DIRECTIONS={{0,1},{-1,0},{1,0},{0,-1},{-1,-1},{1,-1},{-1,1},{1,1}};
    private static final int[] HEIGHT_ORDER={0,1,-1,-2,-3};
    LiveMobNavigation(LiveItemEntities.World world){this.world=world;}
    // Preserve the native ordered path and its first (start) node boundary;
    // the existing goal/steering owner consumes the remaining nodes.
    ArrayDeque<BlockPos> nativeGroundAnimal(Vec3 from,BlockPos goal,float width,float height){
        var found=world.nativeGroundAnimalPath(from,goal,width,height);
        if(found==null)return null;
        var out=new ArrayDeque<BlockPos>();
        for(int i=1;i<found.nodes().size();i++)out.addLast(found.nodes().get(i).pos());
        return out;
    }
    ArrayDeque<BlockPos> path(Vec3 from,Vec3 target,double width,double height){
        var start=cell(from);var goal=cell(target);
        var limits=new MobPathSearch.Limits(32,1,512,1,false,false);
        var stand=new StandCache(width,height);
        var result=MobPathSearch.find(new MobPathSearch.Candidate(start,0,0),List.of(goal),
                at->neighbors(at,stand),limits);
        var path=new ArrayDeque<BlockPos>();
        if(result.isPresent()){
            var nodes=result.get().nodes();
            for(int i=1;i<nodes.size();i++)path.addLast(nodes.get(i).pos());
        }
        return path;
    }
    private static List<MobPathSearch.Candidate> neighbors(BlockPos at,StandCache stand){
        var out=new ArrayList<MobPathSearch.Candidate>(8);
        var cardinal=stand.cardinal;
        for(int i=0;i<DIRECTIONS.length;i++){
            int dx=DIRECTIONS[i][0],dz=DIRECTIONS[i][1];
            if(i>=4){
                int x=dx<0?1:2,z=dz<0?3:0;
                // A blocked cardinal rejects the diagonal before any terrain read.
                if(cardinal[x]==null||cardinal[z]==null||cardinal[x].y()>at.y()||cardinal[z].y()>at.y())continue;
            }
            var next=step(at,dx,dz,stand);
            if(i<4)cardinal[i]=next;
            if(next!=null)out.add(new MobPathSearch.Candidate(next,0,0));
        }
        return out;
    }
    private static BlockPos step(BlockPos at,int dx,int dz,StandCache stand){
        for(int dy:HEIGHT_ORDER){
            var p=at.offset(dx,dy,dz);
            if(stand.at(p))return p;
        }
        return null;
    }

    // The world owner cannot alter terrain during a synchronous search. A new search
    // gets a fresh cache, so changed blocks or newly held columns are observed.
    private final class StandCache {
        private final double width,height;
        final BlockPos[] cardinal=new BlockPos[4];
        private long[] keys;
        private byte[] values;
        private int size;
        StandCache(double width,double height){this.width=width;this.height=height;}
        boolean at(BlockPos p){
            if(p.x()<-(1<<25)||p.x()>=(1<<25)||p.z()<-(1<<25)||p.z()>=(1<<25)||p.y()<-2048||p.y()>2047)
                return world.canStand(p,width,height);
            if(values==null){keys=new long[32];values=new byte[32];}
            long key=p.pack();
            int slot=find(key);
            if(values[slot]!=0)return values[slot]==2;
            boolean result=world.canStand(p,width,height);
            if(size*3>=values.length*2){grow();slot=find(key);}
            keys[slot]=key;values[slot]=(byte)(result?2:1);size++;
            return result;
        }
        private int find(long key){
            long hash=key;
            hash=(hash^(hash>>>30))*0xbf58476d1ce4e5b9L;
            hash=(hash^(hash>>>27))*0x94d049bb133111ebL;
            int mask=values.length-1,slot=(int)(hash^(hash>>>31))&mask;
            while(values[slot]!=0&&keys[slot]!=key)slot=(slot+1)&mask;
            return slot;
        }
        private void grow(){
            var before=keys;var marked=values;
            keys=new long[before.length*2];values=new byte[keys.length];
            for(int i=0;i<before.length;i++)if(marked[i]!=0){
                int slot=find(before[i]);keys[slot]=before[i];values[slot]=marked[i];
            }
        }
    }
    private static BlockPos cell(Vec3 p){
        return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()+.01),(int)Math.floor(p.z()));
    }
}
