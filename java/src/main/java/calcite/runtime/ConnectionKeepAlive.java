package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Pinned Calcite server/network.calx keepConnectionAlive and handleKeepAlive.
 * Calls must be serialized by the connection's coordinator. All time units are recorded monotonic
 * milliseconds; source "challenge" is the send-time value, not a credential or random token.
 */
public final class ConnectionKeepAlive {
    public static final long PERIOD_MILLIS=15_000;
    public static final String TIMEOUT_TRANSLATION="disconnect.timeout";
    public enum Kind{ NONE, CHALLENGE, TIMEOUT }
    public record Decision(Kind kind,long challenge){
        public static Decision idle(){return new Decision(Kind.NONE,0);}
        public static Decision timeout(){return new Decision(Kind.TIMEOUT,0);}
    }
    public record Snapshot(long challenge,long age,boolean pending,int latency) {}

    private long last;
    private boolean pending,ended;
    private OptionalLong closedAt=OptionalLong.empty(),oldChallenge=OptionalLong.empty();
    private int latency;
    public ConnectionKeepAlive(long listenerBegan){this(listenerBegan,0);}
    public ConnectionKeepAlive(long listenerBegan,int latency){last=listenerBegan;this.latency=latency;}
    /** Next decision while the listener waits for input; it has no work before this instant. */
    public long millisUntilCheck(long now){
        long age=now-last;
        if(!pending&&closedAt.isPresent())age=Math.min(age,now-closedAt.getAsLong());
        return Math.max(0,PERIOD_MILLIS-age);
    }
    public int latencyMillis(){return latency;}
    public boolean pending(){return pending;}
    public boolean timedOut(){return ended;}

    /** FinishConfiguration starts a new close-deadline but keeps any existing timer/challenge. */
    public void configurationFinished(long now){closedAt=OptionalLong.of(now);}
    /** StartConfiguration sent from Play closes the old listener and resets its challenge timer. */
    public void reconfigure(long now){
        closedAt=OptionalLong.of(now);last=now;pending=false;
    }
    /** New Play/Configuration listener starts its own timer; measured latency carries over. */
    public void openListener(long now){
        last=now;pending=false;closedAt=OptionalLong.empty();
    }
    public Decision tick(long now){
        if(ended)return Decision.timeout();
        if(now-last<PERIOD_MILLIS)return Decision.idle();
        if(pending||closedAt.isPresent()&&now-closedAt.getAsLong()>=PERIOD_MILLIS){ended=true;return Decision.timeout();}
        if(closedAt.isPresent())return Decision.idle();
        pending=true;last=now;
        return new Decision(Kind.CHALLENGE,now);
    }
    public boolean answer(long challenge,long now){
        if(ended)return false;
        boolean carried=oldChallenge.isPresent()&&oldChallenge.getAsLong()==challenge;
        oldChallenge=OptionalLong.empty();
        if(pending&&(challenge==last||carried)){
            int sample=(int)(now-last);
            latency=(latency*3+sample)/4; // JVM int overflow and truncation, same as source.
            pending=false;return true;
        }
        ended=true;return false;
    }
    public Snapshot handoff(long now){
        return new Snapshot(last,now-last,pending,latency);
    }
    public static ConnectionKeepAlive adopt(long now,Snapshot handed){
        Objects.requireNonNull(handed);
        var x=new ConnectionKeepAlive(now-handed.age);x.latency=handed.latency;x.pending=handed.pending;
        if(x.pending)x.oldChallenge=OptionalLong.of(handed.challenge);
        return x;
    }
    private static int packetId(MinecraftProtocol.State phase,PacketRegistry.Direction direction){
        if(phase!=MinecraftProtocol.State.PLAY&&phase!=MinecraftProtocol.State.CONFIGURATION)
            throw new IllegalArgumentException("keep-alive only exists in configuration and play");
        return PacketRegistry.id(phase,direction,"keep_alive");
    }
    /** Includes the packet ID but not compression/encryption or TCP frame length. */
    public static byte[] packet(MinecraftProtocol.State phase,PacketRegistry.Direction direction,long challenge){
        return new PacketWriter(9).varInt(packetId(phase,direction)).i64(challenge).toByteArray();
    }
    public static long challenge(MinecraftProtocol.State phase,PacketRegistry.Direction direction,byte[] packet)throws ProtocolException{
        var reader=new PacketReader(packet);
        if(reader.varInt()!=packetId(phase,direction))throw new ProtocolException("unexpected keep-alive packet ID");
        long value=reader.i64();reader.finish();return value;
    }
}
