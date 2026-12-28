package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.*;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real local stock world RNG/owner, admitted roster, and exact recipient sound packets.
 * No audio is played or retrieved by this fixture. */
public final class StockSoundCommandOwnerTest {
    private static final String WORLD="minecraft:overworld",SOUND="minecraft:block.stone.break";
    private static final UUID A=new UUID(818,1),B=new UUID(818,2),C=new UUID(818,3),D=new UUID(818,4);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static PreparedCohortService.Player player(UUID id,String name,String dim,Vec3 pos){
        var base=StockLocalCommandInputTest.player(pos,0,0);
        return new PreparedCohortService.Player(id,name,(int)id.getLeastSignificantBits(),dim,base.motion());
    }
    private record Heard(UUID who,PlaySoundPackets.Packet packet){}
    private static final class Access implements PreparedCohortService.CommandAccess{
        final ArrayList<Heard> heard=new ArrayList<>();
        final ArrayList<byte[]> admins=new ArrayList<>();
        @Override public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError("not inventory");}
        @Override public void sendTo(List<UUID> targets,byte[] packet)throws IOException{
            for(var target:targets)heard.add(new Heard(target,PlaySoundPackets.decode(packet)));
        }
        @Override public void notifyAdmins(UUID source,byte[] packet){eq(source,A);admins.add(packet);}
        void clear(){heard.clear();admins.clear();}
    }
    private static String key(List<byte[]> packets)throws IOException{
        eq(packets.size(),1);
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list)tag=(CompoundTag)list.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static PlaySoundPackets.At packet(PlaySoundPackets.Source category,int x,int y,int z,float volume,float pitch,long seed){
        return new PlaySoundPackets.At(new PlaySoundPackets.Direct(SOUND,Optional.empty()),category,
                new PlaySoundPackets.Position(x,y,z),volume,pitch,seed);
    }
    private static Optional<List<byte[]>> run(String command,int permission,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.TicketedWorld world,Access access)throws IOException{
        return StockSoundCommand.execute(command,permission,feedback,source,players,world,access,p->new StringTag(p.name()));
    }
    private static void exercise(PreparedCohortService.TicketedWorld world)throws Exception{
        var alice=player(A,"Alice",WORLD,new Vec3(.5,64,.5));
        var near=player(B,"Near",WORLD,new Vec3(16.5,64,.5)); // exact native boundary
        var far=player(C,"Far",WORLD,new Vec3(40.5,64,.5));
        var other=player(D,"Other","minecraft:the_nether",new Vec3(.5,64,.5));
        var roster=List.of(alice,near,far,other);
        var out=new Access();var live=(StockLevelRandom)world.commandLootRandom(WORLD).orElseThrow();
        var nativeRandom=WorldgenRandom.Legacy.fromState(live.snapshot());
        String typed="/playsound block.stone.bre";
        var completion=StockSoundSuggestions.suggestions(new PlayCommandSuggestions.Request(11,typed),2).orElseThrow();
        eq(completion.start(),11);eq(completion.suggestions(),List.of(SOUND));
        eq(StockSoundSuggestions.suggestions(new PlayCommandSuggestions.Request(11,typed),1),Optional.empty());
        String completed=typed.substring(1,completion.start())+completion.suggestions().getFirst();
        eq(run(completed,1,true,alice,roster,world,out),Optional.empty());
        eq(live.snapshot(),nativeRandom.snapshot());
        long first=nativeRandom.nextLong();
        eq(key(run(completed,2,true,alice,roster,world,out).orElseThrow()),"commands.playsound.success.single");
        eq(out.heard,List.of(new Heard(A,packet(PlaySoundPackets.Source.MASTER,4,512,4,1,1,first))));
        eq(out.admins.size(),1);eq(key(out.admins),"chat.type.admin");
        eq(live.snapshot(),nativeRandom.snapshot());
        out.clear();
        long second=nativeRandom.nextLong();
        eq(key(run(completed+" block @a 0 64 0 1 0.5 0.25",2,true,alice,roster,world,out).orElseThrow()),
                "commands.playsound.success.multiple");
        eq(out.heard,List.of(new Heard(A,packet(PlaySoundPackets.Source.BLOCKS,4,512,4,1,.5f,second)),
                new Heard(B,packet(PlaySoundPackets.Source.BLOCKS,4,512,4,1,.5f,second)),
                new Heard(C,packet(PlaySoundPackets.Source.BLOCKS,308,512,4,.25f,.5f,second))));
        eq(live.snapshot(),nativeRandom.snapshot());
        out.clear();
        long third=nativeRandom.nextLong();
        eq(run(completed+" player @a 0 64 0 1 2 0",2,false,alice,roster,world,out).orElseThrow(),List.of());
        eq(out.heard,List.of(new Heard(A,packet(PlaySoundPackets.Source.PLAYERS,4,512,4,1,2,third)),
                new Heard(B,packet(PlaySoundPackets.Source.PLAYERS,4,512,4,1,2,third))));
        eq(out.admins.size(),0);eq(live.snapshot(),nativeRandom.snapshot());
        out.clear();
        nativeRandom.nextLong();
        eq(key(run(completed+" block Far",2,true,alice,roster,world,out).orElseThrow()),"commands.playsound.failed");
        eq(out.heard,List.of());eq(live.snapshot(),nativeRandom.snapshot());
        eq(key(run(completed+" block Missing",2,true,alice,roster,world,out).orElseThrow()),"argument.entity.notfound.player");
        eq(live.snapshot(),nativeRandom.snapshot());
        eq(run(completed+" block @s 0 64 0 1 3",2,true,alice,roster,world,out),Optional.empty());
        eq(live.snapshot(),nativeRandom.snapshot());
        long fourth=nativeRandom.nextLong();
        var dispatcher=(StockExecuteCommand.Dispatcher)(command,source,players)->run(command,2,false,source,players,world,out);
        eq(StockExecuteCommand.execute("execute positioned 10 64 10 run "+completed,2,true,alice,roster,world,dispatcher).orElseThrow(),List.of());
        eq(out.heard,List.of(new Heard(A,packet(PlaySoundPackets.Source.MASTER,84,512,84,1,1,fourth))));
        eq(live.snapshot(),nativeRandom.snapshot());
        out.clear();
        String typedStop="/stopsound @a * block.stone.bre";
        var stopCompletion=StockSoundSuggestions.suggestions(new PlayCommandSuggestions.Request(15,typedStop),2).orElseThrow();
        eq(stopCompletion.start(),16);eq(stopCompletion.suggestions(),List.of(SOUND));
        String stop=typedStop.substring(1,stopCompletion.start())+stopCompletion.suggestions().getFirst();
        eq(run(stop,1,true,alice,roster,world,out),Optional.empty());
        eq(out.heard,List.of());eq(live.snapshot(),nativeRandom.snapshot());
        eq(key(run(stop,2,true,alice,roster,world,out).orElseThrow()),"commands.stopsound.success.sourceless.sound");
        var anySource=new PlaySoundPackets.Stop(Optional.empty(),Optional.of(SOUND));
        eq(out.heard,List.of(new Heard(A,anySource),new Heard(B,anySource),new Heard(C,anySource),new Heard(D,anySource)));
        eq(live.snapshot(),nativeRandom.snapshot());eq(out.admins.size(),1);out.clear();
        eq(key(run("stopsound @s block "+SOUND,2,true,alice,roster,world,out).orElseThrow()),"commands.stopsound.success.source.sound");
        eq(out.heard,List.of(new Heard(A,new PlaySoundPackets.Stop(Optional.of(PlaySoundPackets.Source.BLOCKS),Optional.of(SOUND)))));
        eq(live.snapshot(),nativeRandom.snapshot());out.clear();
        eq(key(run("stopsound Far player",2,true,alice,roster,world,out).orElseThrow()),"commands.stopsound.success.source.any");
        eq(out.heard,List.of(new Heard(C,new PlaySoundPackets.Stop(Optional.of(PlaySoundPackets.Source.PLAYERS),Optional.empty()))));
        out.clear();
        eq(key(run("stopsound Other",2,true,alice,roster,world,out).orElseThrow()),"commands.stopsound.success.sourceless.any");
        eq(out.heard,List.of(new Heard(D,new PlaySoundPackets.Stop(Optional.empty(),Optional.empty()))));
        eq(live.snapshot(),nativeRandom.snapshot());out.clear();
        eq(run("stopsound @s *",2,true,alice,roster,world,out),Optional.empty());
        eq(key(run("stopsound Missing",2,true,alice,roster,world,out).orElseThrow()),"argument.entity.notfound.player");
        eq(out.heard,List.of());eq(live.snapshot(),nativeRandom.snapshot());out.clear();
        eq(StockExecuteCommand.execute("execute positioned 10 64 10 run stopsound @s",2,true,alice,roster,world,dispatcher).orElseThrow(),List.of());
        eq(out.heard,List.of(new Heard(A,new PlaySoundPackets.Stop(Optional.empty(),Optional.empty()))));
        eq(out.admins.size(),0);eq(live.snapshot(),nativeRandom.snapshot());
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-sound-command-owner");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    exercise(owner);
                }
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var sound=tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("sound")).findFirst().orElseThrow();
        eq(((CommandTreePacket.Argument)sound.kind()).suggestion().orElseThrow().kind(),1);eq(sound.children().size(),11);
        eq(tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("sound")&&a.suggestion().map(x->x.kind()==1).orElse(false)).count(),13L);
        var ordinary=StockCommandTree.player(1);
        eq(ordinary.nodes().stream().anyMatch(n->n.kind().equals(new CommandTreePacket.Literal("playsound"))||n.kind().equals(new CommandTreePacket.Literal("stopsound"))),false);
        var all=StockSoundSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/playsound "),2).orElseThrow();
        var registrySounds=ScalarItemStacks.builtin();
        var sorted=java.util.stream.IntStream.range(0,registrySounds.stockSoundCount()).mapToObj(registrySounds::stockBreakSoundName).sorted().limit(1000).toList();
        eq(all.suggestions(),sorted);
        eq(StockSoundSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/stopsound @a master "),2).orElseThrow().suggestions(),sorted);
        System.out.println("stock playsound/stopsound: real level RNG and recipient sound packet bodies, distance/minVolume, 11 category projection, all stop flags and cross-dimension recipients, direct/nested, permission/refusals, 1000 builtin names; no audio retrieval");
    }
}
