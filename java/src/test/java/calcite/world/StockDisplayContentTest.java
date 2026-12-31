package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native actual stock content codecs, on the existing passive physical display projection. */
public final class StockDisplayContentTest {
    private static final ChunkPos COL=new ChunkPos(-2,4);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private record Source(StockDisplayPayload.Kind kind,int n,Tag given,CompoundTag content){}
    private record Physical(CompoundTag root,Optional<CompoundTag> content){}
    private static Tag parse(String text){
        if(text.equals("-"))return null;
        var read=CommandSnbtPrefix.read(text,0).orElseThrow();
        assert read.translation()==null&&read.end()==text.length():text;
        return read.value();
    }
    private static String contentKey(StockDisplayPayload.Kind kind){
        return switch(kind){case BLOCK->"block_state";case ITEM->"item";case TEXT->"text";};
    }
    private static CompoundTag root(StockDisplayPayload.Kind kind,int n,Tag given){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+kind.name().toLowerCase(Locale.ROOT)+"_display"));
        fields.put("UUID",new IntArrayTag(new int[]{48,2,kind.ordinal(),n+1}));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(-20.5),new DoubleTag(64),new DoubleTag(65.5))));
        fields.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        fields.put("fixture:retain",new LongTag(n));
        if(given!=null)fields.put(contentKey(kind),given);
        return new CompoundTag(fields);
    }
    private static int[] nativeStatesAndContents(List<Physical> physical)throws IOException{
        int[] counts=new int[3];
        try(var compressed=Objects.requireNonNull(StockDisplayContentTest.class.getResourceAsStream("/calcite/runtime/stock-display-content-native.tsv.gz"));
            var r=new BufferedReader(new InputStreamReader(new GZIPInputStream(compressed),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var part=line.split("\\|",4);assert part.length==4:line;
                var kind=StockDisplayPayload.Kind.values()[Integer.parseInt(part[0])-2];int n=Integer.parseInt(part[1]);
                assert n==counts[kind.ordinal()]++:line;
                var source=new Source(kind,n,parse(part[2]),(CompoundTag)parse(part[3]));
                var raw=root(kind,n,source.given());
                var view=StockDisplayPayload.read(0,raw);
                var got=view.stockContent();
                assert got.equals(Optional.of(source.content())):kind+"/"+n+" actual="+got+" expected="+source.content()+" given="+source.given();
                assert view.contentGiven().equals(Optional.ofNullable(source.given()));
                assert view.savedOwn().children().get(contentKey(kind))==null;
                if(kind==StockDisplayPayload.Kind.BLOCK&&n<REG.blockStates().size()){
                    assert REG.blockStates().decode(source.content().children().get("block_state"))==n;
                }
                if(kind!=StockDisplayPayload.Kind.BLOCK||n%97==0||n>=REG.blockStates().size())
                    physical.add(new Physical(raw,Optional.of(source.content())));
            }
        }
        assert counts[0]==REG.blockStates().size()+6&&counts[1]==13&&counts[2]==9:Arrays.toString(counts);
        return counts;
    }
    private static void opaque(List<Physical> physical){
        var controls=Map.of(
                StockDisplayPayload.Kind.BLOCK,List.of("{id:'example:unknown'}","{id:'stone',opaque:1}",
                        "{id:'oak_log',properties:{axis:'bad'}}","{id:'oak_log',properties:{custom:'y'}}",
                        "{id:'oak_log',properties:1}","{Name:'minecraft:stone'}"),
                StockDisplayPayload.Kind.ITEM,List.of("{id:'example:unknown'}","{id:'stone',opaque:1}",
                        "{id:'paper',components:{'example:unknown':{}}}","{id:'paper',count:0}",
                        "{id:'air'}","{id:'paper',components:{'minecraft:custom_data':{arbitrary:1}}}",
                        "{id:'paper',components:{'minecraft:custom_name':{selector:'@s'}}}",
                        "{id:'paper',components:{'minecraft:lore':[{text:'ok',extra:[{nbt:'x',entity:'@s'}]}]}}",
                        "{id:'paper',components:{'minecraft:custom_model_data':{opaque:1}}}",
                        "{id:'paper',components:{'minecraft:custom_model_data':{strings:[{selector:'@s'}]}}}"),
                StockDisplayPayload.Kind.TEXT,List.of("{selector:'@s'}","{score:{name:'a',objective:'b'}}",
                        "{nbt:'x',entity:'@s'}","{text:'literal',extra:[{selector:'@s'}]}",
                        "{text:'literal',click_event:{action:'run_command',command:'/help'}}",
                        "{text:'literal',hover_event:{action:'show_text',value:'x'}}",
                        "{text:'literal',opaque:1}","{text:'literal',font:'example:unknown'}",
                        "{translate:'example.dynamic'}","{text:'literal',extra:['x',{type:'selector',text:'opaque'}]}",
                        "{text:'literal',shadow_color:{score:{name:'a',objective:'b'}}}")
        );
        int i=0;
        for(var kind:StockDisplayPayload.Kind.values())for(String raw:controls.get(kind)){
            Tag given=parse(raw);var body=root(kind,100_000+i++,given);
            var view=StockDisplayPayload.read(i,body);
            assert view.stockContent().isEmpty():raw;
            assert view.contentGiven().orElseThrow().equals(given);
            physical.add(new Physical(body,Optional.empty()));
        }
        assert i==27;
    }
    public static void main(String[] args)throws Exception{
        var cases=new ArrayList<Physical>();int[] counts=nativeStatesAndContents(cases);
        int positives=cases.size();opaque(cases);
        var roots=new ArrayList<CompoundTag>();var ordinals=new ArrayList<Integer>();
        for(var c:cases){
            if(roots.size()%17==0)roots.add(new CompoundTag(Map.of("id",new StringTag("fixture:opaque"),"retain",new IntTag(7))));
            ordinals.add(roots.size());roots.add(c.root());
        }
        var dir=Files.createTempDirectory("stock-display-content");
        try{
            var disk=new ItemEntityAnvil(dir);assert disk.initializeIfAbsent(COL,roots,42,()->{});
            Path path=dir.resolve(COL.regionFilename());byte[] physical=Files.readAllBytes(path);var stamp=Files.getLastModifiedTime(path);
            var first=disk.read(COL);
            for(int pass=0;pass<2;pass++){
                var snap=pass==0?first:new ItemEntityAnvil(dir).read(COL);
                assert snap.equals(first)&&snap.entities().equals(roots);
                var views=snap.stockDisplays();assert views.size()==cases.size();
                for(int i=0;i<views.size();i++){
                    var view=views.get(i);var c=cases.get(i);
                    assert view.row()==ordinals.get(i);
                    assert view.stockContent().equals(c.content()):i+" "+view.stockContent()+" != "+c.content();
                    assert view.contentGiven().equals(Optional.ofNullable(c.root().children().get(contentKey(view.kind()))));
                    assert view.savedOwn().children().get(contentKey(view.kind()))==null;
                }
            }
            assert Arrays.equals(physical,Files.readAllBytes(path))&&Files.getLastModifiedTime(path).equals(stamp);
            assert new ItemEntityAnvil(dir).read(new ChunkPos(COL.x()+1,COL.z())).stockDisplays().isEmpty();
            System.out.println(Arrays.stream(counts).sum()+" native static contents ("+REG.blockStates().size()+" stock states, "+counts[1]+
                    " items, "+counts[2]+" text), "+positives*2+" exact physical/cold positives and 54 opaque reads; unchanged MCA/digest/mtime");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
