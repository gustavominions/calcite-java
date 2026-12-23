package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Trusted read-only identity snapshots. No authentication, UUID generation, cache refresh or I/O. */
public final class CalciteV1PlayerView {
    static final int PLAYER_KIND = 1;
    static final int INFO_BYTES = 88;
    private static final long FIRST_CACHED = 0x8000_0000L, LAST_INDEX = 0xffff_ffffL;

    /** Owner-confined lookup, invoked only during a region callback. */
    @FunctionalInterface public interface EntityLookup { EntityLoan find(long handle); }
    public record Box(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        boolean valid(){
            return minX<=maxX&&minY<=maxY&&minZ<=maxZ
                    &&((long)(maxX>>4)-(minX>>4)+1)*((long)(maxZ>>4)-(minZ>>4)+1)<=1024;
        }
        public boolean contains(double x,double y,double z){
            int bx=(int)Math.floor(x),by=(int)Math.floor(y),bz=(int)Math.floor(z);
            return bx>=minX&&bx<=maxX&&by>=minY&&by<=maxY&&bz>=minZ&&bz<=maxZ;
        }
    }
    /** Null when the level cannot lend its residents during this callback; empty means genuinely empty. */
    @FunctionalInterface public interface EntityQuery { List<CalciteV1EntitySnapshot> inBox(long world,Box box); }

    public record EntityLoan(long region,long world,CalciteV1EntitySnapshot snapshot,
                             java.util.function.Supplier<calcite.wire.NbtCodec.CompoundTag> saved) {
        public EntityLoan { Objects.requireNonNull(snapshot); }
        public EntityLoan(long region,long world,CalciteV1EntitySnapshot snapshot){this(region,world,snapshot,null);}
    }

    public record Identity(long handle, String name, UUID uuid) {
        public Identity {
            if (!new CalciteV1.Handle(handle).isKind(PLAYER_KIND)) throw new IllegalArgumentException("not a player handle");
            Objects.requireNonNull(name);
            Objects.requireNonNull(uuid);
        }
    }

    public record PermissionSubject(long handle, UUID uuid, CalciteV1AdmissionView.Location location, int mode) {
        public PermissionSubject { Objects.requireNonNull(uuid); }
        public PermissionSubject(long handle, UUID uuid) { this(handle, uuid, null, 0); }
    }

