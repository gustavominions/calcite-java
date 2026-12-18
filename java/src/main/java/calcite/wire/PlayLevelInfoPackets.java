package calcite.wire;

import calcite.world.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** World metadata sent after tab-list initialization, before the first chunk batch. */
public final class PlayLevelInfoPackets {
    private static final int BORDER=id(CLIENTBOUND,"initialize_border"), TIME=id(CLIENTBOUND,"set_time");
    private static final int SPAWN=id(CLIENTBOUND,"set_default_spawn_position"), GAME=id(CLIENTBOUND,"game_event");
    private static final int STATE=id(CLIENTBOUND,"ticking_state"), STEP=id(CLIENTBOUND,"ticking_step");
    private static final int EFFECTS=id(CLIENTBOUND,"post_effects"), INVENTORY=id(CLIENTBOUND,"container_set_content");
    private static final int MAX_ENTRIES=65536;
    private PlayLevelInfoPackets() {}
    public record Border(double x,double z,double oldSize,double newSize,long lerpMs,
                         int absoluteMaxSize,int warningBlocks,int warningTime) {}
    public record Clock(int id,long totalTicks,float partial,float rate) {}
    public record Time(long gameTime,List<Clock> clocks) {
        public Time { clocks=List.copyOf(clocks); }
    }
    public record Spawn(PlayJoinPackets.GlobalPos pos,float yaw,float pitch) {
        public Spawn { Objects.requireNonNull(pos); }
    }
    public record GameEvent(int event,float value) {}
    public record TickingState(float rate,boolean frozen) {}

    /** Unmodified component patch only, like the registry-neutral SentStack.read in Calcite. */
    public record Stack(int count,int item) {
        public Stack { if (count<0 || count==0 && item!=0) throw new IllegalArgumentException("bad stack"); }
        public static Stack empty() { return new Stack(0,0); }
    }
    public record Content(int container,int state,List<Stack> slots,Stack carried) {
        public Content { slots=List.copyOf(slots); Objects.requireNonNull(carried); }
    }

    public static byte[] writeBorder(Border b) {
        return new PacketWriter().varInt(BORDER).f64(b.x()).f64(b.z()).f64(b.oldSize()).f64(b.newSize()).varLong(b.lerpMs())
                .varInt(b.absoluteMaxSize()).varInt(b.warningBlocks()).varInt(b.warningTime()).toByteArray();
    }
    public static Border readBorder(byte[] p) throws ProtocolException {
        var r=expect(p,BORDER); var v=new Border(r.f64(),r.f64(),r.f64(),r.f64(),r.varLong(),r.varInt(),r.varInt(),r.varInt());
        r.finish(); return v;
    }
    public static byte[] writeTime(Time v) throws ProtocolException {
        var w=new PacketWriter().varInt(TIME).i64(v.gameTime()).varInt(boundedCount(v.clocks()));
        for (var c : v.clocks()) w.varInt(c.id()).varLong(c.totalTicks()).f32(c.partial()).f32(c.rate());
        return finish(w);
    }
    public static Time readTime(byte[] p) throws ProtocolException {
        var r=expect(p,TIME); long age=r.i64(); int n=count(r,MAX_ENTRIES,10);
        var clocks=new ArrayList<Clock>(Math.min(n,256));
        for (int i=0;i<n;i++) clocks.add(new Clock(r.varInt(),r.varLong(),r.f32(),r.f32()));
        r.finish(); return new Time(age,clocks);
    }
    public static byte[] writeSpawn(Spawn v) throws ProtocolException {
        var w=new PacketWriter().varInt(SPAWN); identifier(w,v.pos().dimension());
        return w.i64(v.pos().pos().pack()).f32(v.yaw()).f32(v.pitch()).toByteArray();
    }
    public static Spawn readSpawn(byte[] p) throws ProtocolException {
        var r=expect(p,SPAWN);
        var v=new Spawn(new PlayJoinPackets.GlobalPos(ConfigurationPackets.id(r.string(MAX_STRING)),BlockPos.unpack(r.i64())),
                r.f32(),r.f32());
        r.finish(); return v;
    }
    public static byte[] writeGameEvent(GameEvent v) {
        return new PacketWriter(6).varInt(GAME).u8(v.event()).f32(v.value()).toByteArray();
    }
    public static GameEvent readGameEvent(byte[] p) throws ProtocolException {
        var r=expect(p,GAME); var v=new GameEvent(r.u8(),r.f32()); r.finish(); return v;
    }
    public static byte[] writeTickingState(TickingState v) {
        return new PacketWriter(6).varInt(STATE).f32(v.rate()).bool(v.frozen()).toByteArray();
    }
    public static TickingState readTickingState(byte[] p) throws ProtocolException {
        var r=expect(p,STATE); var v=new TickingState(r.f32(),r.bool()); r.finish(); return v;
    }
    public static byte[] writeTickingStep(int steps) {
        return new PacketWriter(7).varInt(STEP).varInt(steps).toByteArray();
    }
    public static int readTickingStep(byte[] p) throws ProtocolException {
        var r=expect(p,STEP); int v=r.varInt(); r.finish(); return v;
    }
    public static byte[] writePostEffects(List<String> effects) throws ProtocolException {
        var w=new PacketWriter().varInt(EFFECTS).varInt(boundedCount(effects));
        for (String e : effects) {
            identifier(w,e);
            if (w.size()>MAX_PAYLOAD) throw new ProtocolException("effects exceed wire budget");
        }
        return finish(w);
    }
    public static List<String> readPostEffects(byte[] p) throws ProtocolException {
        var r=expect(p,EFFECTS); int n=count(r,MAX_ENTRIES,1); var v=new ArrayList<String>(Math.min(n,256));
        for(int i=0;i<n;i++) v.add(ConfigurationPackets.id(r.string(MAX_STRING)));
        r.finish(); return List.copyOf(v);
    }
    public static byte[] writeContent(Content v) throws ProtocolException {
        var w=new PacketWriter().varInt(INVENTORY).varInt(v.container()).varInt(v.state()).varInt(boundedCount(v.slots()));
        for (var stack : v.slots()) stack(w,stack);
        stack(w,v.carried()); return finish(w);
    }
    public static Content readContent(byte[] p) throws ProtocolException {
        var r=expect(p,INVENTORY); int container=r.varInt(), state=r.varInt(), n=count(r,MAX_ENTRIES,1);
        var slots=new ArrayList<Stack>(Math.min(n,256));
        for(int i=0;i<n;i++) slots.add(stack(r));
        var v=new Content(container,state,slots,stack(r)); r.finish(); return v;
    }
    private static void stack(PacketWriter w,Stack s) {
        w.varInt(s.count());
        if (s.count()>0) w.varInt(s.item()).varInt(0).varInt(0);
    }
    private static Stack stack(PacketReader r) throws ProtocolException {
        int count=r.varInt();
        if(count<=0) return Stack.empty();
        int item=r.varInt(), added=r.varInt(), removed=r.varInt();
        if(added!=0||removed!=0) throw new ProtocolException("a stack's components are read with the registries, by ItemStack.read");
        return new Stack(count,item);
    }
    private static void identifier(PacketWriter w,String name) throws ProtocolException {
        String id=ConfigurationPackets.id(name);
        if(id.length()>MAX_STRING) throw new ProtocolException("identifier exceeds wire budget");
        w.string(id,MAX_STRING);
    }
    private static int boundedCount(List<?> values) throws ProtocolException {
        if(values.size()>MAX_ENTRIES) throw new ProtocolException("level packet list exceeds wire budget");
        return values.size();
    }
}
