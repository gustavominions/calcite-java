package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkFeed;
import calcite.world.SavedChunkTicks;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A failed light write must be retried before any waiting column becomes sendable. */
public final class TicketedStockIdleFlushTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0), OTHER=new ChunkPos(40,-40);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues TICKS=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final ChunkPacket.Light NO_LIGHT=ChunkPacket.Light.fromLayers(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int n){return "minecraft:air";}
        public int id(String s){return 0;}
    };

    public static void main(String[] args)throws Exception {
        if(args.length==1&&args[0].equals("--bench"))benchmark();
        else retryBeforeReadiness();
    }

    private static void retryBeforeReadiness()throws Exception {
        var docs=new HashMap<ChunkPos,ChunkNbtDocument>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(x,z);
            var doc=ChunkNbtDocument.createFull(at,0);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)(at.equals(CENTER)?0:1)));
            docs.put(at,doc.withTag(new CompoundTag(fields)));
        }
        var feed=SavedChunkFeed.vanilla(Path.of("."),DIM,FreshStockLighting::project);
        var saved=new ArrayList<ChunkPos>();
        var admitted=new ArrayList<ChunkPos>();
        var retry=new IOException("try the light write again");
        var storage=new TicketedStockChunks.Storage(){
            boolean throwOnce=true;
            public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException {
                if(at.equals(OTHER))return Optional.of(dummy(at));
                var doc=docs.get(at);
                return Optional.of(new FreshStockLighting.Full(feed.fromDocumentForLighting(doc),TICKS,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated g,
                                                                     AtomicBoolean permit) {
                throw new AssertionError("only saved bodies expected");
            }
            public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException {
                if(throwOnce){throwOnce=false;throw retry;}
                assert permit.get()&&docs.get(at)==before;
                feed.fromDocument(after);
                docs.put(at,after);saved.add(at);
            }
        };
        var graph=new ChunkDistanceManager();
        want(graph,CENTER);
        want(graph,OTHER);
        settle(graph);
        try(var chunks=new TicketedStockChunks(graph,storage,at->{throw new AssertionError("unexpected generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L,DIM,at->{
                    if(at.equals(CENTER))assert saved.contains(at):saved;
                    admitted.add(at);
                },ignored->{})){
            if(!chunks.advance(OTHER,true))throw new AssertionError("saved other chunk did not start");
            chunks.advance(OTHER,false);
            assert chunks.ready(OTHER).isPresent();
            if(!chunks.advance(CENTER,true))throw new AssertionError("saved center chunk did not start");
            try{
                chunks.advance(CENTER,false);
                throw new AssertionError("light save failure was lost");
            }catch(IOException expected){assert expected==retry;}
            assert chunks.ready(CENTER).isEmpty()&&saved.isEmpty();
            assert admitted.equals(List.of(OTHER)):admitted;
            // Any subsequent owner poll retries the write, not just a poll of its source.
            chunks.advance(OTHER,false);
            assert chunks.ready(CENTER).isPresent()&&saved.contains(CENTER);
            assert chunks.readyOrder(OTHER)<chunks.readyOrder(CENTER);
            graph.removeTicket(CENTER.pack(),ChunkTickets.Type.PREGEN,33);
            settle(graph);
            assert chunks.ready(CENTER).isEmpty();
            chunks.reap();
            for(int i=0;i<32;i++)chunks.advance(OTHER,false);
            assert admitted.equals(List.of(OTHER,CENTER)):admitted;
        }
        System.out.println("stock idle flush: retries saved light before readiness, fences withdrawn demand and admits once");
    }

    private static void benchmark()throws IOException {
        var graph=new ChunkDistanceManager();
        var work=new ArrayList<ChunkPos>();
        for(int z=0;z<24;z++)for(int x=0;x<24;x++){
            var at=new ChunkPos(x,z);work.add(at);want(graph,at);
        }
        settle(graph);
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos at){return Optional.of(dummy(at));}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated g,
                                                                     AtomicBoolean permit) {
                throw new AssertionError("only saved bodies expected");
            }
        };
        try(var chunks=new TicketedStockChunks(graph,storage,at->{throw new AssertionError("unexpected generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L)){
            for(var at:work){chunks.advance(at,true);chunks.advance(at,false);}
            for(int repeat=0;repeat<7;repeat++){
                long checksum=0,start=System.nanoTime();
                for(int i=0;i<250;i++)for(var at:work){
                    chunks.advance(at,false);
                    checksum+=chunks.readyOrder(at);
                }
                if(checksum!=41_544_000L)throw new AssertionError("unexpected readiness "+checksum);
                System.out.printf(java.util.Locale.ROOT,"%d %.3f %d%n",repeat,(System.nanoTime()-start)/1e6,checksum);
            }
        }
    }

    private static FreshStockLighting.Full dummy(ChunkPos at){
        return new FreshStockLighting.Full(new ChunkPacket(at,List.of(),new byte[0],List.of(),NO_LIGHT),TICKS);
    }
    private static void want(ChunkDistanceManager graph,ChunkPos at){
        graph.addTicket(at.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33));
    }
    private static void settle(ChunkDistanceManager graph){while(graph.update()){}}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
