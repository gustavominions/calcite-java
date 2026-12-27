package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Native #1808 block-state, item-ID and projected saved-component completion. */
public final class StockMaterialSuggestionsTest {
    private static List<String> reply(String input,int permission,int start,int end)throws Exception {
        var request=new PlayCommandSuggestions.Request(47,input);
        var got=StockScalarSuggestions.suggestions(request,permission).orElseThrow();
        if(got.id()!=47||got.start()!=start||got.length()!=end-start)throw new AssertionError(input+" "+got);
        var read=new PacketReader(got.encode());
        if(read.varInt()!=PlayCommandSuggestions.RESPONSE||read.varInt()!=47||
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
            if(got.size()!=count||!hash.equals(sha))throw new AssertionError("native capped list: "+input);
        }
    }

    private static void itemTail(String input,String... choices)throws Exception {
        check(input,input.length(),input.length(),choices);
    }
    private static void componentProjection()throws Exception {
        String start="/give @s diamond[";
        var names=reply(start,2,start.length(),start.length());
        if(names.size()!=93||!names.getFirst().equals("!")||!names.contains("minecraft:damage=")||
                names.contains("minecraft:map_post_processing=")||names.contains("minecraft:additional_trade_cost=")||
                names.contains("minecraft:creative_slot_lock=")||names.contains("minecraft:unknown="))
            throw new AssertionError("saved-codec projection only");
        String remove=start+"!";
        if(!reply(remove,2,remove.length(),remove.length()).equals(names.subList(1,names.size())
                .stream().map(s->s.substring(0,s.length()-1)).toList()))throw new AssertionError("same saved names on removal");
        String again=start+"max_stack_size=5,";
        if(!reply(again,2,again.length(),again.length()).equals(names))throw new AssertionError("next component names");
        String duplicate=again+"max_stack_size";
        if(!reply(duplicate,2,duplicate.length(),duplicate.length()).equals(names))throw new AssertionError("native duplicate cursor");
        var valid=StockGiveArguments.parse("give @s diamond[max_stack_size=5] 3");
        var max=calcite.wire.ScalarItemStacks.builtin().effective(valid.item(),calcite.wire.ScalarItemStacks.Component.MAX_STACK_SIZE);
        if(!max.equals(new calcite.wire.ScalarItemStacks.NumberValue(5))||valid.count()!=3)
            throw new AssertionError("component suggestion accepted by actual give owner parser");
    }

