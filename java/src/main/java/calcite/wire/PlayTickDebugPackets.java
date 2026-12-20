package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

public final class PlayTickDebugPackets {
    public static final int SUBSCRIPTION_REQUEST=id(SERVERBOUND,"debug_subscription_request");
    private static final int SAMPLE=id(CLIENTBOUND,"debug_sample");
    private PlayTickDebugPackets() {}

    /** Validate all pinned 779 subscription IDs, but ask the runtime only for the tick-time chart. */
    public static boolean requestsTickTime(byte[] packet)throws ProtocolException {
        var r=expect(packet,SUBSCRIPTION_REQUEST);
        int count=count(r,32,1);
        boolean tickTime=false;
        for(int i=0;i<count;i++){
            int subscription=r.varInt();
            if(subscription<0||subscription>=16)throw new ProtocolException("unknown debug subscription "+subscription);
            tickTime|=subscription==0;
        }
        r.finish();
        return tickTime;
    }

    public static byte[] writeSample(long full,long work) {
        if(full<0||work<0||work>full)throw new IllegalArgumentException("invalid debug tick sample");
        return new PacketWriter(36).varInt(SAMPLE).varInt(4).i64(full).i64(work).i64(0).i64(full-work)
                .varInt(0).toByteArray();
    }
}
