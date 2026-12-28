package calcite.command;

import calcite.runtime.StockRandomCommand;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import calcite.world.SavedRandomSequences;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source-transcribed native completion, actual selected commands, physical RNG owner and cold reopen. */
public final class StockRandomSuggestionTest {
    private static final List<String> NAMES=List.of("fixture:alpha","fixture:beta_data","minecraft:quest",
            "other:branch/path","mod.extra:sub_name");
    private static void check(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }

    private record Access(SavedRandomSequences values) implements StockRandomCommand.Access {
        public Optional<SavedRandomSequences> sequences(){return Optional.of(values);}
        public OptionalInt random(int bound){throw new AssertionError("unnamed draw");}
        public void broadcast(List<byte[]> packets){}
    }
    private static void actual(SavedRandomSequences values,String command)throws Exception {
        check(StockRandomCommand.execute(command,2,false,new StringTag("fixture"),
                new Access(values)).isPresent(),command);
    }
    private static List<String> checkReply(SavedRandomSequences values,String command,int level,
            int start,int end,List<String> want)throws Exception {
        var request=new PlayCommandSuggestions.Request(81,command);
        var reply=StockRandomSuggestions.suggestions(request,level,values::completionNames).orElseThrow();
        check(reply.start()==start&&reply.length()==end-start&&reply.suggestions().equals(want),command+": "+reply+" vs "+want);
        var r=new PacketReader(reply.encode());
        check(r.varInt()==PlayCommandSuggestions.RESPONSE&&r.varInt()==81&&r.varInt()==start&&
                r.varInt()==end-start&&r.varInt()==want.size(),"wire header "+command);
        for(var choice:want)check(r.string(32767).equals(choice)&&!r.bool(),"wire "+choice);
        r.finish();
        return reply.suggestions();
    }

    public static void main(String[] args)throws Exception {
        var dir=Files.createTempDirectory("native-random-completion");
        try{
            SavedWorldStartTest.setUp(dir);
            var target=dir.resolve("data/minecraft/random_sequences.dat");
            byte[] disk;
            try(var world=SavedWorldStart.open(dir)){
                var owner=world.prepareStockRandomSequences();
                var values=owner.values();
                for(var name:NAMES)actual(values,"random value 0..999 "+name);
                owner.checkpoint();disk=Files.readAllBytes(target);
                byte[] prior=NbtCodec.writeNetwork(values.packed());
                int count=0;
                try(var source=Objects.requireNonNull(StockRandomSuggestionTest.class.getResourceAsStream("random-suggestions-native.tsv"))){
                    for(var line:new String(source.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                        var fields=line.split("\t",-1);
                        var want=fields[3].isEmpty()?List.<String>of():List.of(fields[3].split("\\|"));
                        for(int permission:new int[]{2,3,4})
                            checkReply(values,fields[0],permission,Integer.parseInt(fields[1]),Integer.parseInt(fields[2]),want);
                        count++;
                    }
                }
                check(count==84,"native rows");
                check(!values.dirty()&&Arrays.equals(prior,NbtCodec.writeNetwork(values.packed()))&&Arrays.equals(disk,Files.readAllBytes(target)),"completion consumed or saved RNG state");
                var reads=new AtomicInteger();
                for(String cmd:List.of("/random value 1..2 foo ","/random reset foo invalid ",
                        "/random reset * 5 true false ","/execute positioned over world_surface run random reset ","/give @s stone"))
                    check(StockRandomSuggestions.suggestions(new PlayCommandSuggestions.Request(1,cmd),2,
                            ()->{reads.incrementAndGet();return NAMES;}).isEmpty(),"unsupported route "+cmd);
                for(int level:new int[]{0,1,5})
                    check(StockRandomSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/random reset "),level,
                            ()->{reads.incrementAndGet();return NAMES;}).isEmpty(),"permission "+level);
                check(reads.get()==0,"unneeded owner read");
                var large=java.util.stream.IntStream.range(0,1003).mapToObj(i->String.format(Locale.ROOT,"x:r%04d",i)).toList();
                var cap=StockRandomSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/random reset "),2,
                        ()->large.reversed()).orElseThrow().suggestions();
                var expected=new ArrayList<String>();expected.add("*");expected.addAll(large.subList(0,999));
                check(cap.equals(expected),"native post-order cap");

                var choice=checkReply(values,"/random value 1..3 fixture:a",2,19,28,List.of("fixture:alpha")).getFirst();
                byte[] old=NbtCodec.writeNetwork(values.packed());
                actual(values,"random value 1..3 "+choice);
                check(!Arrays.equals(old,NbtCodec.writeNetwork(values.packed()))&&values.dirty(),"selected draw did not advance real RNG");
                owner.checkpoint();
                disk=Files.readAllBytes(target);
                actual(values,"random reset *");
                checkReply(values,"/random reset ",2,14,14,List.of("*"));
                actual(values,"random value 1..3 fixture:alpha");
                owner.checkpoint();
            }
            try(var world=SavedWorldStart.open(dir)){
                var owner=world.prepareStockRandomSequences();
                checkReply(owner.values(),"/random reset ",2,14,14,List.of("*","fixture:alpha"));
                checkReply(owner.values(),"/random roll 1..2 fi",2,18,20,List.of("fixture:alpha"));
                check(!owner.values().dirty(),"cold read marked store dirty");
            }
            var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
            long attached=tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&
                    a.name().equals("sequence")&&a.suggestion().isPresent()&&a.suggestion().get().kind()==0).count();
            check(attached==3,"native ask_server on three sequence arguments: "+attached);
            check(StockCommandTree.player(0).nodes().stream().noneMatch(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("sequence")),"ordinary tree exposed operator sequence");
            System.out.println("actual random completion: 84 native source rows/252 exact wire responses, lazy owner, no RNG/physical write, selected actual command and cold saved membership");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