    public static void main(String[] args)throws Exception {
        large("/setblock 1 2 3 ",16,16,1000,"2c4790dbce335e5bbc9bf16345a1bb9f7b507e8750e0b4d39189dae38b3b3483");
        check("/setblock 1 2 3 oak_st",16,22,"minecraft:dark_oak_stairs", "minecraft:oak_stairs", "minecraft:pale_oak_stairs");
        check("/setblock 1 2 3 OAK_ST",16,22,"minecraft:dark_oak_stairs", "minecraft:oak_stairs", "minecraft:pale_oak_stairs");
        check("/setblock 1 2 3 oak_stairs",26,26,"[");
        check("/setblock 1 2 3 chest",21,21,"[");
        check("/setblock 1 2 3 stone",0,0);
        check("/setblock 1 2 3 oak_stairs[",27,27,"]", "facing=", "half=", "shape=", "waterlogged=");
        check("/setblock 1 2 3 oak_stairs[f",27,28,"facing=");
        check("/setblock 1 2 3 oak_stairs[facing",33,33,"=");
        check("/setblock 1 2 3 oak_stairs[facing=",34,34,"east", "north", "south", "west");
        check("/setblock 1 2 3 oak_stairs[facing=e",34,35,"east", "north", "south", "west");
        check("/setblock 1 2 3 oak_stairs[facing=east",38,38,",", "]");
        check("/setblock 1 2 3 oak_stairs[facing=east,h",39,40,"half=");
        check("/setblock 1 2 3 oak_stairs[facing=east,f",0,0);
        check("/setblock 1 2 3 oak_stairs[half=top,waterlogged=",48,48,"false", "true");
        check("/setblock 1 2 3 oak_stairs[half=top]",0,0);
        check("/setblock 1 2 3 chest[facing=north]",0,0);
        check("/setblock 1 2 3 oak_stairs[ facing= west, h",42,43,"half=");
        check("/setblock 1 2 3 redstone_wire[power=",36,36,"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15");
        check("/setblock 1 2 3 redstone_wire[power=1X",36,38,"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15");
        check("/setblock 1 2 3 redstone_wire[power=+1",38,38,",", "]");
        check("/setblock 1 2 3 redstone_wire[power=01",38,38,",", "]");
        check("/setblock 1 2 3 water[level=",28,28,"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15");
        check("/setblock 1 2 3 oak_stairs[half=top,shape=straight,facing=north,waterlogged=false",81,81,"]");
        check("/fill 1 2 3 4 5 6 oak_st",18,24,"minecraft:dark_oak_stairs", "minecraft:oak_stairs", "minecraft:pale_oak_stairs");
        large("/execute if block 1 2 3 ",24,24,1000,"2c4790dbce335e5bbc9bf16345a1bb9f7b507e8750e0b4d39189dae38b3b3483");
        large("/fill 1 2 3 4 5 6 stone replace ",32,32,1000,"2c4790dbce335e5bbc9bf16345a1bb9f7b507e8750e0b4d39189dae38b3b3483");
        large("/clone 1 2 3 4 5 6 7 8 9 filtered ",34,34,1000,"2c4790dbce335e5bbc9bf16345a1bb9f7b507e8750e0b4d39189dae38b3b3483");
        check("/execute if block 1 2 3 oak_st",24,30,"minecraft:dark_oak_stairs","minecraft:oak_stairs","minecraft:pale_oak_stairs");
        check("/execute unless block 1 2 3 dirt",0,0);
        check("/execute if block 1 2 3 oak_stairs",0,0);
        check("/execute run execute unless block 1 2 3 oak_st",40,46,"minecraft:dark_oak_stairs","minecraft:oak_stairs","minecraft:pale_oak_stairs");
        check("/fill 1 2 3 4 5 6 stone replace oak_st",32,38,"minecraft:dark_oak_stairs","minecraft:oak_stairs","minecraft:pale_oak_stairs");
        check("/clone 1 2 3 4 5 6 7 8 9 filtered oak_st",34,40,"minecraft:dark_oak_stairs","minecraft:oak_stairs","minecraft:pale_oak_stairs");
        check("/fill ~ ~ ~ ~1 ~1 ~1 stone",0,0);
        check("/fill 1 2 3 4 5 6 oak_stairs[half=",34,34,"bottom", "top");
        check("/execute anchored eyes run setblock ^ ^ ^2 oak_st",43,49,"minecraft:dark_oak_stairs", "minecraft:oak_stairs", "minecraft:pale_oak_stairs");
        check("/execute run execute run fill 1 2 3 4 5 6 redstone_wire[power=",62,62,"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15");
        large("/give @s ",9,9,1000,"f40c5bebe54990bf3ef0b296695ee3698abae84b46b83967ff7df94f0129bda9");
        check("/give @s diamond_b",9,18,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/give @s DIAMOND_B",9,18,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/give @s diamond",16,16,"[");
        check("/give @s minecraft:diamond",26,26,"[");
        // Four original Calx commands.calx CAL-165 item component fixtures.
        check("/give @s diamond[max_st",17,23,"!","minecraft:max_stack_size=");
        check("/give @s diamond[!max_d",18,23,"minecraft:max_damage");
        check("/give @s diamond[max_stack_size",31,31,"=");
        check("/give @s diamond[max_stack_size=5",33,33,",","]");
        // Same source cursor transitions with actual scalar/metadata codecs.
        itemTail("/give @s stick[!damage",",","]");
        itemTail("/give @s stick[damage = 1 ",",","]");
        itemTail("/give @s stick[custom_data={foo:1}",",","]");
        itemTail("/give @s stick[custom_name='demo'",",","]");
        itemTail("/give @s stick[enchantment_glint_override=true",",","]");
        check("/give @s stick[max_stack_size=0",0,0);
        check("/give @s stick[max_stack_size=",0,0);
        check("/give @s stick[damage=1]",0,0);
        check("/give @s stick[damage=-1",0,0);
        check("/give @s diamond[unknown",17,24,"!");
        componentProjection();
        itemTail("/item replace entity @s weapon.mainhand with diamond_sword[damage=3",",","]");
        itemTail("/item replace block 1 2 3 container.0 with diamond_sword[damage=3",",","]");
        itemTail("/item fill entity @s hotbar.0 with diamond[max_stack_size=5",",","]");
        itemTail("/item fill block 1 2 3 container.0 with diamond[max_stack_size=5",",","]");
        itemTail("/item override entity @s weapon.mainhand with diamond_sword[damage=3",",","]");
        itemTail("/item override block 1 2 3 container.0 with diamond[max_stack_size=5",",","]");
        itemTail("/execute anchored eyes run give @s diamond[max_stack_size=5",",","]");

        check("/give @s diamond_sword",22,22,"[");
        check("/give @s nowhere",0,0);
        check("/give Steve iron_sw",12,19,"minecraft:iron_sword");
        check("/give @s blocks",9,15,"minecraft:music_disc_blocks");
        check("/execute as \"あ\" run give @s diamond_b",28,37,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/item replace entity @s weapon.mainhand with diamond_b",45,54,"minecraft:diamond_block", "minecraft:diamond_boots");
        check("/item replace block 1 2 3 container.0 with iron_sw",43,50,"minecraft:iron_sword");
        check("/item fill entity @s hotbar.0 with oak_st",35,41,"minecraft:dark_oak_stairs", "minecraft:oak_stairs", "minecraft:pale_oak_stairs");
        check("/item fill block 1 2 3 container.0 with diamond",47,47,"[");
        check("/item override entity @s weapon.mainhand with diamond_sword",59,59,"[");
        check("/item override block 1 2 3 container.0 with stick",49,49,"[");
        for(int permission:new int[]{0,1,5})for(String text:List.of(
                "/setblock 1 2 3 oak_st","/fill 1 2 3 4 5 6 stone","/give @s diamond_b","/give @s diamond[max_st","/item replace entity @s weapon.mainhand with stick"))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,text),permission).isPresent())
                throw new AssertionError("unexpected permission: "+text);
        for(String text:List.of("/setblock 1 2 3 chest{","/setblock 1 2 3 oak_stairs[\"facing",
                "/fill 1 2 3 4 5 6 stone replace #logs","/execute if block 1 2 3 oak_stairs[","/execute unless block 1 2 3 chest{",
                "/clone 1 2 3 4 5 6 7 8 9 filtered #logs","/clone 1 2 3 4 5 6 7 8 9 strict filtered oak_st","/summon pig ",
                "/item modify entity @s weapon.mainhand ","/give @s diamond "))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,text),2).isPresent())
                throw new AssertionError("unsupported route: "+text);
        var input="/give @s diamond_b";
        var suggestion=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2).orElseThrow();
        var filled=input.substring(1,suggestion.start())+suggestion.suggestions().getFirst()
                +input.substring(suggestion.start()+suggestion.length());
        var parsed=StockGiveArguments.parse(filled);
        if(!calcite.wire.ScalarItemStacks.builtin().item(parsed.item().item()).key().equals("minecraft:diamond_block"))
            throw new AssertionError("suggested item not admitted by owner parser");
        System.out.println("native material choice fixtures, 92 saved-component codec projection, exact cursor/packet, refusals and live give parser passed");
    }
}
