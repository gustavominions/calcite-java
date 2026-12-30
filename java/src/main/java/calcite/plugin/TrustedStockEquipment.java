package calcite.plugin;

import calcite.game.PlayerInventory.Equipment;
import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Connection-scoped native equipment observation. No passive effect grant
 * or later guest event registration; only the existing trusted SPI receives it. */
final class TrustedStockEquipment {
    private static final String EVENT="player_equipment_changed";
    private static final byte[] EMPTY={10,0};
    private record Session(UUID player,long connection){}
    private record Seen(long revision,long body,Map<Equipment,Stack> worn,byte[] image){
        Seen reset(){return new Seen(revision,body,null,null);}
    }
    private final Map<Session,Seen> seen=new HashMap<>();
    private long lifecycle=-1;
    void clear(){seen.clear();lifecycle=-1;}
    boolean retaining(){return !seen.isEmpty();}

    private static Session session(PreparedCohortService.Player p){
        var connection=p.connection();
        return connection==null||connection.peer()==null||connection.state()==null||!connection.state().live()
                ||p.selectorJoined()<=0?null:new Session(p.id(),connection.liveConnection());
    }
    void refresh(PluginHost host,List<PreparedCohortService.Player> roster,PreparedCohortService.StockEquipmentCut cut){
        if(seen.isEmpty()&&!host.listens(EVENT))return;
        var current=new HashSet<Session>();
        for(var p:roster){var session=session(p);if(session!=null)current.add(session);}
        var owned=new HashSet<Session>();
        for(var session:cut.owned())owned.add(new Session(session.player(),session.connection()));
        seen.keySet().retainAll(owned);
        long epoch=host.trustedLifecycleRevision();
        if(epoch!=lifecycle){
            // Native successful reload retires all prior observed images but
            // retains connection revisions. A dead/configuring player still
            // gets its next initial image when the actual body returns.
            seen.replaceAll((id,old)->old.reset());lifecycle=epoch;
        }
        if(!host.listens(EVENT))return;
        for(var player:cut.worn()){
            var source=player.player();var id=session(source);
            if(id==null||!owned.contains(id)||!current.contains(id)||source.connection().protocolState()!=CalciteV1AdmissionView.PLAY
                    ||!source.motion().profile().body().alive()||!Float.isFinite(source.health())||source.health()<=0)continue;
            if(!host.listens(EVENT))break;
            var old=seen.get(id);var worn=player.worn();
            boolean fresh=old==null||old.worn()==null||old.body()!=player.body();
            if(!fresh&&same(old.worn(),worn))continue;
            long revision=old==null||old.revision()==Long.MAX_VALUE?1:old.revision()+1;
            byte[] after=image(worn);
            byte[] before=fresh?null:old.image();
            boolean initial=before==null;
            // Exact native fallback: if the pair cannot fit, send fresh
            // initial; if even that fails, an unavailable empty snapshot.
            if(!initial&&!fits(before,after))initial=true;
            if(initial)before=EMPTY;
            boolean unavailable=!fits(before,after);
            if(unavailable){initial=true;before=EMPTY;after=EMPTY;}
            seen.put(id,new Seen(revision,player.body(),worn,unavailable?null:after));
            var fields=new LinkedHashMap<String,byte[]>();
            fields.put("player",ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(source.id().getMostSignificantBits()).putLong(source.id().getLeastSignificantBits()).array());
            fields.put("revision",ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(revision).array());
            fields.put("initial",new byte[]{(byte)(initial?1:0)});
            fields.put("before",before);fields.put("after",after);
            if(unavailable)fields.put("unavailable",new byte[]{1});
            host.dispatch(new PluginEvent(EVENT,PluginEvent.Scope.REGION,false,fields,Set.of()));
        }
    }

    // Native same_stack compares item, count and component map, not component
    // transport order. Fast identity/record equality covers stable slots.
    private static boolean same(Map<Equipment,Stack> before,Map<Equipment,Stack> after){
        if(before.size()!=after.size())return false;
        for(var e:before.entrySet()){
            var a=e.getValue();var b=after.get(e.getKey());
            if(Objects.equals(a,b))continue;
            if(b==null||a.item()!=b.item()||a.count()!=b.count()||a.patch().size()!=b.patch().size()
                    ||!a.patch().containsAll(b.patch()))return false;
        }
        return true;
    }
    private static boolean fits(byte[] before,byte[] after){
        return before!=null&&after!=null&&25L+before.length+after.length<=PluginEvent.MAX_EVENT_BYTES;
    }
    private static byte[] image(Map<Equipment,Stack> worn){
        var slots=new HashMap<String,NbtCodec.Tag>();
        try{
            for(var slot:Equipment.values()){
                var stack=worn.get(slot);if(stack!=null){
                    var saved=StockItemData.toSavedPlay(stack);
                    if(saved==null)return null;slots.put(slot.saveKey(),saved);
                }
            }
            return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(slots));
        }catch(IOException|IllegalArgumentException unsupported){return null;}
    }
}
