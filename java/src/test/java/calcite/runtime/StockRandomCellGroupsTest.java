package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

public final class StockRandomCellGroupsTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries VANILLA=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=state("stone"),WHEAT=state("wheat"),CHEST=state("chest");
    private static final int SPEED=211, TICKS=40, SEED=1590;
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());

    public static void main(String[] args)throws Exception{
        var source=new TicketedStockChunks.Storage(){
            private final Map<ChunkPos,ChunkNbtDocument> saved=new LinkedHashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                if(!permit.get()||!saved.replace(p,before,after))throw new IOException("stale cell fixture save");
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));
                if(pos.equals(CENTER)){
                    var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),STONE);
                    for(int y=0;y<16;y+=4)for(int z=0;z<4;z++)for(int x=0;x<16;x++)blocks.set(x,y,z,WHEAT);
                    for(int x=0;x<16;x++)for(int z=8;z<12;z++)blocks.set(x,0,z,0);
                    blocks.set(0,1,4,CHEST);
                    doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,VANILLA.blockStates(),blocks));
                }
                var existing=saved.putIfAbsent(pos,doc);
                if(existing!=null)doc=existing;
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("unexpected terrain generation");
            }
        };
        var trace=new ArrayList<String>();
        var held=new WorldChunk[1];
        var blockCallbacks=new int[1];
        var hooks=new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned t){}
            public void fluid(ScheduledBlockTicks.Owned t){}
            public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){}
            public void precipitate(int x,int z,RandomGenerator random){
                trace.add("p:"+x+":"+z+":"+random.nextInt());
            }
            public void randomTick(BlockPos at,RandomGenerator random){
                trace.add(at.pack()+":"+random.nextInt());
                if(++blockCallbacks[0]==1)alter(held[0]);
            }
        };
        try(var level=TicketedStockReadinessTest.level(source);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();
            level.settleBetweenTicks();
            sim.tickAt(false,1,0);
            if(!level.blocksTicking(CENTER))throw new AssertionError("no active body");
            held[0]=level.editable(CENTER).orElseThrow().world();

            var ref=new WorldChunk(-64,24,P);
            for(int y=-64;y<-48;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int block=held[0].block(x,y,z);
                if(block!=0)ref.setBlock(x,y,z,block);
            }

            // Verify the real level's spawn-origin path. Uniform groups never need a
            // state/lid read; a block entity group must defer to the caller.
            var calls=new int[]{0};
            java.util.function.IntPredicate conducts=s->{calls[0]++;return ResidentSpawnPosition.conductor(s,0);};
            if(level.spawnOriginOpen(new BlockPos(5,-63,5+4),conducts)||calls[0]!=0
                    ||!level.spawnOriginOpen(new BlockPos(5,-64,9),conducts)||calls[0]!=0)
                throw new AssertionError("uniform conductor/clear did not skip fallback");
            level.spawnOriginOpen(new BlockPos(0,-63,4),conducts);
            if(calls[0]!=1||level.spawnOriginOpen(new BlockPos(0,-65,0),conducts)||calls[0]!=1)
                throw new AssertionError("block entity or unavailable fallback");

            var random=new Random(SEED);
            int blockRandom=random.nextInt();
            var expected=new ArrayList<String>();
            sim.bindRandomTicks(()->SPEED,new Random(SEED));
            int expectedBlocks=0;
            for(int tick=0;tick<TICKS;tick++){
                for(var col:sim.tickingNow()){
                    for(int roll=0;roll<SPEED;roll++)if(random.nextInt(48)==0){
                        blockRandom=blockRandom*3+1013904223;
                        int bits=blockRandom>>2,x=bits&15,z=(bits>>8)&15;
                        expected.add("p:"+((col.x()<<4)+x)+":"+((col.z()<<4)+z)+":"+random.nextInt());
                    }
                    if(col.x()!=CENTER.x()||col.z()!=CENTER.z())continue;
                    for(int roll=0;roll<SPEED;roll++){
                        blockRandom=blockRandom*3+1013904223;
                        int bits=blockRandom>>2,x=bits&15,y=-64+((bits>>16)&15),z=(bits>>8)&15;
                        int state=ref.block(x,y,z);
                        if(P.ticking(state)||P.tickingFluid(state)){
                            expected.add(new BlockPos(x,y,z).pack()+":"+random.nextInt());
                            if(++expectedBlocks==1)alter(ref);
                        }
                    }
                }
                sim.tickAt(true,2+tick,0);
            }
            if(expectedBlocks<50||!trace.equals(expected))throw new AssertionError("random tick/RNG order changed: "+trace.size()+" / "+expected.size());
            System.out.println("real ticketed random ticks: "+trace.size()+" callbacks, precipitation and packed random positions, interleaved level RNG exact after live edit; spawn-origin fallback exact");
        }
    }

    private static void alter(WorldChunk chunk){
        for(int x=0;x<16;x++)for(int z=12;z<16;z++)chunk.setBlock(x,-62,z,WHEAT);
        for(int x=0;x<16;x++)for(int z=0;z<4;z++)chunk.setBlock(x,-64,z,STONE);
    }
    private static int state(String key){return VANILLA.blockStates().decode(new StringTag("minecraft:"+key));}
}
