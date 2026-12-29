package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Actual admitted loot command composition and stock block rolling. */
public final class StockLootExpansionTest {
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static Map<String,String> cases()throws Exception{
        var map=new LinkedHashMap<String,String>();
        try(var in=Objects.requireNonNull(StockLootExpansionTest.class.getResourceAsStream("stock-loot-expansion-cases.tsv"))){
            for(String row:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var fields=row.split("\t",2);map.put(fields[0],fields[1]);
            }
        }
        return map;
    }
    private static void checkNative(StockBlockLoot loot)throws Exception{
        var cases=cases();int count=0;
        try(var in=Objects.requireNonNull(StockLootExpansionTest.class.getResourceAsStream("stock-loot-expansion-native.tsv"))){
            for(String row:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var fields=row.split("\t",-1);var random=new Random(Long.parseLong(fields[1]));
                var result=loot.commandDrops(cases.get(fields[0]),random);
                var words=new ArrayList<String>();
                for(var stack:result){
                    check(stack.patch().isEmpty(),"unexpected result patch "+stack);
                    words.add(StockItemData.name(stack.item())+"="+stack.count());
                }
                String made=String.join(",",words);int continuation=random.nextInt();
                check(made.equals(fields[2])&&continuation==Integer.parseInt(fields[3]),row+" -> "+made+" / "+continuation);
                count++;
            }
        }
        check(count==144,"actual native fixture size");
        System.out.println("144 native inline composite roll outputs and exact next RNG word (9 cases x 16 seeds)");
    }
    private static Stack tool(String name,String enchant,int level){
        return new Stack(StockItemData.id("minecraft:"+name),1,enchant==null?List.of():List.of(
                new Change(Component.ENCHANTMENTS,new StockItemEnchantments.Levels(Map.of(
                        StockEnchantmentRegistry.builtin().index("minecraft:"+enchant),level)))));
    }
    private static int block(String text){
        var fields=new LinkedHashMap<String,Tag>();
        int open=text.indexOf('[');
        fields.put("id",new StringTag("minecraft:"+(open<0?text:text.substring(0,open))));
        if(open>=0){
            var props=new LinkedHashMap<String,Tag>();
            for(var one:text.substring(open+1,text.length()-1).split(",")){
                var f=one.split("=",2);props.put(f[0],new StringTag(f[1]));
            }
            fields.put("properties",new CompoundTag(props));
        }
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(fields));
    }
    private record Case(int state,Stack tool){}
    private static Case[] workloads(StockBlockLoot loot){
        Stack fortune=tool("diamond_pickaxe","fortune",3),silk=tool("diamond_pickaxe","silk_touch",1),
                pick=tool("iron_pickaxe",null,0),shears=tool("shears",null,0);
        var cases=new Case[]{
            new Case(block("stone"),null),new Case(block("stone"),silk),new Case(block("stone"),pick),
            new Case(block("gravel"),fortune),new Case(block("gravel"),pick),new Case(block("diamond_ore"),fortune),
            new Case(block("lapis_ore"),fortune),new Case(block("copper_ore"),fortune),new Case(block("redstone_ore"),fortune),
            new Case(block("glowstone"),fortune),new Case(block("melon"),fortune),new Case(block("wheat[age=7]"),fortune),
            new Case(block("potatoes[age=7]"),null),new Case(block("carrots[age=7]"),fortune),
            new Case(block("oak_leaves[distance=7,persistent=false]"),null),
            new Case(block("oak_leaves[distance=7,persistent=false]"),shears),
            new Case(block("snow[layers=5]"),silk),new Case(block("candle[candles=3]"),null),
            new Case(block("amethyst_cluster[facing=up]"),pick),new Case(block("short_grass"),fortune),
            new Case(block("dirt"),null),new Case(block("sand"),null),new Case(block("clay"),null),
            new Case(block("coal_ore"),fortune)
        };
        for(var c:cases)check(loot.supports(c.state),"unsupported bench block "+c);
        return cases;
    }
    private static final StockBlockLoot.BlockContext BLOCK_CONTEXT=new StockBlockLoot.BlockContext(true,(x,y,z)->OptionalInt.empty());
    private static long run(StockBlockLoot loot,Case[] cases,int repetitions,long seed){
        var random=new Random(seed);long sink=0;
        for(int n=0;n<repetitions;n++)for(var c:cases){
            var got=loot.drops(c.state,c.tool,random,BLOCK_CONTEXT);
            sink=31*sink+got.size();
            for(int x=0;x<got.size();x++){
                var s=got.get(x);sink=(sink*31+s.item())*31+s.count();
            }
        }
        return sink^random.nextInt();
    }
    private static void benchmark(StockBlockLoot loot){
        var cases=workloads(loot);
        var tm=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var pm=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        long warmup=0;
        for(int n=0;n<8;n++)warmup^=run(loot,cases,2_000,n);
        System.out.printf("warmup=%016x%n",warmup);
        int reps=6_000;
        for(int round=0;round<5;round++){
            long a=tm.getCurrentThreadAllocatedBytes(),p=pm.getProcessCpuTime(),c=tm.getCurrentThreadCpuTime(),t=System.nanoTime();
            long digest=run(loot,cases,reps,1771L+round);
            long wall=System.nanoTime()-t,cpu=tm.getCurrentThreadCpuTime()-c,process=pm.getProcessCpuTime()-p,allocated=tm.getCurrentThreadAllocatedBytes()-a;
            double count=reps*cases.length;
            System.out.printf(Locale.ROOT,"round=%d wall_us=%.4f thread_us=%.4f process_us=%.4f alloc_b=%.3f digest=%016x%n",
                    round,wall/count/1000,cpu/count/1000,process/count/1000,allocated/count,digest);
        }
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var loot=StockBlockLoot.load(assets.resolve("server-26.4.1.jar"),PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
        if(args.length==1&&args[0].equals("--bench")){benchmark(loot);return;}
        checkNative(loot);
    }
}
