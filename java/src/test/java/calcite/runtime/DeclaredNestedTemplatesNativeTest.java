package calcite.runtime;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.world.CommandSnbtPrefix;
import calcite.world.DeclaredItemSave;
import calcite.world.GeneratedStateCodec;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Named saved template ownership is distinct from live stack admission. */
public final class DeclaredNestedTemplatesNativeTest {
    private static final String CARRIER="probe:carrier",GEM="probe:gem",BAG="probe:bag";
    private static CompoundTag parse(String text){
        var got=CommandSnbtPrefix.read(text,0).orElseThrow(()->new AssertionError(text));
        if(got.end()!=text.length()||!(got.value() instanceof CompoundTag tag))throw new AssertionError(text);
        return tag;
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var carrier=new TypedItemEntityRegistry.Named(CARRIER,parse("{max_stack:16}"));
        var gem=new TypedItemEntityRegistry.Named(GEM,parse("{max_stack:1}"));
        var bag=new TypedItemEntityRegistry.Named(BAG,parse("""
                {max_stack:16,components:{bundle_contents:[{id:"probe:gem",components:{"minecraft:rarity":"common"}}],
                container:[{slot:2,item:{id:"minecraft:paper"}}],use_remainder:{id:"probe:gem"},
                recipes:["minecraft:bread","probe:recipe"],container_loot:{loot_table:"probe:loot",seed:17L}}}
                """.strip().replace("\n","")));
        return new TypedItemEntityRegistry(reverse?List.of(bag,carrier,gem):List.of(carrier,gem,bag),List.of(),
                GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static void eq(Object actual,Object expected,String label){
        if(!Objects.equals(actual,expected))throw new AssertionError(label+": "+actual+" != "+expected);
    }
    private static CompoundTag slot(int i,CompoundTag item){
        var fields=new LinkedHashMap<>(item.children());fields.put("Slot",new ByteTag((byte)i));return new CompoundTag(fields);
    }
    private static CompoundTag stack(String id,CompoundTag patch){
        return new CompoundTag(Map.of("id",new StringTag(id),"components",patch));
    }
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void refuse(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid saved template admitted");}catch(ProtocolException expected){}
    }
    private static void refuseIO(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid physical owner admitted");}catch(IOException expected){}
    }
    private static ListTag templates(int n){return new ListTag(8,Collections.nCopies(n,new StringTag(GEM)));}
    private static ListTag slots(int n){
        var records=new ArrayList<Tag>();
        for(int i=0;i<n;i++)records.add(new CompoundTag(Map.of("slot",new IntTag(i%256),"item",new StringTag(GEM))));
        return new ListTag(10,records);
    }
    public static void main(String[] args)throws Exception{
        var reg=registry(false);var codec=new DeclaredItemSave(reg);
        var rows=new ArrayList<Tag>();var wanted=new ArrayList<Tag>();int n=0;
        try(var input=Objects.requireNonNull(DeclaredNestedTemplatesNativeTest.class.getResourceAsStream("declared-nested-templates-native.tsv"));
            var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var fields=line.split("\t",-1);eq(fields.length,3,"native row columns");
                var original=parse(fields[1]);var normalized=parse(fields[2]);var named=codec.read(original);
                eq(named.stock(),Optional.empty(),"never projected stock stack");
                eq(codec.write(named),normalized,fields[0]);
                eq(codec.write(codec.read(normalized)),normalized,fields[0]+" normalized reread");
                // Canonical child names/count/patch survive actual NBT write/read.
                rows.add(slot(n,original));wanted.add(slot(n,normalized));n++;
            }
        }
        eq(n,19,"native bound template rows");
        for(String invalid:List.of(
                "{use_remainder:'probe:unknown'}","{use_remainder:'minecraft:air'}",
                "{sulfur_cube_content:{id:'probe:gem',count:0}}","{use_remainder:{id:'probe:gem',count:100}}",
                "{use_remainder:{id:'probe:gem',Slot:1b}}","{use_remainder:{id:'probe:gem',components:1}}",
                "{use_remainder:{id:'probe:gem',components:{'probe:unknown':{}}}}",
                "{use_remainder:{id:'probe:gem',components:{rarity:'common','minecraft:rarity':'epic'}}}",
                "{use_remainder:{id:'probe:gem',components:{'!waxed':1b}}}",
                "{use_remainder:{id:'probe:gem',components:{custom_data:{'calcite:item':'probe:carrier'}}}}",
                "{use_remainder:{id:'probe:bag',components:{use_remainder:{id:'probe:gem',components:{use_remainder:'probe:carrier'}}}}}",
                "{bundle_contents:{id:'probe:gem'}}","{charged_projectiles:[1b]}",
                "{container:[{slot:-1,item:'probe:gem'}]}","{container:[{slot:256,item:'probe:gem'}]}",
                "{container:[{slot:2,item:'probe:gem',extra:1}]}","{container:[{slot:2,item:'probe:unknown'},{slot:2,item:'probe:gem'}]}",
                "{pot_decorations:{behind:'probe:gem'}}","{recipes:['PROBE:bad']}",
                "{container_loot:{loot_table:'probe:loot',seed:'bad'}}")){
            var patch=parse(invalid);refuse(()->codec.read(stack(CARRIER,patch)));
        }
        refuse(()->codec.read(stack(CARRIER,new CompoundTag(Map.of("bundle_contents",templates(17))))));
        refuse(()->codec.read(stack(CARRIER,new CompoundTag(Map.of("container",slots(257))))));
        // Native accepts broad lists, the existing Java stock tree limit
        // stays 64 inclusive (root + 63 children), across components.
        var limit=new LinkedHashMap<String,Tag>();limit.put("bundle_contents",templates(16));
        limit.put("charged_projectiles",templates(16));limit.put("container",slots(31));
        codec.read(stack(CARRIER,new CompoundTag(limit)));
        limit.put("use_remainder",new StringTag(GEM));
        refuse(()->codec.read(stack(CARRIER,new CompoundTag(limit))));
        // A stock root containing named custom templates cannot become a
        // live stock stack by using this explicitly detached owner.
        refuse(()->codec.read(stack("minecraft:bundle",new CompoundTag(Map.of("bundle_contents",templates(1))))));
        refuse(()->codec.read(parse("{id:'probe:gem',count:2}"))); // outer stack keeps its own strict bound
        var badDefault=new TypedItemEntityRegistry.Named("probe:invalid",parse("{components:{use_remainder:'probe:unknown'}}"));
        var invalidRegistry=new TypedItemEntityRegistry(List.of(badDefault),List.of(),GeneratedStateCodec.stock(),Map.of(),false);
        refuse(()->new DeclaredItemSave(invalidRegistry).read(parse("{id:'probe:invalid'}")));
        var stock=slot(21,parse("{id:'minecraft:paper',count:3}"));rows.add(stock);wanted.add(stock);
        var root=Files.createTempDirectory("declared-native-templates");var id=new UUID(1753,2677);
        try{
            var store=new PlayerSaveFiles(root,Clock.systemUTC());var save=root.resolve(id+".dat");
            var data=new CompoundTag(Map.of("Inventory",new ListTag(10,rows),"fixture",new LongTag(20261229),
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
            try(var out=new GZIPOutputStream(Files.newOutputStream(save))){
                out.write(NbtCodec.writeNamed(new Named("native-named-templates",data)));
            }
            byte[] before=Files.readAllBytes(save);
            refuseIO(()->store.stockInventory().captureExisting(id));
            var holder=store.declaredInventory(reg);var capture=holder.captureExisting(id).orElseThrow();
            var owned=capture.inventory().slot(17,0);eq(owned.name(),CARRIER,"real saved custom owner");
            var ready=holder.prepare(capture,0);
            if(!Arrays.equals(before,Files.readAllBytes(save)))throw new AssertionError("prepare changed primary");
            store.publishCheckpoint(ready,()->{});
            if(!Arrays.equals(before,Files.readAllBytes(root.resolve(id+".dat_old"))))throw new AssertionError("prior backup differs");
            var stored=store.load(id).orElseThrow().data();
            eq(stored.children().get("fixture"),new LongTag(20261229),"unrelated physical field");
            eq(((ListTag)stored.children().get("Inventory")).elements(),wanted,"native typed nested saved values");
            var other=registry(true);var rebound=store.declaredInventory(other);var cold=rebound.captureExisting(id).orElseThrow();
            eq(cold.inventory().slot(17,0).name(),CARRIER,"cold named owner");
            eq(cold.inventory().slot(17,0).item(),other.itemId(CARRIER),"cold rebind");
            if(owned.item()==other.itemId(CARRIER))throw new AssertionError("registry order did not change");
            eq(rebound.write(stored,cold.inventory(),0),stored,"all nested names stable through reorder");
            refuseIO(()->rebound.prepare(capture,0));
            refuse(()->new DeclaredItemSave(other).write(owned));
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("native declared nested templates: 19 direct named stack results, six template families + recipe and loot descriptors; 19 physical named/one stock slot, cold registry reorder, 26 malformed/bounded/live controls, exact 64-node limit");
    }
}
