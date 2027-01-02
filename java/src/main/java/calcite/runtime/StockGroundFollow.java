package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.game.Vec3;
import calcite.game.WalkNodeEvaluator;
import java.util.List;
import java.util.ArrayDeque;
import java.lang.ref.WeakReference;
import calcite.world.ChunkPos;
import calcite.world.WorldChunk;
import java.util.Objects;

/** Source GroundPathNavigation lifetime for a plain ordinary walking
 * path, using only the real current body observation. */
final class StockGroundFollow {
    // No strong holder ownership. Ordinary farm paths alone can
    // retain their native lifetime across known same-shape materials;
    // an unproved edit or replacement still retires the receipt.
    record Column(ChunkPos pos,long residency,WeakReference<WorldChunk> body,long version){}
    record Fence(List<Column> columns,boolean farmNeutral){}
    private MobPathSearch.Path path;
    private BlockPos target,timeoutNode=new BlockPos(0,0,0);
    private int next,ticks,lastStuck;
    private Vec3 lastAt=new Vec3(0,0,0);
    private long made,pathId,timeoutTimer,lastTimeoutCheck,lastRecompute;
    private double timeoutLimit,modifier;
    private float waypoint=.5F,moveSpeed;
    private boolean stuck,delayed;
    private Vec3 wanted;
    // Native Navigation.put_path retains only the last four released path
    // cursors, never their entire paths or any terrain holder. Candidate
    // copies share this immutable prefix until they release a path.
    private List<Released> released=List.of();
    record PathNodes(BlockPos previous,BlockPos next){}
    private record Released(long id,PathNodes about){}
    record Lifetime(Long id,int nodes,PathNodes about,List<Released> released){
        Lifetime{released=List.copyOf(released);}
        Integer nodesOf(long requested){return id!=null&&id==requested?nodes:null;}
        PathNodes aboutPath(long requested){
            if(id!=null&&id==requested)return about;
            for(int i=released.size()-1;i>=0;i--){
                var row=released.get(i);if(row.id==requested)return row.about;
            }
            return null;
        }
    }

