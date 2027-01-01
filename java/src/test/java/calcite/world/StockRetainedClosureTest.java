package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static calcite.world.StockRetainedMultiReadTest.*;

/** Actual native-derived pruning, seed-only physical proof and biome-only
 * READ ownership; no retained input can generate a new decoration. */
public final class StockRetainedClosureTest {
    public static final ChunkPos CENTER=new ChunkPos(6,1);
    public static final Map<ChunkPos,StockWorldGeneration.RetainedUse> USES=Map.of(
            new ChunkPos(3,1),StockWorldGeneration.RetainedUse.TERRAIN,
            new ChunkPos(4,0),StockWorldGeneration.RetainedUse.TERRAIN,
            new ChunkPos(4,1),StockWorldGeneration.RetainedUse.TERRAIN,
            new ChunkPos(8,1),StockWorldGeneration.RetainedUse.TERRAIN,
            new ChunkPos(8,2),StockWorldGeneration.RetainedUse.TERRAIN,
            new ChunkPos(12,5),StockWorldGeneration.RetainedUse.READ,
            new ChunkPos(12,6),StockWorldGeneration.RetainedUse.NONE);
    public static List<ChunkNbtDocument> inputs()throws Exception{
        var out=new ArrayList<ChunkNbtDocument>();
        out.add(ChunkNbtDocument.read(read("native-retained-multi-positive-a.nbt.gz")));
        out.add(ChunkNbtDocument.read(read("native-retained-multi-second.nbt.gz")));
        for(String at:List.of("4.0","8.1","8.2","12.5","12.6"))
            out.add(ChunkNbtDocument.read(read("native-retained-closure-"+at+".nbt.gz")));
        return List.copyOf(out);
    }
    public static void main(String[] args)throws Exception{
        var assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var stock=generation(Path.of(assets));var input=inputs();
        var w=stock.beginRetainedStream(CENTER,input);var s=w.stream();var body=w.body();
        need(s.retainedPositions().equals(USES.keySet()),"physical source role set");
        for(var doc:input)need(s.input(doc.position()).use()==USES.get(doc.position())&&s.matchesPhysical(doc.position(),doc.bytes()),"source role "+doc.position());
        var trace=new String(read("native-retained-closure-trace.tsv.gz"),StandardCharsets.UTF_8).lines().toList();
        var jobs=trace.stream().filter(l->l.matches("[RBTSDF]\\|.*")).toList();
        var effects=trace.stream().filter(l->l.startsWith("E|")).toList();
        var peeks=new HashSet<ChunkPos>();var imposters=new HashSet<ChunkPos>();
        for(var line:trace)if(line.startsWith("P|")||line.startsWith("IMPOSTER|")){
            var row=line.split("\\|");var at=new ChunkPos(Integer.parseInt(row[1]),Integer.parseInt(row[2]));
            need((line.startsWith("P|")?peeks:imposters).add(at),"duplicate native role receipt");
        }
        need(peeks.equals(USES.keySet())&&imposters.equals(USES.entrySet().stream()
                .filter(e->e.getValue()==StockWorldGeneration.RetainedUse.TERRAIN).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet())),
                "native physical PEEK/imposter role set");
        var plan=body.nativeBiomeOrder();need(plan.size()==jobs.size(),"actual native pruned job count");
        for(int i=0;i<plan.size();i++){
            var j=plan.get(i);String prefix=j.kind().name().substring(0,1)+"|"+j.pos().x()+"|"+j.pos().z();
            need(jobs.get(i).equals(prefix)||jobs.get(i).startsWith(prefix+"|"),"native schedule "+i+" "+prefix+" "+jobs.get(i));
        }
        var rawReads=jobs.stream().filter(l->l.startsWith("R|")).toList();var actual=new ArrayList<String>();
        int reads=0,steps=0,decorations=0,terrain=0;
        while(w.hasPendingStage()){
            var job=body.nextNativeBiomeJob();need(w.advance(),"lost "+job);steps++;
            if(job.kind()==NativeStockBiomeSchedule.Kind.READ){
                var buf=ByteBuffer.allocate(1536*4).order(ByteOrder.LITTLE_ENDIAN);
                for(var sec:body.quart(job.pos()))for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)buf.putInt(sec.get(x,y,z));
                need(rawReads.get(reads++).equals("R|"+job.pos().x()+"|"+job.pos().z()+"|"+sha(buf.array())),"native actual READ");
            }
            if(job.kind()==NativeStockBiomeSchedule.Kind.TERRAIN)terrain++;
            if(w.completion().isPresent()){
                var c=w.completion().orElseThrow();need(c.ordinal()==++decorations&&c.decoration().decoration().equals(job.pos()),"native barrier");
                for(var row:c.decoration().sets()){
                    var at=new ChunkPos(row.x()>>4,row.z()>>4);need(USES.get(at)==StockWorldGeneration.RetainedUse.TERRAIN,"effect escaped imposter");
                    actual.add("E|"+job.pos().x()+"|"+job.pos().z()+"|"+row.x()+"|"+row.y()+"|"+row.z()+"|"+row.state());
                }
                need(c.claimFor(stock)&&!c.claimFor(stock),"one completion claim");w.acknowledge(c);
            }
        }
        need(reads==6&&terrain==207&&decorations==79&&actual.equals(effects),"native pruned dependencies/ordered effects "+reads+"/"+terrain+"/"+decorations+"/"+actual.size());
        var finish=w.takeStreamed().orElseThrow();need(finish.columns().size()==9&&w.takeStreamed().isEmpty(),"actual pruned FINISH");
        var generated=FreshStockLighting.finish(CENTER,finish.columns(),true,SavedChunkTicks.stockOwner(),42);
        need(Arrays.equals(generated.document().bytes(),read("native-retained-closure-center.nbt.gz"))&&
             Arrays.equals(generated.full().packet().encode(),read("native-retained-closure-center.pkt.gz")),"center complete native FULL / packet");
        System.out.println(plan.size()+" native jobs, "+steps+" Java advances, "+terrain+" actual terrain (18 pruned), "+decorations+
             " decorations (15 pruned), 5 imposter / 1 READ only / 1 NONE, "+actual.size()+" native ordered effects, exact FULL and packet");
    }
}
