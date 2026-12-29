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

/** Real named saved-item metadata only; never activates an item or a game effect. */
public final class DeclaredStockTuningNativeTest {
    private static final String TOKEN="probe:token",DEVICE="probe:device";
    private static CompoundTag parse(String text){
        var got=CommandSnbtPrefix.read(text,0).orElseThrow(()->new AssertionError(text));
        if(got.end()!=text.length()||!(got.value() instanceof CompoundTag tag))throw new AssertionError(text);
        return tag;
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var token=new TypedItemEntityRegistry.Named(TOKEN,parse("{max_stack:16}"));
        var device=new TypedItemEntityRegistry.Named(DEVICE,parse("""
                {max_stack:1,components:{food:{nutrition:3,saturation:0.5f},
                weapon:{item_damage_per_attack:2},attack_range:{max_reach:4.0f},glider:{},
                use_cooldown:{seconds:1.5f,cooldown_group:"probe:cooldown"},potion_contents:{potion:"minecraft:water"},tool:{rules:[]}}}
                """.strip().replace("\n","")));
        return new TypedItemEntityRegistry(reverse?List.of(device,token):List.of(token,device),List.of(),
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
        try{f.run();throw new AssertionError("invalid saved tuning admitted");}catch(ProtocolException expected){}
    }
    private static void refuseIO(Checked f)throws Exception{
        try{f.run();throw new AssertionError("invalid physical owner admitted");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        var reg=registry(false);var codec=new DeclaredItemSave(reg);
        var rows=new ArrayList<Tag>();var wanted=new ArrayList<Tag>();int n=0;
        try(var input=Objects.requireNonNull(DeclaredStockTuningNativeTest.class.getResourceAsStream("declared-stock-tuning-native.tsv"));
            var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var fields=line.split("\t",-1);eq(fields.length,3,"native row fields");
                var raw=parse(fields[1]);var canonical=parse(fields[2]);var named=codec.read(raw);
                eq(named.stock(),Optional.empty(),"never a live stock stack");
                eq(codec.write(named),canonical,fields[0]);
                eq(codec.write(codec.read(canonical)),canonical,fields[0]+" normalized reread");
                rows.add(slot(n,raw));wanted.add(slot(n,canonical));n++;
            }
        }
        eq(n,31,"direct native named tuning rows");
        int invalidCount=0;
        for(String invalid:List.of(
                "{use_cooldown:{seconds:0f}}","{damage_resistant:{types:'#probe:unknown'}}",
                "{weapon:{item_damage_per_attack:-1}}","{attack_range:{max_reach:65f}}",
                "{enchantable:{value:0}}","{repairable:{items:'probe:unknown'}}","{repairable:{items:'#probe:unknown'}}",
                "{piercing_weapon:{hit_sound:'probe:unknown'}}","{villager_food:{nutrition:0}}",
                "{tool:{default_mining_speed:2f}}","{tool:{rules:[{blocks:'#probe:unknown',speed:1f}]}}",
                "{equippable:{slot:'unknown'}}","{equippable:{slot:'head',allowed_entities:'probe:unknown'}}",
                "{mob_visibility:{targeting_entity_types:'zombie',visibility:-1f}}",
                "{blocks_attacks:{damage_reductions:[{base:0f,factor:1f,horizontal_blocking_angle:0f}]}}",
                "{kinetic_weapon:{delay_ticks:-1}}",
                "{consumable:{on_consume_effects:[{type:'probe:unknown'}]}}",
                "{death_protection:{death_effects:[{type:'apply_effects',effects:[{id:'probe:unknown'}]}]}}",
                "{minimum_attack_charge:1.5f}","{damage_type:'probe:unknown'}","{block_transformer:'probe:unknown'}",
                "{glider:'yes'}","{intangible_projectile:1b}","{compostable:{}}",
                "{cooking_fuel:{burn_time:100}}","{brewing_fuel:{uses:'PROBE:bad',speed_multiplier:1f}}",
                "{food:{nutrition:-1,saturation:0.5f}}","{potion_contents:'probe:unknown'}",
                "{potion_duration_scale:-1f}","{suspicious_stew_effects:[{id:'probe:unknown'}]}",
                "{ominous_bottle_amplifier:5}","{can_break:{blocks:'#probe:unknown'}}",
                "{can_place_on:{blocks:'stone',nbt:{arbitrary:1}}}",
                "{entity_data:{id:'minecraft:player',Health:20f}}")){
            var patch=parse(invalid);
            refuse(()->codec.read(new CompoundTag(Map.of("id",new StringTag(TOKEN),"components",patch))));
            invalidCount++;
        }
        var badDefault=new TypedItemEntityRegistry.Named("probe:invalid",parse("{components:{use_cooldown:{seconds:0f}}}"));
        var invalidRegistry=new TypedItemEntityRegistry(List.of(badDefault),List.of(),GeneratedStateCodec.stock(),Map.of(),false);
        refuse(()->new DeclaredItemSave(invalidRegistry).read(parse("{id:'probe:invalid'}")));invalidCount++;
        var stock=slot(33,parse("{id:'minecraft:paper',count:3}"));rows.add(stock);wanted.add(stock);
        var root=Files.createTempDirectory("declared-native-tuning");var id=new UUID(1753,2678);
        try{
            var store=new PlayerSaveFiles(root,Clock.systemUTC());var save=root.resolve(id+".dat");
            var data=new CompoundTag(Map.of("Inventory",new ListTag(10,rows),"fixture",new LongTag(20261229),
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
            try(var out=new GZIPOutputStream(Files.newOutputStream(save))){
                out.write(NbtCodec.writeNamed(new Named("native-named-tuning",data)));
            }
            byte[] before=Files.readAllBytes(save);refuseIO(()->store.stockInventory().captureExisting(id));
            var holder=store.declaredInventory(reg);var capture=holder.captureExisting(id).orElseThrow();
            var owned=capture.inventory().slot(30,0);eq(owned.name(),TOKEN,"saved named data");
            var ready=holder.prepare(capture,0);
            if(!Arrays.equals(before,Files.readAllBytes(save)))throw new AssertionError("prepare changed primary");
            store.publishCheckpoint(ready,()->{});
            if(!Arrays.equals(before,Files.readAllBytes(root.resolve(id+".dat_old"))))throw new AssertionError("prior backup differs");
            var stored=store.load(id).orElseThrow().data();
            eq(stored.children().get("fixture"),new LongTag(20261229),"unrelated physical field");
            eq(((ListTag)stored.children().get("Inventory")).elements(),wanted,"canonical native metadata");
            var other=registry(true);var rebound=store.declaredInventory(other);var cold=rebound.captureExisting(id).orElseThrow();
            eq(cold.inventory().slot(30,0).name(),TOKEN,"cold named owner");
            eq(cold.inventory().slot(30,0).item(),other.itemId(TOKEN),"cold rebind");
            if(owned.item()==other.itemId(TOKEN))throw new AssertionError("registry order did not change");
            eq(rebound.write(stored,cold.inventory(),0),stored,"cold metadata");
            refuseIO(()->rebound.prepare(capture,0));
            refuse(()->new DeclaredItemSave(other).write(owned));
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("native declared stock tuning: 31 direct named stack results, 30 bounded saved codecs, 31 physical named/one stock slot, cold registry reorder, "+invalidCount+" invalid controls");
    }
}
