package calcite.command;

import calcite.data.JsonReader;
import calcite.wire.PlayCommandSuggestions.Request;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public final class StockRecipeSuggestionsTest {
    public static void main(String[] args)throws Exception {
        var small=List.of("minecraft:oak_planks","minecraft:stripped_oak_log","minecraft:stone","other:oak.wood");
        var request=new Request(7,"/recipe give @s oak");
        var result=StockRecipeArguments.suggestions(request,2,small).orElseThrow();
        assert result.start()==16 && result.length()==3:result;
        assert result.suggestions().equals(List.of("minecraft:oak_planks","minecraft:stripped_oak_log","other:oak.wood"));
        assert StockRecipeArguments.suggestions(request,0,small).isEmpty();
        var tree=StockCommandTree.player(2);
        var argsOnWire=tree.nodes().stream().map(calcite.wire.CommandTreePacket.Node::kind)
                .filter(k->k instanceof calcite.wire.CommandTreePacket.Argument a&&a.name().equals("recipe")).toList();
        assert argsOnWire.size()==2;
        for(var arg:argsOnWire)
            assert ((calcite.wire.CommandTreePacket.Argument)arg).suggestion().orElseThrow().kind()==0;
        assert StockRecipeArguments.suggestions(new Request(9,"recipe take @a[name=Alpha] minecraft:oak"),2,small)
                .orElseThrow().suggestions().equals(List.of("minecraft:oak_planks"));
        assert StockRecipeArguments.suggestions(new Request(11,"/recipe give @s minecraft:stone"),2,small)
                .orElseThrow().suggestions().isEmpty();
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(jar==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var learned=new ArrayList<String>();
        int special=0;
        try(var outer=new ZipFile(Path.of(jar).toFile());
            var nested=new ZipInputStream(outer.getInputStream(outer.getEntry("META-INF/versions/26.4.1/server-26.4.1.jar")))) {
            for(var entry=nested.getNextEntry();entry!=null;entry=nested.getNextEntry()) {
                String name=entry.getName(),prefix="data/minecraft/recipe/";
                if(!name.startsWith(prefix)||!name.endsWith(".json"))continue;
                var obj=(Map<?,?>)JsonReader.parseFrame(new String(nested.readAllBytes(),StandardCharsets.UTF_8));
                String type=(String)obj.get("type");
                if(type.startsWith("minecraft:crafting_special_")||type.equals("minecraft:crafting_decorated_pot")||
                        type.equals("minecraft:brewing"))special++;
                else learned.add("minecraft:"+name.substring(prefix.length(),name.length()-5));
            }
        }
        assert learned.size()==1791&&special==316:learned.size()+"/"+special;
        var all=StockRecipeArguments.suggestions(new Request(81,"/recipe give @s "),4,learned).orElseThrow();
        assert all.suggestions().size()==1000;
        assert all.suggestions().equals(java.util.stream.Stream.concat(java.util.stream.Stream.of("*"),learned.stream()).distinct().sorted().limit(1000).toList());
        assert all.start()==16&&all.length()==0;
        assert !all.suggestions().contains("minecraft:repair_item");
        var reader=new PacketReader(all.encode());
        assert reader.varInt()==PlayCommandSuggestions.RESPONSE;
        assert reader.varInt()==81&&reader.varInt()==16&&reader.varInt()==0&&reader.varInt()==1000;
        for(String name:all.suggestions()){
            assert reader.string(32767).equals(name);
            assert !reader.bool();
        }
        reader.finish();
    }
}
