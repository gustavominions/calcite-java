package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Real native ItemStackWithSlot -> chest_read -> saved cargo, on current physical rows only. */
public final class StockVehicleCargoTest {
    private static final ChunkPos SOURCE=new ChunkPos(-2,4),COLD=new ChunkPos(-7,4);
    private record Source(String kind,int variant,CompoundTag input,CompoundTag nativeCargo){}
    private record View(int row,Optional<CompoundTag> cargo){}
    private static CompoundTag parse(String snbt){
        var read=CommandSnbtPrefix.read(snbt,0).orElseThrow();
        assert read.translation()==null&&read.end()==snbt.length():snbt;
        return (CompoundTag)read.value();
    }
    private static List<Source> source()throws IOException{
        var out=new ArrayList<Source>();var kinds=new HashSet<String>();
        try(var input=Objects.requireNonNull(StockVehicleCargoTest.class.getResourceAsStream("/calcite/runtime/stock-vehicle-cargo-native.tsv"));
            var r=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var fields=line.split("\\|",4);assert fields.length==4:line;
                var kind=fields[0];int variant=Integer.parseInt(fields[1]);
                assert variant==out.size()%13;
                kinds.add(kind);out.add(new Source(kind,variant,parse(fields[2]),parse(fields[3])));
            }
        }
        assert out.size()==156&&kinds.size()==12;
        return List.copyOf(out);
    }
    private static CompoundTag physical(ChunkPos at,String kind,int ordinal,CompoundTag cargo){
        var body=new LinkedHashMap<String,Tag>();
        body.put("id",new StringTag(kind));body.put("UUID",new IntArrayTag(new int[]{31,5,at.x(),ordinal+1}));
        body.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16+11.5),new DoubleTag(64),new DoubleTag(at.z()*16+1.5))));
        body.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        body.put("Rotation",new ListTag(5,List.of(new FloatTag(15),new FloatTag(0))));
        body.put("fixture:opaque",new LongTag(ordinal));body.putAll(cargo.children());
        return new CompoundTag(body);
    }
    private static StockVehiclePayload compare(CompoundTag raw,int row,Optional<CompoundTag> want){
        var view=StockVehiclePayload.read(row,raw);
        assert view!=null;
        var rawOwn=view.savedOwn();
        var content=view.stockCargo();
        assert content.equals(want):row+" actual="+content+" expected="+want+" given="+raw;
        assert view.savedOwn()==rawOwn&&view.row()==row;
        return view;
    }
    private static void add(List<CompoundTag> roots,List<View> views,CompoundTag root,Optional<CompoundTag> content){
        if(roots.size()%13==0)roots.add(new CompoundTag(Map.of("id",new StringTag("fixture:unknown"),"retain",new IntTag(7))));
        int i=roots.size();roots.add(root);views.add(new View(i,content));
    }
    private static void controls(List<CompoundTag> roots,List<View> views,List<String> kinds){
        var payloads=List.of(
                "{Items:[{Slot:0b,id:'example:foreign'}]}",
                "{Items:[{Slot:0b,id:'stone',opaque:1}]}",
                "{Items:[{Slot:0b,id:'paper',components:{'minecraft:custom_name':{selector:'@s'}}}]}",
                "{Items:[{Slot:0b,id:'paper',components:{'example:unknown':{}}}]}",
                "{LootTable:'example:foreign',LootTableSeed:12L}",
                "{Items:[{Slot:2b,id:'paper',components:{'minecraft:rarity':'bad'}}]}"
        );
        int n=0;
        for(String kind:kinds)for(String data:payloads){
            var row=physical(SOURCE,kind,1000+n++,parse(data));
            compare(row,0,Optional.empty());add(roots,views,row,Optional.empty());
        }
        assert n==72;
        for(String kind:List.of("minecraft:minecart","minecraft:furnace_minecart")){
            var row=physical(SOURCE,kind,1000+n++,parse("{Items:[{Slot:0b,id:'stone'}]}"));
            compare(row,0,Optional.empty());add(roots,views,row,Optional.empty());
        }
        // Excluded types still produce no existing vehicle own-data view.
        for(String kind:List.of("minecraft:hopper_minecart","minecraft:tnt_minecart","minecraft:oak_boat","minecraft:command_block_minecart"))
            roots.add(physical(SOURCE,kind,1000+n++,parse("{}")));
    }
    private static void read(ItemEntityAnvil.Snapshot snap,List<CompoundTag> roots,List<View> expected){
        assert snap.entities().equals(roots);
        var actual=snap.stockVehicles();assert actual.size()==expected.size();
        for(int i=0;i<actual.size();i++){
            var want=expected.get(i);var view=actual.get(i);
            assert view.row()==want.row()&&view.stockCargo().equals(want.cargo()):i+" "+view.stockCargo()+" != "+want.cargo();
        }
    }
    public static void main(String[] args)throws Exception{
        var nativeRows=source();var roots=new ArrayList<CompoundTag>();var views=new ArrayList<View>();
        var coldRoots=new ArrayList<CompoundTag>();var coldViews=new ArrayList<View>();var kinds=new LinkedHashSet<String>();
        for(var s:nativeRows){
            kinds.add(s.kind());var want=Optional.of(s.nativeCargo());
            var raw=physical(SOURCE,s.kind(),roots.size(),s.input());
            var view=compare(raw,0,want);
            if(s.variant()==2){
                // Native codecs drop the later invalid ID, before slot
                // replacement: the existing raw stage alone has lost stone.
                var rawSlot=view.unresolvedCargo().getFirst().orElseThrow();
                assert rawSlot.children().get("id").equals(new StringTag("minecraft:missing_item"));
                var items=(ListTag)s.nativeCargo().children().get("Items");
                var first=(CompoundTag)items.elements().getFirst();
                assert first.children().get("Slot").equals(new ByteTag((byte)0));
                assert first.children().get("id").equals(new StringTag("minecraft:stone"));
            }
            if(s.variant()==12)assert ((ListTag)s.nativeCargo().children().get("Items")).elements().size()==27;
            add(roots,views,raw,want);
            // Reopen the native cargo subpayload, not a fabricated full
            // native entity serializer, with an otherwise opaque body.
            var cold=physical(COLD,s.kind(),coldRoots.size(),s.nativeCargo());
            compare(cold,0,want);add(coldRoots,coldViews,cold,want);
        }
        controls(roots,views,List.copyOf(kinds));
        var folder=Files.createTempDirectory("stock-vehicle-cargo");
        try{
            var storage=new ItemEntityAnvil(folder);
            assert storage.initializeIfAbsent(SOURCE,roots,42,()->{});
            assert storage.initializeIfAbsent(COLD,coldRoots,43,()->{});
            Path path=folder.resolve(SOURCE.regionFilename());byte[] bytes=Files.readAllBytes(path);var stamp=Files.getLastModifiedTime(path);
            var one=storage.read(SOURCE);var two=storage.read(COLD);
            read(one,roots,views);read(two,coldRoots,coldViews);
            var reopened=new ItemEntityAnvil(folder);
            var a=reopened.read(SOURCE);var b=reopened.read(COLD);
            assert one.equals(a)&&two.equals(b);
            read(a,roots,views);read(b,coldRoots,coldViews);
            assert Arrays.equals(bytes,Files.readAllBytes(path))&&stamp.equals(Files.getLastModifiedTime(path));
            assert reopened.read(new ChunkPos(COLD.x()+1,COLD.z())).stockVehicles().isEmpty();
            System.out.println("156 native stock cargo inputs (12 chest vehicle types × 13 cases), 312 initial/native cargo-cold projections, 624 physical/cold comparisons, 148 opaque/control reads, unchanged raw MCA, root/digest/mtime; no loot or inventory mutation");
        }finally{try(var files=Files.walk(folder)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
