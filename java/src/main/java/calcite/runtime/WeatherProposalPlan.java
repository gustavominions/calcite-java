package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import java.util.*;

/** One owner cut of the ordinary position-proposal wave, never a writable terrain loan. */
final class WeatherProposalPlan {
    enum Route { NO_OWNER, BORDER, SLOT }
    record Stamp(calcite.world.ChunkPos pos,long order) {}
    record Admission(ChunkPos center,Route route,int slot,List<Stamp> halo) {
        Admission { halo=List.copyOf(halo); }
        boolean ready(){return halo.size()==9;}
        boolean current(TicketedStockLevel level){
            if(!ready())return false;
            for(var stamp:halo)if(level.fullResidencyOrder(stamp.pos)!=stamp.order)return false;
            return true;
        }
    }
    private final List<Admission> ordered;
    private final int admitted,checked;
    private WeatherProposalPlan(List<Admission> ordered,int admitted,int checked){
        this.ordered=List.copyOf(ordered);this.admitted=admitted;this.checked=checked;
    }
    List<Admission> ordered(){return ordered;}
    int admitted(){return admitted;}
    int checked(){return checked;}
    boolean dispatch(){return admitted>=8;} // MIN_WEATHER_DISPATCH_CHUNKS, not selected.size()

    /** Single level-owner cache, not a worker loan. Full fallback on a lost or
     * overflowing flip cut. The previous immutable plan remains readable. */
    static final class Kept {
        private WeatherProposalPlan previous;
        private RegionLayout.WeatherOwnership previousLayout;
        private TicketedStockLevel previousLevel;
        private int previousDimension;
        void clear(TicketedStockLevel level){
            if(previousLevel==level)level.clearWeatherReadiness(this);
            previous=null;previousLayout=null;previousLevel=null;
        }
        WeatherProposalPlan capture(RegionLayout.WeatherOwnership layout,int dim,List<ChunkPos> columns,TicketedStockLevel level){
            var flips=level.takeWeatherReadiness(this,columns.size());
            var old=previousLevel==level&&previousDimension==dim&&flips.complete()?previous:null;
            previous=build(layout,dim,columns,level,old,old!=null&&previousLayout==layout,flips.changes());
            previousLevel=level;previousLayout=layout;previousDimension=dim;
            return previous;
        }
    }

    static WeatherProposalPlan capture(RegionLayout.WeatherOwnership layout,int dim,List<ChunkPos> columns,TicketedStockLevel level){
        return build(layout,dim,columns,level,null,false,Set.of());
    }

    private static WeatherProposalPlan build(RegionLayout.WeatherOwnership layout,int dim,List<ChunkPos> columns,
            TicketedStockLevel level,WeatherProposalPlan old,boolean sameOwners,Set<Long> flips){
        if(old!=null&&sameOwners&&flips.isEmpty()&&old.ordered.size()==columns.size()){
            boolean same=true;
            for(int i=0;i<columns.size();i++)if(!old.ordered.get(i).center.equals(columns.get(i))){same=false;break;}
            if(same)return old.checked==0?old:new WeatherProposalPlan(old.ordered,old.admitted,0);
        }
        var owners=layout.splitWorkRegions(dim);
        var slots=new HashMap<Long,Integer>();
        for(int i=0;i<owners.size();i++)slots.put(owners.get(i),i);
        // A changed halo cell can reach at most nine center indices. Overlap
        // queues a center just once, including a previously missing halo.
        var stale=new HashSet<ChunkPos>();
        for(long key:flips){
            var at=calcite.world.ChunkPos.unpack(key);
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)stale.add(new ChunkPos(at.x()+dx,at.z()+dz));
        }
        var kept=new HashMap<ChunkPos,Admission>();
        if(old!=null)for(var row:old.ordered)kept.put(row.center,row);
        // Within one recheck cut shared halo positions have one read, including misses.
        var stamps=new HashMap<calcite.world.ChunkPos,Stamp>();
        var rows=new ArrayList<Admission>(columns.size());
        int admitted=0,checked=0;
        for(var c:columns){
            int x=c.x(),z=c.z();
            var prior=kept.get(c);
            int slot;Route route;
            if(sameOwners&&prior!=null){slot=prior.slot;route=prior.route;}
            else {
                long owner=layout.owner(dim,x,z);
                var where=slots.get(owner);slot=where==null?-1:where;
                route=where==null?Route.NO_OWNER:layout.ownsChunkBox(dim,owner,x-1,z-1,x+1,z+1)?Route.SLOT:Route.BORDER;
            }
            if(route==Route.NO_OWNER){
                rows.add(new Admission(c,route,slot,List.of()));
                if(old==null)checked++;
                continue;
            }
            List<Stamp> halo;
            // Readiness belongs to the level, not the owner. Keep it when a
            // layout reroutes an extant center, but never carry a NO_OWNER.
            if(prior!=null&&prior.route!=Route.NO_OWNER&&!stale.contains(c))halo=prior.halo;
            else {
                checked++;
                var found=new ArrayList<Stamp>(9);
                outer: for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    var at=new calcite.world.ChunkPos(x+dx,z+dz);
                    var stamp=stamps.computeIfAbsent(at,p->new Stamp(p,level.fullResidencyOrder(p)));
                    if(stamp.order==0){found.clear();break outer;}
                    found.add(stamp);
                }
                halo=found;
            }
            if(!halo.isEmpty())admitted++;
            rows.add(new Admission(c,route,slot,halo));
        }
        return new WeatherProposalPlan(rows,admitted,checked);
    }
}
