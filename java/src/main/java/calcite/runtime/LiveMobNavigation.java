package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import java.util.*;

/** Bounded ground navigation over the currently held columns. */
final class LiveMobNavigation {
    private record Node(BlockPos pos,Node parent,int cost,int estimate) {}
    private final LiveItemEntities.World world;
    LiveMobNavigation(LiveItemEntities.World world){this.world=world;}
    ArrayDeque<BlockPos> path(Vec3 from,Vec3 target,double width,double height){
        var start=cell(from);var goal=cell(target);
        var open=new PriorityQueue<Node>(Comparator.comparingInt(n->n.cost()+n.estimate()));
        var cost=new HashMap<BlockPos,Integer>();
        var first=new Node(start,null,0,distance(start,goal));open.add(first);cost.put(start,0);
        Node best=first;
        for(int expanded=0;!open.isEmpty()&&expanded<256;expanded++){
            var node=open.remove();
            if(node.cost()!=cost.getOrDefault(node.pos(),Integer.MAX_VALUE))continue;
            if(node.estimate()<best.estimate())best=node;
            if(horizontal(node.pos(),goal)<=1&&Math.abs(node.pos().y()-goal.y())<=1){best=node;break;}
            for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                BlockPos next=null;
                for(int dy:new int[]{0,1,-1,-2,-3}){
                    var p=node.pos().offset(dir[0],dy,dir[1]);
                    if(horizontal(start,p)>20)continue;
                    if(world.canStand(p,width,height)){next=p;break;}
                }
                if(next==null)continue;
                int nextCost=node.cost()+10+Math.abs(next.y()-node.pos().y())*3;
                if(nextCost>=cost.getOrDefault(next,Integer.MAX_VALUE))continue;
                cost.put(next,nextCost);
                open.add(new Node(next,node,nextCost,distance(next,goal)*10));
            }
        }
        var out=new ArrayDeque<BlockPos>();
        for(var n=best;n.parent()!=null;n=n.parent())out.addFirst(n.pos());
        return out;
    }
    private static BlockPos cell(Vec3 p){return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()+.01),(int)Math.floor(p.z()));}
    private static int horizontal(BlockPos a,BlockPos b){return Math.abs(a.x()-b.x())+Math.abs(a.z()-b.z());}
    private static int distance(BlockPos a,BlockPos b){return horizontal(a,b)+Math.abs(a.y()-b.y());}
}
