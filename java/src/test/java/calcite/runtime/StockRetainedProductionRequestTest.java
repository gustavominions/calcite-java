package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.test.StandaloneSkip;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static calcite.runtime.StockRetainedSectionReceiverTest.*;

/** Real ordinary FULL requests, not the explicit diagnostic stream entry.
 * One sparse retained source, actual storage look/absence, owner handoff,
 * actual publication and cold reread. */
public final class StockRetainedProductionRequestTest{
    static final ChunkTickets.Type TYPE=ChunkTickets.Type.FAR_VIEW;
    static final String CENTER_RAW="6a8022ae81ea9e561299375672b09a3fe2af3dfabf0cb712e0ae25c9812715d9",
        CENTER_PACKET="e78fbfe945c44fd87aeb4a7a53b61838b5742927fd77f1c01a87a3489d08611d",
        CENTER_COLD_PACKET="d1ce1e0fb75b363e4c9de266e42c048fdd3081af18870d7b68f9297897a0bebe",
        RETAINED_LIVE_PACKET="491dbf5616785e3693d600f2ffa62d589a6ad749838316a23093d179f5f49a6e",
        RETAINED_COLD_RAW="bb4ec6fa71e269b7660cc5011fc057dcc31c8d27c51b76034cd2357fc9789d54",
        RETAINED_COLD_PACKET="502faeae3d76b01bc48e22013b8ea16b8af30859d239257cc21414191792a2bc";
    static void sparse(Path root,byte[] raw)throws Exception{
        setup(root,raw);
        // The generic world fixture has a 7x7 saved spawn square. This
        // isolated production source has only its actual one retained FULL.
        for(int rx=-1;rx<=0;rx++)for(int rz=-1;rz<=0;rz++){
            try(var file=AnvilRegionFile.open(region(root),rx,rz,false)){
                for(int x=Math.max(-3,rx<<5);x<=Math.min(3,(rx<<5)+31);x++)
                    for(int z=Math.max(-3,rz<<5);z<=Math.min(3,(rz<<5)+31);z++){
                        var at=new ChunkPos(x,z);if(!at.equals(OLD))file.clear(at,1);
                    }
            }
        }
    }
    static Optional<byte[]> physical(Path root,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region(root),at.regionX(),at.regionZ())){return file.read(at);}
        catch(NoSuchFileException missing){return Optional.empty();}
    }
    static void demand(ChunkDistanceManager g,ChunkPos p){g.addTicket(p.pack(),new ChunkTickets.Ticket(TYPE,33));while(g.update()){}}
    static void ticketLoad(TicketedStockChunks chunks,ChunkDistanceManager g,ChunkPos at)throws Exception{
        demand(g,at);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        do{chunks.advance(at,true);if(chunks.ready(at).isPresent())return;Thread.sleep(1);}
        while(System.nanoTime()<deadline);
        throw new AssertionError("ordinary request did not become FULL "+at);
    }
    record Notice(ChunkPos at,Boolean generated){}
    static void completed(Path root,StockWorldGeneration stock,byte[] input,boolean arriveLate)throws Exception{
        sparse(root,input);var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();var updates=new ArrayList<LiveChunkEditor.Edit>();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    stock,workers,true,TICKS,()->42L,BOUNDS,p->{},updates::add)){
            chunks.listen((at,generated,snapshot)->{if(generated!=null)need(snapshot.get()!=null,"missing FULL receipt");notices.add(new Notice(at,generated));});
            if(!arriveLate)ticketLoad(chunks,graph,OLD);
            demand(graph,CENTER);boolean sawLiveBeforeCenter=false;
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            do{
                chunks.advance(CENTER,true);
                if(!arriveLate&&chunks.ready(CENTER).isEmpty()&&chunks.editable(OLD).orElseThrow().world().blockVersion()>0&&physical(root,CENTER).isEmpty())
                    sawLiveBeforeCenter=true;
                need(Arrays.equals(disk(root),input),"eager retained terrain write");
                if(chunks.ready(CENTER).isPresent())break;
                Thread.sleep(1);
            }while(System.nanoTime()<deadline);
            need(chunks.ready(CENTER).isPresent(),"normal requested center never published");
            need(arriveLate||sawLiveBeforeCenter,"center was not held behind actual intermediate effects");
            need(notices.stream().filter(n->n.at().equals(CENTER)).toList().equals(List.of(new Notice(CENTER,true))),"normal generated FULL receipt");
            var c=chunks.full(CENTER).orElseThrow();
            need(sha(c.document().bytes()).equals(CENTER_RAW)&&sha(c.packet().encode()).equals(CENTER_PACKET),"native generated FULL / packet "+sha(c.document().bytes())+" "+sha(c.packet().encode()));
            need(sha(physical(root,CENTER).orElseThrow()).equals(CENTER_RAW),"actual center physical publication");
            if(arriveLate){
                need(chunks.ready(OLD).isEmpty(),"retained source fabricated demand");
                ticketLoad(chunks,graph,OLD);
            }
            var old=chunks.full(OLD).orElseThrow();
            need(chunks.editable(OLD).orElseThrow().world().blockVersion()==32&&
                    sha(old.packet().encode()).equals(RETAINED_LIVE_PACKET),"native complete held or pending packet");
            need(updates.isEmpty()&&Arrays.equals(disk(root),input),"retained effects notified clients or wrote old slot");
            need(notices.stream().filter(n->n.at().equals(OLD)).toList().equals(List.of(new Notice(OLD,false))),"old ordinary load origin");
            chunks.inhabit(OLD);chunks.checkpointInhabited(42);
            need(sha(disk(root)).equals(RETAINED_COLD_RAW),"later ordinary native CAS");
        }
        // Cold reopen through normal FULL load, not a detached packet
        // projection or a generation shortcut.
        var g=new ChunkDistanceManager();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(g,saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
            ticketLoad(chunks,g,CENTER);ticketLoad(chunks,g,OLD);
            need(sha(chunks.ready(CENTER).orElseThrow().encode()).equals(CENTER_COLD_PACKET)&&
                    sha(chunks.ready(OLD).orElseThrow().encode()).equals(RETAINED_COLD_PACKET),"native complete cold FULL packet");
        }
        System.out.println("ordinary requested center "+(arriveLate?"pending":"held")+" source: exact native 50357-byte FULL/44324-byte packet and 62144-byte later neighbor/52767-byte packet");
    }
    static void withdrawn(Path root,StockWorldGeneration stock,byte[] input)throws Exception{
        sparse(root,input);var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
            chunks.listen((at,generated,snapshot)->notices.add(new Notice(at,generated)));
            ticketLoad(chunks,graph,OLD);demand(graph,CENTER);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            while(chunks.editable(OLD).orElseThrow().world().blockVersion()==0&&System.nanoTime()<until){
                chunks.advance(CENTER,true);Thread.sleep(1);
            }
            need(chunks.editable(OLD).orElseThrow().world().blockVersion()>0&&physical(root,CENTER).isEmpty(),"withdrawal did not hit actual live intermediate turn");
            graph.removeTicket(CENTER.pack(),TYPE,33);while(graph.update()){}chunks.reap();
            while(chunks.inFlight()>0&&System.nanoTime()<until){chunks.reapWithdrawals();chunks.reap();Thread.sleep(1);}
            need(chunks.inFlight()==0&&!chunks.ready(CENTER).isPresent()&&physical(root,CENTER).isEmpty(),"withdrawn center published or worker claim leaked");
            need(notices.stream().noneMatch(n->n.at().equals(CENTER)&&n.generated()!=null)&&Arrays.equals(disk(root),input),"withdrawn center receipt or eager old save");
        }
        need(Arrays.equals(disk(root),input)&&physical(root,CENTER).isEmpty(),"withdrawn owner close published source");
        System.out.println("ordinary withdrawn center: accepted prior live effects remain clean, unaccepted work/center publication refused");
    }
    /** Real storage delegate at the exact async publication cut. The gate
     * exists only in this test to inject a successor after the production
     * owner has observed FINISH, before the actual storage CAS. */
    private static final class PublicationGate implements TicketedStockChunks.Storage{
        final TicketedStockChunks.Storage real;
        final Path root;final Boolean occupiedCenter;
        final Thread owner=Thread.currentThread();
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        volatile byte[] replacement;volatile boolean refused,prepared;
        PublicationGate(TicketedStockChunks.Storage real,Path root,Boolean occupiedCenter){
            this.real=real;this.root=root;this.occupiedCenter=occupiedCenter;
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return real.load(at);}
        public TicketedStockChunks.SavedRead readForTicket(ChunkPos at,AtomicBoolean permit,TicketedStockChunks.Generate gen,
                TicketedStockChunks.SavedBorder held)throws IOException{return real.readForTicket(at,permit,gen,held);}
        public List<ChunkNbtDocument> neighbors(ChunkPos at)throws IOException{return real.neighbors(at);}
        public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return real.borderProbe();}
        public boolean proveRetainedSectionSource(StockWorldGeneration source,StockWorldGeneration.RetainedSource receipt)throws IOException{
            return real.proveRetainedSectionSource(source,receipt);
        }
        public boolean proveRetainedStreamCut(StockWorldGeneration source,StockWorldGeneration.RetainedStream stream)throws IOException{
            return real.proveRetainedStreamCut(source,stream);
        }
        public Optional<StockWorldGeneration.RetainedWorker> prepareRetainedForTicket(ChunkPos at,
                StockWorldGeneration source,List<ChunkNbtDocument> neighbors,AtomicBoolean permit)throws IOException{
            need(Thread.currentThread()!=owner,"retained physical neighbor READ ran on level owner");
            var result=real.prepareRetainedForTicket(at,source,neighbors,permit);prepared=result.isPresent();return result;
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean permit)throws IOException{
            throw new AssertionError("unexpected fallback publication");
        }
        public Optional<FreshStockLighting.Full> publishRetainedForTicket(ChunkPos at,StockWorldGeneration source,
                FreshStockLighting.Generated generated,AtomicBoolean permit,Consumer<Boolean> origin,
                TicketedStockChunks.RetainedPublication proof)throws IOException{
            need(Thread.currentThread()!=owner&&prepared,"retained physical publication ran on wrong owner");
            entered.countDown();
            try{if(!release.await(30,TimeUnit.SECONDS))throw new IOException("publication test gate timed out");}
            catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IOException(failure);}
            if(occupiedCenter!=null){
                var target=occupiedCenter?CENTER:OLD;
                var original=occupiedCenter?generated.document():ChunkNbtDocument.read(physical(root,OLD).orElseThrow());
                var fields=new LinkedHashMap<>(original.tag().children());
                fields.put("LastUpdate",new calcite.wire.NbtCodec.LongTag(12345));
                replacement=original.withTag(new calcite.wire.NbtCodec.CompoundTag(fields)).bytes();
                try(var file=AnvilRegionFile.open(region(root),target.regionX(),target.regionZ(),true)){
                    file.write(target,replacement,AnvilCompression.DEFLATE,43);
                }
            }
            var result=real.publishRetainedForTicket(at,source,generated,permit,origin,proof);
            refused=result.isEmpty();return result;
        }
    }
    private static void publicationCas(Path root,StockWorldGeneration stock,byte[] input,Boolean occupiedCenter)throws Exception{
        sparse(root,input);var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();
        try(var workers=Executors.newSingleThreadExecutor();var saved=SavedWorldStart.open(root)){
            var gate=new PublicationGate(saved.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),root,occupiedCenter);
            try(var chunks=new TicketedStockChunks(graph,gate,stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
                chunks.listen((at,generated,snapshot)->notices.add(new Notice(at,generated)));
                ticketLoad(chunks,graph,OLD);demand(graph,CENTER);
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
                try{
                    while(gate.entered.getCount()!=0&&System.nanoTime()<until){chunks.advance(CENTER,true);Thread.sleep(1);}
                    need(gate.entered.getCount()==0&&physical(root,CENTER).isEmpty()&&Arrays.equals(disk(root),input),
                            "actual production FINISH did not reach the physical cut");
                    if(occupiedCenter==null){
                        graph.removeTicket(CENTER.pack(),TYPE,33);while(graph.update()){}chunks.reap();
                    }
                    // Another ordinary request in this proved sparse area
                    // cannot start an overlapping owner until the real center
                    // publication returns from its actual storage worker.
                    var other=new ChunkPos(CENTER.x()+1,CENTER.z());demand(graph,other);
                    int before=chunks.buffered();
                    need(!chunks.advance(other,true)&&chunks.buffered()==before&&chunks.ready(other).isEmpty(),"publication lost its source-area reservation");
                    graph.removeTicket(other.pack(),TYPE,33);while(graph.update()){}
                }finally{gate.release.countDown();}
                while(chunks.inFlight()!=0&&System.nanoTime()<until)Thread.sleep(1);
                need(chunks.inFlight()==0&&gate.refused,"actual storage accepted stale center/retained input");
                chunks.advance(CENTER,false);chunks.reapWithdrawals();
                need(chunks.ready(CENTER).isEmpty()&&notices.stream().noneMatch(n->n.at().equals(CENTER)&&n.generated()!=null),
                        "false generated FULL receipt");
                if(occupiedCenter==null){
                    need(physical(root,CENTER).isEmpty()&&Arrays.equals(disk(root),input),"withdrawn actual publisher changed physical source/center");
                }else{
                    var target=occupiedCenter?CENTER:OLD;
                    need(Arrays.equals(physical(root,target).orElseThrow(),gate.replacement),"actual successor was overwritten");
                }
                if(Boolean.TRUE.equals(occupiedCenter)){
                    need(Arrays.equals(disk(root),input),"center refusal eagerly wrote retained source");
                    // The ordinary successor read remains available; no new
                    // generation or fabricated generated provenance.
                    ticketLoad(chunks,graph,CENTER);
                    need(notices.stream().filter(n->n.at().equals(CENTER)&&n.generated()!=null).toList().equals(List.of(new Notice(CENTER,false))),
                            "ordinary physical successor provenance");
                }else if(Boolean.FALSE.equals(occupiedCenter)){
                    need(physical(root,CENTER).isEmpty(),"stale retained source published center");
                    graph.removeTicket(CENTER.pack(),TYPE,33);while(graph.update()){}chunks.reap();
                }
            }
        }
        System.out.println("actual async publication CAS refused "+(occupiedCenter==null?"withdrawn center permit":occupiedCenter?"newly occupied center":"changed retained physical source")+"; reserved source-area work until receipt");
    }
    public static void main(String[] args)throws Exception{
        var assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var stock=source(Path.of(assets));var input=positiveInput();var dir=Files.createTempDirectory("stock-retained-production");
        try{
            completed(Files.createDirectory(dir.resolve("held")),stock,input,false);
            completed(Files.createDirectory(dir.resolve("pending")),stock,input,true);
            withdrawn(Files.createDirectory(dir.resolve("withdrawn")),stock,input);
            publicationCas(Files.createDirectory(dir.resolve("occupied")),stock,input,true);
            publicationCas(Files.createDirectory(dir.resolve("stale-source")),stock,input,false);
            publicationCas(Files.createDirectory(dir.resolve("late-withdraw")),stock,input,null);
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
