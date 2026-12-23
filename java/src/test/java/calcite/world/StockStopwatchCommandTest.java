package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

public final class StockStopwatchCommandTest {
    private static final String KEY="data/minecraft/stopwatches.dat";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);
    private static final PreparedCohortService.Player A=player(1),B=player(2);
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> admin=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void notifyAdmins(UUID source,byte[] packet){assert source.equals(A.id())||source.equals(B.id());admin.add(packet);}
    }
    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("calcite-stopwatch-command");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var path=root.resolve(KEY);var logs=Files.createDirectory(temp.resolve("rescue"));
            var access=new Access();
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry)){
                var watches=owner.stopwatches().orElseThrow();owner.handedMillis(1000);
                assert StockStopwatchCommand.execute("stopwatch create denied",1,true,owner.stopwatches(),A,access).isEmpty();
                assert watches.ids().isEmpty();
                expect(command(owner,access,"stopwatch create mission",true),true,1,"commands.stopwatch.create.success");
                assert watches.ids().equals(List.of("minecraft:mission"));
                assert Files.notExists(path):"command bypassed native saved-data checkpoint";
                expect(command(owner,access,"stopwatch create minecraft:mission",true),false,0,"commands.stopwatch.already_exists");
                expect(command(owner,access,"stopwatch query absent",true),false,0,"commands.stopwatch.does_not_exist");
                expect(command(owner,access,"stopwatch restart absent",true),false,0,"commands.stopwatch.does_not_exist");
                expect(command(owner,access,"stopwatch remove absent",true),false,0,"commands.stopwatch.does_not_exist");
                assert access.admin.size()==1;
                expect(command(owner,access,"stopwatch query mission",true),true,0,"commands.stopwatch.query");
                owner.handedMillis(2250);
                var query=command(owner,access,"stopwatch query mission 3",true);
                expect(query,true,3,"commands.stopwatch.query");
                var message=content(query.packets().getFirst());
                var values=((ListTag)message.children().get("with")).elements();
                assert ((CompoundTag)values.get(0)).children().get("").equals(new StringTag("minecraft:mission"));
                assert ((CompoundTag)values.get(1)).children().get("").equals(new DoubleTag(1.25));
                expect(command(owner,access,"stopwatch query mission -3",true),true,-3,"commands.stopwatch.query");
                expect(command(owner,access,"stopwatch query mission 1000000000000000000",true),true,Integer.MAX_VALUE,"commands.stopwatch.query");
                expect(command(owner,access,"stopwatch query mission -1000000000000000000",true),true,Integer.MIN_VALUE,"commands.stopwatch.query");
                int admins=access.admin.size();
                var silent=command(owner,access,"stopwatch query mission 1000",false);
                assert silent.success()&&silent.value()==1250&&silent.packets().isEmpty()&&access.admin.size()==admins;
                var admin=content(access.admin.getLast());
                assert admin.children().get("translate").equals(new StringTag("chat.type.admin"));
                assert admin.children().get("color").equals(new StringTag("gray"))&&admin.children().get("italic").equals(new ByteTag((byte)1));

                var request=new PlayCommandSuggestions.Request(42,"/stopwatch query missi");
                assert StockStopwatchCommand.suggestions(request,2,owner.stopwatches()).orElseThrow()
                        .equals(new PlayCommandSuggestions.Response(42,17,5,List.of("minecraft:mission")));
                assert StockStopwatchCommand.suggestions(new PlayCommandSuggestions.Request(42,"/stopwatch create missi"),2,owner.stopwatches()).isEmpty();
                assert StockStopwatchCommand.suggestions(request,1,owner.stopwatches()).isEmpty();
                assert StockStopwatchCommand.suggestions(new PlayCommandSuggestions.Request(43,"/execute if stopwatch missi"),4,owner.stopwatches()).orElseThrow()
                        .suggestions().equals(List.of("minecraft:mission"));

                var pass=execute(owner,access,A,"execute if stopwatch mission 1.25 run stopwatch create child").orElseThrow();
                assert key(pass.getFirst()).equals("commands.stopwatch.create.success")&&watches.elapsedMillis("child").orElseThrow()==0;
                assert execute(owner,access,A,"execute unless stopwatch mission 1.25.. run stopwatch create wrong").orElseThrow().isEmpty();
                assert watches.elapsedMillis("wrong").isEmpty();
                var other=execute(owner,access,A,"execute unless stopwatch mission ..1.24 run stopwatch create passed").orElseThrow();
                assert key(other.getFirst()).equals("commands.stopwatch.create.success");
                assert key(execute(owner,access,A,"execute if stopwatch mission 1.25").orElseThrow().getFirst())
                        .equals("commands.execute.conditional.pass");
                assert key(execute(owner,access,A,"execute unless stopwatch mission 1.25").orElseThrow().getFirst())
                        .equals("commands.execute.conditional.fail");
                assert key(execute(owner,access,A,"execute if stopwatch absent 0").orElseThrow().getFirst())
                        .equals("commands.stopwatch.does_not_exist");
                assert execute(owner,access,A,"execute unless stopwatch absent ..0 run stopwatch create never").orElseThrow().isEmpty();
                assert execute(owner,access,A,"execute as @a if stopwatch absent 0").orElseThrow().isEmpty();
                assert execute(owner,access,A,"execute if stopwatch mission 2..1").isEmpty();
                assert watches.elapsedMillis("never").isEmpty();
                var console=execute(owner,access,null,"execute if stopwatch mission ..1.25 run stopwatch restart child").orElseThrow();
                assert key(console.getFirst()).equals("commands.stopwatch.restart.success");
                assert execute(owner,access,null,"execute as @a if stopwatch mission 1.25 run stopwatch create false_source").isEmpty();
                // Two actual branch queries use the same monotonic handoff.
                var branches=execute(owner,access,A,"execute as @a if stopwatch mission 1..2 run stopwatch query mission").orElseThrow();
                assert branches.size()==2&&branches.stream().allMatch(p->{try{return key(p).equals("commands.stopwatch.query");}catch(IOException ex){throw new java.io.UncheckedIOException(ex);}});
                expect(command(owner,access,"stopwatch remove passed",true),true,1,"commands.stopwatch.remove.success");
                owner.handedMillis(2600);
                assert watches.elapsedMillis("mission").orElseThrow()==1600&&watches.elapsedMillis("child").orElseThrow()==350;
                expect(command(owner,access,"stopwatch create final",true),true,1,"commands.stopwatch.create.success");
                save.rescueTick(81);owner.bringAutosaveForward(1);assert owner.completedTick(6000);
                saved(path,Map.of("minecraft:mission",new LongTag(1600),"minecraft:child",new LongTag(350),"minecraft:final",new LongTag(0)));
                var first=records(logs);assert first.size()==1&&first.getFirst().tick()==81;
                assert Arrays.equals(first.getFirst().payload(),Files.readAllBytes(path));

                owner.handedMillis(2700);
                expect(command(owner,access,"stopwatch restart mission",true),true,1,"commands.stopwatch.restart.success");
                expect(command(owner,access,"stopwatch remove child",true),true,1,"commands.stopwatch.remove.success");
                expect(command(owner,access,"stopwatch remove final",true),true,1,"commands.stopwatch.remove.success");
                owner.handedMillis(3000);save.rescueTick(82);
            }
            saved(path,Map.of("minecraft:mission",new LongTag(300)));
            byte[] after=Files.readAllBytes(path);var rows=records(logs);
            assert rows.size()==2&&rows.getLast().tick()==82&&Arrays.equals(after,rows.getLast().payload());
            Files.delete(path);
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(path));
                try(var owner=open(save,assets,registry)){
                    owner.handedMillis(42_000);
                    assert command(owner,access,"stopwatch query mission 1000",false).value()==300;
                    owner.handedMillis(42_025);
                    assert command(owner,access,"stopwatch query mission 1000",false).value()==325;
                    expect(command(owner,access,"stopwatch remove mission",true),true,1,"commands.stopwatch.remove.success");
                }
            }
            saved(path,Map.of());Files.setLastModifiedTime(path,STAMP);
            try(var save=SavedWorldStart.open(root);var owner=open(save,assets,registry)){owner.handedMillis(300);}
            assert Files.getLastModifiedTime(path).equals(STAMP);
            System.out.println("StockStopwatchCommandTest: real stock command/execute owner, scaled query and failures, native fork/console/suggestions, actual journal and cold restart");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry)throws IOException{
        return LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save);
    }
    private static StockStopwatchCommand.Outcome command(PreparedCohortService.TicketedWorld owner,Access access,
            String command,boolean feedback)throws IOException{
        return StockStopwatchCommand.execute(command,4,feedback,owner.stopwatches(),A,access).orElseThrow();
    }
    private static Optional<List<byte[]>> execute(PreparedCohortService.TicketedWorld owner,Access access,
            PreparedCohortService.Player source,String command)throws IOException{
        return StockExecuteCommand.execute(command,4,true,source,source==null?List.of():List.of(A,B),owner,access,
                (nested,player,online)->StockStopwatchCommand.execute(nested,4,true,owner.stopwatches(),player,
                        player==null?null:access).map(StockStopwatchCommand.Outcome::packets));
    }
    private static void expect(StockStopwatchCommand.Outcome actual,boolean success,int value,String translation)throws IOException{
        assert actual.success()==success&&actual.value()==value:actual;
        assert actual.packets().size()==1&&key(actual.packets().getFirst()).equals(translation):actual;
    }
    private static CompoundTag content(byte[] packet)throws IOException{return (CompoundTag)PlayChatPresentation.decodeSystem(packet).content();}
    private static String key(byte[] packet)throws IOException{
        var body=content(packet);
        if(body.children().get("extra") instanceof ListTag children)body=(CompoundTag)children.elements().getFirst();
        return ((StringTag)body.children().get("translate")).value();
    }
    private static void saved(Path path,Map<String,Tag> expected)throws IOException{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag();
        var data=(CompoundTag)root.children().get("data");
        assert data.children().get("stopwatches").equals(new CompoundTag(expected)):data;
    }
    private static List<RescueJournalFrames.Record> records(Path logs)throws IOException{
        var report=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert report.problem()==null&&report.torn()==0;
        return report.batches().stream().flatMap(batch->batch.records().stream()).filter(row->row.key().equals(KEY)).toList();
    }
    private static PreparedCohortService.Player player(int id){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),"peer"+id,id,"minecraft:overworld",motion);
    }
}
