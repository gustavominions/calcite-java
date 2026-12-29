package calcite.world;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.runtime.PlayerSaveFiles;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.StockAnimalVariant;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Entire native stock persistent type inventory and bound remaining named saved data families. */
public final class DeclaredRemainingStockComponentsNativeTest {
    private static final String TOKEN="probe:token";
    private static CompoundTag parse(String text){
        var got=CommandSnbtPrefix.read(text,0).orElseThrow(()->new AssertionError(text));
        if(got.end()!=text.length()||!(got.value() instanceof CompoundTag tag))throw new AssertionError(text);
        return tag;
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var token=new TypedItemEntityRegistry.Named(TOKEN,parse("{max_stack:16}"));
        var other=new TypedItemEntityRegistry.Named("probe:other",parse("{max_stack:16}"));
        return new TypedItemEntityRegistry(reverse?List.of(other,token):List.of(token,other),List.of(),
                GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static void eq(Object a,Object b,String label){
        if(!Objects.equals(a,b))throw new AssertionError(label+": "+a+" != "+b);
    }
    private static CompoundTag slot(int i,CompoundTag item){
        var fields=new LinkedHashMap<>(item.children());fields.put("Slot",new ByteTag((byte)i));return new CompoundTag(fields);
    }
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void refuse(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid saved component admitted");}catch(ProtocolException expected){}
    }
    private static void refuseIO(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid physical owner admitted");}catch(IOException expected){}
    }
    private static CompoundTag stack(CompoundTag patch){
        return new CompoundTag(Map.of("id",new StringTag(TOKEN),"components",patch));
    }
    public static void main(String[] args)throws Exception{
        var reg=registry(false);var codec=new DeclaredItemSave(reg);
        var components=new HashMap<String,Component>();
        var expectedVariants=new HashSet<String>();
        for(Component type:Component.values()){
            components.put(type.key(),type);
            eq(DeclaredItemSave.supportedComponent(type.key()),!type.wireOnly(),"declared type admission "+type);
            if(type.variant()!=null)for(int i=0;;i++){
                StockAnimalVariant.Choice choice;
                try{choice=new StockAnimalVariant.Choice(type.variant(),i);}catch(IllegalArgumentException end){break;}
                expectedVariants.add(type.key()+"\t"+choice.saved());
            }
        }
        var accepted=new HashSet<String>();var rejected=new HashSet<String>();
        var variants=new HashSet<String>();var dataTypes=new HashSet<String>();
        var rawRows=new ArrayList<CompoundTag>();var wanted=new ArrayList<CompoundTag>();
        int inventory=0,variantRows=0,data=0,outside=0;
        try(var input=Objects.requireNonNull(DeclaredRemainingStockComponentsNativeTest.class.getResourceAsStream("declared-remaining-components-native.tsv"));
            var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);eq(f.length,5,"native row fields");
                var raw=parse(f[3]);String key;
                if(f[0].equals("I")){
                    key=f[1];inventory++;var type=components.get(key);
                    if(type==null)throw new AssertionError("native registry type absent from pinned Java catalog "+key);
                    if(f[2].equals("reject")){
                        if(!type.wireOnly()||!f[4].contains("not a persistent component"))throw new AssertionError("unexpected native rejected type "+key);
                        rejected.add(key);refuse(()->codec.read(raw));
                        refuse(()->codec.read(stack(new CompoundTag(Map.of(key,new CompoundTag(Map.of()))))));
                        continue;
                    }
                    eq(f[2],"accept","native type result");
                    if(type.wireOnly()||!accepted.add(key))throw new AssertionError("duplicate/invalid persistent type "+key);
                }else if(f[0].equals("V")){
                    key="minecraft:"+f[1];variantRows++;
                    var type=components.get(key);
                    if(type==null||type.variant()==null||!variants.add(key+"\t"+f[2]))
                        throw new AssertionError("unknown/duplicate native variant "+key+" "+f[2]);
                }else if(f[0].equals("D")){
                    key="minecraft:"+f[2];data++;dataTypes.add(key);
                }else if(f[0].equals("X")){
                    // The actual native codec accepted this broader value,
                    // but its existing bounded Java owner cannot preserve
                    // it completely and remains strictly refused.
                    outside++;var nativeResult=parse(f[4]);
                    refuse(()->codec.read(raw));refuse(()->codec.read(nativeResult));
                    continue;
                }else throw new AssertionError("unexpected native row "+line);
                var canonical=parse(f[4]);var named=codec.read(raw);
                eq(named.stock(),Optional.empty(),"declared data never a stock live stack");
                eq(codec.write(named),canonical,f[0]+":"+f[1]+":"+f[2]);
                eq(codec.write(codec.read(canonical)),canonical,"normalized reread "+f[1]+":"+f[2]);
                rawRows.add(raw);wanted.add(canonical);
            }
        }
        eq(inventory,123,"all native component registry entries");
        eq(accepted.size(),120,"native persistent type count");eq(rejected.size(),3,"native transient count");
        eq(variants,expectedVariants,"all pinned named stock values (actual native enum and registry rows)");
        eq(variantRows,290,"native variant values");eq(data,29,"native remaining data rows");eq(dataTypes.size(),23,"distinct remaining data component types");eq(outside,3,"native broader-value refusals");
        int invalidCount=0;
        for(Component type:Component.values())if(type.variant()!=null){
            refuse(()->codec.read(stack(new CompoundTag(Map.of(type.key(),new StringTag("probe:unknown"))))));
            invalidCount++;
        }
        for(String invalid:List.of(
                "{profile:{name:'has space'}}","{profile:{name:'Probe',id:[I;1,2,3]}}",
                "{profile:{name:'Probe',token:'fixture'}}",
                "{lock:{predicates:{damage:{}}}}","{lock:{items:'probe:unknown'}}","{lock:{items:'#probe:unknown'}}",
                "{lock:{components:{custom_data:{'calcite:item':'probe:token'}}}}",
                "{bees:[{entity_data:{id:'pig'},ticks_in_hive:2,min_ticks_in_hive:3}]}",
                "{bees:[{entity_data:{id:'bee'},ticks_in_hive:'bad',min_ticks_in_hive:3}]}",
                "{writable_book_content:{pages:42}}","{written_book_content:{title:'Book'}}",
                "{map_id:'abc'}","{firework_explosion:{shape:'unknown'}}","{fireworks:{flight_duration:256}}",
                "{bucket_entity_data:{'calcite:item':'probe:token'}}","{block_state:{axis:1}}",
                "{lodestone_tracker:{target:{dimension:'overworld',pos:[I;1,2]}}}",
                "{debug_stick_state:{oak_log:'not_a_property'}}",
                "{trim:{material:'probe:unknown',pattern:'sentry'}}","{provides_trim_material:'probe:unknown'}",
                "{instrument:'probe:unknown'}","{jukebox_playable:'probe:unknown'}",
                "{banner_patterns:[{pattern:'probe:unknown',color:'red'}]}",
                "{provides_banner_patterns:'#probe:unknown'}",
                "{map_decorations:{mark:{type:'probe:unknown',x:1d,z:2d,rotation:3f}}}",
                "{sign_text_front:{messages:['one','two']}}","{sign_text_back:{messages:['a','b','c','d'],color:'unknown'}}",
                "{entity_data:{id:'probe:unknown'}}","{block_entity_data:{id:'probe:unknown'}}",
                "{entity_data:{id:'pig','calcite:item':'probe:token'}}",
                "{block_entity_data:{id:'chest','calcite:item':'probe:token'}}",
                "{profile:'Probe','probe:component':{}}")){
            var patch=parse(invalid);refuse(()->codec.read(stack(patch)));invalidCount++;
        }
        if(DeclaredItemSave.supportedComponent("probe:component"))throw new AssertionError("custom component type admitted");
        var root=Files.createTempDirectory("declared-native-all-components");
        try{
            var store=new PlayerSaveFiles(root,Clock.systemUTC());
            var holder=store.declaredInventory(reg);
            var other=registry(true);var rebound=store.declaredInventory(other);
            int batches=0;
            for(int start=0;start<rawRows.size();start+=32){
                int stop=Math.min(start+32,rawRows.size());var id=new UUID(1746,500+batches++);
                var save=root.resolve(id+".dat");var raw=new ArrayList<Tag>();var expected=new ArrayList<Tag>();
                for(int i=start;i<stop;i++){raw.add(slot(i-start,rawRows.get(i)));expected.add(slot(i-start,wanted.get(i)));}
                var stock=slot(33,parse("{id:'minecraft:paper',count:3}"));raw.add(stock);expected.add(stock);
                var snapshot=new CompoundTag(Map.of("Inventory",new ListTag(10,raw),"fixture",new IntTag(start),
                        "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
                try(var out=new GZIPOutputStream(Files.newOutputStream(save))){out.write(NbtCodec.writeNamed(new Named("native-all-components",snapshot)));}
                byte[] before=Files.readAllBytes(save);refuseIO(()->store.stockInventory().captureExisting(id));
                var capture=holder.captureExisting(id).orElseThrow();var owned=capture.inventory().slot(0,0);
                var ready=holder.prepare(capture,0);
                if(!Arrays.equals(before,Files.readAllBytes(save)))throw new AssertionError("prepare changed primary");
                store.publishCheckpoint(ready,()->{});
                if(!Arrays.equals(before,Files.readAllBytes(root.resolve(id+".dat_old"))))throw new AssertionError("prior bytes differ");
                var stored=store.load(id).orElseThrow().data();
                eq(stored.children().get("fixture"),new IntTag(start),"unrelated physical field");
                eq(((ListTag)stored.children().get("Inventory")).elements(),expected,"physical native named component rows");
                var cold=rebound.captureExisting(id).orElseThrow();
                eq(cold.inventory().slot(0,0).name(),TOKEN,"cold named owner");
                eq(cold.inventory().slot(0,0).item(),other.itemId(TOKEN),"cold rebind");
                if(owned.item()==other.itemId(TOKEN))throw new AssertionError("registry order did not change");
                eq(rebound.write(stored,cold.inventory(),0),stored,"cold canonical metadata");
                refuseIO(()->rebound.prepare(capture,0));
                refuse(()->new DeclaredItemSave(other).write(owned));
            }
            eq(rawRows.size(),439,"all successful physical native inputs");
            eq(batches,14,"physical player files");
            System.out.println("native detached stock named persistence: 120/120 persistent types, 3/3 transient refusals, 290 named variant values, 29 remaining data rows (23 types), 439 named slots + 14 stock slots across 14 real player files, "+invalidCount+" invalid controls, 3 native-valid broader refusal controls and cold registry reorder");
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
