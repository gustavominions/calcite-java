package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockGameRules;
import calcite.world.StockItemData;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Exact native #1808 particle, basic item predicate and boolean choices. */
public final class StockTargetSuggestionsTest {
    private static final Set<String> TAGS=Set.of("minecraft:test_sticks","minecraft:test_tools","rig:tools");
    private static final StockGameRules RULES=new StockGameRules(new CompoundTag(Map.of()),false);

    private static java.util.Optional<PlayCommandSuggestions.Response> suggest(String input,int permission) {
        return StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(59,input),permission,
                List::of,Set::of,()->TAGS,name->RULES.known(name)&&!RULES.number(name));
    }
    private static List<String> reply(String input,int permission,int start,int end)throws Exception {
        var got=suggest(input,permission).orElseThrow();
        if(got.id()!=59||got.start()!=start||got.length()!=end-start)throw new AssertionError(input+" "+got);
        var read=new PacketReader(got.encode());
        if(read.varInt()!=PlayCommandSuggestions.RESPONSE||read.varInt()!=59||
                read.varInt()!=start||read.varInt()!=end-start||read.varInt()!=got.suggestions().size())
            throw new AssertionError("packet header: "+input);
        for(String choice:got.suggestions())if(!read.string(32767).equals(choice)||read.bool())
            throw new AssertionError("packet body: "+input);
        read.finish();
        return got.suggestions();
    }
    private static void check(String input,int start,int end,String... choices)throws Exception {
        for(int permission:new int[]{2,3,4})if(!reply(input,permission,start,end).equals(List.of(choices)))
            throw new AssertionError("native choices: "+input);
    }
    private static void large(String input,int start,int end,int count,String sha)throws Exception {
        for(int permission:new int[]{2,3,4}){
            var got=reply(input,permission,start,end);
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.join("|",got).getBytes(StandardCharsets.UTF_8)));
            if(got.size()!=count||!hash.equals(sha))throw new AssertionError("native list: "+input);
        }
    }

    public static void main(String[] args)throws Exception {
        large("/particle ",10,10,128,"8b21816f57a37e1defa4aa60d519d053a40ea385fae77a8a443015949d808416");
        check("/particle flame",10,15,"minecraft:copper_fire_flame", "minecraft:flame", "minecraft:small_flame", "minecraft:soul_fire_flame");
        check("/particle FLAME",10,15,"minecraft:copper_fire_flame", "minecraft:flame", "minecraft:small_flame", "minecraft:soul_fire_flame");
        check("/particle smoke",10,15,"minecraft:campfire_cosy_smoke", "minecraft:campfire_signal_smoke", "minecraft:large_smoke", "minecraft:smoke", "minecraft:white_smoke");
        check("/particle minecraft:smoke",0,0);
        large("/particle minecraft:",10,20,128,"8b21816f57a37e1defa4aa60d519d053a40ea385fae77a8a443015949d808416");
        check("/particle dust",10,14,"minecraft:dust", "minecraft:dust_color_transition", "minecraft:dust_pillar", "minecraft:dust_plume", "minecraft:falling_dust");
        check("/particle particle",0,0);
        check("/particle spark",10,15,"minecraft:electric_spark");
        check("/execute anchored eyes run particle FL",36,38,"minecraft:copper_fire_flame", "minecraft:flame", "minecraft:flash", "minecraft:small_flame", "minecraft:soul_fire_flame");
        large("/clear @s ",10,10,1000,"25ae9d2f5962c588a67160efde0b5a71644dafcfe1414b26c6025733dcfea22f");
        check("/clear @s diamond_b",10,19,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/clear @s DIAMOND_B",10,19,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/clear @s diamond",17,17,"[");
        check("/clear @s minecraft:diamond",27,27,"[");
        check("/clear @s *",11,11,"[");
        check("/clear @s #",11,11,"minecraft:test_sticks", "minecraft:test_tools", "rig:tools");
        check("/clear @s #test",11,15,"minecraft:test_sticks", "minecraft:test_tools");
        check("/clear @s #tools",11,16,"minecraft:test_tools", "rig:tools");
        check("/clear @s #minecraft:test_sticks",32,32,"[");
        check("/clear @s #rig:tools",20,20,"[");
        check("/clear @s #rig:",11,15,"rig:tools");
        check("/clear @s #missing",0,0);
        check("/clear @s #TEST",11,15,"minecraft:test_sticks", "minecraft:test_tools");
        check("/clear Steve iron_sw",13,20,"minecraft:iron_sword");
        check("/execute if items entity @s weapon.mainhand diamond_b",44,53,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/execute unless items entity @s weapon.mainhand #test",49,53,"minecraft:test_sticks", "minecraft:test_tools");
        check("/execute if items entity @s inventory.* #rig:tools",50,50,"[");
        check("/execute if items entity @s hotbar.0 *",38,38,"[");
        check("/execute as \"あ\" run clear @s #test",30,34,"minecraft:test_sticks", "minecraft:test_tools");
        check("/execute run execute if items entity @s weapon.mainhand diamond",63,63,"[");
        check("/gamerule minecraft:keep_inventory ",35,35,"false", "true");
        check("/gamerule minecraft:keep_inventory t",35,36,"true");
        check("/gamerule minecraft:keep_inventory TRUE",35,39,"true");
        check("/gamerule minecraft:keep_inventory true",0,0);
        check("/gamerule minecraft:pvp f",24,25,"false");
        check("/gamerule minecraft:pvp False",24,29,"false");
        check("/gamerule minecraft:advance_time ",33,33,"false", "true");
        check("/gamerule minecraft:advance_time x",0,0);
        check("/execute run gamerule minecraft:pvp F",36,37,"false");
        for(int permission:new int[]{0,1,5})for(String input:List.of(
                "/particle ","/clear @s #","/execute if items entity @s weapon.mainhand *","/gamerule minecraft:pvp "))
            if(suggest(input,permission).isPresent())throw new AssertionError("unexpected permission");

        var deniedTagLookup=(java.util.function.Supplier<Set<String>>)()->{throw new AssertionError("unneeded tag lookup");};
        var deniedRuleLookup=(java.util.function.Predicate<String>)name->{throw new AssertionError("unneeded rule lookup");};
        for(String input:List.of("/clear @s diamond","/clear @s *","/particle smoke","/give @s diamond","/waypoint modify @s color "))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2,
                    List::of,Set::of,deniedTagLookup,deniedRuleLookup).isEmpty())
                throw new AssertionError("missing independent route: "+input);
        for(String input:List.of("/execute if items block 1 2 3 container.0 #","/clear @s diamond[","/clear @s # test",
                "/particle smoke 1 2 3 ","/summon ","/locate ","/effect give @s ","/enchant @s ",
                "/gamerule minecraft:random_tick_speed ","/gamerule minecraft:max_minecart_speed "))
            if(suggest(input,2).isPresent())throw new AssertionError("unsupported route: "+input);
        var missing=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/clear @s #"),2,
                List::of,Set::of,Set::of,deniedRuleLookup).orElseThrow();
        if(!missing.suggestions().isEmpty())throw new AssertionError("missing tags fabricated");

        String input="/clear @s #test_st";
        var chosen=suggest(input,2).orElseThrow();
        if(!chosen.suggestions().equals(List.of("minecraft:test_sticks")))throw new AssertionError("tag choice");
        String complete=input.substring("/clear @s ".length(),chosen.start())+chosen.suggestions().getFirst();
        int stick=StockItemData.id("minecraft:stick"),diamond=StockItemData.id("minecraft:diamond");
        var predicate=StockItemTest.compile(complete,name->{
            if(!name.equals("minecraft:test_sticks"))throw new AssertionError(name);
            return Set.of(stick);
        });
        if(!predicate.test(new ScalarItemStacks.Stack(stick,1,List.of()))||
                predicate.test(new ScalarItemStacks.Stack(diamond,1,List.of())))
            throw new AssertionError("selected tag not executable");
        var selectedRule=suggest("/gamerule minecraft:pvp f",2).orElseThrow();
        var value=RULES.parse("pvp",selectedRule.suggestions().getFirst());
        if(value==null||value!=0||!RULES.set("pvp",value)||RULES.flag("pvp"))
            throw new AssertionError("selected boolean rule not accepted by owner codec");
        System.out.println("40 native target fixtures, caps, packets, refusals, executable tag/rule choices passed");
    }
}
