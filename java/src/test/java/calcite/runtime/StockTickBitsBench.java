package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** A/B of the original actual private weather selector on the same held,
 * binary-decoded stock column. Hooks record RNG/positions, no gameplay code. */
public final class StockTickBitsBench {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos.ChunkPos AT=new BlockPos.ChunkPos(0,0);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final Method WEATHER;
    static{try{WEATHER=TicketedStockSimulation.class.getDeclaredMethod("randomTicks",Iterable.class);WEATHER.setAccessible(true);}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    private static ChunkNbtDocument fixture(ChunkPos pos,boolean dense,boolean boundary){
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
        if(!pos.equals(CENTER))return doc;
        int plant=8;
        for(int sec=0;sec<24;sec++){
            var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),dense?plant:1);
            if(!dense)for(int word=0;word<64;word++){
                int cell=(word*17+sec*23)&63;
                p.set((word<<6)|cell,boundary?plant:(word%7==0)?105:plant);
                if(boundary)p.set((word<<6)|((cell+31)&63),plant);
            }
            doc=doc.withSection(ChunkSectionNbt.create(sec-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),p));
        }
        return doc;
    }
    private static void work(TicketedStockSimulation owner,int calls)throws Exception{
        var columns=List.of(AT);
        for(int i=0;i<calls;i++)WEATHER.invoke(owner,columns);
    }
    private static void measure(String label,boolean dense,boolean boundary,int speed,int loops)throws Exception{
        var storage=new TicketedStockChunks.Storage(){
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){}
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.read(fixture(pos,dense,boundary).bytes());
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
        };
        long[] hash={0};int[] count={0};
        var hooks=new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned t){}
            public void fluid(ScheduledBlockTicks.Owned t){}
            public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}
            public void precipitate(int x,int z,RandomGenerator random){hash[0]=hash[0]*31+x*31L+z+random.nextInt();}
            public void randomTick(BlockPos pos,RandomGenerator random){hash[0]=hash[0]*31+pos.pack()+random.nextInt();count[0]++;}
        };
        try(var level=TicketedStockReadinessTest.level(storage);var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
            level.restoreTickets(tickets);for(var pos:level.fullDemand())TicketedStockReadinessTest.install(level,pos);
            level.promoteWaitingBodies();level.settleBetweenTicks();sim.tickAt(false,1,0);
            sim.bindRandomTicks(()->speed,new Random(9948234L));
            work(sim,Math.max(3000,loops));long[] wall=new long[5],cpu=new long[5];
            var mx=ManagementFactory.getThreadMXBean();
            for(int sample=0;sample<5;sample++){
                long start=System.nanoTime(),cpuStart=mx.getCurrentThreadCpuTime();work(sim,loops);
                cpu[sample]=mx.getCurrentThreadCpuTime()-cpuStart;wall[sample]=System.nanoTime()-start;
            }
            Arrays.sort(wall);Arrays.sort(cpu);
            System.out.printf(Locale.ROOT,"%s|%.6f|%.6f|%d|%d%n",label,wall[2]/1e6,cpu[2]/1e6,count[0],hash[0]);
        }
    }
    public static void main(String[]args)throws Exception{
        measure("sparse-3",false,false,3,9000);
        measure("dense-3",true,false,3,6000);
        measure("sparse-50",false,false,50,2500);
        measure("boundary-128-50",false,true,50,2500);
        measure("dense-50",true,false,50,500);
    }
}
