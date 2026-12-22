package calcite.runtime;

import calcite.game.Vec3;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.IntSupplier;

/** Distance rules used by natural spawning and Mob.checkDespawn. Distances are squared. */
final class NaturalMobDistance {
    private NaturalMobDistance() {}

    private static final double NEAR_SQUARED = 32 * 32;
    private static final double FAR_SQUARED = 128 * 128;

    enum Result { KEEP, RESET_IDLE, DISCARD }

    static boolean canSpawn(double distanceSquared) {
        return distanceSquared > 24 * 24 && distanceSquared <= FAR_SQUARED;
    }

    static double squared(calcite.game.Vec3 a, double x, double y, double z) {
        double dx=a.x()-x,dy=a.y()-y,dz=a.z()-z;
        return dx*dx+dy*dy+dz*dz;
    }

    /** Tick-local player bounds; a representative squared distance is sufficient within one despawn band. */
    static final class PlayerIndex {
        private static final Comparator<Vec3> BY_X=Comparator.comparingDouble(Vec3::x);
        private final ArrayList<Vec3> rows=new ArrayList<>();
        private double minX,minY,minZ,maxX,maxY,maxZ;
        void clear(){rows.clear();}
        boolean empty(){return rows.isEmpty();}
        void add(Vec3 p){
            if(rows.isEmpty()){
                minX=maxX=p.x();minY=maxY=p.y();minZ=maxZ=p.z();
            }else{
                minX=Math.min(minX,p.x());minY=Math.min(minY,p.y());minZ=Math.min(minZ,p.z());
                maxX=Math.max(maxX,p.x());maxY=Math.max(maxY,p.y());maxZ=Math.max(maxZ,p.z());
            }
            rows.add(p);
        }
        void sort(){rows.sort(BY_X);}
        double bandDistance(Vec3 p){
            if(rows.isEmpty())return Double.POSITIVE_INFINITY;
            double x=p.x(),y=p.y(),z=p.z();
            double dx=Math.max(0,Math.max(minX-x,x-maxX)),dy=Math.max(0,Math.max(minY-y,y-maxY)),
                    dz=Math.max(0,Math.max(minZ-z,z-maxZ));
            double low=dx*dx+dy*dy+dz*dz;
            if(low>FAR_SQUARED)return low;
            dx=Math.max(Math.abs(x-minX),Math.abs(x-maxX));dy=Math.max(Math.abs(y-minY),Math.abs(y-maxY));
            dz=Math.max(Math.abs(z-minZ),Math.abs(z-maxZ));
            double high=dx*dx+dy*dy+dz*dz;
            if(high<NEAR_SQUARED)return high;
            if(low>NEAR_SQUARED&&high<=FAR_SQUARED)return low;

            int lo=0,hi=rows.size();
            while(lo<hi){
                int mid=(lo+hi)>>>1;
                if(rows.get(mid).x()<x)lo=mid+1;else hi=mid;
            }
            double best=Double.POSITIVE_INFINITY;
            for(int i=lo;i<rows.size();i++){
                Vec3 r=rows.get(i);dx=r.x()-x;
                if(dx*dx>=best)break;
                best=Math.min(best,squared(r,x,y,z));
            }
            for(int i=lo-1;i>=0;i--){
                Vec3 r=rows.get(i);dx=x-r.x();
                if(dx*dx>=best)break;
                best=Math.min(best,squared(r,x,y,z));
            }
            return best;
        }
    }

    /** The random draw is made only when the idle timeout has elapsed. */
    static Result check(boolean peaceful, boolean peacefulAllowed, boolean persistent,
                        boolean removableFarAway, int idleTicks, double distanceSquared,
                        IntSupplier idleRoll) {
        if (peaceful && !peacefulAllowed) return Result.DISCARD;
        if (!Double.isFinite(distanceSquared)) return Result.KEEP;
        if (!persistent && distanceSquared > FAR_SQUARED && removableFarAway) return Result.DISCARD;
        if (!persistent && idleTicks > 600 && idleRoll.getAsInt() == 0
                && distanceSquared > NEAR_SQUARED && removableFarAway) return Result.DISCARD;
        return distanceSquared < NEAR_SQUARED ? Result.RESET_IDLE : Result.KEEP;
    }
}
