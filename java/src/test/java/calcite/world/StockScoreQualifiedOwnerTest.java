package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.SetScore;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Existing qualified player holders: real saved scoreboard, native packets and feedback. */
public final class StockScoreQualifiedOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final HexFormat HEX=HexFormat.of();
    private static final PlayerNames[] NAMES={new PlayerNames("Alice",1),new PlayerNames("Bob",2),new PlayerNames("Carol",3)};
    private record PlayerNames(String name,int id){}
    private static final List<PreparedCohortService.Player> PLAYERS=Arrays.stream(NAMES).map(StockScoreQualifiedOwnerTest::peer).toList();
    private static final PreparedCohortService.Player ALICE=PLAYERS.getFirst();
    private static PreparedCohortService.Player peer(PlayerNames p){
        var pos=new Vec3(p.id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,p.id),p.name,p.id,"minecraft:overworld",motion).withSelectorOrder(p.id,p.id);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static StringTag str(String s){return new StringTag(s);}
    private static String sha(byte[] b)throws Exception{return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static String tag(Tag t)throws IOException{return t==null?"-":HEX.formatHex(NbtCodec.writeNetwork(t));}
    private static List<String[]> reference()throws Exception{
        try(var in=Objects.requireNonNull(StockScoreQualifiedOwnerTest.class.getResourceAsStream("stock-score-qualified-native.tsv"))){
            return Arrays.stream(new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")).map(l->l.split("\t",-1)).toList();
        }
    }
    private static CompoundTag initial(List<String[]> reference)throws Exception{
        eq(reference.getFirst()[0],"initial");
        return (CompoundTag)NbtCodec.readNetwork(HEX.parseHex(reference.getFirst()[1]));
    }
    private static CompoundTag actual(Path file)throws Exception{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag()).children().get("data");
    }
    private static List<Tag> scores(CompoundTag data){return ((ListTag)data.children().get("PlayerScores")).elements();}
    private static CompoundTag with(CompoundTag data,String field,Tag value){
        var m=new LinkedHashMap<>(data.children());m.put(field,value);return new CompoundTag(m);
    }
    private static CompoundTag score(CompoundTag data,String name,String objective){
        return scores(data).stream().map(CompoundTag.class::cast).filter(c->str(name).equals(c.children().get("Name"))&&str(objective).equals(c.children().get("Objective"))).findFirst().orElseThrow();
    }
    private static String state(CompoundTag data)throws Exception{
        var lines=new ArrayList<String>();
        for(var p:NAMES)for(String objective:List.of("auto","fromauto","health","plain")){
            var row=score(data,p.name,objective);var saved=row.children();
            int value=saved.get("Score") instanceof IntTag i?i.value():0;
            eq(saved.get("Locked"),new ByteTag((byte)1));
            check(!saved.containsKey("format"),"unexpected numberformat");
            lines.add(p.name+"/"+objective+"/"+value+"/"+tag(saved.get("display")));
        }
        return sha(String.join("\n",lines).getBytes(StandardCharsets.UTF_8));
    }
    private static CompoundTag feedback(List<byte[]> replies)throws IOException{
        var result=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(result.children().get("extra") instanceof ListTag extra)result=(CompoundTag)extra.elements().getFirst();
        return result;
    }
    private static Tag arg(CompoundTag t,int i){return calcite.command.BlockSavedText.unwrap(((ListTag)t.children().get("with")).elements().get(i));}
    private static final class Access implements PreparedCohortService.CommandAccess {
        final ArrayList<byte[]> packets=new ArrayList<>();
        long bodies,bytes;
        boolean retain=true;
        @Override public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError("not give");}
        @Override public void broadcast(List<byte[]> data){
            bodies+=data.size();
            for(byte[] packet:data)bytes+=packet.length;
            if(retain)packets.addAll(data);
        }
        String hex(){return String.join(",",packets.stream().map(HEX::formatHex).toList());}
    }
    private static Path setup(Path root,CompoundTag seed)throws Exception{
        SavedWorldStartTest.setUp(root);
        Path f=root.resolve(KEY);WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(f),seed,ignored->{});
        return f;
    }
    private static void actualOwner(List<String[]> reference)throws Exception{
        Path tmp=Files.createTempDirectory("score-qualified-owner");
        try{
            Path root=Files.createDirectory(tmp.resolve("world")),log=Files.createDirectory(tmp.resolve("rescue"));
            Path file=setup(root,initial(reference));
            eq(state(actual(file)),reference.getFirst()[2]);byte[] finalBytes;int writes=0,packetCount=0;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,log,"world",8L<<20)){
                var board=StockScoreboardCommands.open(owner);var access=new Access();
                for(int i=1;i<reference.size();i++){
                    var row=reference.get(i);
                    String beforeState=state(actual(file));byte[] before=Files.readAllBytes(file);
                    owner.rescueTick(i);
                    CompoundTag reply=feedback(board.execute(row[0],2,true,ALICE,PLAYERS,access).orElseThrow(()->new AssertionError("refused "+row[0])));
                    String actualFeedback=tag(reply);
                    check(actualFeedback.equals(row[2]),row[0]+" feedback "+actualFeedback+" expected "+row[2]);
                    check(access.hex().equals(row[1]),row[0]+" native change packets "+access.hex()+" expected "+row[1]);
                    eq(state(actual(file)),row[3]);
                    boolean changed=!beforeState.equals(row[3]);
                    eq(!Arrays.equals(before,Files.readAllBytes(file)),changed);
                    if(changed)writes++;
                    packetCount+=access.packets.size();access.packets.clear();
                }
                byte[] before=Files.readAllBytes(file);
                var get=feedback(board.execute("scoreboard players get @a[name=Alice,limit=1] auto",2,true,ALICE,PLAYERS,access).orElseThrow());
                var listing=feedback(board.execute("scoreboard players list @a[name=Alice,limit=1]",2,true,ALICE,PLAYERS,access).orElseThrow());
                eq(tag(arg(get,0)),tag(arg(listing,0)));
                eq(arg(listing,1),new IntTag(4));
                // Alice's auto score is zero after the native set. A sorted
                // source access visits Carol/Bob first, then hits Alice zero.
                owner.rescueTick(100);
                var rejected=feedback(board.execute("scoreboard players operation @a[name=Bob] auto /= @a[sort=furthest,limit=3] auto",2,true,ALICE,PLAYERS,access).orElseThrow());
                eq(rejected.children().get("translate"),str("arguments.operation.div0"));
                eq(board.execute("scoreboard players add @a[name=Alice] auto 5",1,true,ALICE,PLAYERS,access).isEmpty(),true);
                eq(access.packets.size(),0);check(Arrays.equals(before,Files.readAllBytes(file)),"failure published physical bytes");
                StockStorageLootJournalWitness.verifyKey(log,file,KEY,writes);
                finalBytes=Files.readAllBytes(file);
                System.out.println((reference.size()-1)+" native qualified commands, "+packetCount+" exact score bodies, "+writes+" durable records and followed display/feedback");
            }
            try(var reopened=SavedWorldStart.open(root)){
                check(Arrays.equals(finalBytes,Files.readAllBytes(file)),"cold saved bytes");
                eq(state(actual(file)),reference.getLast()[3]);
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void fallbackTotal(List<String[]> reference)throws Exception{
        Path tmp=Files.createTempDirectory("score-qualified-fallback");
        try{
            Path root=Files.createDirectory(tmp.resolve("world"));
            // Deliberately unsupported team image keeps old publication
            // path and no new display projection; only the native result
            // total from each target's final score is corrected there.
            Path file=setup(root,with(initial(reference),"Teams",str("unowned")));
            try(var owner=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(owner);var access=new Access();
                var reply=feedback(board.execute("scoreboard players operation @a[name=Alice] auto += @a[name=!Alice] fromauto",
                        2,true,ALICE,PLAYERS,access).orElseThrow());
                eq(arg(reply,2),new IntTag(13));
                eq(owner.scoreReader().score("Alice","auto"),OptionalInt.of(13));
                eq(actual(file).children().get("Teams"),str("unowned"));
                check(!access.packets.isEmpty(),"old fallback publication not retained");
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void benchmark(List<String[]> reference)throws Exception{
        Path tmp=Files.createTempDirectory("score-qualified-bench");
        try{
            var seed=initial(reference);
            // Already-current displayed value from the actual native first
            // packet, so this owner operation is a value/display-equal no-op.
            var current=(SetScore)PlayScoreboardPackets.decode(HEX.parseHex(reference.get(1)[1]));
            var rows=new ArrayList<Tag>();
            for(Tag t:scores(seed)){
                var c=(CompoundTag)t;
                if(str("Alice").equals(c.children().get("Name"))&&str("auto").equals(c.children().get("Objective")))
                    c=with(c,"display",current.display().orElseThrow());
                rows.add(c);
            }
            for(int i=0;i<1024;i++){
                var fields=new LinkedHashMap<String,Tag>();
                fields.put("Name",str("Bench"+i));fields.put("Objective",str("auto"));
                fields.put("Score",new IntTag(i+1));fields.put("Locked",new ByteTag((byte)1));
                rows.add(new CompoundTag(fields));
            }
            Path root=Files.createDirectory(tmp.resolve("world"));Path file=setup(root,with(seed,"PlayerScores",new ListTag(10,rows)));
            byte[] before=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(owner);var access=new Access();access.retain=false;
                String cmd="scoreboard players add @a[name=Alice] auto 0";
                var tm=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
                var pm=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
                for(int i=0;i<100;i++)check(board.execute(cmd,2,true,ALICE,PLAYERS,access).isPresent(),"warmup");
                int count=30;
                for(int round=0;round<5;round++){
                    access.bodies=0;access.bytes=0;
                    long a=tm.getCurrentThreadAllocatedBytes(),p=pm.getProcessCpuTime(),c=tm.getCurrentThreadCpuTime(),t=System.nanoTime();
                    for(int i=0;i<count;i++)check(board.execute(cmd,2,true,ALICE,PLAYERS,access).isPresent(),"bench");
                    long wall=System.nanoTime()-t,cpu=tm.getCurrentThreadCpuTime()-c,process=pm.getProcessCpuTime()-p,alloc=tm.getCurrentThreadAllocatedBytes()-a;
                    check(Arrays.equals(before,Files.readAllBytes(file)),"no-op changed physical scoreboard");
                    System.out.printf(Locale.ROOT,"round=%d wall_us=%.3f thread_us=%.3f process_us=%.3f alloc_b=%.3f bodies=%d bytes=%d physical=%s%n",
                            round,wall/(1000.0*count),cpu/(1000.0*count),process/(1000.0*count),alloc/(double)count,access.bodies,access.bytes,sha(before));
                }
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        var reference=reference();
        if(args.length==1&&args[0].equals("--bench")){benchmark(reference);return;}
        actualOwner(reference);fallbackTotal(reference);
    }
}
