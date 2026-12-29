package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import calcite.world.VerifiedVanillaBundle;

import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

public final class StockLootPredicateRegistryTest {
    private static final String SHEAR="minecraft:"+StockLootPredicatePlans.SHEAR;
    private static final String SILK="minecraft:"+StockLootPredicatePlans.SILK;
    private static final String FAST="minecraft:"+StockLootPredicatePlans.FAST;
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null)StandaloneSkip.missing("stock play assets");
        Path jar=Path.of(assets).resolve("server-26.4.1.jar");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(assets).resolve("registry-wire-779.bin"));
        List<String> expected;
        try(var in=Objects.requireNonNull(StockLootPredicateRegistryTest.class.getResourceAsStream("stock-loot-predicate-registry-native.tsv"))){
            expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        }
        Path temp=Files.createTempDirectory("stock-loot-predicate");
        try{
            var detached=StockBlockLoot.load(jar,registry);
            check(expected.equals(witness(detached)),"detached native predicate registry");
            var held=VerifiedVanillaBundle.openForBoot(jar,temp.resolve("cache"));
            var cold=StockBlockLoot.load(held,registry);
            check(expected.equals(witness(cold)),"cold native predicate registry");
            var warm=StockBlockLoot.load(VerifiedVanillaBundle.openForBoot(temp.resolve("absent.jar"),temp.resolve("cache")),registry);
            check(expected.equals(witness(warm)),"warm native predicate registry");
            var source=warm.stockPredicateSource();
            var seq=calcite.world.SavedRandomSequences.load(5,Optional.empty());
            var owner=warm.withSequences(()->seq);
            check(owner.stockPredicateSource()==source&&expected.equals(witness(owner)),"retained stock source after actual owner bind");
            try{source.nativeEntries().clear();throw new AssertionError("mutable stock predicate registry");}
            catch(UnsupportedOperationException expectedRefusal){}
            byte[] bytes=source.nativeRegistry();bytes[0]^=1;
            check(expected.equals(witness(owner)),"witness bytes exposed mutable registry");
            try{owner.stockPredicate("minecraft:unknown",0,null);throw new AssertionError("new predicate admitted");}
            catch(StockBlockLoot.UnsupportedLoot expectedRefusal){}
            // Actual named predicate consumers retain the original block
            // table outcome and RNG semantics on each cold catalog.
            var reg=VanillaWorldRegistries.v26_4_1();
            for(String name:List.of("stone","diamond_ore","oak_leaves","short_grass","pale_hanging_moss")){
                int state=reg.blockStates().decode(new NbtCodec.StringTag("minecraft:"+name));
                if(!detached.supports(state))throw new AssertionError("existing stock table missing "+name);
                for(Stack tool:controls())for(int seed=0;seed<16;seed++){
                    var a=new Random(seed);var b=new Random(seed);var c=new Random(seed);
                    var x=detached.drops(state,tool,a);
                    var y=cold.drops(state,tool,b);var z=warm.drops(state,tool,c);
                    long next=a.nextLong();
                    check(x.equals(y)&&x.equals(z)&&next==b.nextLong()&&next==c.nextLong(),
                            "actual stock loot result "+name+"/"+seed);
                }
            }
            System.out.println("complete three native predicate rows, 3,372 native item decisions, 14 patched decisions, 37,840 state decisions; cold/warm/retained actual loot owners and compiled stock rolls");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static List<String> witness(StockBlockLoot owner)throws Exception{
        var source=owner.stockPredicateSource();
        var out=new ArrayList<String>();
        for(var row:source.nativeEntries().entrySet()){
            byte[] data=NbtCodec.writeNetwork(row.getValue());
            out.add("R\tminecraft:"+row.getKey()+"\t"+data.length+"\t"+sha(data));
        }
        byte[] bytes=source.nativeRegistry();var crc=new CRC32();crc.update(bytes);
        out.add("S\t"+source.nativeEntries().size()+"\t"+bytes.length+"\t"+sha(bytes)+"\t"+crc.getValue());
        var items=new ByteArrayOutputStream();
        int count=ScalarItemStacks.builtin().itemCount();
        for(int item=0;item<count;item++)append(owner,items,new Stack(item,1,List.of()));
        byte[] matches=items.toByteArray();
        out.add("I\t"+count+"\t"+matches.length+"\t"+sha(matches));
        var changed=new ByteArrayOutputStream();
        for(Stack stack:controls())append(owner,changed,stack);
        out.add("C\t"+changed.size()+"\t"+HexFormat.of().formatHex(changed.toByteArray()));
        int states=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var holds=new byte[states];
        for(int state=0;state<states;state++)holds[state]=(byte)(owner.stockPredicate(FAST,state,null)?1:0);
        out.add("B\t"+states+"\t"+sha(holds));
        return out;
    }
    private static void append(StockBlockLoot loot,ByteArrayOutputStream out,Stack stack){
        out.write(loot.stockPredicate(SHEAR,0,stack)?1:0);
        out.write(loot.stockPredicate(SILK,0,stack)?1:0);
    }
    private static List<Stack> controls(){
        int silk=StockEnchantmentRegistry.builtin().index("minecraft:silk_touch");
        int fortune=StockEnchantmentRegistry.builtin().index("minecraft:fortune");
        int efficiency=StockEnchantmentRegistry.builtin().index("minecraft:efficiency");
        return Arrays.asList(null,
                stack("diamond_pickaxe",Component.ENCHANTMENTS,new EnchantmentValue(silk,1)),
                stack("diamond_pickaxe",Component.ENCHANTMENTS,new EnchantmentValue(fortune,3)),
                stack("shears",Component.ENCHANTMENTS,new EnchantmentValue(silk,2)),
                stack("enchanted_book",Component.STORED_ENCHANTMENTS,new EnchantmentValue(silk,1)),
                stack("diamond_pickaxe",Component.ENCHANTMENTS,null),
                stack("diamond_pickaxe",Component.ENCHANTMENTS,new StockItemEnchantments.Levels(Map.of(silk,1,efficiency,5))));
    }
    private static Stack stack(String id,Component key,Value value){
        return new Stack(StockItemData.id("minecraft:"+id),1,List.of(new Change(key,value)));
    }
    private static void check(boolean valid,String why){if(!valid)throw new AssertionError(why);}
    private static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
}
