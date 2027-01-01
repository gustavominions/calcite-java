package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native scheduler order, real two-input storage images and the global
 * mixed-owner Done.Decorated stream. */
public final class StockRetainedMultiReadTest {
    static byte[] read(String name)throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockRetainedMultiReadTest.class.getResourceAsStream(name)))){return in.readAllBytes();}
    }
    static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    static void need(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static StockWorldGeneration generation(Path assets)throws Exception{
        String dim="minecraft:overworld";
        var src=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",src));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),"dimensions",new CompoundTag(Map.of(dim,stem))));
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),
                new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                    JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle)));
    }
    public static void main(String[] args)throws Exception{
        var path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var stock=generation(Path.of(path));var center=new ChunkPos(6,1);
        byte[] ra=read("native-retained-multi-positive-a.nbt.gz"),rb=read("native-retained-multi-second.nbt.gz");
        need(sha(ra).equals("abf7bb065ee697ae8ffcb1f76a56af8e6514b81af2f5583b81048322dfe2fb60")&&
                sha(rb).equals("9e2758335d9eeacb36146d8c92872e96652a1b9addc61349bef4df8c3efda66c"),"physical source digest");
        var a=ChunkNbtDocument.read(ra);var b=ChunkNbtDocument.read(rb);
        var w=stock.beginRetainedStream(center,List.of(a,b));var body=w.body();var s=w.stream();
        need(s.retainedPositions().equals(Set.of(a.position(),b.position()))&&s.input(a.position()).matchesPhysical(ra)
             &&s.input(b.position()).matchesPhysical(rb)&&!s.input(a.position()).matchesPhysical(rb),"per-source identities");
        var raw=new String(read("native-retained-multi-trace.tsv.gz"),StandardCharsets.UTF_8).lines().toList();
        var trace=raw.stream().filter(l->!l.startsWith("E|")).toList();
        var effects=raw.stream().filter(l->l.startsWith("E|")).toList();
        var plan=body.nativeBiomeOrder();need(plan.size()==417&&trace.size()==417,"native plan count "+plan.size()+" "+trace.size());
        for(int i=0;i<plan.size();i++){
            var j=plan.get(i);String prefix=j.kind().name().substring(0,1)+"|"+j.pos().x()+"|"+j.pos().z();
            need(trace.get(i).equals(prefix)||trace.get(i).startsWith(prefix+"|"),"native schedule "+i+" "+prefix+" "+trace.get(i));
        }
        var actual=new ArrayList<String>();int reads=0,decorations=0,mixed=0,switches=0,steps=0;
        while(w.hasPendingStage()){
            var j=body.nextNativeBiomeJob();need(w.advance(),"lost "+j);steps++;
            if(j.kind()==NativeStockBiomeSchedule.Kind.READ){
                var buf=ByteBuffer.allocate(1536*4).order(ByteOrder.LITTLE_ENDIAN);
                for(var sec:body.quart(j.pos()))for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)buf.putInt(sec.get(x,y,z));
                var line="R|"+j.pos().x()+"|"+j.pos().z()+"|"+sha(buf.array());
                need(line.equals(trace.get(reads++)),"native quartz READ");
            }
            var completion=w.completion();
            if(completion.isPresent()){
                var c=completion.orElseThrow();var d=c.decoration();var targets=new HashSet<ChunkPos>();ChunkPos prior=null;
                need(c.ordinal()==++decorations&&d.decoration().equals(j.pos())&&w.takeStreamed().isEmpty(),"ordinal/barrier");
                for(var row:d.sets()){
                    var t=new ChunkPos(row.x()>>4,row.z()>>4);need(s.retainedPositions().contains(t),"foreign target");
                    if(prior!=null&&!prior.equals(t))switches++;prior=t;targets.add(t);
                    actual.add("E|"+d.decoration().x()+"|"+d.decoration().z()+"|"+row.x()+"|"+row.y()+"|"+row.z()+"|"+row.state());
                }
                if(targets.size()==2)mixed++;
                need(c.claimFor(stock)&&!c.claimFor(stock),"duplicate completion");w.acknowledge(c);
            }
        }
        need(reads==2&&decorations==92&&mixed==4&&switches==10&&actual.equals(effects),"lost, reordered or coalesced native global writes "+actual.size()+"/"+mixed+"/"+switches);
        var f=w.takeStreamed().orElseThrow();need(f.completedDecorations()==92&&f.columns().size()==9&&w.takeStreamed().isEmpty(),"FINISH ownership");
        var full=FreshStockLighting.finish(center,f.columns(),true,SavedChunkTicks.stockOwner(),42);
        need(sha(full.document().bytes()).equals("6a8022ae81ea9e561299375672b09a3fe2af3dfabf0cb712e0ae25c9812715d9")
            &&sha(full.full().packet().encode()).equals("e78fbfe945c44fd87aeb4a7a53b61838b5742927fd77f1c01a87a3489d08611d"),"native center FULL/packet");
        System.out.println(plan.size()+" ordered native jobs, "+steps+" actual advances, two quart READs, "+decorations+" one-shot barriers, "+actual.size()+" exact tuples, "+mixed+" mixed barriers, "+switches+" cross-body switches, native center 50357/44324 bytes");
    }
}
