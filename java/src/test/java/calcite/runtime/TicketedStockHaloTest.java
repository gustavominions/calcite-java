package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** An unlit saved center uses its existing halo without exposing auxiliary columns. */
public final class TicketedStockHaloTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues TICKS=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int n){return "minecraft:air";}
        public int id(String s){return 0;}
    };
    public static void main(String[] args)throws Exception {
        checkHalo(false,false);
        checkHalo(true,false);
        checkHalo(false,true);
        System.out.println("Saved light halo: completion, auxiliary promotion and missing-neighbor refusal");
    }
    private static void checkHalo(boolean missing,boolean unlitNeighbor)throws Exception {
        var docs=new HashMap<ChunkPos,ChunkNbtDocument>();
        int radius=unlitNeighbor?2:1;
        for(int z=-radius;z<=radius;z++)for(int x=-radius;x<=radius;x++) {
            if(missing&&x==1&&z==1)continue;
            var at=new ChunkPos(x,z);
            var doc=ChunkNbtDocument.createFull(at,0);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)(at.equals(CENTER)||unlitNeighbor&&x==1&&z==0?0:1)));
            if(at.equals(CENTER)) {
                var registry=VanillaWorldRegistries.v26_4_1().blockStates();
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),
                        registry.decode(new StringTag("minecraft:air")));
                blocks.set(15,8,8,registry.decode(new StringTag("minecraft:torch")));
                var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,blocks);
                fields.put("sections",new ListTag(10,List.of(section.tag())));
            }
            docs.put(at,doc.withTag(new CompoundTag(fields)));
        }
        var feed=SavedChunkFeed.vanilla(Path.of("."),DIM,FreshStockLighting::project);
        var writes=new ArrayList<ChunkPos>();
        var storage=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException {
                var doc=docs.get(pos);
                return doc==null?Optional.empty():Optional.of(new FreshStockLighting.Full(feed.fromDocumentForLighting(doc),TICKS,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated gen,AtomicBoolean permit) {
                throw new AssertionError("halo must not generate or publish columns");
            }
            public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException {
                if(!permit.get()||docs.get(pos)!=before)throw new IOException("stale save");
                feed.fromDocument(after);
                docs.put(pos,after);writes.add(pos);
            }
        };
        var graph=new ChunkDistanceManager();
        graph.addTicket(CENTER.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33));
        while(graph.update()){}
        try(var chunks=new TicketedStockChunks(graph,storage,pos->{throw new AssertionError("unexpected generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L,DIM,p->{},e->{})) {
            assert chunks.advance(CENTER,true);
            if(missing) {
                try {chunks.advance(CENTER,false);throw new AssertionError("missing halo accepted");}
                catch(IOException expected){assert expected.getMessage().contains("existing full neighbor");}
                assert writes.isEmpty()&&chunks.ready(CENTER).isEmpty();
                return;
            }
            chunks.advance(CENTER,false);
            assert chunks.ready(CENTER).isPresent():"center never became ready";
            assert !writes.isEmpty()&&writes.contains(CENTER):writes;
            var neighbor=new ChunkPos(1,0);
            if(!unlitNeighbor)assert writes.contains(neighbor):"neighbor light change was not persisted: "+writes;
            assert chunks.ready(neighbor).isEmpty():"auxiliary leaked";
            graph.addTicket(neighbor.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33));
            while(graph.update()){}
            chunks.advance(neighbor,false);
            if(unlitNeighbor) {
                assert chunks.ready(neighbor).isEmpty();
                chunks.advance(neighbor,true);
                chunks.advance(neighbor,false);
            }
            assert chunks.ready(neighbor).isPresent():"halo promotion failed";
        }
    }
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
