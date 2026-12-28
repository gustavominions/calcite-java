package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import static calcite.world.SavedMapRendererTest.*;

/** The actual private checker writer and raw compare owner; optional verified
 * stock generation exercises bounded outstanding groups through the real run. */
public final class OfflineCheckerPipelineTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface interface Work {void run()throws Exception;}
    private static void refuses(Work work)throws Exception{
        try{work.run();throw new AssertionError("accepted invalid checker image");}
        catch(IOException|IllegalArgumentException expected){}
    }
    private static void scratch(Path temp)throws Exception{
        var old=Files.createDirectory(temp.resolve("former"));var now=Files.createDirectory(temp.resolve("cache"));
        var docs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();int opens,peak=0;
        try(var cached=new StockGeneratorChecker.ScratchRegions(now)){
            for(int region=0;region<9;region++)for(int local=0;local<16;local++){
                var pos=new ChunkPos(region*32+local,-1);var doc=hills(pos);docs.put(pos,doc);
                try(var file=AnvilRegionFile.open(old,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,0);}
                cached.append(pos,doc);peak=Math.max(peak,cached.held());
            }
            // Region zero really was evicted; reopening must not overwrite
            // all the earlier slots or lose its authoritative allocation.
            var pos=new ChunkPos(16,-1);var doc=hills(pos);docs.put(pos,doc);
            try(var file=AnvilRegionFile.open(old,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,0);}
            cached.append(pos,doc);
            refuses(()->cached.append(pos,doc));
            opens=cached.opens;
            check(opens==10&&peak==8,"bounded actual scratch descriptors");
        }
        for(var entry:docs.entrySet()){
            var pos=entry.getKey();
            try(var a=AnvilRegionFile.openReadOnly(old,pos.regionX(),pos.regionZ());var b=AnvilRegionFile.openReadOnly(now,pos.regionX(),pos.regionZ())){
                byte[] x=a.read(pos).orElseThrow(),y=b.read(pos).orElseThrow();
                check(Arrays.equals(x,y)&&GeneratorChunkDifference.differenceSaved(pos,x,y).isEmpty(),"exact physical saved bytes");
            }
        }
        try(var names=Files.list(old)){
            for(var file:names.toList())check(Arrays.equals(Files.readAllBytes(file),Files.readAllBytes(now.resolve(file.getFileName()))),"exact physical MCA");
        }
        var pos=docs.keySet().iterator().next();var first=docs.get(pos);
        byte[] raw=first.bytes();refuses(()->GeneratorChunkDifference.differenceSaved(pos,Arrays.copyOf(raw,9),Arrays.copyOf(raw,9)));
        refuses(()->GeneratorChunkDifference.differenceSaved(new ChunkPos(55,55),raw,raw));
        var malformed=new LinkedHashMap<>(first.tag().children());
        var layer=((ListTag)malformed.get("sections")).elements().getFirst();
        malformed.put("sections",new ListTag(10,List.of(layer,layer)));
        byte[] duplicate=first.withTag(new CompoundTag(malformed)).bytes();
        refuses(()->GeneratorChunkDifference.differenceSaved(pos,duplicate,duplicate));
        malformed=new LinkedHashMap<>(first.tag().children());malformed.put("LastUpdate",new LongTag(7));
        byte[] changed=first.withTag(new CompoundTag(malformed)).bytes();
        check(GeneratorChunkDifference.differenceSaved(pos,raw,changed).orElseThrow().parts().equals(List.of("LastUpdate")),"different saved metadata");
        System.out.println("physical scratch "+docs.size()+" opens -> "+opens+" opens, peak "+peak+", exact MCA/decoded bytes; raw equal/mismatch/rejection");
    }
    private static void actual(Path assets)throws Exception{
        var inputs=StockGeneratorRenderer.Inputs.in(assets);
        var positions=StockGeneratorChecker.plan(new SavedMapRenderer.Area(0,0,79,15));
        var baseline=new HashMap<ChunkPos,byte[]>();var folders=new ArrayList<Path>();int[] saves={0},bytes={0};
        var result=StockGeneratorChecker.check(inputs,42,"minecraft:the_end",
                new SavedMapRenderer.Area(0,0,79,15),List.of(1,2),System.out::println,(run,folder,entities)->{
                    folders.add(folder);int active=run.run().workers();
                    check(run.peakActive()==active&&run.peakOutstanding()==(active==1?2:3)&&run.regionOpens()==1,
                            "bounded physical generation receipt "+run);
                    for(var pos:positions)try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                        var raw=file.read(pos).orElseThrow();var prior=baseline.putIfAbsent(pos,raw);
                        if(prior!=null)check(Arrays.equals(prior,raw),"actual reversed stock FULL differs");
                        saves[0]++;bytes[0]+=raw.length;
                    }
                });
        check(result.equal()&&result.runs().size()==3&&saves[0]==15&&folders.stream().noneMatch(Files::exists),"actual checker normal/reversed physical pipeline");
        System.out.println("stock End native checker 5+5+5 FULL, "+bytes[0]+" bytes, 2/3 outstanding groups / 1 region open per run, equal entities/POIs");
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("offline-checker-pipeline");
        try{scratch(temp);}
        finally{try(var files=Files.walk(temp)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets!=null)actual(Path.of(assets));
    }
}
