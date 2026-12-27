package calcite.world;

import calcite.command.StockSuggestionAccumulatorTest;
import calcite.command.StockSuggestionOrder.Choice;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;

/** Actual locked saved-world scoreboard suggestion owner over thousands of
 * persisted case-tied names, no packet authority or mutations added. */
public final class StockLargeSuggestionOwnerTest {
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static List<String> names(){
        var unique=new LinkedHashSet<String>();
        for(int i=0;i<3000;i++){int n=(i*7919)%2000;unique.add((i%3==0?"Tag":"tag")+n);}
        unique.addAll(List.of("É","é","𐐀","𐐨","\uE000","😀"));return List.copyOf(unique);
    }
    private static int home(String name,int cap){int h=name.hashCode()*0x9E3779B9;return (h^(h>>>16))&(cap-1);}
    private static void place(String[] keys,String key){int i=home(key,keys.length);while(keys[i]!=null)i=(i+1)&(keys.length-1);keys[i]=key;}
    // Native Scoreboard objective map starts expected16/.5, resizes by
    // reinserting the prior table in reverse scan order. This independent
    // fixture reconstructs provider submission order before the accumulator.
    private static List<String> provider(List<String> names){
        var keys=new String[32];int count=0;
        for(String n:names){place(keys,n);if(count++>=keys.length/2){
            var next=new String[Integer.highestOneBit((count+1)*2-1)<<1];
            for(int i=keys.length-1;i>=0;i--)if(keys[i]!=null)place(next,keys[i]);keys=next;
        }}
        var result=new ArrayList<String>();for(int i=keys.length-1;i>=0;i--)if(keys[i]!=null)result.add(keys[i]);return result;
    }
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("stock-large-suggestion-owner");
        try{
            SavedWorldStartTest.setUp(root);var names=names();var source=provider(names);
            eq(names.size(),2673,"physical objective vocabulary");
            var rows=new ArrayList<Tag>();for(String name:names)rows.add(new CompoundTag(Map.of("Name",new StringTag(name),
                    "DisplayName",new StringTag(name),"CriteriaName",new StringTag("dummy"))));
            var file=root.resolve("data/minecraft/scoreboard.dat");
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),new CompoundTag(Map.of("Objectives",new ListTag(10,rows),
                    "PlayerScores",new ListTag(0,List.of()),"Teams",new ListTag(0,List.of()))),ignored->{});
            byte[] before=Files.readAllBytes(file);var modified=Files.getLastModifiedTime(file);
            var requests=List.of("/scoreboard objectives remove ","/scoreboard objectives remove tag1","/scoreboard objectives remove É");
            var expected=new LinkedHashMap<PlayCommandSuggestions.Request,PlayCommandSuggestions.Response>();
            int start=requests.getFirst().length(),id=100;
            for(String command:requests){var req=new PlayCommandSuggestions.Request(id++,command);var typed=command.substring(start);var lower=typed.toLowerCase(Locale.ROOT);
                var candidates=source.stream().filter(n->!n.equals(typed)&&n.toLowerCase(Locale.ROOT).startsWith(lower))
                        .map(n->Choice.text(start,command.length(),n)).toList();
                var nativeShape=StockSuggestionAccumulatorTest.referenceCreate(command,candidates);
                expected.put(req,new PlayCommandSuggestions.Response(req.id(),nativeShape.start(),nativeShape.end()-nativeShape.start(),nativeShape.texts().stream().limit(1000).toList()));
            }
            int total=0;var digest=MessageDigest.getInstance("SHA-256");
            for(int cold=0;cold<2;cold++)try(var save=SavedWorldStart.open(root)){
                var owner=StockScoreboardCommands.open(save);
                for(var pair:expected.entrySet()){
                    var req=pair.getKey();var want=pair.getValue();
                    for(int permission=2;permission<=4;permission++){
                        var actual=owner.suggestions(null,req,permission);eq(actual,want,"actual saved objective collector "+permission);
                        check(Arrays.equals(actual.encode(),want.encode()),"exact full response bytes");
                        var reader=new PacketReader(actual.encode());eq(reader.varInt(),PlayCommandSuggestions.RESPONSE,"packet id");
                        eq(reader.varInt(),req.id(),"request id");eq(reader.varInt(),want.start(),"start");eq(reader.varInt(),want.length(),"length");
                        eq(reader.varInt(),want.suggestions().size(),"count");for(String choice:want.suggestions()){
                            eq(reader.string(32767),choice,"response option");check(!reader.bool(),"existing plain provider remains tooltip-free");
                        }reader.finish();digest.update(actual.encode());total+=actual.suggestions().size();
                    }
                    for(int permission=0;permission<=1;permission++)check(owner.suggestions(null,req,permission).suggestions().isEmpty(),"existing authorization refusal");
                }
                check(Arrays.equals(before,Files.readAllBytes(file))&&modified.equals(Files.getLastModifiedTime(file)),"read-only physical scoreboard");
            }
            eq(expected.values().iterator().next().suggestions().size(),1000,"cap only after union/order");
            check(Arrays.equals(before,Files.readAllBytes(file)),"cold lease leaves exact scoreboard bytes");
            System.out.println("actual locked saved scoreboard: "+names.size()+" values, 18 exact packets / "+total+" choices, permissions/cold/read-only; SHA-256 "+HexFormat.of().formatHex(digest.digest()));
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
