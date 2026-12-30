package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemEnchantments.Levels;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native stock table results, post-roll RNG and physical save; no live loot admission. */
public final class StockAuthoredEnchantmentRollTest {
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null)StandaloneSkip.missing("stock play assets");
        var root=Path.of(assets);
        var loot=StockBlockLoot.load(root.resolve("server-26.4.1.jar"),PinnedVanillaRegistrySnapshot.load(root.resolve("registry-wire-779.bin")));
        List<String> source;
        try(var in=Objects.requireNonNull(StockAuthoredEnchantmentRollTest.class.getResourceAsStream("stock-authored-enchantment-native.tsv"))){
            source=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var retained=loot.withSequences(()->calcite.world.SavedRandomSequences.load(9,Optional.empty()));
        try{retained.authoredRoll(StockBlockLoot.AuthoredEnchantedTable.END_CITY);throw new AssertionError("live sequence lent to detached roll");}
        catch(StockBlockLoot.UnsupportedLoot expected){}
        var inline=new Random(22);
        try{loot.commandDrops("{pools:[{rolls:1,entries:[{type:'minecraft:item',name:'minecraft:book',functions:[{function:'minecraft:enchant_with_levels',levels:30}]}]}]}",inline);
            throw new AssertionError("inline enchanted table admitted");}
        catch(StockBlockLoot.UnsupportedLoot expected){}
        check(inline.nextInt()==new Random(22).nextInt(),"inline refusal consumed randomness");
        var at=new ChunkPos(0,0);
        var rows=new ArrayList<CompoundTag>();
        var seeds=new ArrayList<Stack>();
        var dir=Files.createTempDirectory("stock-authored-roll");
        try{
            for(var table:StockBlockLoot.AuthoredEnchantedTable.values()){
                var original=new Random(10);
                try{loot.namedDrops("minecraft:"+table.key,null,original);throw new AssertionError("expanded command admission "+table);}
                catch(StockBlockLoot.UnsupportedLoot expected){}
                check(original.nextInt()==new Random(10).nextInt(),"refusal consumed caller randomness");
                var plan=loot.authoredRoll(table);
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                int total=0,enchanted=0;boolean saved=false;
                for(int i=0;i<256;i++){
                    var rng=new Random(i);var stacks=plan.apply(rng);out.writeInt(stacks.size());
                    for(var stack:stacks){
                        byte[] name=StockItemData.name(stack.item()).getBytes(StandardCharsets.UTF_8);
                        if(name.length>=128)throw new AssertionError("unexpected non-single-byte length");
                        out.writeByte(name.length);out.write(name);out.writeInt(stack.count());
                        int damage=-1,kind=0;var es=new TreeMap<Integer,Integer>();
                        for(var change:stack.patch()){
                            switch(change.component()){
                                case DAMAGE->damage=((NumberValue)change.value()).value();
                                case ENCHANTMENTS,STORED_ENCHANTMENTS->{
                                    kind=change.component()==Component.ENCHANTMENTS?1:2;
                                    if(change.value() instanceof Levels levels)es.putAll(levels.entries());
                                    else if(change.value() instanceof EnchantmentValue v&&!v.empty())es.put(v.index(),v.level());
                                    else throw new AssertionError("unexpected enchantment component");
                                }
                                default->throw new AssertionError("unexpected stack patch "+change.component());
                            }
                        }
                        out.writeInt(damage);out.writeInt(kind);out.writeInt(es.size());
                        for(var entry:es.entrySet()){out.writeInt(entry.getKey());out.writeInt(entry.getValue());}
                        total++;
                        if(kind!=0){
                            enchanted++;
                            if(!saved){
                                rows.add(item(stack,table.ordinal()+1));seeds.add(stack);saved=true;
                            }
                        }
                    }
                    out.writeInt(rng.nextInt());
                }
                String row=table.key+"\t"+total+"\t"+enchanted+"\t"+bytes.size()+"\t"+
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                check(row.equals(source.get(table.ordinal())),"actual "+row+" expected "+source.get(table.ordinal()));
            }
            var selectedBytes=new ByteArrayOutputStream();var ordered=new DataOutputStream(selectedBytes);
            var facts=loot.stockItemFacts();
            for(String item:List.of("diamond_sword","iron_chestplate","bow","book","iron_shovel","fishing_rod","leather_boots","golden_helmet","trident","stick")){
                var stack=new Stack(StockItemData.id("minecraft:"+item),1,List.of());
                for(String key:List.of("","on_mob_spawn_equipment","on_random_loot","on_traded_equipment")){
                    int[] ids=facts.options(key.isEmpty()?null:"#minecraft:"+key);
                    for(int cost:new int[]{1,8,20,30,45})for(int seed:new int[]{1,22,333}){
                        var random=new Random(seed);
                        var picks=facts.select(stack,cost,ids,random);
                        ordered.writeInt(picks.size());
                        for(var pick:picks){ordered.writeInt(pick.id());ordered.writeInt(pick.level());}
                        ordered.writeInt(random.nextInt());
                    }
                }
            }
            String direct="ordered_select\t600\t"+selectedBytes.size()+"\t"+HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(selectedBytes.toByteArray()));
            check(source.size()==8&&source.getLast().equals(direct),"ordered selection "+direct);
            check(rows.size()==7,"all seven real tables produced an enchanted physical candidate");
            check(new ItemEntityAnvil(dir).initializeIfAbsent(at,rows,1,()->{}),"write physical entity sidecar");
            var cold=new ItemEntityAnvil(dir).read(at);
            check(cold.digest().isPresent()&&cold.entities().equals(rows),"cold saved sidecar");
            for(int i=0;i<rows.size();i++){
                var tag=(CompoundTag)cold.entities().get(i).children().get("Item");
                var decoded=StockItemData.fromOwnedStockPlay(tag);
                check(!decoded.partial()&&decoded.stack()!=null
                    &&StockItemData.toSavedPlay(decoded.stack()).equals(StockItemData.toSavedPlay(seeds.get(i))),"cold saved enchanted stack");
            }
        }finally{
            try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("stock authored enchanting: 7 tables x 256 seeds; 7 physical stacks cold");
    }
    private static CompoundTag item(Stack value,int index)throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",new IntArrayTag(new int[]{0,0,0,index}),
            "Pos",vector(1.5,64,1.5),"Motion",vector(0,0,0),"Age",new ShortTag((short)0),
            "PickupDelay",new ShortTag((short)0),"Health",new ShortTag((short)5),"Item",StockItemData.toSavedPlay(value)));
    }
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
}
