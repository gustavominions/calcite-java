package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.*;

/** CAL-3171 ordinary stock allegiance, read from the committed scoreboard
 * owner, never from an uncommitted command projection or the disk. */
final class ResidentTeamMembership {
    private SavedWorldStart.StockScoreboardSave owner;
    private CompoundTag prior;
    private Map<String,String> membership=Map.of();
    private boolean known=true;
    private StockScoreboardCommands conversions;
    private java.util.function.Consumer<List<byte[]>> publications;
    void bindConversions(StockScoreboardCommands board,java.util.function.Consumer<List<byte[]>> publish){
        if(owner==null||conversions!=null)throw new IllegalStateException("stock resident conversion scoreboard unavailable");
        conversions=Objects.requireNonNull(board);publications=Objects.requireNonNull(publish);
        try{refresh();}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    void bind(SavedWorldStart.StockScoreboardSave save){
        if(owner!=null)throw new IllegalStateException("resident scoreboard already bound");
        owner=Objects.requireNonNull(save);
    }
    void refresh()throws IOException{
        // Detached resident fixtures have no scoreboard to mutate.
        // All production ticketed owners bind their exclusive saved holder.
        if(owner==null)return;
        CompoundTag data=owner.data();
        if(data==prior)return;
        prior=data;
        var teams=data.children().get("Teams");
        var projected=new HashMap<String,String>();
        var names=new HashSet<String>();
        known=true;
        if(teams!=null){
            if(!(teams instanceof ListTag list)||(!list.elements().isEmpty()&&list.elementType()!=10))known=false;
            else for(var entry:list.elements()){
                if(!(entry instanceof CompoundTag row)||!(row.children().get("Name") instanceof StringTag name)
                        ||name.value().isEmpty()||!names.add(name.value())){known=false;break;}
                var members=row.children().get("Players");
                if(members==null)continue;
                if(!(members instanceof ListTag players)||(!players.elements().isEmpty()&&players.elementType()!=8)){
                    known=false;break;
                }
                for(var member:players.elements()){
                    if(!(member instanceof StringTag value)||projected.putIfAbsent(value.value(),name.value())!=null){
                        known=false;break;
                    }
                }
                if(!known)break;
            }
        }
        membership=known?Map.copyOf(projected):Map.of();
    }
    boolean unaffiliated(UUID mob){return known&&!membership.containsKey(mob.toString());}
    boolean ordinary(UUID mob){
        if(!known)return false;
        String team=membership.get(mob.toString());
        return team==null?(conversions==null||conversions.ordinaryMobTeam(mob,null))
                :conversions!=null&&conversions.ordinaryMobTeam(mob,team);
    }
    boolean finishSplit(UUID parent,List<UUID> births)throws IOException{
        refresh();
        if(!ordinary(parent))return false;
        if(conversions==null)return unaffiliated(parent);
        var packets=conversions.finishStockMobSplit(parent,membership.get(parent.toString()),births);
        refresh();if(!packets.isEmpty())publications.accept(packets);
        return true;
    }
    boolean hasDestroyedHolder(UUID id){
        return conversions!=null&&conversions.hasStockDestroyedHolder(id);
    }
    void finishDestroyedHolder(UUID id)throws IOException{
        if(conversions==null)return;
        var packets=conversions.finishStockDestroyedHolder(id);
        if(!packets.isEmpty())publications.accept(packets);
    }
    boolean allowsCubeTouch(UUID mob,UUID target,String playerName){
        if(allows(mob,target,true,playerName))return true;
        if(mob.equals(target)||playerName==null||!known||!ordinary(mob))return false;
        String team=membership.get(mob.toString());
        // Only the existing default-policy mutable teams are writable;
        // they allow friendly fire. TargetGoal still excludes allies.
        return team!=null&&team.equals(membership.get(playerName));
    }
    boolean allows(UUID mob,UUID target,boolean player,String playerName){
        if(!known||target==null||mob.equals(target))return false;
        // Production player team keys are their observed profile names.
        // Never treat a missing name as the player's UUID team key.
        if(player&&playerName==null&&owner!=null)return false;
        String theirs=player&&playerName==null?null:membership.get(player?playerName:target.toString());
        String ours=membership.get(mob.toString());
        // Native plain Allegiance: same UUID or the same nonempty team.
        return theirs==null||!theirs.equals(ours);
    }
}
