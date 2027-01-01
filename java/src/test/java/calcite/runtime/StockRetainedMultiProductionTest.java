package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.test.StandaloneSkip;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static calcite.runtime.StockRetainedSectionReceiverTest.*;
import static calcite.runtime.StockRetainedProductionRequestTest.*;

/** Two authentic physical sources, ordinary asynchronous requested center,
 * real held/pending receipt owners, no eager writes, and cold MCA reopen. */
public final class StockRetainedMultiProductionTest {
    static final ChunkPos SECOND=new ChunkPos(4,1);
    static void setupMulti(Path root,byte[] a,byte[] b)throws Exception{
        sparse(root,a);
        try(var file=AnvilRegionFile.open(region(root),0,0,true)){file.write(SECOND,b,AnvilCompression.DEFLATE,42);}
    }
    static void unchanged(Path root,byte[] a,byte[] b)throws Exception{
        need(Arrays.equals(physical(root,OLD).orElseThrow(),a)&&Arrays.equals(physical(root,SECOND).orElseThrow(),b),"eager source save");
    }
    static void expected(String name,byte[] actual)throws Exception{
        System.out.println(name+" "+actual.length+" "+sha(actual));
        need(Arrays.equals(actual,resource("native-retained-multi-"+name+".gz")),"native byte mismatch "+name+" "+sha(actual));
    }
    static void complete(Path root,StockWorldGeneration stock,byte[] a,byte[] b,boolean pending)throws Exception{
        setupMulti(root,a,b);var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();var updates=new ArrayList<LiveChunkEditor.Edit>();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root)){
            var storage=saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project);
            need(storage.prepareRetainedForTicket(CENTER,stock,List.of(ChunkNbtDocument.read(a)),new AtomicBoolean(true)).isEmpty(),"physical sibling not supplied");
            try(var chunks=new TicketedStockChunks(graph,storage,stock,workers,true,TICKS,()->42L,BOUNDS,p->{},updates::add)){
                chunks.listen((at,generated,snapshot)->{if(generated!=null)need(snapshot.get()!=null,"missing receipt");notices.add(new Notice(at,generated));});
                ticketLoad(chunks,graph,OLD);if(!pending)ticketLoad(chunks,graph,SECOND);
                demand(graph,CENTER);long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
                boolean before=false;
                do{
                    chunks.advance(CENTER,true);
                    if(chunks.ready(CENTER).isEmpty()&&chunks.editable(OLD).orElseThrow().world().blockVersion()>0&&physical(root,CENTER).isEmpty())before=true;
                    unchanged(root,a,b);
                    if(chunks.ready(CENTER).isPresent())break;Thread.sleep(1);
                }while(System.nanoTime()<until);
                need(chunks.ready(CENTER).isPresent()&&before,"center did not cross live intermediate barriers");
                var center=chunks.full(CENTER).orElseThrow();
                need(sha(center.document().bytes()).equals(CENTER_RAW)&&sha(center.packet().encode()).equals(CENTER_PACKET)
                    &&Arrays.equals(physical(root,CENTER).orElseThrow(),center.document().bytes()),"native center raw / packet");
                need(updates.isEmpty(),"generation effects notified viewers before ordinary arrival");
                if(pending){need(chunks.ready(SECOND).isEmpty(),"fabricated pending demand");ticketLoad(chunks,graph,SECOND);}
                need(chunks.editable(OLD).orElseThrow().world().blockVersion()==32&&chunks.editable(SECOND).orElseThrow().world().blockVersion()==28,
                    "actual distinct body mutations "+chunks.editable(OLD).orElseThrow().world().blockVersion()+" / "+chunks.editable(SECOND).orElseThrow().world().blockVersion());
                expected("a.live.pkt",chunks.ready(OLD).orElseThrow().encode());
                expected("b.live.pkt",chunks.ready(SECOND).orElseThrow().encode());
                unchanged(root,a,b);
                // The new adjacent ordinary FULL arrival may produce the
                // existing light lifecycle notice; generated section writes
                // themselves must never become block-edit notifications.
                need(updates.stream().allMatch(e->e.block()==null),"section effects emitted block-edit notices");
                System.out.println("ordinary arrival lighting-only notifications "+updates.size());
                need(notices.stream().filter(n->n.generated()!=null).toList().size()==3
                    &&notices.stream().filter(n->n.at().equals(OLD)&&n.generated()!=null).toList().equals(List.of(new Notice(OLD,false)))
                    &&notices.stream().filter(n->n.at().equals(SECOND)&&n.generated()!=null).toList().equals(List.of(new Notice(SECOND,false)))
                    &&notices.stream().filter(n->n.at().equals(CENTER)&&n.generated()!=null).toList().equals(List.of(new Notice(CENTER,true))),"per-owner FULL provenance");
                chunks.inhabit(OLD);chunks.inhabit(SECOND);chunks.checkpointInhabited(42);
                expected("a.nbt",physical(root,OLD).orElseThrow());expected("b.nbt",physical(root,SECOND).orElseThrow());
            }
        }
        var g=new ChunkDistanceManager();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(g,saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
            ticketLoad(chunks,g,CENTER);ticketLoad(chunks,g,OLD);ticketLoad(chunks,g,SECOND);
            need(sha(chunks.ready(CENTER).orElseThrow().encode()).equals(CENTER_COLD_PACKET),"native cold center");
            expected("a.cold.pkt",chunks.ready(OLD).orElseThrow().encode());
            expected("b.cold.pkt",chunks.ready(SECOND).orElseThrow().encode());
        }
        System.out.println("normal requested multi center: "+(pending?"mixed held / waiting":"both held")+"; actual cold 3-slot owner receipt");
    }
    private static final class StaleSibling implements TicketedStockChunks.Storage{
        final TicketedStockChunks.Storage real;final Path root;int proofs;byte[] replacement;
        StaleSibling(TicketedStockChunks.Storage real,Path root){this.real=real;this.root=root;}
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return real.load(at);}
        public TicketedStockChunks.SavedRead readForTicket(ChunkPos at,AtomicBoolean permit,TicketedStockChunks.Generate gen,
                TicketedStockChunks.SavedBorder held)throws IOException{return real.readForTicket(at,permit,gen,held);}
        public List<ChunkNbtDocument> neighbors(ChunkPos at)throws IOException{return real.neighbors(at);}
        public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return real.borderProbe();}
        public boolean proveRetainedSectionSource(StockWorldGeneration source,StockWorldGeneration.RetainedSource receipt)throws IOException{
            return real.proveRetainedSectionSource(source,receipt);
        }
        public boolean proveRetainedStreamCut(StockWorldGeneration source,StockWorldGeneration.RetainedStream stream)throws IOException{
            // One start proof and one complete source-set proof for
            // each native event; first nonempty mixed turn is ordinal 5.
            if(++proofs==6){
                var input=ChunkNbtDocument.read(physical(root,SECOND).orElseThrow());var fields=new LinkedHashMap<>(input.tag().children());
                fields.put("LastUpdate",new LongTag(12345L));replacement=input.withTag(new CompoundTag(fields)).bytes();
                try(var file=AnvilRegionFile.open(region(root),0,0,true)){file.write(SECOND,replacement,AnvilCompression.DEFLATE,43);}
            }
            return real.proveRetainedStreamCut(source,stream);
        }
        public Optional<StockWorldGeneration.RetainedWorker> prepareRetainedForTicket(ChunkPos at,
                StockWorldGeneration source,List<ChunkNbtDocument> neighbors,AtomicBoolean permit)throws IOException{
            return real.prepareRetainedForTicket(at,source,neighbors,permit);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean permit)throws IOException{throw new AssertionError("unexpected fallback");}
        public Optional<FreshStockLighting.Full> publishRetainedForTicket(ChunkPos at,StockWorldGeneration source,
                FreshStockLighting.Generated generated,AtomicBoolean permit,Consumer<Boolean> origin,TicketedStockChunks.RetainedPublication proof)throws IOException{
            throw new AssertionError("stale sibling reached publication");
        }
    }
    static void stale(Path root,StockWorldGeneration stock,byte[] a,byte[] b)throws Exception{
        setupMulti(root,a,b);var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root)){
            var storage=new StaleSibling(saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),root);
            try(var chunks=new TicketedStockChunks(graph,storage,stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
                chunks.listen((at,generated,snapshot)->notices.add(new Notice(at,generated)));
                ticketLoad(chunks,graph,OLD);ticketLoad(chunks,graph,SECOND);demand(graph,CENTER);
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);boolean refused=false;
                do{try{chunks.advance(CENTER,true);}catch(IOException failure){refused=true;break;}Thread.sleep(1);}while(System.nanoTime()<until);
                need(refused&&storage.replacement!=null&&physical(root,CENTER).isEmpty(),"stale sibling not refused");
                need(chunks.editable(OLD).orElseThrow().world().blockVersion()==0&&chunks.editable(SECOND).orElseThrow().world().blockVersion()==0,"partial batch mutation on sibling refusal");
                need(Arrays.equals(physical(root,OLD).orElseThrow(),a)&&Arrays.equals(physical(root,SECOND).orElseThrow(),storage.replacement)
                    &&notices.stream().noneMatch(n->n.at().equals(CENTER)&&n.generated()!=null),"stale input overwritten");
            }
        }
        System.out.println("stale second physical identity: both holders untouched, no center or fake receipt");
    }
    public static void main(String[] args)throws Exception{
        var assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var stock=source(Path.of(assets));var a=resource("native-retained-multi-positive-a.nbt.gz");var b=resource("native-retained-multi-second.nbt.gz");
        var root=Files.createTempDirectory("retained-multi-production");
        try{
            complete(Files.createDirectory(root.resolve("held")),stock,a,b,false);
            complete(Files.createDirectory(root.resolve("pending")),stock,a,b,true);
            stale(Files.createDirectory(root.resolve("stale")),stock,a,b);
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
