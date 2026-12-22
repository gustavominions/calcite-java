package calcite.runtime;

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.Vec3;
import calcite.plugin.*;
import calcite.world.ChunkPos;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class StockPluginChunkRecordsTest {
    private static final String OVER = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final ChunkPos POS = new ChunkPos(-2,3);
    private static final byte[] VALUE = {10,3,0,1,'n',0,0,0,7,0};
    private static final long OW = CalciteV1.Handle.make(3,0,1).raw(), NW = CalciteV1.Handle.make(3,1,1).raw();
    private static void eq(long want,long got) {
        if (got != want) throw new AssertionError("expected " + want + ", got " + got);
    }

    private static final class Keeper implements CalciteV1PluginRuntime.Module {
        private int step,calls,globals;
        private long savedHandle;
        public int abiVersion() { return 0x10001; }
        public void close() {}
        public int onLoad(CalciteV1.ContextToken t, CalciteV1Core api) {
            byte[] mem = new byte[8];
            eq(0,api.dispatch(74,t,mem,23,1,0));
            return api.dispatch(74,t,mem,39,1,0);
        }
        public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api) {
            byte[] mem = new byte[64]; mem[0]='v';
            if (target == 39) {
                if (savedHandle != 0) {
                    eq(-3,api.dispatch(85,t,mem,3,savedHandle,1,0,1,32,16));
                    eq(CalciteV1.WRONG_SCOPE,api.dispatch(66,t,mem,OW,POS.x(),POS.z(),8));
                    globals++;
                }
                return 0;
            }
            calls++;
            long world = step == 2 ? NW : OW;
            byte[] name = (step == 2 ? NETHER : OVER).getBytes(StandardCharsets.UTF_8);
            System.arraycopy(name,0,mem,16,name.length);
            eq(0,api.dispatch(51,t,mem,16,name.length,8));
            eq(world,ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(8));
            eq(-11,api.dispatch(66,t,mem,world == OW ? NW : OW,POS.x(),POS.z(),8));
            eq(-9,api.dispatch(66,t,mem,world,500,500,8));
            if (step == 3) {
                eq(-9,api.dispatch(66,t,mem,OW,POS.x(),POS.z(),8));
                eq(-3,api.dispatch(85,t,mem,3,savedHandle,1,0,1,32,16));
                return 0;
            }
            eq(0,api.dispatch(66,t,mem,world,POS.x(),POS.z(),8));
            long h = ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(8);
            if (step == 0) {
                savedHandle = h;
                System.arraycopy(VALUE,0,mem,32,VALUE.length);
                for (int life=0;life<=1;life++) eq(0,api.dispatch(86,t,mem,3,h,life,0,1,32,VALUE.length));
            } else if (step == 2) {
                if (savedHandle == h) throw new AssertionError("dimension alias");
                eq(-3,api.dispatch(85,t,mem,3,savedHandle,0,0,1,32,16));
                eq(0,api.dispatch(85,t,mem,3,h,0,0,1,32,16));
            } else {
                eq(savedHandle,h);
                eq(VALUE.length,api.dispatch(85,t,mem,3,h,0,0,1,32,16));
                if (!Arrays.equals(mem,32,32+VALUE.length,VALUE,0,VALUE.length)) throw new AssertionError("saved bytes");
                eq(step == 4 ? 0 : VALUE.length,api.dispatch(85,t,mem,3,h,1,0,1,32,16));
                if (step == 1) {
                    eq(0,api.dispatch(87,t,mem,3,h,0,0,1));
                    return -10; // aborted callback must not publish the removal
                }
            }
            return 0;
        }
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("stock-plugin-chunks");
        var keeper = new Keeper();
        var ticket = new TicketSavedData.Restored(POS,new Ticket(Type.UNKNOWN,33));
        var spawn = new LiveItemEntities.NaturalSpawn(7,new UUID(1,2),"minecraft:pig",new Vec3(-31,65,49),0,10,false);
        try (var over=TicketedStockReadinessTest.level(); var nether=TicketedStockReadinessTest.level()) {
            over.restoreTickets(List.of(ticket)); nether.restoreTickets(List.of(ticket));
            TicketedStockReadinessTest.install(over,POS); TicketedStockReadinessTest.install(nether,POS);
            var module = new CalciteV1CohortRuntime.Module("keeper",17,1,()->keeper);
            var runtime = new CalciteV1CohortRuntime(List.of(module),root,(tick,players)->true, name ->
                    OVER.equals(name) ? CalciteV1WorldBlocks.World.stock(over,name)
                    : NETHER.equals(name) ? CalciteV1WorldBlocks.World.stock(nether,name) : null);
            try {
                runtime.beforeTick(1);
                for (int i=0;i<=4;i++) {
                    keeper.step=i;
                    if (i==3) {
                        for(int j=0;j<=Type.UNKNOWN.timeout;j++) over.ageTickets(true);
                        if(over.fullResident(POS)) throw new AssertionError("ticket failed to withdraw");
                    } else if (i==4) {
                        over.restoreTickets(List.of(ticket)); TicketedStockReadinessTest.install(over,POS);
                    }
                    runtime.allowNaturalSpawn(i==2 ? NETHER : OVER,spawn);
                    eq(i+1,keeper.calls);
                }
                runtime.continuePlaying(1,List.of());
                runtime.beforeTick(2);
                eq(1,keeper.globals);
                runtime.continuePlaying(2,List.of());
            } finally { runtime.stopped(); }
            System.out.println("stock chunk records: region gates, rollback and ticket unload/reload passed");
        } finally {
            try (var files = Files.walk(root)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
