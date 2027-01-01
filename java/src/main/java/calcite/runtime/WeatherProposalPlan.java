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
    private final int admitted;
    private WeatherProposalPlan(List<Admission> ordered,int admitted){
        this.ordered=List.copyOf(ordered);this.admitted=admitted;
    }
    List<Admission> ordered(){return ordered;}
    int admitted(){return admitted;}
    boolean dispatch(){return admitted>=8;} // MIN_WEATHER_DISPATCH_CHUNKS, not selected.size()

    static WeatherProposalPlan capture(RegionLayout.Snapshot layout,int dim,List<ChunkPos> columns,TicketedStockLevel level){
        var owners=layout.splitWorkRegions(dim);
        var slots=new HashMap<Long,Integer>();
        for(int i=0;i<owners.size();i++)slots.put(owners.get(i),i);
        // In this cut shared halo positions have one read, including misses. No load,
        // packet, terrain edit, ticket refresh or decoded chunk is needed for admission.
        var stamps=new HashMap<calcite.world.ChunkPos,Stamp>();
        var rows=new ArrayList<Admission>(columns.size());
        int admitted=0;
        for(var c:columns){
            int x=c.x(),z=c.z();
            long owner=layout.owner(dim,x,z);
            Integer slot=slots.get(owner);
            if(slot==null){rows.add(new Admission(c,Route.NO_OWNER,-1,List.of()));continue;}
            Route route=layout.ownsChunkBox(dim,owner,x-1,z-1,x+1,z+1)?Route.SLOT:Route.BORDER;
            var halo=new ArrayList<Stamp>(9);
            outer: for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var at=new calcite.world.ChunkPos(x+dx,z+dz);
                var stamp=stamps.computeIfAbsent(at,p->new Stamp(p,level.fullResidencyOrder(p)));
                if(stamp.order==0){halo.clear();break outer;}
                halo.add(stamp);
            }
            if(!halo.isEmpty())admitted++;
            rows.add(new Admission(c,route,slot,halo));
        }
        return new WeatherProposalPlan(rows,admitted);
    }
}
