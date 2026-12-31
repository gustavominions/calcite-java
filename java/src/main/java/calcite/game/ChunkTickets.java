package calcite.game;

import java.util.*;
import java.util.function.LongPredicate;
import calcite.runtime.RegionLayout;
import calcite.wire.NbtCodec;

/** A dimension's active/deactivated tickets, listener transitions, and simulation footprint anchors. */
public final class ChunkTickets {
    public enum Type {
        PLAYER_SPAWN(20,2), SPAWN_SEARCH(1,2), DRAGON(0,6), PLAYER_LOADING(0,2),
        PLAYER_SIMULATION(0,12), FORCED(0,15), PORTAL(300,15), ENDER_PEARL(40,14), UNKNOWN(1,18),
        PREGEN(0,2), FAR_VIEW(0,2);
        public final int timeout,flags;
        Type(int time,int mask){timeout=time;flags=mask;}
        public boolean flag(int flag){return (flags&flag)!=0;}
        public String id(){return (this==PREGEN||this==FAR_VIEW?"calcite:":"minecraft:")+name().toLowerCase(Locale.ROOT);}
    }
    public record Ticket(Type type,int level,long ticksLeft){
        public Ticket(Type type,int level){this(type,level,type.timeout);}
        String described(){return "Ticket["+type.id()+" "+level+"] with "+(type.timeout==0?"no timeout":ticksLeft+" ticks left ( out of"+type.timeout+")");}
    }
    public interface Listener{void changed(boolean simulation,long chunk,int level,boolean onlyDecreased);}
    private static final int PERSIST=1,LOAD=2,SIM=4,ACTIVE=8,UNLOADED=16,NONE=45;
    private static final class Table {
        final ChunkTickTable index;
        final Map<Long,ArrayList<Ticket>> values=new HashMap<>();
        Table(int capacity){index=new ChunkTickTable(capacity);}
        Table(Table prior){
            index=new ChunkTickTable(prior.index);
            prior.values.forEach((key,list)->values.put(key,new ArrayList<>(list)));
        }
        ArrayList<Ticket> ensure(long key){
            var list=values.get(key);if(list==null){index.put(key,0L);values.put(key,list=new ArrayList<>());}return list;
        }
        void remove(long key){index.remove(key);values.remove(key);}
        void clear(){index.clear();values.clear();}
    }
    private final Table active,inactive;
    private ChunkTickTable forced;
    private boolean dirty;
    private int activePregen;
    public boolean hasActivePregen(){return activePregen!=0;}
    private final Listener listener;
    public ChunkTickets(Listener listener){
        this.listener=Objects.requireNonNull(listener);
        active=new Table(8);inactive=new Table(32);forced=new ChunkTickTable();
    }
    private ChunkTickets(ChunkTickets prior){
        listener=(simulation,chunk,level,decreased)->{};
        active=new Table(prior.active);inactive=new Table(prior.inactive);forced=new ChunkTickTable(prior.forced);
        dirty=prior.dirty;activePregen=prior.activePregen;
    }
    public boolean dirty(){return dirty;}
    public void markSaved(){dirty=false;}
    public boolean hasTickets(){return !active.index.isEmpty();}
    public boolean hasTimedTickets(){
        return active.values.values().stream().flatMap(List::stream).anyMatch(t->t.type.timeout!=0);
    }
    public boolean keepsDimensionActive(){return active.values.values().stream().flatMap(List::stream).anyMatch(t->t.type.flag(ACTIVE));}
    public List<Long> chunks(boolean deactivated){return List.copyOf((deactivated?inactive:active).index.keySet());}
    public List<Long> forcedChunks(){return List.copyOf(forced.keySet());}
    public List<Ticket> tickets(long chunk,boolean deactivated){
        var list=(deactivated?inactive:active).values.get(chunk);return list==null?List.of():List.copyOf(list);
    }
    private static Ticket lowest(List<Ticket> list,int flag){
        Ticket best=null;if(list!=null)for(var t:list)if(t.type.flag(flag)&&(best==null||t.level<best.level))best=t;return best;
    }
    public int level(long key,boolean simulation){
        var t=lowest(active.values.get(key),simulation?SIM:LOAD);return t==null?NONE:t.level;
    }
    public String debug(long key,boolean simulation){
        var t=lowest(active.values.get(key),simulation?SIM:LOAD);return t==null?"no_ticket":t.described();
    }
    public boolean add(long key,Ticket ticket){
        var list=active.ensure(key);
        int prevSim=level(key,true),prevLoad=level(key,false);
        for(int i=0;i<list.size();i++){var t=list.get(i);if(t.type==ticket.type && t.level==ticket.level){
            list.set(i,new Ticket(t.type,t.level));dirty=true;return false;
        }}
        list.add(ticket);
        if(ticket.type==Type.PREGEN)activePregen++;
        if(ticket.type.flag(SIM)&&ticket.level<prevSim)listener.changed(true,key,ticket.level,true);
        if(ticket.type.flag(LOAD)&&ticket.level<prevLoad)listener.changed(false,key,ticket.level,true);
        if(ticket.type==Type.FORCED)forced.put(key,0L);
        dirty=true;return true;
    }
    public boolean remove(long key,Type type,int level){
        var list=active.values.get(key);if(list==null)return false;
        int i=0;for(;i<list.size();i++)if(list.get(i).type==type && list.get(i).level==level)break;
        if(i==list.size())return false;
        list.remove(i);if(type==Type.PREGEN)activePregen--;if(list.isEmpty())active.remove(key);
        if(type.flag(SIM))listener.changed(true,key,level(key,true),false);
        if(type.flag(LOAD))listener.changed(false,key,level(key,false),false);
        if(type==Type.FORCED)refreshForced();
        dirty=true;return true;
    }
    private void refreshForced(){
        var f=new ChunkTickTable();for(long k:active.index.keySet())for(var t:active.values.get(k))if(t.type==Type.FORCED){f.put(k,0L);break;}forced=f;
    }
    public boolean force(long key,boolean enabled){return enabled?add(key,new Ticket(Type.FORCED,31)):remove(key,Type.FORCED,31);}
    public void replaceLevel(int level,Type type){
        var found=new ArrayList<Map.Entry<Long,Ticket>>();
        for(long k:active.index.keySet())for(var t:active.values.get(k))if(t.type==type)found.add(Map.entry(k,t));
        for(var e:found){remove(e.getKey(),type,e.getValue().level);add(e.getKey(),new Ticket(type,level));}
    }
    public void purge(LongPredicate ready){removeIf(ready);dirty=true;}
    public void deactivate(){removeIf(null);}
    private void removeIf(LongPredicate ready){
        boolean refresh=false;
        var entries=active.index.entrySet().iterator();
        while(entries.hasNext()){
            long key=entries.next().getKey();var list=active.values.get(key);int lost=0;
            var it=list.listIterator();
            while(it.hasNext()){
                var t=it.next();
                if(ready!=null){
                    if(t.type.timeout==0 || !(t.type.flag(UNLOADED)||ready.test(key)))continue;
                    t=new Ticket(t.type,t.level,t.ticksLeft-1);
                    if(t.ticksLeft>=0){it.set(t);continue;}
                }else{
                    if(t.type==Type.UNKNOWN)continue;
                    inactive.ensure(key).add(t);
                }
                it.remove();if(t.type==Type.PREGEN)activePregen--;lost|=t.type.flags;if(t.type==Type.FORCED)refresh=true;
            }
            if(list.isEmpty()){entries.remove();active.values.remove(key);}
            if((lost&LOAD)!=0)listener.changed(false,key,level(key,false),false);
            if((lost&SIM)!=0)listener.changed(true,key,level(key,true),false);
            if(lost!=0)dirty=true;
        }
        if(refresh)refreshForced();
    }
    public void activate(){
        for(long k:inactive.index.keySet())for(var t:inactive.values.get(k))add(k,t);
        inactive.clear();
    }
    public void restore(long key,Ticket ticket){inactive.ensure(key).add(ticket);}
    public List<RegionLayout.Ticket> anchors(int dim){
        var out=new ArrayList<RegionLayout.Ticket>();
        for(long k:active.index.keySet()){
            int radius=-1;for(var t:active.values.get(k))
                if(t.type!=Type.PLAYER_SIMULATION&&t.type.flag(SIM)&&t.level<=32)radius=Math.max(radius,32-t.level);
            if(radius>=0)out.add(new RegionLayout.Ticket(dim,(int)k,(int)(k>>>32),radius));
        }
        return RegionLayout.normalize(out);
    }
    /** Opaque detached receipt of the actual active table's
     * ordinary terminal serialization. No listener, holder or live ticket
     * is deactivated. All other ticket kinds, including Unknown shadows,
     * remain on the pre-existing scalar terminal path. */
    public static final class ClosingPersistentSnapshot{
        private final NbtCodec.CompoundTag packed;
        private ClosingPersistentSnapshot(NbtCodec.CompoundTag packed){this.packed=packed;}
        public NbtCodec.CompoundTag packed(){return packed;}
    }
    public Optional<ClosingPersistentSnapshot> ordinaryClosingPersistentSnapshot(){
        if(active.index.isEmpty()||active.index.size()>16||!inactive.index.isEmpty())return Optional.empty();
        for(var list:active.values.values()){
            boolean forcedSeen=false,portalSeen=false;
            for(var t:list){
                if(t.type==Type.FORCED&&t.level==31&&t.ticksLeft==0&&!forcedSeen)forcedSeen=true;
                else if(t.type==Type.PORTAL&&t.level==30&&t.ticksLeft>=0&&t.ticksLeft<=300&&!portalSeen)portalSeen=true;
                else return Optional.empty();
            }
        }
        var detached=new ChunkTickets(this);
        detached.deactivate();
        return Optional.of(new ClosingPersistentSnapshot(detached.pack()));
    }

    public NbtCodec.CompoundTag pack(){
        var entries=new ArrayList<NbtCodec.Tag>();
        for(var table:List.of(active,inactive))for(long k:table.index.keySet())for(var t:table.values.get(k)){
            if(!t.type.flag(PERSIST))continue;
            var fields=new HashMap<String,NbtCodec.Tag>();
            fields.put("type",new NbtCodec.StringTag(t.type.id()));
            fields.put("level",new NbtCodec.IntTag(t.level));
            if(t.ticksLeft!=0)fields.put("ticks_left",new NbtCodec.LongTag(t.ticksLeft));
            fields.put("chunk_pos",new NbtCodec.IntArrayTag(new int[]{(int)k,(int)(k>>>32)}));
            entries.add(new NbtCodec.CompoundTag(fields));
        }
        return new NbtCodec.CompoundTag(entries.isEmpty()?Map.of():Map.of("tickets",new NbtCodec.ListTag(10,entries)));
    }
}
