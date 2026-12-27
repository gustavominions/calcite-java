package calcite.world;

import calcite.runtime.StockScoreboardCommands;
import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.io.IOException;

/** Holder membership/order and wildcard effects through the real durable scoreboard. */
public final class StockScoreboardHoldersOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    // Native Scoreboard.holders() witness, not inferred Java collection order.
    private static final Map<String,String> EXPECTED=Map.ofEntries(
        Map.entry("empty",""),
        Map.entry("growth","#h49, #h48, #h42, #h22, #h23, #h43, #h46, #h47, #h27, #h15, #h19, #h11, #h12, #h51, #h13, #h52, #h53, #h54, #h26, #h9, #h14, #h24, #h40, #h41, #h37, #h25, #h2, #h34, #h35, #h30, #h32, #h31, #h33, #h36, #h38, #h1, #h4, #h3, #h63, #h62, #h59, #h0, #h39, #h8, #h10, #h50, #h55, #h56, #h16, #h57, #h58, #h28, #h18, #h5, #h7, #h21, #h61, #h20, #h44, #h45, #h17, #h60, #h29, #h6"),
        Map.entry("empty-retained","#h49, #h48, #h42, #h22, #h23, #h43, #h46, #h47, #h27, #h15, #h19, #h11, #h12, #h51, #h13, #h52, #h53, #h54, #h26, #h9, #h14, #h24, #h40, #h41, #h37, #h25, #h2, #h34, #h35, #h30, #h32, #h31, #h33, #h36, #h38, #h1, #h4, #h3, #h63, #h62, #h59, #h0, #h39, #h8, #h10, #h50, #h55, #h56, #h16, #h57, #h58, #h28, #h18, #h5, #h7, #h21, #h61, #h20, #h44, #h45, #h17, #h60, #h29, #h6"),
        Map.entry("wildcard","#h49, #h48, #h42, #h22, #h23, #h43, #h46, #h47, #h27, #h15, #h19, #h11, #h12, #h51, #h13, #h52, #h53, #h54, #h26, #h9, #h14, #h24, #h40, #h41, #h37, #h25, #h2, #h34, #h35, #h30, #h32, #h31, #h33, #h36, #h38, #h1, #h4, #h3, #h63, #h62, #h59, #h0, #h39, #h8, #h10, #h50, #h55, #h56, #h16, #h57, #h58, #h28, #h18, #h5, #h7, #h21, #h61, #h20, #h44, #h45, #h17, #h60, #h29, #h6"),
        Map.entry("operation","#h48, #h42, #h23, #h46, #h27, #h53, #h51, #h12, #h9, #h14, #h40, #h37, #h25, #h38, #h63, #h3, #h4, #h62, #h39, #h8, #h50, #h16, #h28, #h18, #h5, #h7, #h61, #h17, #h60, #h29, #h6, #h49, #h22, #h43, #h47, #h15, #h19, #h52, #h11, #h13, #h54, #h26, #h24, #h41, #h2, #h34, #h35, #h33, #h31, #h32, #h36, #h30, #h1, #h59, #h0, #h10, #h55, #h57, #h58, #h56, #h21, #h20, #h45, #h44, #out"),
        Map.entry("assigned","107"),
        Map.entry("shrink","#h1, #h4, #h3, #h0, #h5, #h7, #out, #h2, #h6"),
        Map.entry("reset-all","#h1, #h4, #h3, #h0, #h5, #h7, #h2, #h6"),
        Map.entry("readd","#fOo, #foo, #h1, #h4, #h3, #h62, #h0, #Aa, #BB, #h5, #h7, #h2, #h6"),
        Map.entry("sole-empty","#fOo, #foo, #h1, #h4, #h3, #empty, #h62, #h0, #Aa, #BB, #h5, #h7, #h2, #h6"),
        Map.entry("no-byte-reset","#fOo, #foo, #h1, #h4, #h3, #h62, #h0, #Aa, #BB, #h5, #h7, #h2, #h6"),
        Map.entry("before-reopen","#fOo, #foo, #ephemeral, #h1, #h4, #h3, #h62, #h0, #Aa, #BB, #h5, #h7, #h2, #h6"),
        Map.entry("reopen","#fOo, #Aa, #BB, #foo, #h1, #h5, #h7, #h4, #h3, #h62, #h0, #h2, #h6")
    );
    private static final class Access implements PreparedCohortService.CommandAccess {
        int sent;
        public boolean give(List<UUID> p,ScalarItemStacks.Stack s,int n){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){sent+=bodies.size();}
    }
    private static final Access ACCESS=new Access();
    private static CompoundTag feedback(StockScoreboardCommands b,String command,int permission)throws Exception{
        var out=b.execute(command,permission,true,null,List.of(),ACCESS)
                .orElseThrow(()->new AssertionError("not admitted: "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static String key(CompoundTag tag){return ((StringTag)tag.children().get("translate")).value();}
    private static Tag arg(CompoundTag tag,int index){
        var v=((ListTag)tag.children().get("with")).elements().get(index);
        return v instanceof CompoundTag c&&c.children().containsKey("")?c.children().get(""):v;
    }
    private static void show(StockScoreboardCommands b,String label)throws Exception{
        String want=EXPECTED.get(label);
        var list=feedback(b,"scoreboard players list",4);
        if(want.isEmpty()){
            if(!key(list).equals("commands.scoreboard.players.list.empty"))throw new AssertionError(label+" "+list);
            return;
        }
        if(!key(list).equals("commands.scoreboard.players.list.success")||
                !new IntTag(want.split(", ").length).equals(arg(list,0))||!List.of(want.split(", ")).equals(StockScoreListingFixture.holderNames(arg(list,1))))
            throw new AssertionError(label+" got "+list+" expected "+want);
    }
    private static final class Owner {
        final StockScoreboardCommands board;
        final SavedWorldStart world;
        final Path file,logs;
        int batches,tick=200;
        Owner(SavedWorldStart world,Path file,Path logs)throws Exception{
            this.world=world;this.file=file;this.logs=logs;board=StockScoreboardCommands.open(world);
        }
        void command(String text)throws Exception{
            world.rescueTick(++tick);
            byte[] before=Files.exists(file)?Files.readAllBytes(file):null;
            var reply=feedback(board,text,4);
            if(!key(reply).contains(".success")&&!key(reply).contains(".set")&&!key(reply).contains(".reset"))
                throw new AssertionError(text+" -> "+reply);
            byte[] after=Files.readAllBytes(file);
            var read=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
            if(read.problem()!=null||read.torn()!=0)throw new AssertionError("journal framing");
            if(!Arrays.equals(before,after)){
                if(read.batches().size()!=++batches)throw new AssertionError("missing record: "+text);
                var batch=read.batches().getLast();var record=batch.records().getFirst();
                if(batch.tick()!=tick||!record.key().equals(KEY)||!Arrays.equals(record.payload(),after))
                    throw new AssertionError("byte mismatch "+text);
            }else if(read.batches().size()!=batches)throw new AssertionError("no-op record: "+text);
        }
        void create(String n)throws Exception{command("scoreboard objectives add "+n+" dummy");}
        void set(String h,String n,int v)throws Exception{command("scoreboard players set "+h+" "+n+" "+v);}
        void show(String label)throws Exception{StockScoreboardHoldersOwnerTest.show(board,label);}
    }
    public static void main(String[] argv)throws Exception{
        var scratch=Files.createTempDirectory("scoreboard-native-holders");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            Path file=root.resolve(KEY);byte[] finalBytes;int batches;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var o=new Owner(world,file,logs);
                o.show("empty");
                var empty=feedback(o.board,"scoreboard players set * keep 1",4);
                if(!key(empty).equals("argument.scoreHolder.empty"))throw new AssertionError(empty);
                if(Files.exists(file))throw new AssertionError("empty wildcard created saved state");
                o.create("keep");o.create("drop");o.create("result");
                for(int i=0;i<64;i++)o.set("#h"+i,i<8?"keep":"drop",i+1);
                o.show("growth");
                o.command("scoreboard objectives remove drop");
                o.show("empty-retained");
                if(!key(feedback(o.board,"scoreboard players list #h63",4)).equals("commands.scoreboard.players.list.entity.empty"))
                    throw new AssertionError("empty retained holder has a score");
                o.set("*","result",1);
                o.show("wildcard");
                for(int i=0;i<64;i++){
                    var got=feedback(o.board,"scoreboard players get #h"+i+" result",4);
                    if(!key(got).equals("commands.scoreboard.players.get.success")||!new IntTag(1).equals(arg(got,1)))
                        throw new AssertionError("wildcard skipped "+i+" "+got);
                }
                for(int i=0;i<64;i++)o.set("#h"+i,"result",i+101);
                o.command("scoreboard players operation #out keep = * result");
                o.show("operation");
                var assigned=feedback(o.board,"scoreboard players get #out keep",4);
                if(!new IntTag(Integer.parseInt(EXPECTED.get("assigned"))).equals(arg(assigned,1)))
                    throw new AssertionError("wildcard operation order "+assigned);
                for(int i=8;i<64;i++)o.command("scoreboard players reset #h"+i+" result");
                o.show("shrink");
                o.command("scoreboard players reset #out");
                o.show("reset-all");
                String[] names={"#Aa","#BB","#h62","#foo","#fOo"};
                for(int i=0;i<names.length;i++)o.set(names[i],"keep",201+i);
                o.show("readd");
                o.create("temporary");o.set("#empty","temporary",1);o.command("scoreboard objectives remove temporary");
                o.show("sole-empty");
                int before=o.batches;byte[] prior=Files.readAllBytes(file);
                o.command("scoreboard players reset #empty result");
                if(o.batches!=before||!Arrays.equals(prior,Files.readAllBytes(file)))throw new AssertionError("membership-only reset saved bytes");
                o.show("no-byte-reset");
                // Refused save must not resurrect a removed empty holder or leak a new one.
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            try{o.set("#refused","keep",99);throw new AssertionError("readonly publication");}
                            catch(IOException expected){}
                            o.show("no-byte-reset");
                            if(!Arrays.equals(prior,Files.readAllBytes(file)))throw new AssertionError("readonly changed");
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                o.create("gone");o.set("#ephemeral","gone",3);o.command("scoreboard objectives remove gone");
                o.show("before-reopen");
                // Failed operator remains non-publishing, including any earlier paired edit.
                finalBytes=Files.readAllBytes(file);batches=o.batches;
                var failed=feedback(o.board,"scoreboard players operation #h0 keep /= * result",4);
                if(!key(failed).equals("arguments.operation.div0"))throw new AssertionError("division failure "+failed);
                o.show("before-reopen");
                if(!Arrays.equals(finalBytes,Files.readAllBytes(file))||RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin"))).batches().size()!=batches)
                    throw new AssertionError("failed operation published");
                if(o.board.execute("scoreboard players set * keep 0",1,true,null,List.of(),ACCESS).isPresent())
                    throw new AssertionError("permission changed");
            }
            Files.delete(file);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                if(!Arrays.equals(finalBytes,Files.readAllBytes(file)))throw new AssertionError("cold replay bytes");
                show(StockScoreboardCommands.open(world),"reopen");
            }
            System.out.println("native holder order across growth/shrink/remove/readd/reopen; wildcard target/source and membership-only rollback, "+batches+" exact rescue batches");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
