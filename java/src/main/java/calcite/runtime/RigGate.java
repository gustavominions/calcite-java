package calcite.runtime;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;

/** Deterministic replay gateway from server/gate.calx. For rig sessions, not authentication. */
public final class RigGate {
    public static final long GIVE_UP_NS=10_000_000_000L,OBTAINED_EPOCH_MS=1_767_225_600_000L;
    public static final int SYNC_ROUNDS=100;
    public static final long WORK_CAP_NS=15_000_000_000L,WORK_CAPPED_NS=50_000_000L;
    private static final int TIME=id("set_time"),BATCH_END=id("chunk_batch_finished"),PAYLOAD=id("custom_payload");
    private static final byte[] TICK=marker("calcite:tick"),SYNC=marker("calcite:sync");
    private RigGate(){}
    private static int id(String name){return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);}
    private static byte[] marker(String name){return new PacketWriter().varInt(PAYLOAD).string(name,32767).toByteArray();}
    public static byte[] tickMarker(){return TICK.clone();}
    public static byte[] syncMarker(){return SYNC.clone();}
    public static boolean isMarker(byte[] frame){return Arrays.equals(frame,TICK)||Arrays.equals(frame,SYNC);}
    public static boolean gated(byte[] frame){return packetIs(frame,TIME)||packetIs(frame,BATCH_END)||isMarker(frame);}
    public static boolean packetIs(byte[] packet,int id){
        long v=0;for(int i=0;i<Math.min(5,packet.length);i++){int b=packet[i]&255;v|=(long)(b&127)<<(i*7);if((b&128)==0)return v==id;}return false;
    }
    public static String ackChannel(long read){return "calcite:ack/"+Long.toUnsignedString(read);}
    public static OptionalLong ack(String namespace,String path){
        if(!namespace.equals("calcite")||!path.startsWith("ack/")||path.length()==4||path.length()>22)return OptionalLong.empty();
        long n=0;for(int i=4;i<path.length();i++){char c=path.charAt(i);if(c<'0'||c>'9')return OptionalLong.empty();n=n*10+c-'0';}return OptionalLong.of(n);
    }
    public static String expectChannel(String name){return "calcite:expect/"+name.toLowerCase(Locale.ROOT);}
    public static Optional<String> expect(String namespace,String path){
        if(!namespace.equals("calcite")||!path.startsWith("expect/")||path.length()<=7||path.length()>23)return Optional.empty();
        String name=path.substring(7);
        for(char c:name.toCharArray())if(!(c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'))return Optional.empty();
        return Optional.of(name);
    }
    public record Decision(boolean held,String warning){}
    public static final class WorkGate{
        private boolean started,capped;private long since;
        public Decision held(boolean outstanding,long now){
            if(!outstanding)return new Decision(false,null);
            if(!started){started=true;since=now;return new Decision(true,null);}
            long cap=capped?WORK_CAPPED_NS:WORK_CAP_NS;
            if(now-since<cap)return new Decision(true,null);
            if(capped)return new Decision(false,null);
            capped=true;
            return new Decision(false,"the levels' chunk work didn't settle in 15000 ms; from now on a tick waits 50 ms for it at most");
        }
        public void ticked(){started=false;}
    }
}
