package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.test.StandaloneSkip;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.charset.StandardCharsets;
import static calcite.runtime.StockRetainedSectionReceiverTest.*;
import static calcite.runtime.StockRetainedProductionRequestTest.*;

/** Full seven-source normal ticket ownership, including physical seeds
 * pruned to a READ or no body work at all. Native stream and center witness,
 * actual per-body final states and ordinary cold MCA receipts. */
public final class StockRetainedClosureProductionTest {
    private record Original(ChunkNbtDocument doc,byte[] raw,Map<BlockPos,Integer> states,int changes){}
    private static Map<ChunkPos,Original> expected(List<ChunkNbtDocument> sources)throws Exception{
        var overlays=new LinkedHashMap<ChunkPos,Map<BlockPos,Integer>>();var changes=new HashMap<ChunkPos,Integer>();
        var originals=new HashMap<ChunkPos,ChunkNbtDocument>();var palettes=new HashMap<ChunkPos,Map<Integer,RuntimePalette>>();
        for(var doc:sources){originals.put(doc.position(),doc);overlays.put(doc.position(),new LinkedHashMap<>());palettes.put(doc.position(),new HashMap<>());}
        var rows=new String(resource("native-retained-closure-trace.tsv.gz"),StandardCharsets.UTF_8).lines().filter(l->l.startsWith("E|")).toList();
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        for(var line:rows){
            var r=line.split("\\|");var p=new BlockPos(Integer.parseInt(r[3]),Integer.parseInt(r[4]),Integer.parseInt(r[5]));int state=Integer.parseInt(r[6]);
            var at=p.chunk();var seen=overlays.get(at);need(seen!=null,"native write outside sources");
            var prior=seen.get(p);
            if(prior==null){
                var q=palettes.get(at).computeIfAbsent(p.sectionY(),y->originals.get(at).section(y).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,reg).orElseThrow());
                prior=q.get(p.x()&15,p.y()&15,p.z()&15);
            }
            if(prior!=state)changes.merge(at,1,Integer::sum);
            seen.put(p,state);
        }
        var out=new LinkedHashMap<ChunkPos,Original>();
        for(var doc:sources){var at=doc.position();out.put(at,new Original(doc,doc.bytes(),Map.copyOf(overlays.get(at)),changes.getOrDefault(at,0)));}
        return out;
    }
    private static void unchanged(Path root,Map<ChunkPos,Original> expected)throws Exception{
        for(var e:expected.entrySet())need(Arrays.equals(physical(root,e.getKey()).orElseThrow(),e.getValue().raw),"eager source write "+e.getKey());
    }
    private static void write(Path root,ChunkPos at,byte[] raw)throws Exception{
        try(var file=AnvilRegionFile.open(region(root),at.regionX(),at.regionZ(),true)){file.write(at,raw,AnvilCompression.DEFLATE,42);}
    }
    private static void checkStates(WorldChunk body,Original original)throws Exception{
        for(var e:original.states.entrySet()){var p=e.getKey();need(body.block(p.x()&15,p.y(),p.z()&15)==e.getValue(),"lost native tuple at "+p);}
    }
    public static void main(String[] args)throws Exception{
        var asset=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var stock=source(Path.of(asset));var sources=StockRetainedClosureTest.inputs();var expected=expected(sources);
        var dir=Files.createTempDirectory("stock-retained-closure");var held=List.of(OLD,new ChunkPos(8,1));
        try{
            sparse(dir,expected.get(OLD).raw);
            for(var e:expected.entrySet())if(!e.getKey().equals(OLD))write(dir,e.getKey(),e.getValue().raw);
            var graph=new ChunkDistanceManager();var notices=new ArrayList<Notice>();var changes=new ArrayList<LiveChunkEditor.Edit>();
            try(var workers=Executors.newSingleThreadExecutor();var start=SavedWorldStart.open(dir)){
                var storage=start.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project);
                var none=new ChunkPos(12,6);var read=new ChunkPos(12,5);
                // Even no-body and quart-only inputs must be present and
                // independently compared by the exact physical source cut.
                for(var omitted:List.of(none,read))
                    need(storage.prepareRetainedForTicket(CENTER,stock,sources.stream().filter(d->!d.position().equals(omitted)).toList(),new AtomicBoolean(true)).isEmpty(),
                        "unverified physical input "+omitted);
                var prepared=storage.prepareRetainedForTicket(CENTER,stock,sources,new AtomicBoolean(true)).orElseThrow();
                var prior=expected.get(none);var fields=new LinkedHashMap<>(prior.doc.tag().children());fields.put("LastUpdate",new LongTag(12345));
                byte[] successor=prior.doc.withTag(new CompoundTag(fields)).bytes();
                write(dir,none,successor);need(!storage.proveRetainedStreamCut(stock,prepared.stream()),"stale seed-only original accepted");
                write(dir,none,prior.raw);need(storage.proveRetainedStreamCut(stock,prepared.stream()),"exact source set did not recover");
                prepared.cancel();
                try(var chunks=new TicketedStockChunks(graph,storage,stock,workers,true,TICKS,()->42L,BOUNDS,p->{},changes::add)){
                    chunks.listen((at,generated,snapshot)->notices.add(new Notice(at,generated)));
                    for(var at:held)ticketLoad(chunks,graph,at);
                    demand(graph,CENTER);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);boolean before=false;
                    do{
                        chunks.advance(CENTER,true);
                        if(chunks.ready(CENTER).isEmpty()&&chunks.editable(OLD).orElseThrow().world().blockVersion()>0&&physical(dir,CENTER).isEmpty())before=true;
                        if(chunks.ready(CENTER).isPresent())break;
                        Thread.sleep(1);
                    }while(System.nanoTime()<deadline);
                    need(before&&chunks.ready(CENTER).isPresent(),"actual ordinary pruned source failed");
                    unchanged(dir,expected);
                    need(Arrays.equals(chunks.full(CENTER).orElseThrow().document().bytes(),resource("native-retained-closure-center.nbt.gz"))&&
                        Arrays.equals(chunks.ready(CENTER).orElseThrow().encode(),resource("native-retained-closure-center.pkt.gz"))&&
                        Arrays.equals(physical(dir,CENTER).orElseThrow(),resource("native-retained-closure-center.nbt.gz")),"native physical center FULL / packet");
                    for(var at:expected.keySet())if(!held.contains(at)){
                        need(chunks.ready(at).isEmpty(),"fabricated source demand "+at);ticketLoad(chunks,graph,at);
                    }
                    for(var e:expected.entrySet()){
                        var at=e.getKey();var original=e.getValue();var body=chunks.editable(at).orElseThrow().world();
                        need(body.blockVersion()==original.changes,"actual native ordered mutations at "+at+" "+body.blockVersion()+"/"+original.changes);
                        checkStates(body,original);
                        need(notices.stream().filter(n->n.at().equals(at)&&n.generated()!=null).toList().equals(List.of(new Notice(at,false))),"source provenance "+at);
                        System.out.println(at+" "+StockRetainedClosureTest.USES.get(at)+" "+original.states.size()+" unique native block positions, "+original.changes+" actual mutations");
                    }
                    need(notices.stream().filter(n->n.at().equals(CENTER)&&n.generated()!=null).toList().equals(List.of(new Notice(CENTER,true))),"center provenance");
                    need(changes.stream().allMatch(e->e.block()==null),"generated write notified a block edit");
                    unchanged(dir,expected);
                    for(var e:expected.entrySet())if(e.getValue().changes>0)chunks.inhabit(e.getKey());
                    chunks.checkpointInhabited(42);
                    for(var e:expected.entrySet()){
                        var raw=physical(dir,e.getKey()).orElseThrow();
                        if(e.getValue().changes==0)need(Arrays.equals(raw,e.getValue().raw),"eager/role-only physical change");
                        else need(!Arrays.equals(raw,e.getValue().raw),"ordinary physical save lost effects");
                    }
                }
            }
            var cold=new ChunkDistanceManager();
            try(var workers=Executors.newSingleThreadExecutor();var start=SavedWorldStart.open(dir);
                var chunks=new TicketedStockChunks(cold,start.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),stock,workers,true,TICKS,()->42L,BOUNDS,p->{},ignored->{})){
                ticketLoad(chunks,cold,CENTER);need(sha(chunks.ready(CENTER).orElseThrow().encode()).equals(CENTER_COLD_PACKET),"native cold center packet");
                for(var e:expected.entrySet()){
                    ticketLoad(chunks,cold,e.getKey());checkStates(chunks.editable(e.getKey()).orElseThrow().world(),e.getValue());
                }
            }
            System.out.println("7 exact physical source receipts, omitted READ/NONE and stale NONE refused, actual pruned normal FULL/packet and 8 cold MCA slots");
        }finally{try(var paths=Files.walk(dir)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
