package calcite.pack;

import calcite.registry.RegistryTagDeclarations;
import calcite.registry.RegistryTags;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Native selected TagFiles preparation reused only within one captured world. */
public final class SelectedTagPreparationTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final List<PackResourceStacks.Id> IDS=List.of(key("fixture:a"),key("fixture:b"),key("fixture:c"));
    private record Witness(Map<String,Optional<List<String>>> declarations,Map<String,List<String>> bound,
                           List<String> readErrors,List<String> bindErrors,List<String> unbound){}
    private static volatile long consumed;

    public static void main(String[] args)throws Exception{
        if(args.length!=0&&args[0].equals("--bench")){bench();return;}
        physical();budgetFallback();
    }
    private static List<String> values(String hex){
        if(hex.equals("-"))return List.of();
        return List.of(new String(HEX.parseHex(hex),StandardCharsets.UTF_8).split(","));
    }
    private static String text(String hex){return new String(HEX.parseHex(hex),StandardCharsets.UTF_8);}
    private static PackResourceStacks.Id key(String text){int colon=text.indexOf(':');return new PackResourceStacks.Id(text.substring(0,colon),text.substring(colon+1));}
    private static String name(PackResourceStacks.Id id){return id.namespace()+":"+id.path();}
    private static void erase(Path p)throws IOException{
        if(Files.exists(p))try(var paths=Files.walk(p)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
    }
    private static void physical()throws Exception{
        var initial=new LinkedHashMap<String,byte[]>();var refresh=new LinkedHashMap<String,byte[]>();var witnesses=new LinkedHashMap<String,Witness>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(SelectedTagPreparationTest.class
                .getResourceAsStream("selected-tag-prepare-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("file")){
                    (f[1].equals("initial")?initial:refresh).put(f[2],HEX.parseHex(f[3]));continue;
                }
                var w=witnesses.computeIfAbsent(f[1],m->new Witness(new LinkedHashMap<>(),new LinkedHashMap<>(),new ArrayList<>(),new ArrayList<>(),new ArrayList<>()));
                switch(f[0]){
                    case "declaration" -> w.declarations.put(f[2],f[3].equals("present")?Optional.of(values(f[4])):Optional.empty());
                    case "bound" -> w.bound.put(f[2],values(f[3]));
                    case "read_error" -> w.readErrors.add(text(f[2]));
                    case "bind_error" -> w.bindErrors.add(text(f[2]));
                    case "unbound" -> w.unbound.addAll(values(f[2]));
                    default -> throw new AssertionError("unexpected native witness");
                }
            }
        }
        Path world=Files.createTempDirectory("selected-tag-preparation");Path datapacks=world.resolve("datapacks");
        try{
            var stockRows=new ArrayList<PackResourceStacks.Entry<byte[]>>();byte[] callerStock=null;
            for(var row:initial.entrySet()){
                if(row.getKey().startsWith("stock/")){
                    String path=row.getKey().substring("stock/data/fixture/".length());
                    var entry=new PackResourceStacks.Entry<>(new PackResourceStacks.Id("fixture",path),row.getValue().clone());
                    stockRows.add(entry);
                    if(path.endsWith("/from_stock.json"))callerStock=entry.reference();
                }else{
                    Path file=datapacks.resolve(row.getKey());Files.createDirectories(file.getParent());Files.write(file,row.getValue());
                }
            }
            var stock=PackResourceStacks.index(stockRows,List.of(),List.of());
            var capture=ServerDataPacks.open(world,Optional.empty(),1);
            // Race first preparation and first merged view, not merely
            // reads after a single-threaded cache warmup.
            record View(List<RegistryTags.Fragment> fragments,RegistryTagDeclarations.Collected collected){}
            View first;
            try(var threads=Executors.newFixedThreadPool(4)){
                List<Callable<View>> work=new ArrayList<>();
                for(int t=0;t<12;t++)work.add(()->{
                    var got=capture.tags("timeline",List.of());compare(got,witnesses.get("selected"));
                    return new View(capture.tagFragments("timeline"),got);
                });
                var all=threads.invokeAll(work);
                first=all.getFirst().get();
                for(var f:all){
                    var got=f.get();check(got.fragments()==first.fragments()&&got.collected()==first.collected(),
                            "concurrent duplicate preparation");
                }
            }
            var fragments=first.fragments();var prepared=first.collected();
            check(capture.tagFragments("timeline")==fragments&&capture.tags("timeline",List.of())==prepared,"selected preparation was repeated");
            for(var d:witnesses.get("selected").declarations.entrySet())
                check(capture.hasTagDeclaration("timeline",key(d.getKey()))==d.getValue().isPresent(),"wrong indexed declaration "+d.getKey());
            check(!capture.hasTagDeclaration("not_present",key("fixture:leaf")),"missing group was invented");
            var combined=capture.tags("timeline",List.of(stock));compare(combined,witnesses.get("stock"));
            // Caller-owned stock bytes are intentionally not cached in this
            // immutable selected-pack capture.
            check(callerStock!=null,"missing mutable lower fixture");
            byte[] changed=new String(callerStock,StandardCharsets.UTF_8).replace("fixture:b","fixture:c").getBytes(StandardCharsets.UTF_8);
            check(changed.length==callerStock.length,"fixture size");
            System.arraycopy(changed,0,callerStock,0,changed.length);
            var freshStock=capture.tags("timeline",List.of(stock));
            check(freshStock.tags().entries(key("fixture:from_stock")).orElseThrow().equals(List.of(key("fixture:c"))),"caller stock cached incorrectly");
            check(combined.tags().entries(key("fixture:from_stock")).orElseThrow().equals(List.of(key("fixture:b"))),"prior stock TagFiles mutated");
            check(capture.tags("timeline",List.of())==prepared,"caller stock altered selected cache");
            for(var row:refresh.entrySet())Files.write(datapacks.resolve(row.getKey()),row.getValue());
            compare(capture.tags("timeline",List.of()),witnesses.get("selected"));
            var newCapture=ServerDataPacks.open(world,Optional.empty(),1);
            var refreshed=newCapture.tags("timeline",List.of());compare(refreshed,witnesses.get("refresh"));
            check(refreshed!=prepared,"cross-capture prepared state reused");
            for(var row:initial.entrySet())if(!row.getKey().startsWith("stock/")){
                byte[] expected=refresh.getOrDefault(row.getKey(),row.getValue());
                check(Arrays.equals(expected,Files.readAllBytes(datapacks.resolve(row.getKey()))),"capture modified source files");
            }
        }finally{erase(world);}
        System.out.printf("native selected TagFiles: %d declaration rows, %d bound tags, %d ordered diagnostics across selected/stock/new capture; 12 concurrent readers reuse exact immutable state, caller stock stays uncached%n",
                witnesses.values().stream().mapToInt(w->w.declarations.size()).sum(),
                witnesses.values().stream().mapToInt(w->w.bound.size()).sum(),
                witnesses.values().stream().mapToInt(w->w.readErrors.size()+w.bindErrors.size()).sum());
    }
    private static void compare(RegistryTagDeclarations.Collected got,Witness w){
        check(got.errors().equals(w.readErrors),"native read diagnostic order differs: "+got.errors());
        for(var pair:w.declarations.entrySet()){
            var actual=got.tags().entries(key(pair.getKey())).map(ids->ids.stream().map(SelectedTagPreparationTest::name).toList());
            check(pair.getValue().equals(actual),"native declared entries differ: "+pair.getKey()+" "+actual);
        }
        var bound=got.tags().bind(IDS,true);var rows=new LinkedHashMap<String,List<String>>();
        for(var tag:bound.tags())rows.put(name(tag.name()),tag.values().stream().map(i->name(IDS.get(i))).toList());
        check(w.bound.equals(rows),"native bound tag rows differ");
        check(bound.errors().equals(w.bindErrors),"native binding errors differ");
        check(bound.unbound().stream().map(SelectedTagPreparationTest::name).toList().equals(w.unbound),"native unbound rows differ");
    }
    private static void budgetFallback()throws Exception{
        Path world=Files.createTempDirectory("selected-tag-cache-budget");
        try{
            Path pack=world.resolve("datapacks/fixture");Path tags=pack.resolve("data/fixture/tags/timeline");
            Files.createDirectories(tags);
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"tag cache bound\",\"min_format\":129,\"max_format\":129}}");
            String value="{\"values\":[\"fixture:a\"]}";
            Files.writeString(tags.resolve("large.json"),value+" ".repeat(4<<20));
            var captured=ServerDataPacks.open(world,Optional.empty(),1);
            var first=captured.tagFragments("timeline");var next=captured.tagFragments("timeline");
            check(first.equals(next)&&first!=next,"oversized preparation should remain an exact uncached read");
            var members=captured.tags("timeline",List.of()).tags().entries(key("fixture:large"));
            check(members.orElseThrow().equals(List.of(key("fixture:a"))),"cache budget changed admitted data");
        }finally{erase(world);}
        System.out.println("selected tag cache budget: physical >4 MiB group falls back without changing admitted values");
    }

    private static long sweep(ServerDataPacks captured){
        long hash=0x71ab3eL;
        for(int i=0;i<48;i++){
            var list=captured.tagFragments("timeline");
            var wanted=key("fixture:tag"+(i*17%768));
            boolean found=list.stream().anyMatch(f->f.name().equals(wanted));
            hash=hash*31+list.size()+(found?1:0);
        }
        var prepared=captured.tags("timeline",List.of());
        for(int i=0;i<768;i++){
            var values=prepared.tags().entries(key("fixture:tag"+i)).orElseThrow();
            hash=hash*31+values.size();
        }
        return hash;
    }
    private static void bench()throws Exception{
        Path world=Files.createTempDirectory("selected-tag-benchmark");
        try{
            Path pack=world.resolve("datapacks/fixture");Path tags=pack.resolve("data/fixture/tags/timeline");
            Files.createDirectories(tags);Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"tag benchmark\",\"min_format\":129,\"max_format\":129}}");
            for(int i=0;i<768;i++){
                String json="{\"values\":[\"fixture:a\",\"fixture:b\",{\"id\":\"fixture:missing\",\"required\":false}]}";
                Files.writeString(tags.resolve("tag"+i+".json"),json);
            }
            var capture=ServerDataPacks.open(world,Optional.empty(),1);
            long expected=sweep(capture);
            for(int i=0;i<7;i++)consumed=sweep(capture);
            var times=new long[7];
            for(int i=0;i<times.length;i++){
                long start=System.nanoTime(),result=sweep(capture);times[i]=System.nanoTime()-start;
                check(result==expected,"benchmark data drift");consumed=result;
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT,"median_ms=%.6f min_ms=%.6f max_ms=%.6f checksum=%016x%n",times[3]/1e6,times[0]/1e6,times[6]/1e6,consumed);
        }finally{erase(world);}
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
