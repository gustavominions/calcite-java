package calcite.pack;

import calcite.registry.RegistryTagDeclarations;
import calcite.registry.RegistryTags;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Native directory lower bound, exact stack/winner layering and large captured index. */
public final class PackPrefixRangeTest {
    private record Query(String group,String suffix){}
    private record Rows(List<String> stacks,List<String> winners){}
    private static final HexFormat HEX=HexFormat.of();
    private record Big(List<PackResourceStacks.Pack<Integer>> packs,List<Query> queries,
                       List<Map<PackResourceStacks.Id,Integer>> expected,List<List<PackResourceStacks.Block>> filters){}
    private static volatile long consumed;
    public static void main(String[] args)throws Exception{
        if(args.length!=0&&args[0].equals("--bench")){bench();return;}
        nativePhysical();largeEquivalence();
    }
    private static void erase(Path p)throws IOException{
        try(var paths=Files.walk(p)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
    }
    private static void nativePhysical()throws Exception{
        var files=new LinkedHashMap<String,byte[]>();var queries=new LinkedHashMap<Query,Rows>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PackPrefixRangeTest.class
                .getResourceAsStream("pack-prefix-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("file"))files.put(f[1],HEX.parseHex(f[2]));
                else{
                    var query=new Query(f[1],f[2].equals("-")?"":f[2]);
                    if(f[0].equals("query"))queries.put(query,new Rows(new ArrayList<>(),new ArrayList<>()));
                    else{
                        var rows=queries.get(query);String body=String.join("\t",f[3],f[4],f[5]);
                        (f[0].equals("stack")?rows.stacks:rows.winners).add(body);
                    }
                }
            }
        }
        Path world=Files.createTempDirectory("native-prefix-range");Path dir=world.resolve("datapacks");
        int stacks=0,winners=0;
        try{
            for(var file:files.entrySet()){
                Path path=dir.resolve(file.getKey());Files.createDirectories(path.getParent());Files.write(path,file.getValue());
            }
            var captured=ServerDataPacks.open(world,Optional.empty(),1);
            check(captured.enabled().equals(List.of("vanilla","file/a","file/z")),"physical pack order");
            List<PackResourceStacks.Pack<byte[]>> indexed=List.of(PackResourceStacks.index(List.of(),List.of(),List.of()),
                    index(dir.resolve("a")),index(dir.resolve("z")));
            for(var row:queries.entrySet()){
                Query q=row.getKey();Rows want=row.getValue();
                var actualStack=PackResourceStacks.stacks(indexed,q.group,q.suffix).stream().flatMap(s->s.resources().stream())
                        .map(PackPrefixRangeTest::resourceText).toList();
                var actualWinner=PackResourceStacks.list(indexed,q.group,q.suffix).stream().map(PackPrefixRangeTest::resourceText).toList();
                check(want.stacks.equals(actualStack),"native stacks "+q);
                check(want.winners.equals(actualWinner),"native winners "+q);
                var physical=captured.resources(q.group,q.suffix);
                var expected=new LinkedHashMap<String,String>();
                for(String nativeRow:want.winners){
                    String[] f=nativeRow.split("\t");
                    int colon=f[0].indexOf(':');
                    String path=f[0].substring(colon+q.group.length()+2,f[0].length()-q.suffix.length());
                    expected.put(f[0].substring(0,colon+1)+path,f[2]);
                }
                var physicalRows=new LinkedHashMap<String,String>();physical.forEach((id,data)->physicalRows.put(id,HEX.formatHex(data)));
                check(expected.equals(physicalRows)&&List.copyOf(expected.keySet()).equals(List.copyOf(physicalRows.keySet())),"physical selected winners/order "+q);
                stacks+=actualStack.size();winners+=actualWinner.size();
            }
            var expectedFragments=new ArrayList<RegistryTags.Fragment>();String prefix="tags/timeline/";
            for(String nativeRow:queries.get(new Query("tags/timeline",".json")).stacks){
                String[] f=nativeRow.split("\t");int colon=f[0].indexOf(':');
                String id=f[0].substring(colon+1+prefix.length(),f[0].length()-5);
                var decoded=RegistryTagDeclarations.decode(HEX.parseHex(f[2]));
                expectedFragments.add(new RegistryTags.Fragment(new PackResourceStacks.Id(f[0].substring(0,colon),id),
                        decoded.declaration().orElseThrow(),captured.enabled().get(Integer.parseInt(f[1]))));
            }
            check(expectedFragments.equals(captured.tagFragments("timeline")),"physical selected tag fragments");
            check(captured.resource("x","recipe/a.json.mcmeta").isPresent(),"direct explicit companion read changed");
            for(var file:files.entrySet())check(Arrays.equals(file.getValue(),Files.readAllBytes(dir.resolve(file.getKey()))),"capture modified files");
        }finally{erase(world);}
        System.out.printf("native pack lower bound: %d real prefix/suffix queries, %d exact stack rows and %d winners across overlays/filters, physical list order and tag fragments exact%n",
                queries.size(),stacks,winners);
    }
    private static PackResourceStacks.Pack<byte[]> index(Path p)throws IOException{
        String id="file/"+p.getFileName();String json=Files.readString(p.resolve("pack.mcmeta"));
        var metadata=PackMetadata.decode(id,json).metadata().orElseThrow();
        Object tree=calcite.data.JsonReader.parseDocument(json);
        var filter=PackFilterSection.read(id,(Map<?,?>)tree);
        var overlays=new LinkedHashMap<String,List<PackResourceStacks.Entry<byte[]>>>();
        for(String active:metadata.overlays())overlays.put(active,entries(p.resolve(active).resolve("data")));
        return PackResourceStacks.index(metadata,entries(p.resolve("data")),overlays,filter.blocks());
    }
    private static List<PackResourceStacks.Entry<byte[]>> entries(Path data)throws IOException{
        if(Files.notExists(data))return List.of();
        try(var paths=Files.walk(data)){
            var out=new ArrayList<PackResourceStacks.Entry<byte[]>>();
            for(var p:paths.filter(Files::isRegularFile).toList()){
                String relative=data.relativize(p).toString().replace(File.separatorChar,'/');int slash=relative.indexOf('/');
                out.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(relative.substring(0,slash),relative.substring(slash+1)),Files.readAllBytes(p)));
            }
            return out;
        }
    }
    private static String resourceText(PackResourceStacks.Resource<byte[]> r){
        return r.id().namespace()+":"+r.id().path()+"\t"+r.pack()+"\t"+HEX.formatHex(r.reference());
    }
    private static Big big(){
        var packs=new ArrayList<PackResourceStacks.Pack<Integer>>();
        var all=new ArrayList<Map<PackResourceStacks.Id,Integer>>();
        var filterRows=new ArrayList<List<PackResourceStacks.Block>>();
        for(int p=0;p<3;p++){
            var base=new ArrayList<PackResourceStacks.Entry<Integer>>();
            var overlays=new ArrayList<PackResourceStacks.Entry<Integer>>();
            var linear=new LinkedHashMap<PackResourceStacks.Id,Integer>();
            // 90,000 captured files, mostly unrelated to synchronized groups.
            for(int i=0;i<28_000;i++){
                var id=new PackResourceStacks.Id("n"+(i%7),"unrelated/"+(i%31)+"/f"+i+".json");
                base.add(new PackResourceStacks.Entry<>(id,p*100_000+i));linear.put(id,p*100_000+i);
            }
            for(int g=0;g<32;g++)for(int i=0;i<64;i++){
                String path="tags/r"+g+"/"+(i%5==0?"nested/":"")+"x"+i+(i%13==0?".json.mcmeta":".json");
                var id=new PackResourceStacks.Id("n"+(i%7),path);
                int v=p*100_000+28_000+g*64+i;
                base.add(new PackResourceStacks.Entry<>(id,v));linear.put(id,v);
                if(i%17==0){overlays.add(new PackResourceStacks.Entry<>(id,v+50_000));linear.put(id,v+50_000);}
            }
            List<PackResourceStacks.Block> filters=p==2?List.of(new PackResourceStacks.Block(Pattern.compile("^n2$"),Pattern.compile("^not$")),
                    new PackResourceStacks.Block(Pattern.compile("^n9$"),Pattern.compile("nested/"))):List.of();
            packs.add(PackResourceStacks.index(base,List.of(overlays),filters));all.add(linear);filterRows.add(filters);
        }
        var queries=new ArrayList<Query>();
        for(int g=0;g<32;g++)queries.add(new Query("tags/r"+g,".json"));
        queries.add(new Query("tags/r2/nested",".json"));queries.add(new Query("tags/r2",""));
        queries.add(new Query("before",""));queries.add(new Query("zzzz",""));
        return new Big(List.copyOf(packs),List.copyOf(queries),List.copyOf(all),List.copyOf(filterRows));
    }
    private static List<PackResourceStacks.Resource<Integer>> exhaustive(Big big,Query q){
        var found=new ArrayList<PackResourceStacks.Resource<Integer>>();String prefix=q.group+"/";
        for(int p=0;p<big.expected.size();p++){
            for(var row:big.expected.get(p).entrySet()){
                var id=row.getKey();String path=id.path();
                if(!path.startsWith(prefix)||!path.endsWith(q.suffix)||path.endsWith(".mcmeta"))continue;
                boolean hide=false;
                for(int upper=p+1;upper<big.filters.size();upper++){
                    boolean ns=false,matchPath=false;
                    for(var rule:big.filters.get(upper)){
                        ns|=rule.namespace()==null||rule.namespace().matcher(id.namespace()).find();
                        matchPath|=rule.path()==null||rule.path().matcher(path).find();
                    }
                    if(ns&&matchPath){hide=true;break;}
                }
                if(!hide)found.add(new PackResourceStacks.Resource<>(id,p,row.getValue()));
            }
        }
        found.sort(Comparator.comparing(PackResourceStacks.Resource<Integer>::id).thenComparingInt(PackResourceStacks.Resource::pack));
        return found;
    }
    private static void largeEquivalence(){
        var b=big();long n=0,w=0;
        for(var q:b.queries){
            var reference=exhaustive(b,q);
            var got=PackResourceStacks.stacks(b.packs,q.group,q.suffix).stream().flatMap(s->s.resources().stream()).toList();
            check(reference.equals(got),"large independent exhaustive stacks "+q);
            var wins=new TreeMap<PackResourceStacks.Id,PackResourceStacks.Resource<Integer>>();
            for(var r:reference)wins.put(r.id(),r);
            check(List.copyOf(wins.values()).equals(PackResourceStacks.list(b.packs,q.group,q.suffix)),"large exhaustive winners "+q);
            n+=reference.size();w+=wins.size();
        }
        System.out.printf("large exact prefix scan: %,d captured unique entries; %d groups, %,d visible stack rows and %,d winners vs independent exhaustive scan%n",
                b.expected.stream().mapToInt(Map::size).sum(),b.queries.size(),n,w);
    }
    private static long sweep(Big b){
        long hash=0x12345678L;
        for(var q:b.queries){
            for(var stack:PackResourceStacks.stacks(b.packs,q.group,q.suffix))
                for(var r:stack.resources())hash=hash*31+r.id().hashCode()+r.reference()*7L+r.pack();
            for(var r:PackResourceStacks.list(b.packs,q.group,q.suffix))
                hash=hash*31+r.id().hashCode()+r.reference()*7L+r.pack();
        }
        return hash;
    }
    private static void bench(){
        var b=big();long expected=sweep(b);
        for(int i=0;i<18;i++)consumed=sweep(b);
        var times=new long[11];
        for(int i=0;i<times.length;i++){
            long begin=System.nanoTime();long result=sweep(b);times[i]=System.nanoTime()-begin;
            check(result==expected,"benchmark output drift");consumed=result;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"median_ms=%.6f min_ms=%.6f max_ms=%.6f checksum=%016x%n",times[5]/1e6,times[0]/1e6,times[10]/1e6,consumed);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