    /** Fallback entry in the fixed ASCII slot, preserved if the forwarded display name doesn't fit. */
    public record WireName(byte[] bytes, int used) {
        public WireName {
            if (bytes.length > 16 || used < 0 || used > bytes.length) throw new IllegalArgumentException("invalid wire-name width");
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    public record Player(Identity identity, long world, double x, double y, double z,
                         int gameMode, int pingMillis, WireName fallback, int reserved, long region, float yaw, float pitch,
                         String locale, boolean departing, int food, float saturation, int selectedSlot, CalciteV1AdmissionView.Net connection) {
        public Player(Identity identity,long world,double x,double y,double z,int gameMode,int pingMillis,WireName fallback,
                      int reserved,long region,float yaw,float pitch,String locale,boolean departing,int food,float saturation,int selectedSlot){
            this(identity,world,x,y,z,gameMode,pingMillis,fallback,reserved,region,yaw,pitch,locale,departing,food,saturation,selectedSlot,null);
        }
        public Player {
            Objects.requireNonNull(identity); Objects.requireNonNull(fallback); Objects.requireNonNull(locale);
            if(connection!=null&&connection.protocolState()!=CalciteV1AdmissionView.PLAY)
                throw new IllegalArgumentException("player connection is not in play");
        }
        public Player(Identity identity, long world, double x, double y, double z,
                      int gameMode, int pingMillis, WireName fallback, int reserved, long region, float yaw, float pitch,
                      String locale, boolean departing) {
            this(identity, world, x, y, z, gameMode, pingMillis, fallback, reserved, region, yaw, pitch,
                    locale, departing, -1, 0, -1);
        }
        public Player(Identity identity, long world, double x, double y, double z,
                      int gameMode, int pingMillis, WireName fallback, int reserved) {
            this(identity, world, x, y, z, gameMode, pingMillis, fallback, reserved, 0, 0, 0, "", false);
        }
        CalciteV1AdmissionView.Location location() {
            return new CalciteV1AdmissionView.Location(world, x, y, z, yaw, pitch);
        }
    }

    public record Cached(long index, String name, UUID uuid) {
        public Cached {
            if (index < FIRST_CACHED || index > LAST_INDEX) throw new IllegalArgumentException("not a cached profile index");
            Objects.requireNonNull(name);
            Objects.requireNonNull(uuid);
        }
        long handle() { return CalciteV1.Handle.make(PLAYER_KIND, index, 1).raw(); }
        Identity identity() { return new Identity(handle(), name, uuid); }
    }

    private record Directory(List<Player> players, Map<Long, Player> handles,
                             Map<String, Identity> names, Map<UUID, Identity> uuids,
                             Map<Long, Identity> cached) {
        static Directory capture(List<Player> entries, List<Cached> profiles) {
            if (entries == null) return null;
            var handles = new HashMap<Long, Player>();
            var names = new HashMap<String, Identity>();
            var uuids = new HashMap<UUID, Identity>();
            for (var entry : entries) {
                var p = entry.identity();
                handles.putIfAbsent(p.handle(), entry);
                names.putIfAbsent(fold(p.name()), p);
                uuids.putIfAbsent(p.uuid(), p);
            }
            var cached = new HashMap<Long, Identity>();
            for (var profile : profiles) {
                var id = profile.identity();
                if (cached.putIfAbsent(id.handle(), id) != null) throw new IllegalArgumentException("duplicate cached index");
                names.putIfAbsent(fold(id.name()), id);
                uuids.putIfAbsent(id.uuid(), id);
            }
            return new Directory(List.copyOf(entries), Map.copyOf(handles), Map.copyOf(names), Map.copyOf(uuids), Map.copyOf(cached));
        }
    }

    private final Directory tick;
    private final Directory net;
    private final Identity configuring;
    private final PermissionSubject permission;
    private final EntityLookup entities;
    private final EntityQuery query;

    /** Null player lists are unavailable views, distinct from a published empty directory. */
    public CalciteV1PlayerView(List<Player> tick, List<Cached> tickCache,
                              List<Player> net, List<Cached> netCache, Identity configuring, PermissionSubject permission) {
        this(tick,tickCache,net,netCache,configuring,permission,null);
    }
    public CalciteV1PlayerView(List<Player> tick, List<Cached> tickCache,
                              List<Player> net, List<Cached> netCache, Identity configuring, PermissionSubject permission,
                              EntityLookup entities) {
        this(tick,tickCache,net,netCache,configuring,permission,entities,null);
    }
    public CalciteV1PlayerView(List<Player> tick,List<Cached> tickCache,List<Player> net,List<Cached> netCache,
                              Identity configuring,PermissionSubject permission,EntityLookup entities,EntityQuery query) {
        this.query=query;
        this.tick = permission == null ? Directory.capture(tick, tickCache) : null;
        this.net = permission == null ? Directory.capture(net, netCache) : null;
        this.configuring = configuring;
        this.permission = permission;
        this.entities=entities;
    }

    CalciteV1AdmissionView.Net connection(int scope,long handle){
        var directory=directory(scope);
        if(directory==null||new CalciteV1.Handle(handle).generation()==0)return null;
        for(var player:directory.players()){
            var net=player.connection();
            if(!player.departing()&&net!=null&&net.liveConnection()==handle&&net.state()!=null&&net.state().live())return net;
        }
        return null;
    }

    static boolean playerEntityHandle(CalciteV1.Handle handle) {
        return handle.isKind(2) && handle.index() < FIRST_CACHED;
    }

    List<CalciteV1EntitySnapshot> entitiesInBox(long world,Box box,CalciteV1AdmissionView.Region region){
        if(query==null)return null;
        var residents=query.inBox(world,box);
        if(residents==null)return null;
        var out=new java.util.ArrayList<CalciteV1EntitySnapshot>();
        if(tick!=null)for(var p:tick.players())if(!p.departing()&&region.owns(p)&&box.contains(p.x(),p.y(),p.z())){
            var live=entity(CalciteV1AdmissionView.kindOf(p.identity().handle(),2));
            if(live!=null&&region.owns(live))out.add(live.snapshot());
        }
        out.addAll(residents);
        return out;
    }

    boolean hasEntities(){return entities!=null;}
    EntityLoan entity(long raw){return entities==null?null:entities.find(raw);}

    boolean available(int scope) { return directory(scope) != null; }

    long byName(int scope, String name) {
        var p = directory(scope).names().get(fold(name));
        return p == null ? 0 : p.handle();
    }

    long byUuid(int scope, UUID uuid) {
        var p = directory(scope).uuids().get(uuid);
        return p == null ? 0 : p.handle();
    }

    boolean online(int scope, long raw) { return directory(scope).handles().containsKey(raw); }
    PermissionSubject permission() { return permission; }

    boolean isNetSubject(int scope, long raw) {
        return scope == CalciteV1.Scope.NET.code() && configuring != null && configuring.handle() == raw;
    }

    Player session(int scope, long raw) {
        var dir = directory(scope);
        return dir == null ? null : dir.handles().get(raw);
    }

    String name(int scope, CalciteV1.Handle handle) {
        var identity = identity(scope, handle);
        return identity == null ? null : identity.name();
    }

    UUID uuid(int scope, CalciteV1.Handle handle) {
        if (permission != null) return permission.handle() == handle.raw() ? permission.uuid() : null;
        var identity = identity(scope, handle);
        return identity == null ? null : identity.uuid();
    }

    byte[] records(int scope) {
        var players = directory(scope).players();
        var buf = ByteBuffer.allocate(Math.multiplyExact(players.size(), INFO_BYTES)).order(ByteOrder.LITTLE_ENDIAN);
        for (var p : players) {
            var id = p.identity();
            buf.putLong(id.handle()).putLong(p.world()).putLong(id.uuid().getMostSignificantBits()).putLong(id.uuid().getLeastSignificantBits());
            buf.putLong(Double.doubleToRawLongBits(p.x())).putLong(Double.doubleToRawLongBits(p.y())).putLong(Double.doubleToRawLongBits(p.z()));
            buf.putInt(p.gameMode()).putInt(p.pingMillis());
            byte[] ascii = asciiName(id.name());
            if (ascii == null) putName(buf, p.fallback().bytes, p.fallback().used());
            else putName(buf, ascii, ascii.length);
            buf.putInt(p.reserved());
        }
        return buf.array();
    }

    private Identity identity(int scope, CalciteV1.Handle handle) {
        if (isNetSubject(scope, handle.raw())) return configuring;
        var dir = directory(scope);
        if (dir == null) return null;
        if (handle.index() >= FIRST_CACHED && handle.generation() == 1) return dir.cached().get(handle.raw());
        var session = dir.handles().get(handle.raw());
        return session == null ? null : session.identity();
    }

    private Directory directory(int scope) { return scope == CalciteV1.Scope.NET.code() ? net : tick; }

    private static String fold(String name) { return name.toLowerCase(Locale.ROOT); }
    private static byte[] asciiName(String name) {
        if (name.length() > 16) return null;
        var out = new byte[name.length()];
        for (int i = 0; i < name.length(); i++) {
            if (name.charAt(i) > 127) return null;
            out[i] = (byte) name.charAt(i);
        }
        return out;
    }
    private static void putName(ByteBuffer buf, byte[] bytes, int used) {
        buf.putInt(used).put(bytes);
        for (int i = bytes.length; i < 16; i++) buf.put((byte) 0);
    }
}
