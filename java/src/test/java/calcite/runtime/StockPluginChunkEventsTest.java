package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.plugin.*;
import calcite.wire.NbtCodec;
import calcite.world.ChunkPos;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.*;

public final class StockPluginChunkEventsTest {
    private static final ChunkPos POS=new ChunkPos(-2,3);
    private static final class Guest implements CalciteV1PluginRuntime.Module {
        final List<String> seen=new ArrayList<>();
        final Set<Long> expired=new HashSet<>();
        byte[] expected;
        public int abiVersion(){return 0x10001;}
        public void close(){}
        public int onLoad(CalciteV1.ContextToken t,CalciteV1Core c) {
            for(int[] route:List.of(new int[]{33,0},new int[]{33,2},new int[]{34,1}))
                eq(0,c.dispatch(74,t,new byte[8],route[0],route[1],0));
            return 0;
        }
        public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core c)throws Exception {
            int event=(int)target;
            if(event!=33&&event!=34)throw new AssertionError("wrong event");
            byte[] mem=new byte[2048];eq(length,c.dispatch(6,t,mem,0,length));
            var tags=((NbtCodec.CompoundTag)NbtCodec.readNetwork(Arrays.copyOf(mem,length))).children();
            var world=((NbtCodec.LongTag)tags.get("world")).value();var handle=((NbtCodec.LongTag)tags.get("chunk")).value();
            eq(event==33?3:2,tags.size());
            if(event==33)eq(0,((NbtCodec.ByteTag)tags.get("generated")).value());
            for(long old:expired)eq(-3,c.dispatch(67,t,mem,old,8));
            if(!expired.add(handle))throw new AssertionError("repeated event handle");
            if((new CalciteV1.Handle(handle).generation()&0x800000)==0)throw new AssertionError("not an event handle");
            eq(-10,c.dispatch(75,t,mem,1));eq(0,c.dispatch(76,t,mem));
            eq(0,c.dispatch(66,t,mem,world,POS.x(),POS.z(),0));
            long stable=ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(0);
            if(stable==handle)throw new AssertionError("event leaked permanent handle");
            for(long h:List.of(handle,stable)) {
                eq(0,c.dispatch(67,t,mem,h,8));
                long scratch=ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(8);
                int size=c.dispatch(8,t,mem,scratch,0,mem.length,32,mem.length-32);
                if(size<=0||size>mem.length-32)throw new AssertionError("missing chunk NBT");
                var bytes=Arrays.copyOfRange(mem,32,32+size);
                if(expected==null)expected=bytes;else if(!Arrays.equals(expected,bytes))throw new AssertionError("changed NBT");
                eq(0,c.dispatch(9,t,mem,scratch));
            }
            seen.add(event+":"+(target>>>32));
            return 0;
        }
    }
    private static void eq(long want,long got){if(want!=got)throw new AssertionError(want+" != "+got);}
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-chunk-events");var guest=new Guest();
        try(var level=TicketedStockReadinessTest.level()){
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("chunks",1,1,()->guest)),
                    root,(tick,players)->true,name->name.equals("minecraft:overworld")?CalciteV1WorldBlocks.World.stock(level,name):null);
            try {
                runtime.beforeTick(1);
                for(int cycle=0;cycle<2;cycle++){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(POS,new Ticket(Type.UNKNOWN,33))));
                    TicketedStockReadinessTest.install(level,POS);
                    level.startWork(POS,false);level.settleBetweenTicks();
                    for(int i=0;i<=Type.UNKNOWN.timeout;i++)level.ageTickets(true);
                    if(level.fullResident(POS))throw new AssertionError("did not evict");
                }
                var want=List.of("33:1","33:3","34:0","33:1","33:3","34:0");
                if(!guest.seen.equals(want))throw new AssertionError(guest.seen);
            }finally{runtime.stopped();}
        }finally{try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("stock plugin chunk events: 6 ordered callbacks, 2 physical lifetimes, leases and unload NBT passed");
    }
}
