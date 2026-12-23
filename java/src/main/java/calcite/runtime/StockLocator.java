package calcite.runtime;

import calcite.game.TableAtan2;
import calcite.game.Vec3;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayWaypointPackets;
import calcite.wire.PlayWaypointPackets.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;

/** Owner-local locator links, with the native block/chunk/azimuth connection hysteresis. */
final class StockLocator {
    private static final double DEFAULT_RANGE=60_000_000;
    record Beacon(int entity,UUID uuid,String realm,Vec3 pos,ChunkPos center,int view,
                  boolean spectator,boolean based,double transmit,double receive,Icon icon,long iconRevision) {
        Beacon(int entity,UUID uuid,String realm,Vec3 pos,ChunkPos center,int view,
               boolean spectator,boolean based,double transmit,double receive,Icon icon){
            this(entity,uuid,realm,pos,center,view,spectator,based,transmit,receive,icon,0);
        }
    }
    private record Link(String realm,Location location,Icon icon,long iconRevision) {}
    private static final class Receiver {
        Beacon before;
        final Map<UUID,Link> links=new LinkedHashMap<>();
    }
    interface Peer<P> {
        int entity(P peer);
        boolean placed(P peer);
        Beacon beacon(P peer);
        boolean send(P peer,List<byte[]> packets)throws IOException;
    }
    private final Map<Integer,Receiver> receivers=new HashMap<>();
    private Map<Integer,Beacon> last=Map.of();
    private boolean oldEnabled;
    private static final Peer<PreparedWorldPlay> LIVE=new Peer<>() {
        public int entity(PreparedWorldPlay p){return p.listedEntity().orElse(-1);}
        public boolean placed(PreparedWorldPlay p){return entity(p)>=0;}
        public Beacon beacon(PreparedWorldPlay p){return p.locatorBeacon();}
        public boolean send(PreparedWorldPlay p,List<byte[]> packets){return p.sendPeer(packets);}
    };
    void update(List<PreparedWorldPlay> peers,boolean enabled)throws IOException {update(peers,LIVE,enabled);}

