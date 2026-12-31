package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Native detached End saved-data codec on actual owned stock files. */
public final class StockEndDragonFightSavedDataTest {
    private static final String FILE="dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat";
    private static final String GEN="data/minecraft/world_gen_settings.dat";
    private static final String CLOCK="data/minecraft/world_clocks.dat";
    private record Source(String name,long seed,byte[] raw,byte[] projection,List<String> diagnostics,boolean over,List<Integer> gateways){}
    private record Seed(long seed,List<Integer> order){}
    private record NativeFixture(List<Source> cases,List<Seed> seeds){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static List<Integer> order(String value){
        return value.isEmpty()?List.of():Arrays.stream(value.split(",")).map(Integer::parseInt).toList();
    }
    private static NativeFixture sources(String[] args)throws IOException{
        var cases=new ArrayList<Source>();var seeds=new ArrayList<Seed>();
        try(var stream=args.length==0?Objects.requireNonNull(StockEndDragonFightSavedDataTest.class
                    .getResourceAsStream("/calcite/runtime/stock-dragon-fight-saved-native.tsv")):Files.newInputStream(Path.of(args[0]));
            var in=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                var fields=line.split("\t",-1);
                if(fields[0].equals("case")){
                    check(fields.length==8,"native detached case columns");
                    var raw=fields[3].equals("-")?null:HexFormat.of().parseHex(fields[3]);
                    var diagnostics=fields[5].equals("-")?List.<String>of():List.of(new String(HexFormat.of().parseHex(fields[5]),StandardCharsets.UTF_8));
                    cases.add(new Source(fields[1],Long.parseLong(fields[2]),raw,HexFormat.of().parseHex(fields[4]),
                            diagnostics,Boolean.parseBoolean(fields[6]),order(fields[7])));
                }else{
                    check(fields[0].equals("seed")&&fields.length==3,"native detached gateway columns");
                    seeds.add(new Seed(Long.parseLong(fields[1]),order(fields[2])));
                }
            }
        }
        check(cases.size()==16&&seeds.size()==69,"native current End saved cases and seed count");
        return new NativeFixture(List.copyOf(cases),List.copyOf(seeds));
    }
    private static byte[] seedImage(Path path,long seed)throws IOException{
        var source=WorldTimeFiles.Image.capture(path);var named=WorldTimeFiles.document(source);
        var root=(CompoundTag)named.tag();var top=new LinkedHashMap<>(root.children());
        var data=new LinkedHashMap<>(((CompoundTag)top.get("data")).children());data.put("seed",new LongTag(seed));
        top.put("data",new CompoundTag(data));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(top))));
    }
    private static BasicFileAttributes identity(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
    private static void samePhysical(Path path,byte[] bytes,BasicFileAttributes before)throws IOException{
        var after=identity(path);
        check(Arrays.equals(bytes,Files.readAllBytes(path))&&Objects.equals(before.fileKey(),after.fileKey())
                &&before.size()==after.size()&&before.lastModifiedTime().equals(after.lastModifiedTime()),"read-only physical source changed "+path);
    }
    private static void verify(SavedWorldStart save,Source source,Path physical)throws IOException{
        var actual=save.stockEndDragonFightSnapshot().orElseThrow();
        check(actual.seed()==source.seed&&actual.state().over()==source.over&&actual.gatewayOrder().equals(source.gateways),
                "actual native End seed/order and over projection "+source.name);
        byte[] raw=actual.rawImage().orElse(null);
        check(Arrays.equals(raw,source.raw),"original exact read-only native raw data "+source.name);
        if(raw!=null){
            check(actual.original().orElseThrow().equals(WorldTimeFiles.document(WorldTimeFiles.Image.capture(physical))),
                    "original unknown named source preserved "+source.name);
            raw[0]^=1; // the projection cannot lend a mutable original image
            check(Arrays.equals(source.raw,actual.rawImage().orElseThrow()),"detached image ownership");
        }else check(actual.original().isEmpty(),"absent native saved-data source");
        var projected=NbtCodec.writeNamed(new Named("",actual.state().packedProjection()));
        check(Arrays.equals(source.projection,projected),
                "native packed projection bytes "+source.name+" expected="+HexFormat.of().formatHex(source.projection)
                        +" actual="+HexFormat.of().formatHex(projected));
        check(actual.diagnostics().equals(source.diagnostics),"native parse diagnostic order "+source.name+" "+actual.diagnostics()+" != "+source.diagnostics);
    }
    public static void main(String... args)throws Exception{
        var nativeRows=sources(args);var world=Files.createTempDirectory("ordinary-stock-end-fight-read");
        try{
            SavedWorldStartTest.setUp(world);
            Path file=world.resolve(FILE),generator=world.resolve(GEN),clock=world.resolve(CLOCK);
            byte[] priorClock=Files.readAllBytes(clock);var clockAttrs=identity(clock);
            int physical=0,rawBytes=0,projectionBytes=0,diagnostics=0,cold=0;
            for(var source:nativeRows.cases){
                Files.write(generator,seedImage(generator,source.seed));var gen=Files.readAllBytes(generator);var genIdentity=identity(generator);
                if(source.raw!=null){Files.createDirectories(file.getParent());Files.write(file,source.raw);physical++;rawBytes+=source.raw.length;}
                else check(Files.notExists(file)&&Files.notExists(file.getParent()),"absent source fixture unexpectedly exists");
                var before=source.raw==null?null:identity(file);
                try(var save=SavedWorldStart.open(world)){
                    verify(save,source,file);verify(save,source,file);
                }
                try(var reopened=SavedWorldStart.open(world)){
                    verify(reopened,source,file);cold++;
                }
                if(before!=null)samePhysical(file,source.raw,before);
                else check(Files.notExists(file)&&Files.notExists(file.getParent()),"absent End source created by read");
                samePhysical(generator,gen,genIdentity);samePhysical(clock,priorClock,clockAttrs);
                check(Files.notExists(world.resolve("dimensions/minecraft/the_end/region")),"detached fight created End region");
                projectionBytes+=source.projection.length;diagnostics+=source.diagnostics.size();
            }
            // A historical physical file is still outside this current
            // projection; the read-only owner cannot normalize or migrate it.
            var oldSource=WorldTimeFiles.document(WorldTimeFiles.Image.capture(file));
            var oldFields=new LinkedHashMap<>(((CompoundTag)oldSource.tag()).children());
            oldFields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION-1));
            byte[] oldRaw=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(oldSource.name(),new CompoundTag(oldFields))));
            Files.write(file,oldRaw);var oldIdentity=identity(file);
            try(var save=SavedWorldStart.open(world)){
                try{save.stockEndDragonFightSnapshot();throw new AssertionError("historical End fight admitted to current projection");}
                catch(IOException expected){check(expected.getMessage().contains("not current"),"wrong current-source refusal "+expected);}
            }
            samePhysical(file,oldRaw,oldIdentity);
            for(var row:nativeRows.seeds){
                var order=StockDragonFightData.read(row.seed,null,null).gatewayOrder();
                check(order.equals(row.order)&&new HashSet<>(order).size()==20,"native detached gateway shuffle "+row.seed);
            }
            System.out.println("Stock End fight: "+nativeRows.cases.size()+" native current/absent cases; "+physical+" actual native-authored physical inputs ("+rawBytes+
                    " compressed bytes), "+cold+" healthy cold reads, "+projectionBytes+" exact native projected bytes, "+diagnostics+
                    " diagnostic rows, "+nativeRows.seeds.size()+" exact signed seed shuffles; historical refusal, no physical changes or created End owner");
        }finally{try(var walk=Files.walk(world)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
