package calcite.world;

import calcite.command.StockCommandTree;
import calcite.command.StockTimelineSuggestions;
import calcite.runtime.StockPlayerCommands;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TicketedStockWorld;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockTimelineQueryOwnerTest {
    private static final String HOME="minecraft:overworld",DEEP="fixture:deep",END="minecraft:the_end";
    private static final List<String> IDS=List.of("minecraft:day","minecraft:early_game","minecraft:moon","minecraft:villager_schedule");
    private static final long[] TOTALS={-9876543210987L,-192001,-192000,-191999,-48001,-48000,-24001,-24000,-23999,-1,0,1,
            23999,24000,24001,191999,192000,192001,2147483647L,2147483648L,51539607552000L,51539607551999L,9876543210987L,Long.MAX_VALUE};
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final PreparedCohortService.CommandAccess NO_EFFECTS=(peers,stack,count)->{throw new AssertionError("no item command");};

    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null){calcite.test.StandaloneSkip.missing("pinned stock server bundle");return;}
        var environment=EnvironmentOracle.open(Path.of(bundle));
        String witness=arithmetic(environment);
        if(args.length==1&&args[0].equals("--witness")){System.out.print(witness);return;}
        eq(sha(witness),"4c61ae6ba7a06ced76b8588da4f522da403f78b4f63171bf29dc986d109bf1d7");
        String exported=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(exported==null){calcite.test.StandaloneSkip.missing("verified stock registry");return;}
        physical(environment,PinnedVanillaRegistrySnapshot.load(Path.of(exported)));
        System.out.println("StockTimelineQueryOwnerTest: four verified timelines, 96 native arithmetic and 14 suggestion rows; read-only global owner, local override isolation and unchanged physical save");
    }

    private static String arithmetic(EnvironmentOracle environment){
        eq(environment.clockTimelines().stream().map(StockClockTimeline::name).toList(),IDS);
        var out=new StringBuilder();
        for(var row:environment.clockTimelines()){
            eq(row.clock(),HOME);
            for(long total:TOTALS)out.append(row.name().substring(10)).append('|').append(total).append('|')
                    .append(row.currentTicks(total)).append('|').append(row.periodCount(total)).append('\n');
        }
        return out.toString();
    }
    private static String sha(String value)throws Exception{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static void physical(EnvironmentOracle environment,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("stock-timeline-query");
        try{
            SavedWorldStartTest.setUp(root);
            var global=root.resolve("data/minecraft/world_clocks.dat");
            var local=root.resolve("dimensions/minecraft/overworld/data/minecraft/world_border.dat");
            byte[] globalImage,localImage;
            var marker=java.nio.file.attribute.FileTime.fromMillis(1_600_000_000_000L);
            long total=2147483647L+5000;
            try(var save=SavedWorldStart.open(root);var owner=StockClockAliasSaveTest.openRealms(root,save)){
                eq(owner.stockTimelineNames(),List.of());
                owner.bindTimeMarkers(save,environment);
                owner.bindRules(save.stockGameRules());
                eq(owner.stockTimelineNames(),IDS);
                eq(registry.entryNames("minecraft:timeline"),Set.copyOf(IDS));
                // Native marker/timeline command global bank can pass signed-int time.
                owner.changeClock(HOME,false,Integer.MAX_VALUE);
                owner.changeClock(HOME,true,5000);
                owner.drainClockUpdates(registry);
                owner.pluginClock(HOME).orElseThrow().set(123);
                owner.drainPluginClocks(registry);
                var store=save.prepareStockClockSave();
                store.checkpoint(owner.gameTime(),owner.clocks(),23456,null,null,save.borderSettings());
                globalImage=Files.readAllBytes(global);localImage=Files.readAllBytes(local);
                Files.setLastModifiedTime(global,marker);Files.setLastModifiedTime(local,marker);
                var original=owner.clocks();long age=owner.gameTime();
                eq(owner.commandClock(HOME).orElseThrow().totalTicks(),123L);
                eq(StockPlayerCommands.timelineQuery("time query minecraft:day",1),Optional.empty());
                eq(StockPlayerCommands.timelineQuery("time query time",2),Optional.empty());
                eq(StockPlayerCommands.timelineQuery("time query gametime",2),Optional.empty());
                eq(StockPlayerCommands.timelineQuery("time query day unexpected",2),Optional.empty());
                result(run(owner,registry,"time query day",true),false,"commands.time.query.timeline","minecraft:day",total%24000);
                result(run(owner,registry,"time query day repetition",true),false,"commands.time.query.timeline.repetitions","minecraft:day",(long)(int)(total/24000));
                result(run(owner,registry,"time query early_game",true),false,"commands.time.query.timeline","minecraft:early_game",total);
                result(run(owner,registry,"time query early_game repetition",true),false,"commands.time.query.timeline.repetitions","minecraft:early_game",0L);
                result(StockPlayerCommands.namedTime("time of :overworld query moon",2,true,HOME,registry,owner,NO_EFFECTS).orElseThrow(),
                        false,"commands.time.query.timeline","minecraft:moon",total%192000);
                result(StockPlayerCommands.namedTime("time of minecraft:overworld query moon repetition",2,true,HOME,registry,owner,NO_EFFECTS).orElseThrow(),
                        false,"commands.time.query.timeline.repetitions","minecraft:moon",(long)(int)(total/192000));
                failure(StockPlayerCommands.namedTime("time of the_end query day",2,false,HOME,registry,owner,NO_EFFECTS).orElseThrow(),
                        "commands.time.wrong_timeline_for_clock","minecraft:day",END);
                failure(run(owner,registry,"time query missing",false),
                        "argument.resource.not_found","minecraft:missing","minecraft:timeline");
                eq(run(owner,registry,"time query day",false),List.of());
                eq(owner.gameTime(),age);eq(owner.clocks(),original);
                eq(owner.drainClockUpdates(registry),Map.of());eq(owner.drainPluginClocks(registry),Map.of());
                eq(Arrays.equals(globalImage,Files.readAllBytes(global)),true);
                eq(Arrays.equals(localImage,Files.readAllBytes(local)),true);
                suggestions(owner);
                var tree=StockCommandTree.withClockTimelines(StockCommandTree.player(2),2,true);
                checkTree(CommandTreePacket.read(CommandTreePacket.write(tree)),2);
                checkTree(StockCommandTree.withClockTimelines(StockCommandTree.player(2),2,false),0);
                checkTree(StockCommandTree.withClockTimelines(StockCommandTree.player(1),1,true),0);
            }
            eq(Arrays.equals(globalImage,Files.readAllBytes(global)),true);
            eq(Arrays.equals(localImage,Files.readAllBytes(local)),true);
            eq(Files.getLastModifiedTime(global),marker);eq(Files.getLastModifiedTime(local),marker);
            try(var reopened=SavedWorldStart.open(root)){
                eq(reopened.stockClockStart().clocks().effective(HOME).clocks().getFirst().totalTicks(),123L);
                eq(reopened.stockClockStart().clocks().global().clocks().getFirst().totalTicks(),total);
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static List<byte[]> run(TicketedStockWorld.MultiDimension world,PinnedVanillaRegistrySnapshot registry,String input,boolean feedback)throws IOException{
        return StockPlayerCommands.applyTimelineQuery(StockPlayerCommands.timelineQuery(input,2).orElseThrow(),
                world.commandClock(HOME),HOME,registry,world,feedback);
    }
    private static void result(List<byte[]> got,boolean failed,String key,String named,long value)throws IOException{
        var body=new TranslatableText(key,Optional.empty(),List.of(new TranslatableText.Text(new StringTag(named)),
                new TranslatableText.Number(new LongTag(value)))).toNbt();
        reply(got,failed,body);
    }
    private static void failure(List<byte[]> got,String key,String a,String b)throws IOException{
        reply(got,true,new TranslatableText(key,Optional.empty(),List.of(new TranslatableText.Text(new StringTag(a)),
                new TranslatableText.Text(new StringTag(b)))).toNbt());
    }
    private static void reply(List<byte[]> got,boolean failed,Tag wanted)throws IOException{
        eq(got.size(),1);if(failed)wanted=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),"extra",new ListTag(10,List.of(wanted))));
        eq(PlayChatPresentation.decodeSystem(got.getFirst()).content(),wanted);
    }
    private static void suggestions(TicketedStockWorld.MultiDimension owner)throws Exception{
        StringBuilder rows=new StringBuilder();
        for(String input:List.of("/time query ","/time query M","/time query game","/time query minecraft:day",
                "/time query day","/time query not_a_timeline","/time of overworld query ","/time of the_end query mi",
                "/time of :overworld query EAR","/execute run time query mo","/time query minecraft:day ",
                "/time query minecraft:moon r","/time of overworld query early_game REP","/time query day repetition")){
            var request=new PlayCommandSuggestions.Request(3,input);
            var response=StockTimelineSuggestions.suggestions(request,2,owner).orElseGet(()->new PlayCommandSuggestions.Response(3,0,0,List.of()));
            rows.append("S|").append(response.start()).append('|').append(response.start()+response.length()).append('|')
                    .append(String.join(",",response.suggestions())).append('\n');
        }
        String hash=sha(rows.toString());
        if(!hash.equals("20058485b7743fa9c01fdcdb24d1c6c350dbbb4c6470708c9b486c00e91df146"))
            throw new AssertionError(hash+"\n"+rows);
        eq(StockTimelineSuggestions.suggestions(new PlayCommandSuggestions.Request(3,"/time query "),1,owner),Optional.empty());
    }
    private static void checkTree(CommandTreePacket.Tree tree,int expected){
        var nodes=tree.nodes();
        var matches=nodes.stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("timeline")).toList();
        eq(matches.size(),expected);
        for(var n:matches){
            var a=(CommandTreePacket.Argument)n.kind();eq(a.parser(),43);eq(a.suggestion(),Optional.empty());eq(n.executable(),true);
            eq(nodes.get(n.children().getFirst()).kind(),new CommandTreePacket.Literal("repetition"));
            eq(nodes.get(n.children().getFirst()).executable(),true);
        }
    }
}
