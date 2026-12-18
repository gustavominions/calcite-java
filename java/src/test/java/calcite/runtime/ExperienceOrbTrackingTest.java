package calcite.runtime;

import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PackedVelocity.Vec;
import calcite.world.ChunkPos;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static calcite.runtime.ExperienceOrbTracking.*;

public final class ExperienceOrbTrackingTest {
    private static final int ENTITY=301, TYPE=50;
    private static final UUID UUID_ORB=new UUID(3,4);
    private static final Values START=new Values((byte)16,true,2,7), DEFAULT=new Values((byte)0,false,0,0);
    private static final PlayerChunkView.View VIEW=new PlayerChunkView.View(new ChunkPos(0,0),3);
    private record Phase(String label,List<byte[]> packets) {}
    private static Pose pose(double x,double velocity,float yaw,boolean ground) {
        return new Pose(new Vec(x,63.75,.25),new Vec(velocity,0,0),yaw,0,ground);
    }
    private static Viewer view(double x,boolean alive) { return new Viewer(alive,x,.25,VIEW,100); }
    private static ChunkState state(Pose p, boolean active, boolean opening, boolean comingFull, boolean sent, boolean ready) {
        return new ChunkState(ChunkPos.containing(p.position().x(),p.position().z()),active,opening,comingFull,sent,ready);
    }
    private static ChunkState sent(Pose p) { return state(p,true,false,false,true,true); }

    private static List<Phase> scenario() throws Exception {
        var out=new ArrayList<Phase>();
        Pose p=pose(47.75,0,0,false);
        var tracker=new ExperienceOrbTracking(ENTITY,UUID_ORB,TYPE,p,START);
        Viewer edge=view(.25,true);
        out.add(new Phase("inaccessible",tracker.refresh(p,edge,state(p,false,false,false,false,true))));
        out.add(new Phase("opening",tracker.refresh(p,edge,state(p,true,true,false,false,true))));
        out.add(new Phase("ready-not-sent",tracker.refresh(p,edge,state(p,true,false,false,false,true))));
        out.add(new Phase("paired",tracker.refresh(p,edge,sent(p))));
        p=pose(47.875,.125,0,false);
        out.add(new Phase("first-motion",tracker.tick(new Tick(p,START,false,false,true,false,false,false,false),true)));
        p=pose(48.25,.125,0,false);
        out.add(new Phase("exact-boundary-next-chunk",tracker.refresh(p,edge,sent(p))));
        check(tracker.known(),"inclusive 48-block boundary remains known");
        out.add(new Phase("one-eighth-past",tracker.refresh(p,view(.125,true),sent(p))));
        check(!tracker.known(),"leaving horizontal range removes exactly once");
        p=pose(47.9375,.025,270,false);
        empty(tracker.refresh(p,view(-1,true),sent(p)),"unseen section update");
        out.add(new Phase("unseen-baseline",tracker.tick(new Tick(p,new Values((byte)0,true,0,9),
                true,true,true,false,false,false,false),false)));
        p=pose(48.25,.025,270,false);
        var returnPair=tracker.refresh(p,edge,sent(p));
        out.add(new Phase("paired-from-last-transmission",returnPair));
        var spawn=(PlayEntityPackets.Spawn)PlayEntityPackets.read(returnPair.get(1));
        check(spawn.position().x()==47.9375 && spawn.yaw()==(byte)192 && spawn.type()==TYPE,
                "pairing uses tracker base and packed angle, not new authoritative pose");
        var metadata=PlayEntityMetadata.read(returnPair.get(2));
        check(metadata.fields().size()==2 &&
                metadata.fields().getLast().equals(new PlayEntityMetadata.Field(8,new PlayEntityMetadata.IntegerField(1,9))),
                "unseen prior dirty values become non-default pairing data");
        p=pose(48.25,0,270,true);
        out.add(new Phase("land-and-reset-dirty",tracker.tick(new Tick(p,DEFAULT,false,false,true,false,false,true,false),false)));
        out.add(new Phase("temporarily-out-of-world",tracker.refresh(p,view(50,false),state(p,false,false,false,false,false))));
        check(tracker.known(),"not-in-world look neither pairs nor eagerly unpairs");
        out.add(new Phase("pending-again",tracker.refresh(p,edge,state(p,true,false,false,false,true))));
        out.add(new Phase("coming-full-unsent",tracker.refresh(p,edge,state(p,true,true,true,false,true))));
        out.add(new Phase("removed",tracker.remove()));
        empty(tracker.remove(),"idempotent remove");
        check(!tracker.known() && tracker.trackerRuns()==3,"post-removal membership and tracker phase count");
        return List.copyOf(out);
    }

    public static List<byte[]> emitFixture() throws Exception {
        return scenario().stream().flatMap(phase->phase.packets().stream()).toList();
    }

