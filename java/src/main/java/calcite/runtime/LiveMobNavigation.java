package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.game.Vec3;
import java.util.*;

/** Ground navigation over held columns, using the shared weighted path search. */
final class LiveMobNavigation {
    private final LiveItemEntities.World world;
    private static final int[][] DIRECTIONS={{0,1},{-1,0},{1,0},{0,-1},{-1,-1},{1,-1},{-1,1},{1,1}};
    LiveMobNavigation(LiveItemEntities.World world){this.world=world;}
    ArrayDeque<BlockPos> path(Vec3 from,Vec3 target,double width,double height){
        var start=cell(from);var goal=cell(target);
        var limits=new MobPathSearch.Limits(32,1,512,1,false,false);
        var result=MobPathSearch.find(new MobPathSearch.Candidate(start,0,0),List.of(goal),
                at->neighbors(at,width,height),limits);
        var path=new ArrayDeque<BlockPos>();
        if(result.isPresent()){
            var nodes=result.get().nodes();
            for(int i=1;i<nodes.size();i++)path.addLast(nodes.get(i).pos());
        }
        return path;
    }
    private List<MobPathSearch.Candidate> neighbors(BlockPos at,double width,double height){
        var out=new ArrayList<MobPathSearch.Candidate>(8);
        var cardinal=new BlockPos[4];
        for(int i=0;i<DIRECTIONS.length;i++){
            int dx=DIRECTIONS[i][0],dz=DIRECTIONS[i][1];
            var next=step(at,dx,dz,width,height);
            if(i<4)cardinal[i]=next;
            else{
                int x=dx<0?1:2,z=dz<0?3:0;
                // Diagonals cannot cut through a blocked corner.
                if(cardinal[x]==null||cardinal[z]==null||next==null
                        ||cardinal[x].y()>at.y()||cardinal[z].y()>at.y())continue;
            }
            if(next!=null)out.add(new MobPathSearch.Candidate(next,0,0));
        }
        return out;
    }
    private BlockPos step(BlockPos at,int dx,int dz,double width,double height){
        for(int dy:new int[]{0,1,-1,-2,-3}){
            var p=at.offset(dx,dy,dz);
            if(world.canStand(p,width,height))return p;
        }
        return null;
    }
    private static BlockPos cell(Vec3 p){
        return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()+.01),(int)Math.floor(p.z()));
    }
}
