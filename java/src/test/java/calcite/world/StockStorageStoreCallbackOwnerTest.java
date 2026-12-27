package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockExecuteCommand;
import calcite.runtime.StockStoragePathTest;
import calcite.runtime.PreparedCohortService.Player;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;

import java.nio.file.*;
import java.util.*;

/** Native typed execute store results and always-write path through the real saved storage owner. */
public final class StockStorageStoreCallbackOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat",Q=" run data get storage fixture:source ",
            OUT="execute store result storage fixture:target ",SUCCESS="execute store success storage fixture:target ",
            QUERY="commands.data.storage.query",GET="commands.data.storage.get",
            PASS_COUNT="commands.execute.conditional.pass_count",FAIL_COUNT="commands.execute.conditional.fail_count",
            PATH_FAIL="arguments.nbtpath.nothing_found",PASS="commands.execute.conditional.pass";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final Player SOURCE=player();
    private static Player player(){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new Player(new UUID(0,1),"Peer",1,"minecraft:overworld",motion,0,-1,0,-1,20);
    }
    private static Optional<List<byte[]>> run(StockDataCommands storage,String command,int permission,boolean feedback,Player source)throws Exception{
        return StockExecuteCommand.execute(command,permission,feedback,source,source==null?List.of():List.of(source),null,null,storage,
                (nested,who,players)->{throw new AssertionError("unsupported dispatcher invoked "+nested);});
    }
    private static String key(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static CompoundTag contents(Path file)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        return (CompoundTag)((CompoundTag)root.children().get("data")).children().get("contents");
    }
    private static CompoundTag target(Path file)throws Exception{
        return (CompoundTag)contents(file).children().getOrDefault("target",new CompoundTag(Map.of()));
    }
    private static final class Check {
        final SavedWorldStart owner;final StockDataCommands storage;final Path file,journal;final CompoundTag source;
        final LinkedHashMap<String,Tag> expected=new LinkedHashMap<>();int turn,batches;
        Check(SavedWorldStart owner,StockDataCommands storage,Path file,Path journal,CompoundTag source){
            this.owner=owner;this.storage=storage;this.file=file;this.journal=journal;this.source=source;
        }
        void command(String cmd,String feedback,String name,Tag value,int writes,boolean quiet,Player player)throws Exception{
            owner.rescueTick(++turn);byte[] before=Files.readAllBytes(file);
            var packets=run(storage,cmd,4,!quiet,player).orElseThrow(()->new AssertionError("refused "+cmd));
            if(feedback==null)eq(packets,List.of());
            else{eq(packets.size(),1);eq(key(packets.getFirst()),feedback);}
            if(name!=null)expected.put(name,value);
            eq(contents(file).children().get("source"),source);eq(target(file),new CompoundTag(expected));
            byte[] after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),writes==0);
            batches+=writes;
            var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
            eq(frames.problem(),null);eq(frames.torn(),0);eq(frames.batches().size(),batches);
            eq(Arrays.equals(frames.batches().getLast().records().getFirst().payload(),after),true);
            if(cmd.contains(" both int 1 store success ")){
                // Two same-tick callbacks must not coalesce away the first
                // write or reverse native chain publication order.
                var first=frames.batches().get(batches-2).records().getFirst().payload();
                var named=calcite.wire.NbtCodec.readCompressedNamed(new java.io.ByteArrayInputStream(first),calcite.wire.NbtCodec.DEFAULT_LIMITS);
                var data=(CompoundTag)((CompoundTag)named.tag()).children().get("data");
                var rows=(CompoundTag)data.children().get("contents");
                eq(((CompoundTag)rows.children().get("target")).children().get("both"),new IntTag(-2));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-storage-callback");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(world);
            var rescue=Files.createDirectory(scratch.resolve("rescue"));Path file=world.resolve(KEY),journal=rescue.resolve("journal-1.bin");
            var source=(CompoundTag)StockStoragePathTest.tag("{n:-1.25d,large:9223372036854775807L,text:\"😀abc\",list:[1,2],compound:{x:1,y:2},array:[I;1,2,3],zero:0}");
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                    new CompoundTag(Map.of("contents",new CompoundTag(Map.of("source",source)))),ignored->{});
            Map<String,Tag> expected;int count,batches;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var store=new StockDataCommands(world);store.bind(owner);var c=new Check(owner,store,file,journal,source);
                c.command(OUT+"scaled int 2"+Q+"n",QUERY,"scaled",new IntTag(-4),1,false,SOURCE);
                c.command(OUT+"short short 0.7"+Q+"n 2",GET,"short",new ShortTag((short)-2),1,false,SOURCE);
                c.command(OUT+"byte byte 130"+Q+"list",QUERY,"byte",new ByteTag((byte)4),1,false,SOURCE);
                c.command(OUT+"large long 10"+Q+"large",QUERY,"large",new LongTag(21474836470L),1,false,SOURCE);
                c.command(OUT+"text float 0.5"+Q+"text",QUERY,"text",new FloatTag(2.5f),1,false,SOURCE);
                c.command(OUT+"array double -0.25"+Q+"array",QUERY,"array",new DoubleTag(-.75),1,false,SOURCE);
                c.command(OUT+"saturate int 100000000000000000000"+Q+"large",QUERY,"saturate",new IntTag(Integer.MAX_VALUE),1,false,SOURCE);
                c.command(OUT+"saturate_byte byte 100000000000000000000"+Q+"array",QUERY,"saturate_byte",new ByteTag((byte)-1),1,false,SOURCE);
                c.command(OUT+"saturate_short short 100000000000000000000"+Q+"n",QUERY,"saturate_short",new ShortTag((short)0),1,false,SOURCE);
                c.command(OUT+"saturate_long long 100000000000000000000"+Q+"large",QUERY,"saturate_long",new LongTag(Long.MAX_VALUE),1,false,SOURCE);
                c.command(SUCCESS+"signed_zero double -0.0"+Q+"n",QUERY,"signed_zero",new DoubleTag(-0.0),1,false,SOURCE);

                c.command(OUT+"whole int 1 run data get storage fixture:source",QUERY,"whole",new IntTag(1),1,false,SOURCE);
                c.command(SUCCESS+"zero_success int 1"+Q+"zero",QUERY,"zero_success",new IntTag(1),1,false,SOURCE);
                c.command(OUT+"zero_result int 1"+Q+"zero",QUERY,"zero_result",new IntTag(0),1,false,SOURCE);
                c.command(OUT+"get_fail int 1"+Q+"missing",PATH_FAIL,"get_fail",new IntTag(0),1,false,SOURCE);
                c.command(SUCCESS+"success_fail int 1"+Q+"missing",PATH_FAIL,"success_fail",new IntTag(0),1,false,SOURCE);
                c.command(SUCCESS+"multi_fail int 1"+Q+"list[]","commands.data.get.multiple","multi_fail",new IntTag(0),1,false,SOURCE);
                c.command(OUT+"scale_fail int 1"+Q+"text 2","commands.data.get.invalid","scale_fail",new IntTag(0),1,false,SOURCE);

                c.command(OUT+"both int 1 store success storage fixture:target both int 1"+Q+"n",
                        QUERY,"both",new IntTag(1),2,false,SOURCE);
                c.command(OUT+"count int 1 if data storage fixture:source list[]",PASS_COUNT,"count",new IntTag(2),1,false,SOURCE);
                c.command(OUT+"unless_result int 1 unless data storage fixture:source missing",PASS,"unless_result",new IntTag(1),1,false,SOURCE);
                c.command(OUT+"unless_fail int 1 unless data storage fixture:source list[]",FAIL_COUNT,"unless_fail",new IntTag(0),1,false,SOURCE);
                c.command(OUT+"quiet int 1"+Q+"compound",null,"quiet",new IntTag(2),1,true,null);
                c.expected.put("nested_success",new IntTag(1));
                c.command(OUT+"nested int 1 run execute store success storage fixture:target nested_success int 1 if data storage fixture:source array[]",
                        PASS_COUNT,"nested",new IntTag(3),2,false,SOURCE);
                // Always=true: a zero-count indexed set can still construct
                // parents. Native callback stores the staged parent image.
                c.command(OUT+"created.list[7] int 1"+Q+"zero",QUERY,"created",
                        new CompoundTag(Map.of("list",new ListTag(0,List.of()))),1,false,SOURCE);
                c.command(OUT+"created.list[7].child int 1"+Q+"zero",QUERY,null,null,0,false,SOURCE);
                c.command(OUT+"scaled int 2"+Q+"n",QUERY,null,null,0,false,SOURCE);
                c.command(OUT+"never int 1 if data storage fixture:source missing"+Q+"n",null,null,null,0,false,SOURCE);
                byte[] before=Files.readAllBytes(file);
                for(String refused:List.of(
                        "execute store result entity @s Pos[0] int 1"+Q+"n",
                        OUT+"no int 1 run say no",
                        OUT+"no int 1 run data modify storage fixture:source n set value 99",
                        "execute as @a store result storage fixture:target no int 1"+Q+"n",
                        OUT+"no int 1 run data get entity @s Pos",
                        OUT+"no int 1 run data get storage fixture:source bad[",
                        OUT+"no integer 1"+Q+"n"))
                    eq(run(store,refused,4,true,SOURCE).isPresent(),false);
                eq(run(store,OUT+"no int 1"+Q+"n",1,true,SOURCE).isPresent(),false);
                eq(run(null,OUT+"no int 1"+Q+"n",4,true,SOURCE).isPresent(),false);
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);count=c.turn;batches=c.batches;
                expected=Map.copyOf(c.expected);
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                eq(target(file),new CompoundTag(expected));
                eq(contents(file).children().get("source"),source);
            }
            // Actual stale before-image refusal: a real external change to
            // the already loaded namespace must not be overwritten or
            // converted into a silently ignored callback path failure.
            try(var stale=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var storage=new StockDataCommands(world);storage.bind(stale);
                eq(storage.execute("data get storage fixture:source n",4,true).isPresent(),true);
                var external=new LinkedHashMap<>(contents(file).children());
                external.put("external",new CompoundTag(Map.of("proof",new IntTag(99))));
                WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),new CompoundTag(Map.of("contents",new CompoundTag(external))),ignored->{});
                byte[] externalBytes=Files.readAllBytes(file);
                try{
                    run(storage,OUT+"stale int 1"+Q+"n",4,true,SOURCE);
                    throw new AssertionError("stale durable image accepted");
                }catch(java.io.IOException expectedFailure){}
                eq(Arrays.equals(externalBytes,Files.readAllBytes(file)),true);
                eq(target(file).children().containsKey("stale"),false);
                eq(contents(file).children().get("external"),external.get("external"));
            }
            System.out.println(count+" typed store/condition calls, "+batches+" exact physical rescue batches, always-zero parent creation, stale image refusal and cold reopen");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