    public static void main(String[] args) throws Exception {
        var nativeLines=new ArrayList<String>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ExperienceOrbTrackingTest.class.getResourceAsStream("/wire/orb-view-779.txt")),StandardCharsets.US_ASCII))) {
            r.lines().forEach(nativeLines::add);
        }
        var javaLines=new ArrayList<String>(); int count=0;
        for(var phase:scenario()) {
            javaLines.add("["+phase.label()+"]");
            for(var p:phase.packets()) { javaLines.add(HexFormat.of().formatHex(p)); count++; }
        }
        check(nativeLines.size()==javaLines.size(),"native trace length: "+nativeLines.size()+" vs "+javaLines.size());
        for(int i=0;i<nativeLines.size();i++)
            check(nativeLines.get(i).equals(javaLines.get(i)),"native byte or phase mismatch at line "+i
                    +": "+nativeLines.get(i)+" vs "+javaLines.get(i));
        check(count==21,"whole tracked native clientbound trace");
        checkGates();
        checkTurns();
        System.out.println("ExperienceOrbTrackingTest: exact native orb crossing transcript ("+count+" bodies), visibility and tick boundaries");
    }

    private static void checkGates() throws Exception {
        Pose p=pose(9.25,0,0,false);
        var tracker=new ExperienceOrbTracking(ENTITY,UUID_ORB,TYPE,p,DEFAULT);
        var min=new PlayerChunkView.View(new ChunkPos(0,0),2);
        empty(tracker.refresh(p,new Viewer(true,-1,.25,min,10),sent(p)),"percent truncation to 9, not 9.6 blocks");
        empty(tracker.refresh(p,new Viewer(true,.25,1,min,10),sent(p)),"horizontal Euclidean, not square, 9 range");
        check(tracker.refresh(p,new Viewer(true,.25,.25,min,10),sent(p)).size()==3,"default metadata omitted");
        empty(tracker.refresh(p,view(.25,true),sent(p)),"no duplicate pairing");
        var wrong=new ChunkState(new ChunkPos(1,0),true,false,false,true,true);
        fails(IllegalArgumentException.class,()->tracker.refresh(p,view(.25,true),wrong));
        fails(IllegalArgumentException.class,()->tracker.tick(Tick.unchanged(pose(16,0,0,false),DEFAULT),true));
        fails(IllegalArgumentException.class,()->new Pose(new Vec(Double.NaN,0,0),new Vec(0,0,0),0,0,false));
        var failure=new AtomicReference<Throwable>();
        var other=new Thread(()->{
            try { tracker.known(); } catch(Throwable e) { failure.set(e); }
        });
        other.start(); other.join();
        check(failure.get() instanceof IllegalStateException,"world-owner thread guard");
        check(tracker.remove().size()==1,"remove sends exactly once to known viewer");
        fails(IllegalStateException.class,()->tracker.refresh(p,view(.25,true),sent(p)));
        var far=new ExperienceOrbTracking(ENTITY,UUID_ORB,TYPE,pose(-45,0,0,false),DEFAULT);
        Pose neg=pose(-45,0,0,false);
        empty(far.refresh(neg,view(0,true),state(neg,true,true,false,true,true)),"opening blocks even an already-sent chunk");
        var outside=new Viewer(true,-45,.25,min,100);
        check(!outside.view().sees(new ChunkPos(-5,0)),"geometric view negative control");
        // Sent takes precedence over readiness, but must not bypass an inaccessible level chunk.
        check(far.refresh(neg,view(0,true),state(neg,true,false,false,true,true)).size()==3,"sent-ready gate");
        check(far.refresh(neg,view(0,true),state(neg,false,false,false,true,true)).size()==1,"inaccessible overriding sent");
        check(far.refresh(neg,view(0,true),state(neg,true,false,false,false,false)).size()==3,"unsent unready in view still pairs");
    }

    private static void checkTurns() throws Exception {
        Pose p=pose(2,0,0,false);
        Viewer viewer=view(.25,true);
        var tracker=new ExperienceOrbTracking(ENTITY,UUID_ORB,TYPE,p,DEFAULT);
        tracker.refresh(p,viewer,sent(p));
        empty(tracker.tick(Tick.unchanged(p,DEFAULT),false),"not ticking and no reasons");
        check(tracker.trackerRuns()==0,"skipped tick doesn't advance interval");
        check(tracker.tick(Tick.unchanged(p,DEFAULT),true).size()==1,"first cadence stationary delta");
        for(int i=1;i<60;i++) empty(tracker.tick(Tick.unchanged(p,DEFAULT),true),"plain static interval "+i);
        check(tracker.tick(Tick.unchanged(p,DEFAULT),true).size()==1,"60-run stationary reminder");
        Pose edge=pose(10,1,90,false); // +8 blocks = 32768 quantized: must use absolute, not wrap.
        var abs=tracker.tick(new Tick(edge,DEFAULT,false,false,false,true,true,false,false),false);
        check(abs.size()==2 && PlayEntityPackets.read(abs.getFirst()) instanceof PlayEntityPackets.Velocity
                && PlayEntityPackets.read(abs.getLast()) instanceof PlayEntityPackets.Sync,"motion before large absolute position");
        Pose tiny=pose(10,1,90.1f,false);
        empty(tracker.tick(new Tick(tiny,DEFAULT,false,false,false,true,false,false,false),false),
                "sub-byte turn doesn't send rotation");
        Pose turned=pose(10,1,92,false);
        var rot=tracker.tick(new Tick(turned,DEFAULT,false,false,false,true,false,false,false),false);
        check(rot.size()==1 && PlayEntityPackets.read(rot.getFirst()) instanceof PlayEntityPackets.Rotation,
                "quantized rotation-only packet");
        var explicit=tracker.tick(new Tick(turned,DEFAULT,true,false,false,false,false,false,false),true);
        check(explicit.size()==1 && PlayEntityMetadata.read(explicit.getFirst()).fields().getFirst().slot()==0,
                "explicit dirty can resend value already tracked");
    }

    @FunctionalInterface private interface Run { void go() throws Exception; }
    private static void fails(Class<? extends Throwable> expected,Run f) throws Exception {
        try { f.go(); } catch(Throwable e) { if(expected.isInstance(e)) return; throw e; }
        throw new AssertionError("malformed tracker state accepted: "+expected);
    }
    private static void empty(List<byte[]> output,String msg) { check(output.isEmpty(),msg); }
    private static void check(boolean condition,String msg) { if(!condition) throw new AssertionError(msg); }
}
