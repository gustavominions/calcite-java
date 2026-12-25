package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Stock selected-cell/RNG contract, sealed by random_tick_scan_witness.calx. */
public final class StockNativeRandomTickScanTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries VANILLA=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final String EXPECTED="136222898129cdd72194b4b6f54f0fde94b1f8dc8f434f52a973dee238d52893";
    private static final java.lang.reflect.Field BLOCK_RANDOM=blockRandomField();

    public static void main(String[] args)throws Exception{
        var rows=new StringBuilder("flags:");
        int plant=0,liquid=0;
        for(int i=0;i<P.stateCount();i++){
            int flag=flag(i);rows.append(flag);
            if(flag==1&&plant==0)plant=i;
            if(flag==3&&liquid==0)liquid=i;
        }
        if(plant==0||liquid==0)throw new AssertionError("fixture needs block-only and combined block-and-fluid tick states");
        rows.append("\nstates:").append(plant).append(',').append(liquid).append('\n');
        int callbacks=0;
        for(long seed:new long[]{0,42,-123456789,2147483647,-9223372036854775807L})
            for(int speed:new int[]{1,3,50,211})
                callbacks+=run(rows,seed,speed,plant,liquid);
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rows.toString().getBytes(StandardCharsets.UTF_8)));
        if(args.length==1&&args[0].equals("--witness")){System.out.print(rows);return;}
        if(!digest.equals(EXPECTED))throw new AssertionError("native stock selection digest "+digest+" != "+EXPECTED);
        System.out.println("Native stock random tick scan: "+P.stateCount()+" state flags, 80 per-column tick traces, "+callbacks+" block/fluid callbacks, exact ordered positions, interleaved level RNG draws and terminal position RNG "+digest);
    }

    private static java.lang.reflect.Field blockRandomField(){
        // The selector's final position stream is part of the witness, including
        // misses after the last callback; a callback-only trace cannot prove it.
        // Inspect the private owner field here, never expose it to production.
        try{var f=TicketedStockSimulation.class.getDeclaredField("blockRandom");f.setAccessible(true);return f;}
        catch(ReflectiveOperationException failure){throw new ExceptionInInitializerError(failure);}
    }
    private static int flag(int state){
        return (P.ticking(state)?1:0)|(P.tickingFluid(state)?2:0);
    }

    private static int run(StringBuilder rows,long seed,int speed,int plant,int liquid)throws Exception{
        var source=new TicketedStockChunks.Storage(){
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
                // The test never claims physical publication or game behavior.
                // Actual saved NBT is decoded on admission, mutations are owner-local.
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));
                if(pos.equals(CENTER))doc=fixture(doc,plant,liquid);
                // The actual saved-NBT bytes, including mixed state palettes, must
                // traverse the same reader used by ordinary loaded chunks.
                doc=ChunkNbtDocument.read(doc.bytes());
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("unexpected terrain generation");
            }
        };
        var held=new WorldChunk[1];
        var blockCallbacks=new int[1];
        var hooks=new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned t){}
            public void fluid(ScheduledBlockTicks.Owned t){}
            public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){}
            public void precipitate(int x,int z,RandomGenerator random){
                rows.append("p:").append(x).append(',').append(z).append(':').append(random.nextInt()).append(' ');
            }
            public void randomTick(BlockPos at,RandomGenerator random){
                if(!at.chunk().equals(new BlockPos.ChunkPos(0,0)))throw new AssertionError("unexpected ticking chunk");
                var world=held[0];
                int state=world.block(at.x(),at.y(),at.z());
                int f=flag(state);
                if(f==0)throw new AssertionError("non-ticking state selected");
                rows.append("b:").append(at.x()).append(',').append(at.y()).append(',').append(at.z()).append(':')
                    .append(state).append(':').append(f).append(':').append(random.nextInt()).append(' ');
                int n=++blockCallbacks[0];
                if(n==1){fill(world,0,1);fill(world,1,plant);fill(world,2,0);}
                if(n==2){fill(world,0,liquid);fill(world,2,liquid);}
                if(n%7==0)world.setBlock(at.x(),at.y(),at.z(),1);
            }
        };
        try(var level=TicketedStockReadinessTest.level(source);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),hooks)){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
            level.restoreTickets(tickets);
            for(var pos:level.fullDemand())TicketedStockReadinessTest.install(level,pos);
            level.promoteWaitingBodies();level.settleBetweenTicks();sim.tickAt(false,1,0);
            if(!sim.tickingNow().equals(Set.of(new BlockPos.ChunkPos(0,0))))throw new AssertionError("fixture needs one ticking column");
            held[0]=level.editable(CENTER).orElseThrow().world();
            sim.bindRandomTicks(()->speed,new Random(seed));
            for(int tick=0;tick<4;tick++){
                rows.append(seed).append(':').append(speed).append(':').append(tick).append(':');
                sim.tickAt(true,2+tick,0);
                rows.append("then ").append(BLOCK_RANDOM.getInt(sim)).append('\n');
            }
        }
        return blockCallbacks[0];
    }
    private static ChunkNbtDocument fixture(ChunkNbtDocument doc,int plant,int liquid){
        for(int i:new int[]{0,1,2,3,23}){
            int state=switch(i){case 0->plant;case 1->1;case 2->liquid;default->0;};
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),state);
            if(i==3){
                for(int pos=0;pos<4096;pos++){
                    if(pos%13==0)palette.set(pos&15,pos>>8,pos>>4&15,plant);
                    else if(pos%17==0)palette.set(pos&15,pos>>8,pos>>4&15,liquid);
                }
            }
            if(i==23)palette.set(15,15,15,plant);
            doc=doc.withSection(ChunkSectionNbt.create(i-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,VANILLA.blockStates(),palette));
        }
        return doc;
    }
    private static void fill(WorldChunk world,int section,int state){
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            world.setBlock(x,-64+section*16+y,z,state);
    }
}
