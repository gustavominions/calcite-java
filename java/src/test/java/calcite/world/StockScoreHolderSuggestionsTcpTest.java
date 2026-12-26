package calcite.world;

import calcite.runtime.*;
import calcite.plugin.CalciteV1CohortRuntime;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

/** Two actual encrypted Play peers and the current cohort's lazy holder roster. */
public final class StockScoreHolderSuggestionsTcpTest {
    private static final UUID SERVER=new UUID(815,40);
    private static final LoginPackets.Profile ALICE=new LoginPackets.Profile(new UUID(815,1),"Alice",List.of()),
            BOB=new LoginPackets.Profile(new UUID(815,2),"Bob",List.of());
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var root=Files.createTempDirectory("stock-holder-suggestions-tcp");
        try{
            SavedWorldStartTest.setUp(root);var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(ALICE,BOB))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of()),"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(root,PinnedVanillaRegistrySnapshot.load(Path.of(export)));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock score-holder suggestions TCP: actual two encrypted peers, current roster through callback wrappers, live enable state and permission gate");
    }
    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var board=StockScoreboardCommands.open(root);
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(5));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var pulls=new AtomicInteger();
        var observer=new PreparedCohortService.AfterTick(){
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public int operatorLevel(UUID id){return id.equals(ALICE.id())?4:0;}
            @Override public PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player p,PlayCommandSuggestions.Request request,
                    Supplier<List<PreparedCohortService.Player>> roster){
                return board.suggestions(p,request,operatorLevel(p.id()),()->{
                    pulls.incrementAndGet();return roster.get();
                });
            }
            @Override public Optional<List<byte[]>> command(PreparedCohortService.Player p,String command,List<PreparedCohortService.Player> players,
                                                           PreparedCohortService.CommandAccess access)throws java.io.IOException{
                return board.execute(command,operatorLevel(p.id()),true,p,players,access);
            }
        };
        var runtime=new CalciteV1CohortRuntime(List.of(),root.resolve("plugins"),observer);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,15000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registry,
                    (name,digest,ip)->List.of(ALICE,BOB).stream().filter(p->p.name().equals(name)).findFirst(),
                    policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(2,0,"Holder suggestions"),observer.operatorLevel(ack.profile().id()),2,0,
                        rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                        Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),runtime));
            try(var aSocket=new Socket();var bSocket=new Socket()){
                var a=join(aSocket,address,ALICE);var b=join(bSocket,address,BOB);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                check(hasScoreboard(a.tree)&&!hasScoreboard(b.tree),"actual scoreboard permission tree");
                expect(a,1,"/scoreboard players set B",List.of("Bob"));
                expect(a,2,"/scoreboard players get Al",List.of("Alice"));
                expect(b,3,"/scoreboard players set A",List.of());
                check(pulls.get()==2,"only operator requests materialize roster");
                command(a,"scoreboard objectives add Live trigger");
                expect(a,4,"/scoreboard players enable @a ",List.of("Live"));
                expect(a,5,"/scoreboard players enable @s ",List.of("Live"));
                check(pulls.get()==3,"only @a materializes roster");
                command(a,"scoreboard players enable ALICE Live");
                expect(a,6,"/scoreboard players enable @s ",List.of());
                expect(a,7,"/scoreboard players enable @a ",List.of("Live"));
                expect(a,8,"/scoreboard players enable * ",List.of());
                expect(b,9,"/scoreboard players enable @a ",List.of());
                check(pulls.get()==4,"actual holder-specific readonly provider");
                // Bob retires: fresh roster changes should be visible
                // without a second connection or synthetic roster cache.
                bSocket.shutdownOutput();SavedWorldTcpAdmissionTest.until(()->playing.get().size()==1);
                expect(a,10,"/scoreboard players set B",List.of());
                expect(a,11,"/scoreboard players enable @a ",List.of());
                check(pulls.get()==6,"live retirement refresh");
                aSocket.shutdownOutput();SavedWorldTcpAdmissionTest.until(()->playing.get().isEmpty());
            }finally{
                stop.set(true);var result=drive.get(20,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"healthy saved peers "+result.exits());
            }
        }
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,CommandTreePacket.Tree tree){}
    private static boolean hasScoreboard(CommandTreePacket.Tree t){
        return t.nodes().get(t.root()).children().stream().map(t.nodes()::get).anyMatch(n->n.kind().equals(new CommandTreePacket.Literal("scoreboard")));
    }
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,true);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");
        c.send(ConfigurationPackets.acceptedFinish());CommandTreePacket.Tree tree=null;
        for(int i=0;i<256;i++){
            var p=c.read();switch(name(p)){
                case "commands" -> tree=CommandTreePacket.read(p);
                case "player_position" -> {SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished" -> {c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,Objects.requireNonNull(tree));}
                default -> {}
            }
        }
        throw new AssertionError("no initial chunk");
    }
    private static void expect(Peer peer,int id,String input,List<String> choices)throws Exception{
        peer.client.send(new PlayCommandSuggestions.Request(id,input).encode());
        for(int i=0;i<256;i++){
            var p=peer.client.read();check(!name(p).equals("system_chat"),"suggestion emitted command feedback");
            if(!name(p).equals("command_suggestions"))continue;
            var r=new PacketReader(p);r.varInt();check(r.varInt()==id,"request id");int start=r.varInt(),length=r.varInt(),n=r.varInt();
            var actual=new ArrayList<String>();for(int j=0;j<n;j++){actual.add(r.string(32767));check(!r.bool(),"unexpected tooltip");}r.finish();
            check(actual.equals(choices),"actual TCP suggestion "+input+" "+actual);
            if(!choices.isEmpty())check(start>=0&&start+length==input.length(),"valid UTF16 range");
            return;
        }
        throw new AssertionError("missing TCP suggestion "+input);
    }
    private static void command(Peer peer,String command)throws Exception{
        peer.client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(command)));
        for(int i=0;i<256;i++){
            var p=peer.client.read();if(!name(p).equals("system_chat"))continue;
            var text=PlayChatPresentation.decodeSystem(p).content();
            if(text instanceof CompoundTag c&&c.children().get("translate") instanceof StringTag k&&k.value().contains("commands.scoreboard."))return;
        }
        throw new AssertionError("no command feedback "+command);
    }
    private static String name(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
}
