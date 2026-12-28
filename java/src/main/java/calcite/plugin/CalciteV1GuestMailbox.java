package calcite.plugin;

import java.util.*;
import java.util.function.*;

/** Bounded actual cohort-global guest Post owner. Only the existing admitted module can stage a
 * message; no new grant, backend, handle or network service is introduced. */
final class CalciteV1GuestMailbox {
    static final int MAX_PAYLOAD=65_536; // existing endpoint admission limit
    private static final int RETAINED=1024, RETAINED_BYTES=8*1024*1024;
    private static final int FRESH=2*RETAINED, FRESH_BYTES=2*RETAINED_BYTES;
    private static final long SOFT_MAIL_NS=9_000_000;
    /** A held nonplayer resident loan, never an identity inferred from the numeric ID alone. */
    record Resident(long entity,long world,long region,UUID uuid){
        static Resident from(CalciteV1PlayerView.EntityLoan loan){
            return new Resident(loan.snapshot().entity(),loan.world(),loan.region(),loan.snapshot().uuid());
        }
        boolean matches(CalciteV1PlayerView.EntityLoan current){
            return current!=null&&current.world()==world&&current.region()==region
                    &&current.snapshot().entity()==entity&&current.snapshot().uuid().equals(uuid);
        }
    }
    record Message(String sender,String recipient,long player,Resident resident,CalciteV1WorldBlocks.MailChunk chunk,long channel,byte[] payload){
        boolean regional(){return player!=0||resident!=null||chunk!=null;}
    }
    private final Supplier<List<String>> order;
    private final Predicate<String> live;
    private final LongSupplier clock;
    private final Function<String,CalciteV1RawTickMeter> rawMeters;
    private Set<String> behind=Set.of();
    private boolean crowded;
    private final Map<String,ArrayDeque<Message>> fresh=new LinkedHashMap<>();
    private ArrayDeque<Message> late=new ArrayDeque<>(),regional=new ArrayDeque<>();
    private final Map<String,Long> spent=new HashMap<>();
    private int freshCount,freshBytes,lateBytes;
    private boolean warned;
    CalciteV1GuestMailbox(Supplier<List<String>> order,Predicate<String> live,LongSupplier clock,Function<String,CalciteV1RawTickMeter> rawMeters){
        this.order=Objects.requireNonNull(order);this.live=Objects.requireNonNull(live);this.clock=Objects.requireNonNull(clock);this.rawMeters=Objects.requireNonNull(rawMeters);
    }
    final class Stage {
        private final String sender;
        private final List<Message> messages=new ArrayList<>();
        private int bytes;
        Stage(String sender){this.sender=sender;}
        int post(String recipient,long player,Resident resident,CalciteV1WorldBlocks.MailChunk chunk,long channel,byte[] payload){
            if(!live.test(sender)||!live.test(recipient))return -9; // not_found
            if(payload.length>MAX_PAYLOAD)return CalciteV1.UNSUPPORTED;
            if(messages.size()>=FRESH-freshCount||payload.length>FRESH_BYTES-freshBytes-bytes)return -15;
            messages.add(new Message(sender,recipient,player,resident,chunk,channel,payload));bytes+=payload.length;
            return CalciteV1.OK;
        }
        void finish(boolean accept){
            if(accept&&!messages.isEmpty()){
                fresh.computeIfAbsent(sender,ignored->new ArrayDeque<>()).addAll(messages);
                freshCount+=messages.size();freshBytes+=bytes;
            }
            messages.clear();bytes=0;
        }
    }
    Stage stage(String sender){return new Stage(sender);}
    void drain(Consumer<Message> deliver){
        var current=order.get();
        crowded=late.size()>=RETAINED/2||lateBytes>=RETAINED_BYTES/2;
        var prior=new HashSet<String>();if(crowded)for(var message:late)prior.add(message.recipient());
        behind=prior;
        var queued=late;late=new ArrayDeque<>();lateBytes=0;
        // Native puts retained messages ahead of newly accepted posts, then sends in owner ID order.
        for(var sender:current){var rows=fresh.get(sender);if(rows!=null)queued.addAll(rows);}
        fresh.clear();freshCount=freshBytes=0;
        spent.clear();
        for(var message:queued){
            if(message.regional()){regional.addLast(message);continue;}
            deliverOne(message,deliver);
        }
        if(late.isEmpty())warned=false;
    }
    boolean hasRegional(){return !regional.isEmpty();}
    void discardRegional(){regional.clear();}
    void drainRegional(Predicate<Message> current,Consumer<Message> deliver){
        // The host supplies only its current admitted directory at the completed peer turn.
        for(Message message;(message=regional.pollFirst())!=null;)if(current.test(message))deliverOne(message,deliver);
        if(late.isEmpty())warned=false;
    }
    private void deliverOne(Message message,Consumer<Message> deliver){
            if(!live.test(message.sender())||!live.test(message.recipient()))return;
            var meter=rawMeters.apply(message.recipient());
            if(meter==null?spent.getOrDefault(message.recipient(),0L)>=SOFT_MAIL_NS:
                    !meter.allowMail(crowded,behind.contains(message.recipient()))){
                if(late.size()<RETAINED&&message.payload().length<=RETAINED_BYTES-lateBytes){
                    late.addLast(message);lateBytes+=message.payload().length;
                }else if(!warned){
                    warned=true;System.err.println("guest messages dropped: too many wait for the next tick");
                }
                return;
            }
            if(meter!=null){deliver.accept(message);meter.mailed();}
            else{
                long began=clock.getAsLong();deliver.accept(message);
                long delta=Math.max(0,clock.getAsLong()-began);spent.merge(message.recipient(),delta,Long::sum);
            }
    }
    void forget(String plugin){
        fresh.values().forEach(rows->rows.removeIf(m->m.sender().equals(plugin)||m.recipient().equals(plugin)));
        fresh.values().removeIf(Collection::isEmpty);
        freshCount=0;freshBytes=0;for(var rows:fresh.values())for(var m:rows){freshCount++;freshBytes+=m.payload().length;}
        late.removeIf(m->m.sender().equals(plugin)||m.recipient().equals(plugin));
        lateBytes=0;for(var m:late)lateBytes+=m.payload().length;
        regional.removeIf(m->m.sender().equals(plugin)||m.recipient().equals(plugin));spent.remove(plugin);
    }
    void clear(){fresh.clear();late.clear();regional.clear();spent.clear();freshCount=freshBytes=lateBytes=0;warned=false;}
}
