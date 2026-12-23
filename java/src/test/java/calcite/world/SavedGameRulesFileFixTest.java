package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class SavedGameRulesFileFixTest {
    private static void eq(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    private static CompoundTag compound(String snbt){
        return (CompoundTag)SnbtInspection.parse(snbt,true);
    }

    private static Optional<CompoundTag> optional(String snbt){
        return snbt.equals("-")?Optional.empty():Optional.of(compound(snbt));
    }

    private static void probe(String level,String rules,String expected,List<String> info){
        var before=optional(rules);
        var plan=SavedGameRulesFileFix.plan(compound(level),before);
        eq(plan.replacement().or(()->before),optional(expected));
        eq(plan.info(),info);
        eq(before,optional(rules));
    }

    private static void detached(){
        String yes="{DataVersion:4800,difficulty_settings:{hardcore:0.5d},singleplayer_uuid:[I;1,2,3,4]}";
        String rules="{DataVersion:4800,data:{\"minecraft:spectators_generate_chunks\":0b,\"minecraft:keep_inventory\":1b}}";
        probe(yes,rules,"{DataVersion:4899,data:{\"minecraft:spectators_generate_chunks\":1b,\"minecraft:keep_inventory\":1b}}",List.of());
        probe(yes,"{DataVersion:4800,extra:7}","{DataVersion:4899,data:{}}",List.of());
        probe(yes,"{DataVersion:4800,data:5}","{DataVersion:4899,data:5}",List.of());
        probe(yes,"-","-",List.of("Missing file: /data/minecraft/game_rules.dat"));
        probe(yes.replace("0.5d","0d"),rules,rules,List.of());
        probe(yes.replace("4800","4899"),rules,rules,List.of());
        probe("{DataVersion:4800,difficulty_settings:{hardcore:1b}}",rules,rules,List.of());
        try{
            SavedGameRulesFileFix.plan(compound(yes.replace("4800","4771")),optional(rules));
            throw new AssertionError("accepted a level before the layout migration");
        }catch(IllegalArgumentException expected){
            eq(expected.getMessage(),"spectator file fix requires the 4772 world layout");
        }
    }

    public static void main(String[] args) throws Exception {
        detached();
        if(args.length==0){System.out.println("ok");return;}
        if(args.length!=2||!args[0].equals("--sealed-projection"))throw new IllegalArgumentException("expected --sealed-projection FILE");
        var path=Path.of(args[1]);
        if(Files.size(path)>65536)throw new IllegalArgumentException("projection fixture is too large");
        var lines=Files.readAllLines(path);
        if(lines.isEmpty()||lines.size()>24)throw new IllegalArgumentException("invalid projection fixture count");
        for(String line:lines){
            var fields=line.split("\t",-1);
            if(fields.length!=5)throw new IllegalArgumentException("invalid projection fields");
            try{
                var level=compound(fields[1]).children().get("Data");
                if(!(level instanceof CompoundTag data))throw new IllegalArgumentException("fixture has no level Data");
                var before=optional(fields[2]);
                var after=optional(fields[3]);
                var plan=SavedGameRulesFileFix.plan(data,before);
                eq(plan.replacement().or(()->before),after);
                eq(plan.info(),fields[4].equals("-")?List.of():List.of(fields[4]));
                eq(before,optional(fields[2]));
            }catch(AssertionError|IllegalArgumentException ex){
                throw new AssertionError(fields[0]+": "+ex.getMessage(),ex);
            }
        }
        System.out.println("Java game-rule file projection: "+lines.size()+" exact typed outcomes");
    }
}
