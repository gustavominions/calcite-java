package calcite.command;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source-state cases for selector.calx selector_hint and dispatcher.calx suggest_entities.
 * The expected hint choices are taken from native option_names/fill_selectors/suggest_modes,
 * not from the Java response; this is not an executable native selector parser fixture. */
public final class StockSelectorSuggestionsTest {
    private static final List<String> NAMES=List.of("Alice","Bob");
    private static final Set<String> TAGS=Set.of("fixture:hostile","fixture:friendly");
    private static final Map<Integer,String> PICKS=Map.of(
            0,"argument.entity.selector.allPlayers",1,"argument.entity.selector.allEntities",
            2,"argument.entity.selector.nearestEntity",3,"argument.entity.selector.nearestPlayer",
            4,"argument.entity.selector.randomPlayer",5,"argument.entity.selector.self");
    private static final List<String> SELECTORS=List.of("@a","@e","@n","@p","@r","@s");
    private static final Map<Integer,String> NO_TIPS=Map.of();
    private static int checks;
    private static Map<Integer,String> option(String key){
        return Map.of(0,"argument.entity.options."+key+".description");
    }
    private static void row(String input,int start,List<String> expected,Map<Integer,String> tooltips,int nameReads,int tagReads)throws Exception{
        for(int level:new int[]{2,3,4}) {
            var names=new AtomicInteger();var tags=new AtomicInteger();
            var r=StockPlayerTargetSuggestions.suggestions(new PlayCommandSuggestions.Request(42,input),level,
                    ()->{names.incrementAndGet();return NAMES;},()->{tags.incrementAndGet();return TAGS;}).orElseThrow();
            int len=expected.isEmpty()?0:input.length()-start;
            if(r.start()!=start||r.length()!=len||!r.suggestions().equals(expected)||!r.tooltipKeys().equals(tooltips)
                    ||names.get()!=nameReads||tags.get()!=tagReads)throw new AssertionError(input+" "+r+" reads "+names+"/"+tags);
            var in=new PacketReader(r.encode());
            if(in.varInt()!=PlayCommandSuggestions.RESPONSE||in.varInt()!=42||in.varInt()!=start||in.varInt()!=len
                    ||in.varInt()!=expected.size())throw new AssertionError("header:"+input);
            for(int i=0;i<expected.size();i++){
                if(!in.string(32767).equals(expected.get(i)))throw new AssertionError(input);
                boolean tip=in.bool();
                if(tip!=tooltips.containsKey(i))throw new AssertionError("tip presence:"+input);
                if(tip&&!NbtCodec.readNetwork(in,NbtCodec.DEFAULT_LIMITS).equals(
                        new CompoundTag(Map.of("translate",new StringTag(tooltips.get(i))))))throw new AssertionError("tip text:"+input);
            }
            in.finish();checks++;
        }
    }
    private static void row(String input,int start,String... choices)throws Exception{
        row(input,start,List.of(choices),NO_TIPS,0,0);
    }
    public static void main(String[] args)throws Exception{
        row("/give ",6,List.of("@a","@e","@n","@p","@r","@s","Alice","Bob"),PICKS,1,0);
        row("/give @",6,SELECTORS,PICKS,0,0);
        row("/give @z",6,SELECTORS,PICKS,0,0);
        row("/give @e",8,"[");
        row("/give @s",8,"[");
        row("/give @a[ga",9,List.of("gamemode="),option("gamemode"),0,0);
        row("/give @a[gamemode=",18,"!adventure","!creative","!spectator","!survival","adventure","creative","spectator","survival");
        row("/give @a[gamemode=!c",18,"!creative");
        row("/give @a[gamemode=creative,ga",0);
        row("/give @a[gamemode=creative,so",27,List.of("sort="),option("sort"),0,0);
        row("/give @a[gamemode=!creative,gamemode=",37,"!adventure","!creative","!spectator","!survival");
        row("/give @a[gamemode=!creative,gamemode=!s",37,"!spectator","!survival");
        row("/give @a[sort=ne",14,"nearest");
        row("/give @a[limit=1",16,",","]");
        row("/give @a[limit=1,li",0);
        row("/give @a[type=pla",14,List.of("minecraft:player"),NO_TIPS,0,1);
        row("/give @a[type=player",20,",","]");
        row("/give @a[type=#fixture:h",24,",","]");
        row("/give @a[name=Bob]",0);
        row("/give @s[so",0);
        row("/execute as \"あ\" run give @a[so",28,List.of("sort="),option("sort"),0,0);
        row("/execute if entity @e[so",22,List.of("sort="),option("sort"),0,0);
        row("/scoreboard players get @",24,SELECTORS,PICKS,0,0);
        row("/team join team @",16,SELECTORS,PICKS,0,0);
        row("/team leave @",12,SELECTORS,PICKS,0,0);
        row("/team leave B",12,List.of("Bob"),NO_TIPS,1,0);
        row("/gamemode survival \"M",0,List.of(),NO_TIPS,1,0);
        // Remaining already projected entity argument owners.
        for(String input:List.of("/dialog show @","/dialog clear @","/waypoint modify @",
                "/particle flame ~ ~ ~ 0 0 0 0 1 force @",
                "/particle flame ~ ~ ~ 0 0 0 0 1 normal @",
                "/execute as Bob run particle flame ~ ~ ~ 0 0 0 0 1 force @"))
            row(input,input.length()-1,SELECTORS,PICKS,0,0);
        for(int level:new int[]{0,1,5})
            if(StockPlayerTargetSuggestions.suggestions(new PlayCommandSuggestions.Request(42,"/give @"),level,
                    ()->{throw new AssertionError("roster");},()->{throw new AssertionError("tags");}).isPresent())
                throw new AssertionError("permissions");
        System.out.println("native selector source-state fixture: "+checks+" exact responses including tooltip NBT and lazy sources");
    }
}
