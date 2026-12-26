package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Deliver entity-entry and scheduled pressure-plate checks on the shared world owner. */
final class LivePressurePlates {
    private final Set<String> dimensions=new HashSet<>();

    void update(PreparedCohortService.TicketedWorld world,List<PreparedCohortService.Player> players)throws IOException {
        var current=List.copyOf(players);
        for(var player:current)dimensions.add(player.dimension());
        for(String dimension:dimensions) {
            var hooks=world.liveHooks(dimension).orElse(null);
            if(hooks==null)continue;
            var items=world.liveItems(dimension).orElse(null);
            updateDimension(world.level(dimension),hooks.blocks(),items,current,dimension);
        }
    }
    /** Same ordinary owner cut as cohort and replay, with a fresh held resident
     * query for scheduled checks. Entity-list withdrawal can precede the NBT
     * owner's eventual unload; such retained rows must not hold a plate. */
    static void updateDimension(TicketedStockLevel level,LiveBlockUpdates blocks,LiveItemEntities items,
                                List<PreparedCohortService.Player> current,String dimension){
        blocks.plateEntities((box,livingOnly)->{
            int count=0;
            for(var player:current)if(player.dimension().equals(dimension)&&
                    player.motion().profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR&&
                    box.intersects(player.motion().box()))count++;
            if(items!=null){
                count+=items.plateResidentCount(box,level::entitiesListed);
                if(!livingOnly)for(var item:items.views())if(box.intersects(itemBox(item)))count++;
            }
            return count;
        });
        var candidates=new HashSet<BlockPos>();
        for(var player:current)if(player.dimension().equals(dimension)&&
                player.motion().profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR)
            candidates(candidates,player.motion().box());
        if(items!=null){
            for(var item:items.views())candidates(candidates,itemBox(item));
            // The admitted residents' cached boxes use their actual stock
            // dimensions (including babies). Only ticking residents can
            // supply an entry candidate, though listed bodies count on checks.
            items.plateResidentBodies(level::entitiesTicking,box->residentCandidates(candidates,box));
        }
        for(var pos:candidates)blocks.plateEntered(pos);
    }
    private static void residentCandidates(Set<BlockPos> out,Aabb box){
        for(int x=(int)Math.floor(box.minX());x<=(int)Math.floor(box.maxX());x++)
            for(int y=(int)Math.floor(box.minY());y<=(int)Math.floor(box.maxY());y++)
                for(int z=(int)Math.floor(box.minZ());z<=(int)Math.floor(box.maxZ());z++)
                    out.add(new BlockPos(x,y,z));
    }
    private static Aabb itemBox(LiveItemEntities.View item) {
        var p=item.position();
        return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);
    }
    private static void candidates(Set<BlockPos> out,Aabb box) {
        int y=(int)Math.floor(box.minY());
        for(int x=(int)Math.floor(box.minX());x<=(int)Math.floor(box.maxX());x++)
            for(int z=(int)Math.floor(box.minZ());z<=(int)Math.floor(box.maxZ());z++) {
                out.add(new BlockPos(x,y,z));
                out.add(new BlockPos(x,y-1,z));
            }
    }
}
