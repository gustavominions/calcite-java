package calcite.world;

import calcite.plugin.*;
import calcite.wire.NbtCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/** Drives both owner spellings through live ABI join/quit callbacks. */
final class PlayerEntityRecordFixture {
    private final boolean restart;
    private final Set<String> seen = new HashSet<>();
    private final Set<Long> retired = new HashSet<>();
    private final Map<Long,Long> active = new HashMap<>();
    private int joins;
    PlayerEntityRecordFixture(boolean restart) { this.restart = restart; }
    int joins() { return joins; }

    CalciteV1CohortRuntime.Module module() {
        return new CalciteV1CohortRuntime.Module("record-alias",17,1,()->new CalciteV1PluginRuntime.Module() {
            public int abiVersion() { return 0x10001; }
            public void close() {}
            public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api) {
                eq(0,api.dispatch(74,t,new byte[8],3,1,0));
                return api.dispatch(74,t,new byte[8],4,1,0);
            }
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api) throws Exception {
                var mem = new byte[Math.max(256,length)];
                eq(length,api.dispatch(6,t,mem,0,length));
                var event = (NbtCodec.CompoundTag)NbtCodec.readNetwork(Arrays.copyOf(mem,length));
                long p = ((NbtCodec.LongTag)event.children().get("player")).value();
                mem[0] = 'k';
                if (target==4) {
                    long e = active.remove(p);
                    eq(0,api.dispatch(87,t,mem,2,e,0,0,1));
                    eq(0,api.dispatch(85,t,mem,1,p,0,0,1,32,64));
                    retired.add(e);
                    return -10; // the next login must recover the saved record
                }
                eq(0,api.dispatch(144,t,mem,p,8));
                long e = ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(8);
                for (long gone : retired) eq(-3,api.dispatch(85,t,mem,2,gone,0,0,1,32,64));
                eq(-2,api.dispatch(85,t,mem,2,p,0,0,1,32,64));
                eq(-3,api.dispatch(85,t,mem,2,e^(1L<<32),0,0,1,32,64));
                eq(-3,api.dispatch(85,t,mem,2,CalciteV1.Handle.make(2,0x8000_0000L,1).raw(),0,0,1,32,64));
                eq(16,api.dispatch(28,t,mem,p,8,16));
                byte[] uuid = Arrays.copyOfRange(mem,8,24);
                var value = NbtCodec.writeNetwork(new NbtCodec.CompoundTag(Map.of("id",new NbtCodec.ByteArrayTag(uuid))));
                boolean first = seen.add(HexFormat.of().formatHex(uuid));
                int got = api.dispatch(85,t,mem,2,e,0,0,1,32,64);
                eq(restart||!first ? value.length : 0,got);
                if (got != 0 && !Arrays.equals(value,0,got,mem,32,32+got)) throw new AssertionError("wrong player");
                eq(0,api.dispatch(85,t,mem,2,e,1,0,1,32,64));
                System.arraycopy(value,0,mem,32,value.length);
                eq(0,api.dispatch(86,t,mem,2,e,0,0,1,32,value.length));
                eq(value.length,api.dispatch(85,t,mem,1,p,0,0,1,32,64));
                eq(0,api.dispatch(86,t,mem,1,p,1,0,1,32,value.length));
                eq(value.length,api.dispatch(85,t,mem,2,e,1,0,1,32,64));
                active.put(p,e);
                joins++;
                return 0;
            }
        });
    }
    private static void eq(long want,long actual) {
        if (want != actual) throw new AssertionError("record alias: wanted "+want+", got "+actual);
    }
}