    static StockGroundFollow elapsedIdle(int ticks){
        var path=new StockGroundFollow();path.ticks=ticks;return path;
    }
    StockGroundFollow copy(){
        var n=new StockGroundFollow();
        n.path=path;n.target=target;n.timeoutNode=timeoutNode;n.next=next;n.ticks=ticks;n.lastStuck=lastStuck;
        n.lastAt=lastAt;n.made=made;n.pathId=pathId;n.timeoutTimer=timeoutTimer;n.lastTimeoutCheck=lastTimeoutCheck;
        n.delayed=delayed;n.lastRecompute=lastRecompute;n.timeoutLimit=timeoutLimit;n.modifier=modifier;n.waypoint=waypoint;n.moveSpeed=moveSpeed;n.stuck=stuck;n.wanted=wanted;n.released=released;
        return n;
    }
    record View(int next,int countdown,boolean stuck,boolean done,long made,Long id,BlockPos target,
                float waypoint,float speed,Vec3 wanted,List<BlockPos> remaining,Lifetime lifetime){}
    View view(){
        return new View(next,Math.max(0,100-(ticks-lastStuck)),stuck,done(),made,path==null?null:pathId,target,
                waypoint,moveSpeed,wanted,remaining(),lifetime());
    }
    Lifetime lifetime(){
        return new Lifetime(path==null?null:pathId,path==null?0:path.nodes().size(),nodesAbout(),released);
    }
    /** Native nodes_at: neither before the first advance nor after the
     * last node has a previous/next pair. */
    private PathNodes nodesAbout(){
        if(path==null||next==0||next>=path.nodes().size())return null;
        return new PathNodes(path.nodes().get(next-1).pos(),path.nodes().get(next).pos());
    }
    /** Exactly the source's put_path, including a released unstarted or
     * completed path whose cursor pair is absent. Numbering and the
     * watchdog are independent of this operation. */
    private void putPath(MobPathSearch.Path replacement,long replacementId){
        if(path!=null){
            var rows=new java.util.ArrayList<Released>(4);
            rows.addAll(released.subList(Math.max(0,released.size()-3),released.size()));
            rows.add(new Released(pathId,nodesAbout()));
            released=List.copyOf(rows);
        }
        path=replacement;pathId=replacementId;next=0;
    }
    List<BlockPos> remaining(){return path==null?List.of():path.nodes().subList(next,path.nodes().size()).stream()
            .map(MobPathSearch.Node::pos).toList();}
    BlockPos target(){return target;}
    Vec3 wanted(){return wanted;}
    float moveSpeed(){return moveSpeed;}
    void publishRemaining(ArrayDeque<BlockPos> out){
        int size=path==null?0:path.nodes().size()-next;
        if(out.size()==size){
            var it=out.iterator();boolean same=true;
            for(int i=0;i<size;i++)if(!it.next().equals(path.nodes().get(next+i).pos())){same=false;break;}
            if(same)return;
        }
        out.clear();for(int i=0;i<size;i++)out.addLast(path.nodes().get(next+i).pos());
    }
    String snapshotForTest(){
        var out=new StringBuilder("last=").append(lastRecompute).append(",delayed=").append(delayed)
                .append(",next=").append(next).append(",nodes=");
        if(path==null)out.append("none");
        else for(var n:path.nodes())out.append('(').append(n.pos().x()).append(',').append(n.pos().y()).append(',').append(n.pos().z()).append(')');
        return out.toString();
    }
    boolean waiting(){return delayed;}
    long lastRecompute(){return lastRecompute;}
    boolean recomputeDue(long time,boolean canUpdate){return time-lastRecompute>20&&canUpdate;}
    void delayRecompute(){delayed=true;}
    boolean nearChangedBlock(Vec3 feet,BlockPos cell){
        if(delayed||done())return false;
        var end=path.nodes().getLast().pos();
        double dx=cell.x()+.5-(end.x()+feet.x())/2.0;
        double dy=cell.y()+.5-(end.y()+feet.y())/2.0;
        double dz=cell.z()+.5-(end.z()+feet.z())/2.0;
        double left=path.nodes().size()-next;
        return dx*dx+dy*dy+dz*dz<left*left;
    }
    /** Native recompute takes the prior path away BEFORE create_path,
     * then put_path resets next even for identical nodes. Unlike
     * move_along this does not change the speed or stuck-check anchor. */
    void recomputed(MobPathSearch.Path found,long time){
        if(found==null)putPath(null,0);
        else{target=found.target();putPath(found,++made);resetTimeout();}
        lastRecompute=time;delayed=false;
    }
    boolean done(){return path==null||next>=path.nodes().size();}
    boolean needsSearch(BlockPos goal){return done()||!Objects.equals(target,goal);}
    void stop(){putPath(null,0);wanted=null;}
    /** Called only on a valid actual grounded native createPath request.
     * Matching unfinished target reuses the path without resetting clocks. */
    void request(MobPathSearch.Path found,Vec3 feet,double speed){requestAt(found,temp(feet),speed);}
    void requestAt(MobPathSearch.Path found,Vec3 at,double speed){
        if(found!=null){
            target=found.target();long id=++made;resetTimeout();
            if(!sameNodes(path,found)){
                putPath(found,id);lastStuck=ticks;lastAt=at;
            }
        }
        if(!done())modifier=speed;
    }
    /** Nav.tick's plain ground and temporary unsupported-in-air cut.
     * A caller must prove the returned next node's actual held groundY;
     * it discards this candidate if any geometry has become unproved. */
    Vec3 tick(Vec3 feet,float width,boolean grounded,long time){
        return tickAt(feet,width,grounded,time,temp(feet));
    }
    Vec3 tickAt(Vec3 feet,float width,boolean canUpdate,long time,Vec3 at){
        ticks++;wanted=null;if(done())return null;
        if(canUpdate){
            waypoint=width>.75F?width/2F:.75F-width/2F;
            var n=path.nodes().get(next);
            var center=bottom(n.pos());
            boolean close=Math.abs(feet.x()-center.x())<(double)waypoint
                    &&Math.abs(feet.z()-center.z())<(double)waypoint&&Math.abs(feet.y()-center.y())<1;
            if(close||cuts(n.kind())&&towardNext(at))advance(at);
            stuckCheck(at,time);
        }else{
            var n=path.nodes().get(next).pos();
            if(at.y()>n.y()&&floor(at.x())==n.x()&&floor(at.z())==n.z())advance(at);
        }
        if(done())return null;
        var n=path.nodes().get(next).pos();
        double half=(int)(width+1F)*.5;
        return wanted=new Vec3(n.x()+half,n.y(),n.z()+half);
    }
    void groundedWanted(double groundY){if(wanted!=null)wanted=new Vec3(wanted.x(),groundY,wanted.z());}
    void controls(Vec3 feet,double movementSpeed){
        // MoveControl.MOVE_TO updates Living.speed before the next
        // Navigation.tick. A tiny/absent command retains the previous value.
        if(wanted!=null&&distSq(wanted,feet)>=(double)2.5000003e-7F)moveSpeed=(float)(modifier*movementSpeed);
    }
    private void advance(Vec3 at){next++;lastStuck=ticks;lastAt=at;}
    private void stuckCheck(Vec3 at,long time){
        if(ticks-lastStuck>100){
            float e=moveSpeed>=1F?moveSpeed:moveSpeed*moveSpeed;
            float threshold=e*100F*.25F;
            if(distSq(lastAt,at)<(double)(threshold*threshold)){stuck=true;stop();}
            else stuck=false;
            lastStuck=ticks;lastAt=at;
        }
        if(done())return;
        var n=path.nodes().get(next).pos();
        if(n.equals(timeoutNode))timeoutTimer+=time-lastTimeoutCheck;
        else{
            timeoutNode=n;
            double d=Math.sqrt(distSq(at,bottom(n)));
            timeoutLimit=moveSpeed>0?d/(double)moveSpeed*20:0;
        }
        if(timeoutLimit>0&&(double)timeoutTimer>timeoutLimit*3){resetTimeout();stop();}
        lastTimeoutCheck=time;
    }
    private void resetTimeout(){timeoutNode=new BlockPos(0,0,0);timeoutTimer=0;timeoutLimit=0;stuck=false;}
    private boolean towardNext(Vec3 at){
        if(next+1>=path.nodes().size())return false;
        var current=bottom(path.nodes().get(next).pos());
        if(!(distSq(at,current)<4))return false;
        var ahead=bottom(path.nodes().get(next+1).pos());
        var c=sub(current,at);var n=sub(ahead,at);
        double c2=lenSq(c),n2=lenSq(n);
        if(!(n2<c2)&&!(c2<.5))return false;
        var md=normal(c);var pd=normal(n);
        return pd.x()*md.x()+pd.y()*md.y()+pd.z()*md.z()<0;
    }
    private static boolean cuts(int kind){
        return kind!=WalkNodeEvaluator.Type.FIRE_IN_NEIGHBOR.ordinal()
                &&kind!=WalkNodeEvaluator.Type.DAMAGING_IN_NEIGHBOR.ordinal()
                &&kind!=WalkNodeEvaluator.Type.WALKABLE_DOOR.ordinal();
    }
    private static boolean sameNodes(MobPathSearch.Path a,MobPathSearch.Path b){
        if(a==null||a.nodes().size()!=b.nodes().size())return false;
        for(int i=0;i<a.nodes().size();i++)if(!a.nodes().get(i).pos().equals(b.nodes().get(i).pos()))return false;
        return true;
    }
    private static Vec3 temp(Vec3 p){return new Vec3(p.x(),floor(p.y()+.5),p.z());}
    private static Vec3 bottom(BlockPos p){return new Vec3(p.x()+.5,p.y(),p.z()+.5);}
    private static int floor(double n){return (int)Math.floor(n);}
    private static Vec3 sub(Vec3 a,Vec3 b){return new Vec3(a.x()-b.x(),a.y()-b.y(),a.z()-b.z());}
    private static double lenSq(Vec3 v){return v.x()*v.x()+v.y()*v.y()+v.z()*v.z();}
    private static double distSq(Vec3 a,Vec3 b){return lenSq(sub(a,b));}
    private static Vec3 normal(Vec3 v){double d=Math.sqrt(lenSq(v));return d<(double)1e-5F
            ?new Vec3(0,0,0):new Vec3(v.x()/d,v.y()/d,v.z()/d);}
}
