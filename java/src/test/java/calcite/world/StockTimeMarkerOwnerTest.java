package calcite.world;

import calcite.command.StockCommandTree;
import calcite.command.StockTimeMarkerSuggestions;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockPlayerCommands;
import calcite.runtime.TicketedStockWorld;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockTimeMarkerOwnerTest {
    private static final String HOME="minecraft:overworld",DEEP="fixture:deep",END="minecraft:the_end";
    private static final long[] TOTALS={-48001,-48000,-24001,-24000,-23999,-18000,-1001,-1000,-1,0,1,999,1000,1001,
            5999,6000,6001,12999,13000,17999,18000,23999,24000,24001,36000,48000,2147483647L,2147483648L,9876543210987L};
    private static final PreparedCohortService.Player PLAYER=new PreparedCohortService.Player(
            new UUID(3,4),"tester",1,HOME,null,0,20,5,0,20);
    private static final List<String> NAMES=List.of("day","midnight","night","noon","roll_village_siege","wake_up_from_sleep");
    private static final List<String> SHOWN=List.of("minecraft:day","minecraft:midnight","minecraft:night","minecraft:noon");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final class Access implements PreparedCohortService.CommandAccess{
        final TicketedStockWorld.MultiDimension world;final PinnedVanillaRegistrySnapshot registry;
        Map<String,byte[]> clocks=Map.of();int sends;
        final List<String> order=new ArrayList<>();
        final List<Tag> admins=new ArrayList<>();
        Access(TicketedStockWorld.MultiDimension world,PinnedVanillaRegistrySnapshot registry){this.world=world;this.registry=registry;}
        public boolean give(List<UUID> peers,ScalarItemStacks.Stack stack,int count){throw new AssertionError("not a give");}
        public void publishClockChanges()throws IOException{clocks=world.drainClockUpdates(registry);sends++;order.add("clock");}
        public void notifyAdmins(UUID source,byte[] packet)throws IOException{
            eq(source,PLAYER.id());order.add("admin");admins.add(PlayChatPresentation.decodeSystem(packet).content());
        }
        void expect(String clock,long total,float partial,float rate,Set<String> dimensions)throws IOException{
            eq(clocks.keySet(),dimensions);int id=registry.networkId("minecraft:world_clock",clock).orElseThrow();
            for(byte[] packet:clocks.values()){
                var time=PlayLevelInfoPackets.readTime(packet);
                eq(time.gameTime(),world.gameTime());eq(time.clocks(),List.of(new PlayLevelInfoPackets.Clock(id,total,partial,rate)));
            }
            eq(world.drainClockUpdates(registry),Map.of());
        }
    }

    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null){calcite.test.StandaloneSkip.missing("pinned stock server bundle");return;}
        var environment=EnvironmentOracle.open(Path.of(bundle));
        String witness=witness(environment);
        if(args.length==1&&args[0].equals("--witness")){System.out.print(witness);return;}
        eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                witness.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"86b174b0fe79581c12853cad87c55023b3df6c11947336388e133b2e28cc4618");
        var export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){calcite.test.StandaloneSkip.missing("verified stock registry");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        physical(environment,registry);
        System.out.println("StockTimeMarkerOwnerTest: six pinned timeline markers, 174 exact native rows, live command/clock packets and cold physical save");
    }

    private static String witness(EnvironmentOracle environment){
        var out=new StringBuilder();eq(environment.timeMarkers().size(),6);
        for(String name:NAMES){
            var marker=environment.timeMarkers().stream().filter(m->m.name().equals("minecraft:"+name)).findFirst().orElseThrow();
            eq(marker.clock(),HOME);eq(marker.period(),24000);eq(marker.shown(),SHOWN.contains(marker.name()));
            for(long total:TOTALS)out.append(name).append('|').append(total).append('|').append(marker.occursAt(total))
                    .append('|').append(marker.resolveTo(total)).append('\n');
        }
        return out.toString();
    }

    private static void physical(EnvironmentOracle environment,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("stock-time-marker");
        try{
            SavedWorldStartTest.setUp(root);
            try(var save=SavedWorldStart.open(root);var owner=StockClockAliasSaveTest.openRealms(root,save)){
                eq(owner.stockTimeMarkersAvailable(),false);
                owner.bindTimeMarkers(save,environment);
                eq(owner.stockTimeMarkersAvailable(),true);
                owner.bindRules(save.stockGameRules());
                eq(owner.shownTimeMarkers(HOME).stream().sorted().toList(),SHOWN);eq(owner.shownTimeMarkers(END),List.of());
                var access=new Access(owner,registry);
                var initial=owner.clocks().global().clocks().getFirst();
                eq(initial.totalTicks(),6000L);eq(initial.partialTick(),.25f);
                long age=owner.gameTime();
                // Native clock_changed broadcasts even missing or already there, with the old fraction.
                eq(StockPlayerCommands.timeMarker("time set noon",1),Optional.empty());
                eq(StockPlayerCommands.timeMarker("time set 6000",2),Optional.empty());
                eq(StockPlayerCommands.timeMarker("time add day",2),Optional.empty());
                eq(access.sends,0);
                reply(run(owner,access,"time set noon",true),true,"commands.time.set.already_at_time_marker",HOME,"minecraft:noon");
                access.expect(HOME,6000,.25f,initial.rate(),Set.of(HOME,DEEP));
                reply(run(owner,access,"time set absent",false),true,"commands.time.no_time_marker_found","minecraft:absent",HOME);
                access.expect(HOME,6000,.25f,initial.rate(),Set.of(HOME,DEEP));
                reply(run(owner,access,"time set day",true),false,"commands.time.set.time_marker",HOME,"minecraft:day");
                access.expect(HOME,25000,0,initial.rate(),Set.of(HOME,DEEP));
                reply(StockPlayerCommands.namedTime("time of :overworld set wake_up_from_sleep",2,true,HOME,registry,owner,access,PLAYER).orElseThrow(),
                        false,"commands.time.set.time_marker",HOME,"minecraft:wake_up_from_sleep");
                access.expect(HOME,48000,0,initial.rate(),Set.of(HOME,DEEP));
                var end=owner.clocks().global().clocks().getLast();
                reply(StockPlayerCommands.namedTime("time of the_end set day",2,true,HOME,registry,owner,access,PLAYER).orElseThrow(),
                        true,"commands.time.no_time_marker_found","minecraft:day",END);
                access.expect(END,end.totalTicks(),end.partialTick(),end.paused()?0:end.rate(),Set.of(HOME,DEEP));
                // Global command never overwrites an explicitly owned local clock override.
                owner.pluginClock(HOME).orElseThrow().set(123);
                owner.drainPluginClocks(registry);
                eq(run(owner,access,"time set night",false),List.of());
                access.expect(HOME,61000,0,initial.rate(),Set.of(DEEP));
                eq(owner.clocks().effective(HOME).clocks().getFirst().totalTicks(),123L);
                eq(owner.gameTime(),age);
                eq(access.order,List.of("clock","clock","clock","admin","clock","admin","clock","clock"));
                eq(access.admins.size(),2);
                eq(((CompoundTag)access.admins.getFirst()).children().get("translate"),new StringTag("chat.type.admin"));
                var store=save.prepareStockClockSave();
                store.checkpoint(age,owner.clocks(),22222,null,null,save.borderSettings());
                // Both actual stock tree branches use a native ask-server resource-location argument.
                var tree=StockCommandTree.withTimeMarkers(StockCommandTree.player(2),2,true);
                checkTree(CommandTreePacket.read(CommandTreePacket.write(tree)),true);checkTree(StockCommandTree.withTimeMarkers(StockCommandTree.player(2),2,false),false);
                checkTree(StockCommandTree.withTimeMarkers(StockCommandTree.player(1),1,true),false);
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set "),2,HOME,owner).orElseThrow().suggestions(),SHOWN);
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set MI"),2,HOME,owner).orElseThrow().suggestions(),
                        List.of("minecraft:day","minecraft:midnight","minecraft:night","minecraft:noon"));
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time of overworld set ni"),2,HOME,owner).orElseThrow().suggestions(),List.of("minecraft:night"));
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time of the_end set "),2,HOME,owner),Optional.empty());
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set wake"),2,HOME,owner),Optional.empty());
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set 2"),2,HOME,owner),Optional.empty());
                eq(calcite.command.StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set 2"),2)
                        .orElseThrow().suggestions(),List.of("d","s","t"));
                eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(11,"/time set "),1,HOME,owner),Optional.empty());
                StringBuilder suggestions=new StringBuilder();
                for(String input:List.of("/time set ","/time set MI","/time set minecraft:midnight","/time set DAY",
                        "/time set wake","/time set no","/time set night","/time of overworld set ",
                        "/time of minecraft:overworld set ni","/time of :overworld set mi","/time of the_end set ",
                        "/execute run time set mi","/time set 2","/time set not_a_marker")){
                    var request=new PlayCommandSuggestions.Request(11,input);
                    var response=StockTimeMarkerSuggestions.suggestions(request,2,HOME,owner).orElseGet(()->new PlayCommandSuggestions.Response(request.id(),0,0,List.of()));
                    suggestions.append("S|").append(response.start()).append('|').append(response.start()+response.length()).append('|')
                            .append(String.join(",",response.suggestions())).append('\n');
                }
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                        suggestions.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                        "af7b464678575ceec7faa44a07c05ef8137c7d883dadbee78af42737a095c130");
            }
            try(var reopen=SavedWorldStart.open(root)){
                var clocks=reopen.stockClockStart().clocks();
                eq(clocks.global().clocks().getFirst().totalTicks(),61000L);
                eq(clocks.global().clocks().getFirst().partialTick(),0f);
                eq(clocks.effective(HOME).clocks().getFirst().totalTicks(),123L);
            }
            Path pack=Files.createDirectories(root.resolve("datapacks/marker_override/data/minecraft/timeline"));
            Files.writeString(root.resolve("datapacks/marker_override/pack.mcmeta"),
                    "{\"pack\":{\"description\":\"marker override\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            Files.writeString(pack.resolve("day.json"),"{\"clock\":\"minecraft:overworld\",\"period_ticks\":16,\"time_markers\":{\"minecraft:day\":5}}");
            try(var save=SavedWorldStart.open(root)){
                if(save.dataPacks().enabled().equals(List.of("vanilla")))throw new AssertionError("fixture selected custom marker pack missing");
                save.registry(registry);
                try(var owner=StockClockAliasSaveTest.openRealms(root,save)){
                    owner.bindTimeMarkers(save,environment);
                    eq(owner.stockTimeMarkersAvailable(),false);
                    eq(StockTimeMarkerSuggestions.suggestions(new PlayCommandSuggestions.Request(3,"/time set "),2,HOME,owner),Optional.empty());
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static List<byte[]> run(TicketedStockWorld.MultiDimension world,Access access,String command,boolean feedback)throws IOException{
        return StockPlayerCommands.applyTimeMarker(StockPlayerCommands.timeMarker(command,2).orElseThrow(),
                world.commandClock(HOME),HOME,world,access,feedback,PLAYER);
    }
    private static void reply(List<byte[]> got,boolean failed,String key,String a,String b)throws IOException{
        eq(got.size(),1);
        Tag tag=new TranslatableText(key,Optional.empty(),List.of(new TranslatableText.Text(new StringTag(a)),
                new TranslatableText.Text(new StringTag(b)))).toNbt();
        if(failed)tag=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),"extra",new ListTag(10,List.of(tag))));
        eq(PlayChatPresentation.decodeSystem(got.getFirst()).content(),tag);
    }
    private static void checkTree(CommandTreePacket.Tree tree,boolean expected){
        var markers=tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("timemarker")).toList();
        eq(markers.size(),expected?2:0);
        for(var row:markers){var a=(CommandTreePacket.Argument)row.kind();eq(a.parser(),44);eq(a.suggestion().orElseThrow().kind(),0);eq(row.executable(),true);}
    }
}
