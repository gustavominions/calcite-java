package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/** Already-held gateway's passive Age/cooldown source only. Never reads an exit,
 * handles contact/teleport, opens a holder, or creates a gateway/entity. */
final class LiveStockGatewayTimers {
    private static final StringTag ID=new StringTag("minecraft:end_gateway");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int GATEWAY=R.blockStates().decode(ID),COMPARATOR=R.blockTypeId("minecraft:comparator");
    private static final long SPAWNING=200,ATTENTION=2400;
    private static final int COOLDOWN=40;
    private static final Set<String> FIELDS=Set.of("id","x","y","z","keepPacked","Age","exit_portal","ExactTeleport");
    private static final int[][] SIDE={{0,-1},{1,0},{0,1},{-1,0}};
    private record Held(long residency,int cooldown){}
    private record Event(BlockPos pos,long residency){}
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final Consumer<BlockPos> analog;
    private final LiveBlockPublications output;
    private final String dimension;
    private final Map<BlockPos,Held> held=new HashMap<>();
    private final Map<BlockPos,Long> declined=new HashMap<>();
    private final LinkedHashSet<Event> events=new LinkedHashSet<>();
    LiveStockGatewayTimers(LivePlayWorld world,TicketedStockLevel level,Consumer<BlockPos> analog,LiveBlockPublications output,String dimension){
        this.world=Objects.requireNonNull(world);this.level=Objects.requireNonNull(level);this.analog=Objects.requireNonNull(analog);
        this.output=Objects.requireNonNull(output);this.dimension=Objects.requireNonNull(dimension);
    }
    static boolean isGateway(int state){return state==GATEWAY;}
    static long age(CompoundTag row){return row.children().get("Age") instanceof LongTag a?a.value():0;}
    private static boolean valid(BlockPos p,CompoundTag row){
        var f=row.children();
        return ID.equals(f.get("id"))&&LiveStockHiveTimers.at(p,row)&&FIELDS.containsAll(f.keySet())&&
                (f.get("keepPacked")==null||new ByteTag((byte)0).equals(f.get("keepPacked")))&&
                (f.get("Age")==null||f.get("Age") instanceof LongTag)&&
                (f.get("ExactTeleport")==null||new ByteTag((byte)1).equals(f.get("ExactTeleport")))&&
                (f.get("exit_portal")==null||f.get("exit_portal") instanceof IntArrayTag a&&a.value().length==3);
    }
    static CompoundTag advance(BlockPos p,CompoundTag row){
        if(!valid(p,row))return null;
        // Never resolve or inspect exit coordinates. Native gateway_tick uses only Age.
        var changed=new LinkedHashMap<>(row.children());changed.put("Age",new LongTag(age(row)+1));return new CompoundTag(changed);
    }
    int cooldown(BlockPos p){var cursor=held.get(p);return cursor==null?0:cursor.cooldown();}
    private long residency(BlockPos p){return level.fullResidencyOrder(new ChunkPos(p.x()>>4,p.z()>>4));}
    private void decline(BlockPos p,long residency){held.remove(p);events.removeIf(e->e.pos().equals(p));if(residency!=0)declined.put(p,residency);}
    // Native comparator notifications can mutate another source. This first
    // owner requires both direct and behind-cardinal cells to be held and no
    // comparator present; it still invokes the existing no-op notification.
    private boolean noComparator(BlockPos p){
        for(var d:SIDE)for(int dist=1;dist<=2;dist++){
            var at=p.offset(d[0]*dist,0,d[1]*dist);var state=world.state(at);
            if(state.isEmpty()||state.getAsInt()<0||state.getAsInt()>=R.blockStates().size()||R.blockType(state.getAsInt())==COMPARATOR)return false;
        }
        return true;
    }
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var f=row.children();if(!ID.equals(f.get("id")))return false;
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var p=new BlockPos(x.value(),y.value(),z.value());if(!p.chunk().equals(column))return true;
        long residency=residency(p);if(residency==0||Objects.equals(declined.get(p),residency))return true;
        if(level.hasRegisteredPlayers()||!world.stablePassiveSupport()||!isGateway(world.state(p).orElse(-1))||!valid(p,row)){
            decline(p,residency);return true;
        }
        var prior=held.get(p);int cooling=prior==null||prior.residency()!=residency?0:prior.cooldown();
        long was=age(row),age=was+1;int next=cooling>0?cooling-1:0;
        boolean trigger=cooling==0&&age%ATTENTION==0;
        if(trigger)next=COOLDOWN;
        boolean notify=(was<SPAWNING)!=(age<SPAWNING)||(cooling>0)!=(next>0);
        if((trigger||notify)&&!noComparator(p)||trigger&&!level.canStockGatewayTurn(p,row)){
            decline(p,residency);return true;
        }
        if(trigger){
            // Original trigger_cooldown notifies using the OLD Age; no
            // possible comparator mutation is admitted in this footprint.
            held.put(p,new Held(residency,COOLDOWN));events.add(new Event(p,residency));analog.accept(p);
        }
        if(!level.deferStockGatewayTurn(p,row)){
            if(trigger)throw new IOException("verified passive gateway lost its held row");
            decline(p,residency);return true;
        }
        held.put(p,new Held(residency,next));
        if(notify)analog.accept(p);
        return true;
    }
    /** Native block event phase precedes the next block-entity turn. */
    void runEvents(Set<BlockPos.ChunkPos> ticking){
        for(var it=events.iterator();it.hasNext();){
            var event=it.next();var p=event.pos();if(!ticking.contains(p.chunk()))continue;it.remove();
            long residency=residency(p);var live=held.get(p);
            if(residency!=event.residency()||live==null||live.residency()!=residency)continue;
            if(level.hasRegisteredPlayers()||!isGateway(world.state(p).orElse(-1))||!world.stablePassiveSupport()){
                held.remove(p);if(residency!=0)declined.put(p,residency);continue;
            }
            // triggerEvent 1 reassigns the unsaved countdown, then sends
            // its existing block-event envelope (no target/recipient logic).
            held.put(p,new Held(residency,COOLDOWN));output.stockGatewayCooldownEvent(dimension,p,R.blockType(GATEWAY));
        }
    }
    void changed(LiveChunkEditor.Edit edit,int previous){
        if(edit.block()==null)return;int after=edit.block().stateId();
        if(isGateway(previous)!=isGateway(after)){
            var p=BlockPos.unpack(edit.block().packedPosition());decline(p,residency(p));
        }
    }
    void unload(BlockPos.ChunkPos col){held.keySet().removeIf(p->p.chunk().equals(col));declined.keySet().removeIf(p->p.chunk().equals(col));events.removeIf(e->e.pos().chunk().equals(col));}
}
