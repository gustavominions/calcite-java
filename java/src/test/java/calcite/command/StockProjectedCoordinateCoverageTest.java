package calcite.command;

import calcite.wire.CommandTreePacket;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.*;

/** Every actual stock projected coordinate argument, including native loot-mine. */
public final class StockProjectedCoordinateCoverageTest {
    private record Path(List<String> words,int parser){
        String prefix(){return "/"+String.join(" ",words)+" ";}
    }
    private static List<Path> coordinatePaths(int permission){
        var tree=StockCommandTree.player(permission);var paths=new ArrayList<Path>();
        walk(tree,tree.root(),List.of(),new HashSet<>(),paths);return List.copyOf(paths);
    }
    private static void walk(CommandTreePacket.Tree tree,int id,List<String> before,Set<Integer> seen,List<Path> paths){
        if(!seen.add(id))return;
        var n=tree.nodes().get(id);var path=new ArrayList<>(before);
        if(n.kind() instanceof CommandTreePacket.Literal literal)path.add(literal.name());
        if(n.kind() instanceof CommandTreePacket.Argument a){
            // Pinned protocol 779 block_pos=1, column_pos=5, vec2=60, vec3=61.
            if(Set.of(1,5,60,61).contains(a.parser()))paths.add(new Path(List.copyOf(path),a.parser()));
            path.add(switch(a.parser()){
                case 1,61->"1 2 3";
                case 5,60->"1 2";
                case 12->"@s";
                case 40->"minecraft:flame";
                case 50->"container.0";
                default->"0";
            });
        }
        // Redirects reuse these same nodes; nested paths are checked through
        // actual native parser redirects below, not an invented graph walk.
        for(int next:n.children())walk(tree,next,List.copyOf(path),seen,paths);
    }
    private static void reply(String text,int start,int permission,String... want)throws Exception{
        var got=StockCoordinateSuggestions.suggestions(new PlayCommandSuggestions.Request(91,text),permission).orElseThrow(()->new AssertionError("missing "+text));
        var expected=List.of(want);
        if(!got.suggestions().equals(expected)||got.start()!=start||got.length()!=(want.length==0?0:text.length()-start)||got.id()!=91)
            throw new AssertionError(text+" -> "+got+" expected at "+start+" "+expected);
        var packet=new PacketReader(got.encode());
        if(packet.varInt()!=PlayCommandSuggestions.RESPONSE||packet.varInt()!=91||packet.varInt()!=start||packet.varInt()!=got.length()||packet.varInt()!=want.length)
            throw new AssertionError("wire offsets "+text);
        for(var value:want)if(!packet.string(32767).equals(value)||packet.bool())throw new AssertionError("wire value "+text);
        packet.finish();
    }
    private static void no(String text,int level){
        if(StockCoordinateSuggestions.suggestions(new PlayCommandSuggestions.Request(92,text),level).isPresent())
            throw new AssertionError("unprojected or ineligible "+text);
    }
    public static void main(String[] args)throws Exception{
        if(!coordinatePaths(0).isEmpty()||!coordinatePaths(1).isEmpty())throw new AssertionError("ordinary tree coordinates");
        var paths=coordinatePaths(2);
        if(paths.size()!=16||!paths.equals(coordinatePaths(3))||!paths.equals(coordinatePaths(4)))
            throw new AssertionError("projected coordinate inventory "+paths);
        for(var p:paths){
            if(p.parser!=1&&p.parser!=61)throw new AssertionError("new projected coordinate parser needs explicit fixture");
            var prefix=p.prefix();
            for(var base:List.of(prefix,"/execute as @s run "+prefix.substring(1))){
                for(int level=2;level<=4;level++){
                    if(base.endsWith("positioned "))reply(base,base.length(),level,"as","~","~ ~","~ ~ ~");
                    else reply(base,base.length(),level,"~","~ ~","~ ~ ~");
                    reply(base+"~1",base.length(),level,"~1 ~","~1 ~ ~");
                    reply(base+"^",base.length(),level,"^ ^","^ ^ ^");
                }
                no(base,1);
            }
        }
        String direct="/loot give @s mine ";
        reply(direct+"1 2",direct.length(),2,"1 2 ~");
        reply(direct+"^ ^",direct.length(),2,"^ ^ ^");
        reply(direct+"1.5",0,2);reply(direct+"~ ^",0,2);
        reply(direct+"1 2 3",0,2);
        var nested="/execute anchored eyes positioned 8.5 65 8.5 run loot give @s mine ";
        reply(nested+"^1",nested.length(),2,"^1 ^","^1 ^ ^");
        var without="loot give Tester mine ";reply(without+"3 ",without.length(),2,"3 ~","3 ~ ~");
        // UTF-16 packet range after a quoted selector filter containing a
        // supplementary Unicode character and an apparent literal "mine".
        var selector="/loot give @a[name=\"😀 mine\"] mine ";
        reply(selector+"1 2",selector.length(),2,"1 2 ~");
        for(var s:List.of("/loot give @s loot minecraft:stone ","/loot spawn 1 2","/loot insert 1 2",
                "/loot replace block 1 2","/loot give @s fish minecraft:gameplay/fishing 1 2",
                "/loot give @s mine 1 2 3 minecraft:diamond_pickaxe","/execute facing 1 2 3 run loot give @s mine 1",
                "/execute positioned over world_surface run loot give @s mine 1",
                "/say loot give @s mine 1","/forceload add 1","/worldborder center 1"))no(s,2);
        System.out.println("16 actual projected coordinate nodes, all operator levels, direct and redirected, 288 exact wire range/choice responses; native loot-mine UTF16 and permission/unsupported controls");
    }
}
