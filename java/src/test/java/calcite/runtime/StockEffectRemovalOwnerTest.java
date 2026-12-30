package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Kind;
import calcite.wire.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual effect chain/tick and outgoing owner receipt, including reapply
 * before a barrier, hidden promotion and a silent player reset. */
public final class StockEffectRemovalOwnerTest {
    record Pending(int id,StockPlayVitals owner,Kind effect){}
    private static void eq(Object expected,Object got){if(!Objects.equals(expected,got))throw new AssertionError(expected+" != "+got);}
    private static StockPlayVitals owner(int id,List<Pending> pending,List<byte[]> wire,AtomicBoolean listens)throws Exception{
        var v=new StockPlayVitals(null);
        v.bindEffects(id,wire::add,Map::of);
        v.effects().bindRemovalReceipt(listens::get,effect->{
            try{eq(true,Arrays.equals(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(id,effect.id())),wire.getLast()));}
            catch(Exception bad){throw new AssertionError(bad);}
            pending.add(new Pending(id,v,effect));
        });
        return v;
    }
    private static void add(StockPlayVitals v,Kind k,int duration,int amplifier){
        eq(true,v.effects().chain().add(new MobEffects.Active(k,duration,amplifier),null,v.effects()));
    }
    private static void remove(StockPlayVitals v,Kind k){eq(true,v.effects().chain().remove(k,v.effects()));v.flushEffects();}
    private static List<String> barrier(String phase,List<Pending> pending){
        var rows=pending.stream().map(p->phase+"\t"+p.id+"\t"+p.effect.id()+"\t"+
                (p.owner.effects().chain().has(p.effect)?1:0)).toList();pending.clear();return rows;
    }
    public static void main(String[] args)throws Exception{
        var expected=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockEffectRemovalOwnerTest.class.getResourceAsStream("stock-effect-removals-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n"))expected.add(line);
        }
        var pending=new ArrayList<Pending>();var wire=new ArrayList<byte[]>();var actual=new ArrayList<String>();
        var listens=new AtomicBoolean(true);var a=owner(1,pending,wire,listens);var b=owner(2,pending,wire,listens);
        for(var k:List.of(Kind.HASTE,Kind.FIRE_RESISTANCE,Kind.NIGHT_VISION))add(a,k,200,0);
        a.flushEffects();eq(List.of(),pending);
        eq(true,a.effects().chain().removeAll(a.effects()));a.flushEffects();actual.addAll(barrier("milk",pending));
        add(a,Kind.HASTE,200,0);remove(a,Kind.HASTE);
        add(b,Kind.FIRE_RESISTANCE,1,0);b.tick(2,false);
        add(a,Kind.HASTE,200,0);a.flushEffects();actual.addAll(barrier("ordered",pending));
        add(a,Kind.HASTE,1,1);a.flushEffects();a.tick(2,false);
        eq(0,a.effects().chain().amplifier(Kind.HASTE));actual.addAll(barrier("promoted",pending));
        // The reset still emits the established removal wire body but is
        // not a gameplay removal notification.
        int before=wire.size();a.revive(true);a.flushEffects();
        eq(true,wire.subList(before,wire.size()).stream().anyMatch(p->{
            try{return PlayMobEffectPackets.readRemove(p).effect()==Kind.HASTE.id();}
            catch(ProtocolException ignored){return false;}
        }));
        actual.addAll(barrier("silent_reset",pending));
        listens.set(false);add(a,Kind.HASTE,200,0);remove(a,Kind.HASTE);eq(List.of(),pending);
        eq(expected,actual);
        System.out.println("5 exact native effect rows from real StockPlayVitals receipts, remove wire before queue, final reapply active, expiry, hidden promotion and silent reset, no listener no queue");
    }
}
