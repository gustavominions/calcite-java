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

/** Native bound declared item defaults and actual detached physical player persistence. */
public final class DeclaredSharedComponentsNativeTest {
    private static final String TOKEN="probe:token", TOOL="probe:tool";
    private static CompoundTag parse(String text){
        var got=CommandSnbtPrefix.read(text,0).orElseThrow();
        if(got.end()!=text.length()||!(got.value() instanceof CompoundTag tag))throw new AssertionError(text);
        return tag;
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var token=new TypedItemEntityRegistry.Named(TOKEN,parse("{max_stack:16}"));
        var tool=new TypedItemEntityRegistry.Named(TOOL,parse("""
                {max_stack:1,components:{attack_animation:{duration:12},interact_animation:{type:"stab"},
                attribute_modifiers:[{type:"minecraft:attack_damage",id:"probe:boost",amount:2.0d,operation:"add_value"}],
                break_sound:"minecraft:entity.player.levelup",tooltip_display:{hide_tooltip:1b},
                use_effects:{can_sprint:1b,speed_multiplier:0.7f},unbreakable:{},
                enchantment_glint_override:1b,dyed_color:1234,base_color:"blue"}}
                """.strip().replace("\n","")));
        return new TypedItemEntityRegistry(reverse?List.of(tool,token):List.of(token,tool),List.of(),
                GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static void eq(Object actual,Object expected,String label){
        if(!Objects.equals(actual,expected))throw new AssertionError(label+": "+actual+" != "+expected);
    }
    private static CompoundTag slot(int slot,CompoundTag item){
        var fields=new LinkedHashMap<>(item.children());fields.put("Slot",new ByteTag((byte)slot));return new CompoundTag(fields);
    }
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void refuse(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid saved component admitted");}catch(ProtocolException expected){}
    }
    private static void refuseIO(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid physical owner admitted");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        var reg=registry(false);var codec=new DeclaredItemSave(reg);
        var rows=new ArrayList<Tag>();var wanted=new ArrayList<Tag>();int n=0;
        try(var input=Objects.requireNonNull(DeclaredSharedComponentsNativeTest.class.getResourceAsStream("declared-shared-components-native.tsv"));
            var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var fields=line.split("\t",-1);eq(fields.length,3,"native row columns");
                var original=parse(fields[1]);var normalized=parse(fields[2]);var named=codec.read(original);
                eq(named.stock(),Optional.empty(),"detached named stock mapping");
                eq(codec.write(named),normalized,fields[0]);
                eq(codec.write(codec.read(normalized)),normalized,fields[0]+" second read");
                rows.add(slot(n,original));wanted.add(slot(n,normalized));n++;
            }
        }
        eq(n,19,"direct native bound codec rows");
        for(String invalid:List.of(
                "{attack_animation:{duration:-1}}","{interact_animation:{type:'unknown'}}",
                "{attribute_modifiers:[{type:'probe:unknown',id:'probe:a',amount:1.0d,operation:'add_value'}]}",
                "{attribute_modifiers:[{type:'attack_damage',id:'probe:a',amount:1.0d,operation:'invalid'}]}",
                "{break_sound:'probe:unknown'}","{tooltip_display:{hidden_components:['probe:unknown']}}",
                "{tooltip_display:{unknown:1}}","{use_effects:{speed_multiplier:1.01f}}",
                "{use_effects:{can_sprint:'yes'}}","{use_effects:{unexpected:1}}",
                "{unbreakable:1b}","{waxed:'true'}","{enchantment_glint_override:'false'}",
                "{dye:'ultraviolet'}","{base_color:'unknown'}","{dyed_color:[0.2f,0.7f]}",
                "{tooltip_style:'PROBE:skin'}","{note_block_sound:'probe:../sound'}",
                "{dye:'red',\"minecraft:dye\":'blue'}","{custom_data:{\"calcite:item\":'probe:token'}}")){
            var patch=parse(invalid);
            refuse(()->codec.read(new CompoundTag(Map.of("id",new StringTag(TOKEN),"components",patch))));
        }
        var stock=slot(21,parse("{id:'minecraft:paper',count:3}"));rows.add(stock);wanted.add(stock);
        var root=Files.createTempDirectory("declared-native-shared");
        var id=new UUID(1753,2676);
        try{
            var store=new PlayerSaveFiles(root,Clock.systemUTC());var save=root.resolve(id+".dat");
            var data=new CompoundTag(Map.of("Inventory",new ListTag(10,rows),"fixture",new LongTag(20261228),
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
            try(var out=new GZIPOutputStream(Files.newOutputStream(save))){
                out.write(NbtCodec.writeNamed(new Named("native-shared-item",data)));
            }
            byte[] before=Files.readAllBytes(save);
            refuseIO(()->store.stockInventory().captureExisting(id));
            var holder=store.declaredInventory(reg);var capture=holder.captureExisting(id).orElseThrow();
            var owned=capture.inventory().slot(18,0);
            eq(owned.name(),TOKEN,"real named physical owner");
            var ready=holder.prepare(capture,0);
            if(!Arrays.equals(before,Files.readAllBytes(save)))throw new AssertionError("prepare changed prior primary");
            store.publishCheckpoint(ready,()->{});
            if(!Arrays.equals(before,Files.readAllBytes(root.resolve(id+".dat_old"))))throw new AssertionError("prior backup differs");
            var stored=store.load(id).orElseThrow().data();
            eq(stored.children().get("fixture"),new LongTag(20261228),"unrelated physical save field");
            eq(((ListTag)stored.children().get("Inventory")).elements(),wanted,"all canonical native saved item rows");
            var other=registry(true);var rebound=store.declaredInventory(other);var cold=rebound.captureExisting(id).orElseThrow();
            eq(cold.inventory().slot(18,0).name(),TOKEN,"cold typed name");
            eq(cold.inventory().slot(18,0).item(),other.itemId(TOKEN),"cold typed rebind");
            if(owned.item()==other.itemId(TOKEN))throw new AssertionError("registry identity did not change");
            eq(rebound.write(stored,cold.inventory(),0),stored,"cold canonical re-encoding");
            refuseIO(()->rebound.prepare(capture,0));
            refuse(()->new DeclaredItemSave(other).write(owned));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native declared saved items: 19 direct bound codec rows, all 12 shared defaults, 14 additional bounded codecs; 19 physical named/one stock slot and cold reordered IDs, 20 malformed controls");
    }
}