    <P> void update(List<P> peers,Peer<P> view,boolean enabled)throws IOException {
        var active=new LinkedHashMap<Integer,Beacon>();
        var placed=new HashSet<Integer>();
        var owners=new HashMap<Integer,P>();
        for(P peer:peers){
            if(view.placed(peer))placed.add(view.entity(peer));
            var b=view.beacon(peer);
            if(b!=null){active.put(b.entity(),b);owners.put(b.entity(),peer);}
        }
        receivers.keySet().retainAll(placed);
        if(oldEnabled==enabled&&last.equals(active))return;
        var byRealm=new HashMap<String,List<Beacon>>();
        var changes=new HashMap<String,LinkedHashMap<UUID,Beacon>>();
        if(enabled){
            for(var old:last.values()){
                var now=active.get(old.entity());
                if(now==null||!now.realm().equals(old.realm())||!now.uuid().equals(old.uuid()))
                    changes.computeIfAbsent(old.realm(),k->new LinkedHashMap<>()).put(old.uuid(),null);
            }
            for(var source:active.values()){
                if(source.based()&&source.transmit()>0)
                    byRealm.computeIfAbsent(source.realm(),k->new ArrayList<>()).add(source);
                if(!source.equals(last.get(source.entity())))
                    changes.computeIfAbsent(source.realm(),k->new LinkedHashMap<>()).put(source.uuid(),source);
            }
        }
        for(var receiver:active.values()){
            var state=receivers.computeIfAbsent(receiver.entity(),k->new Receiver());
            boolean full=oldEnabled!=enabled||!receiver.equals(state.before);
            var changed=changes.get(receiver.realm());
            if(!full&&(changed==null||changed.isEmpty()))continue;
            var previous=state.links;
            // A changed receiver must reconsider all its local sources. An unchanged
            // receiver only visits changed sources, not the whole dimension.
            var pending=new LinkedHashMap<UUID,Link>();
            var seen=full?new HashSet<UUID>():null;
            var packets=new ArrayList<byte[]>();
            var removals=new ArrayList<byte[]>();
            if(enabled&&receiver.receive()>0) {
                if(full){
                    for(var source:byRealm.getOrDefault(receiver.realm(),List.of())){
                        if(source.entity()==receiver.entity()||ignores(source,receiver))continue;
                        seen.add(source.uuid());
                        updateLink(receiver,source,previous,pending,packets,removals);
                    }
                }else for(var delta:changed.entrySet()){
                    var source=delta.getValue();
                    if(source==null||!source.based()||source.transmit()<=0||source.entity()==receiver.entity()||ignores(source,receiver)){
                        if(previous.containsKey(delta.getKey()))remove(delta.getKey(),pending,removals);
                    }else updateLink(receiver,source,previous,pending,packets,removals);
                }
            }
            if(full)for(var row:previous.entrySet()){
                if(!seen.contains(row.getKey()))remove(row.getKey(),pending,removals);
            }
            removals.addAll(packets);
            if(removals.isEmpty()||view.send(owners.get(receiver.entity()),removals)) {
                for(var e:pending.entrySet()){
                    if(e.getValue()==null)previous.remove(e.getKey());
                    else previous.put(e.getKey(),e.getValue());
                }
                state.before=receiver;
            }else state.before=null;
        }
        // Failed sends must be retried even when the snapshot has not changed.
        last=receivers.values().stream().anyMatch(r->r.before==null)?Map.of():Map.copyOf(active);
        oldEnabled=enabled;
    }
    private static void remove(UUID id,Map<UUID,Link> pending,List<byte[]> removals)throws IOException{
        removals.add(PlayWaypointPackets.write(Waypoint.untrack(id)));pending.put(id,null);
    }
    private static void updateLink(Beacon receiver,Beacon source,Map<UUID,Link> previous,Map<UUID,Link> pending,
                                   List<byte[]> packets,List<byte[]> removals)throws IOException{
        var old=previous.get(source.uuid());
        // Native explicit modify calls untrack followed by track, even for an unchanged icon.
        // Team fallback changes retain the same revision, and therefore only remake the link.
        if(old!=null&&(!old.realm().equals(receiver.realm())||old.iconRevision()!=source.iconRevision())){
            remove(source.uuid(),pending,removals);old=null;
        }
        boolean remake=old==null||!old.icon().equals(source.icon())||broken(old.location(),source,receiver);
        Location loc=remake?location(source,receiver):moved(old.location(),source,receiver);
        if(remake||!loc.equals(old.location())){
            packets.add(PlayWaypointPackets.write(remake?Waypoint.track(source.uuid(),source.icon(),loc)
                    :Waypoint.update(source.uuid(),source.icon(),loc)));
            pending.put(source.uuid(),new Link(receiver.realm(),loc,source.icon(),source.iconRevision()));
        }
    }
    static boolean ignores(Beacon src,Beacon receiver){
        return !receiver.spectator()&&(src.spectator()||distance(src,receiver)>=Math.min(src.transmit(),receiver.receive()));
    }
    static float distance(Beacon a,Beacon b){
        float x=(float)(a.pos().x()-b.pos().x()),y=(float)(a.pos().y()-b.pos().y()),z=(float)(a.pos().z()-b.pos().z());
        return (float)Math.sqrt(x*x+y*y+z*z);
    }
    static boolean visible(int x,int z,Beacon r){
        if(r.view()<0)return false;
        long dx=Math.max(0,Math.abs((long)x-r.center().x())-1),dz=Math.max(0,Math.abs((long)z-r.center().z())-1);
        return dx*dx+dz*dz<(long)r.view()*r.view();
    }
    private static Block block(Beacon b){
        var p=b.pos();return new Block((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));
    }
    private static Chunk chunk(Beacon b){var p=block(b);return new Chunk(p.x()>>4,p.z()>>4);}
    private static Azimuth angle(Beacon s,Beacon r){
        return new Azimuth((float)TableAtan2.angle(r.pos().x()-s.pos().x(),-(r.pos().z()-s.pos().z())));
    }
    static Location location(Beacon s,Beacon r){
        if(distance(s,r)>332f)return angle(s,r);
        var c=chunk(s);return visible(c.x(),c.z(),r)?block(s):c;
    }
    private static long manhattan(Block a,Block b){
        return Math.abs((long)a.x()-b.x())+Math.abs((long)a.y()-b.y())+Math.abs((long)a.z()-b.z());
    }
    private static long chebyshev(Chunk a,Chunk b){
        return Math.max(Math.abs((long)a.x()-b.x()),Math.abs((long)a.z()-b.z()));
    }
    static boolean broken(Location old,Beacon s,Beacon r){
        return switch(old){
            case Block b -> manhattan(b,block(s))>1;
            case Chunk c -> chebyshev(c,chunk(s))>1||visible(c.x(),c.z(),r);
            case Azimuth a -> {var c=chunk(s);yield visible(c.x(),c.z(),r)||distance(s,r)<=332f;}
        };
    }
    static Location moved(Location old,Beacon s,Beacon r){
        return switch(old){
            case Block b -> block(s);
            case Chunk c -> chunk(s);
            case Azimuth a -> {var now=angle(s,r);yield Math.abs(now.radians()-a.radians())>0.008726646f?now:a;}
        };
    }
    /** Nondefault persisted waypoint attributes are honored when represented by stock NBT. */
    record Settings(Range transmit,Range receive,Icon icon) {
        private static final Set<String> TX=Set.of("minecraft:waypoint_transmit_range","waypoint_transmit_range",":waypoint_transmit_range");
        private static final Set<String> RX=Set.of("minecraft:waypoint_receive_range","waypoint_receive_range",":waypoint_receive_range");
        static Settings read(CompoundTag saved){
            Range tx=new Range(DEFAULT_RANGE,List.of()),rx=tx;
            Icon icon=Icon.DEFAULT;
            if(saved==null)return new Settings(tx,rx,icon);
            if(saved.children().get("attributes") instanceof ListTag attrs)for(var tag:attrs.elements()){
                if(tag instanceof CompoundTag c&&c.children().get("id") instanceof StringTag n) {
                    if(TX.contains(n.value()))tx=Range.read(c);
                    if(RX.contains(n.value()))rx=Range.read(c);
                }
            }
            return new Settings(tx,rx,readIcon(saved.children().get("locator_bar_icon")));
        }
        static Icon readIcon(Tag tag){
            if(tag instanceof CompoundTag c&&c.children().get("style") instanceof StringTag st)try{
                return new Icon(ConfigurationPackets.id(st.value()),color(c.children().get("color")));
            }catch(ProtocolException|IllegalArgumentException ignored){}
            return Icon.DEFAULT;
        }
    }
    record Modifier(String name,int operation,double amount){}
    record Range(double base,List<Modifier> modifiers){
        static Range read(CompoundTag attr){
            double base=attr.children().containsKey("base")?number(attr.children().get("base")):DEFAULT_RANGE;
            if(!Double.isFinite(base))return new Range(0,List.of());
            var mods=new ArrayList<Modifier>();
            if(attr.children().get("modifiers") instanceof ListTag l)for(var tag:l.elements()){
                if(!(tag instanceof CompoundTag m)||!(m.children().get("id") instanceof StringTag name)
                        ||!(m.children().get("operation") instanceof StringTag op))return new Range(0,List.of());
                int kind=switch(op.value()){
                    case "add_value"->0;case "add_multiplied_base"->1;case "add_multiplied_total"->2;default->-1;
                };
                double amount=number(m.children().get("amount"));
                if(kind<0||!Double.isFinite(amount))return new Range(0,List.of());
                mods.add(new Modifier(name.value(),kind,amount));
            }
            return new Range(base,List.copyOf(mods));
        }
        double value(Map<Equipment,Stack> equipment,String type,boolean hide){
            if(hide)return 0;
            var mods=new LinkedHashMap<String,Modifier>();
            for(var m:modifiers)mods.put(m.name(),m);
            // Native equipment modifiers with the same resource name do not stack.
            for(var m:StockEquipmentSlots.packetModifiers(equipment,type))
                mods.putIfAbsent(m.id(),new Modifier(m.id(),m.operation().ordinal(),m.amount()));
            double added=base;
            for(var m:mods.values())if(m.operation()==0)added+=m.amount();
            double total=added;
            for(var m:mods.values())if(m.operation()==1)total+=added*m.amount();
            for(var m:mods.values())if(m.operation()==2)total*=1+m.amount();
            return Double.isNaN(total)?0:Math.clamp(total,0,DEFAULT_RANGE);
        }
    }
    private static OptionalInt color(Tag t){
        double n=number(t);
        if(Double.isFinite(n))return OptionalInt.of(((int)n)&0xffffff);
        var parts=new ArrayList<Float>(3);
        switch(t){
            case ListTag l -> {for(var v:l.elements()){double d=number(v);
                if(!Double.isNaN(d))parts.add((float)d);if(parts.size()==3)break;}}
            case ByteArrayTag a -> {for(byte v:a.value()){parts.add((float)v);if(parts.size()==3)break;}}
            case IntArrayTag a -> {for(int v:a.value()){parts.add((float)v);if(parts.size()==3)break;}}
            case LongArrayTag a -> {for(long v:a.value()){parts.add((float)v);if(parts.size()==3)break;}}
            case null,default -> {}
        }
        if(parts.size()!=3)return OptionalInt.empty();
        int rgb=0;
        for(float v:parts)rgb=(rgb<<8)|((int)Math.floor(v*255f)&255);
        return OptionalInt.of(rgb);
    }
    private static double number(Tag t){
        return switch(t){case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();
            case LongTag n->n.value();case FloatTag n->n.value();case DoubleTag n->n.value();case null,default->Double.NaN;};
    }
}
