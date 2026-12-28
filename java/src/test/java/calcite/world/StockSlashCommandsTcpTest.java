package calcite.world;

import calcite.plugin.*;
import calcite.runtime.*;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class StockSlashCommandsTcpTest {
    private static final UUID SERVER=new UUID(812,40);
    private static final LoginPackets.Profile ORDINARY=new LoginPackets.Profile(new UUID(812,1),"Alex",List.of()),
            OP=new LoginPackets.Profile(new UUID(812,2),"Steve",List.of());
    private static final String PLUGIN="slashfixture";
    private record Registered(List<String> path,boolean argument,boolean global,String permission,String reply){}
    private static final List<Registered> VALID=List.of(
            new Registered(List.of("/edit","set"),true,false,"","/edit set"),
            new Registered(List.of("/edit","undo"),true,true,"","/edit undo"),
            new Registered(List.of("edit"),false,false,"","edit"),
            new Registered(List.of("/wand"),false,false,"","/wand"),
            new Registered(List.of("/staff"),false,true,"slashfixture.staff","/staff"));
    private static final List<List<String>> INVALID=List.of(List.of("/"),List.of("//edit"),
            List.of("edit/all"),List.of("edit/"),List.of("edit","/set"),List.of("/Edit"));
    private static final String ARGUMENT="word";

    public static void main(String[] args)throws Exception {
        run(()->new JavaGuest());
    }

    /** The same TCP assertions are used for the optional real Wasm guest. */
    public static void run(CalciteV1PluginRuntime.Factory guest)throws Exception {
        run(guest,List.of(),false);
    }

    /** Existing encrypted two-player fixture with another operator-admitted module. */
    public static void runWithExtras(List<CalciteV1CohortRuntime.Module> extras)throws Exception {
        run(()->new JavaGuest(),extras,false);
    }

    static void runPreprocess(List<CalciteV1CohortRuntime.Module> extras)throws Exception {
        run(()->new JavaGuest(),extras,true);
    }

    private static void run(CalciteV1PluginRuntime.Factory guest,List<CalciteV1CohortRuntime.Module> extras,
            boolean preprocess)throws Exception {
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        Path root=Files.createTempDirectory("calcite-slash-commands");
        try{
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(ORDINARY,OP))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of()),"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(root,PinnedVanillaRegistrySnapshot.load(Path.of(export)),guest,extras,preprocess);
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry,CalciteV1PluginRuntime.Factory guest,
            List<CalciteV1CohortRuntime.Module> extras,boolean preprocess)throws Exception{
        var rate=new TickRate();
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),
                new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(5));
        var stop=new AtomicBoolean();
        var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var observer=new PreparedCohortService.AfterTick(){
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public int operatorLevel(UUID id){return id.equals(OP.id())?4:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player p,String line,
                    List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws java.io.IOException{
                return preprocess&&line.equals("fixture stock")?Optional.of(List.of(
                        new PlayChatPresentation.SystemMessage(str("stock"),false).encode())):Optional.empty();
            }
        };
        var modules=new ArrayList<CalciteV1CohortRuntime.Module>();
        modules.add(new CalciteV1CohortRuntime.Module(PLUGIN,2,1,guest));modules.addAll(extras);
        var runtime=new CalciteV1CohortRuntime(modules,root.resolve("plugins"),observer);
        var current=new WireServer.Status(2,0,"Slash command fixture");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,15000,2);
            var service=Executors.newSingleThreadExecutor()) {
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registry,
                    (name,digest,ip)->List.of(ORDINARY,OP).stream().filter(p->p.name().equals(name)).findFirst(),
                    policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(current,observer.operatorLevel(ack.profile().id()),2,0,
                            rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                            new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                                    PlayLevelInfoPackets.Stack.empty())),runtime));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,address,ORDINARY);var b=join(sb,address,OP);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                for(var peer:List.of(a,b)){
                    var roots=CalciteV1Commands.roots(peer.tree());
                    check(roots.containsAll(List.of("/edit","edit","/wand",PLUGIN+":/edit",PLUGIN+":edit",PLUGIN+":/wand")),"missing projected slash tree: "+roots);
                    check(!roots.contains("//edit")&&!roots.contains("/say"),"invented slash stock aliases");
                    eq(roots.contains("/staff"),peer==b);eq(roots.contains(PLUGIN+":/staff"),peer==b);
                    var children=peer.tree().nodes().get(peer.tree().root()).children();
                    for(String name:List.of("/edit",PLUGIN+":/edit")){
                        var branch=children.stream().map(i->peer.tree().nodes().get(i))
                                .filter(n->n.kind() instanceof CommandTreePacket.Literal l&&l.name().equals(name)).findFirst().orElseThrow();
                        eq(branch.children().stream().map(i->((CommandTreePacket.Literal)peer.tree().nodes().get(i).kind()).name()).collect(java.util.stream.Collectors.toSet()),
                                Set.of("set","undo"));
                    }
                }
                command(a,"/edit set plain","/edit set");
                command(a,PLUGIN+":/edit undo named","/edit undo");
                command(a,"/edit undo bare","/edit undo");
                command(a,"edit","edit");
                command(a,"/wand","/wand");
                command(a,"//edit set invalid",null);
                command(a,"/say bypass",null);
                command(a,"/edit set",null);
                command(a,"/staff",null);
                command(a,PLUGIN+":/staff",null);
                command(b,"/staff","/staff");
                command(b,PLUGIN+":/staff","/staff");
                if(preprocess){
                    command(a,"/edit set original","/edit undo");
                    quiet(a,"/edit set foreign",1);
                    quiet(a,"/edit set empty",2);
                    quiet(a,"/edit set illegal",3);
                    quiet(a,"/edit set cancelled",4);
                    command(a,"/edit set rollback","/edit set");
                    command(a,"/edit set private",null);
                    command(b,"/edit set private","/staff");
                    command(a,"/edit set stock","stock");
                    command(a,"/edit set final","/edit set");
                }
                sa.shutdownOutput();sb.shutdownOutput();
                SavedWorldTcpAdmissionTest.until(()->playing.get().isEmpty());
            }finally{stop.set(true);var result=drive.get(20,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy peer exits: "+result.exits());
            }
        }
        System.out.println("CAL-1635: two encrypted clients, exact registered command paths, namespaced and bare slash roots, separate ordinary root, invalid and unauthorized wire calls rejected");
    }

    private record Peer(SavedWorldTcpAdmissionTest.Client client,CommandTreePacket.Tree tree){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);
        var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,true);
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"configuration finish");
        c.send(ConfigurationPackets.acceptedFinish());
        CommandTreePacket.Tree tree=null;
        for(int i=0;i<256;i++){
            byte[] p=c.read();
            switch(name(p)){
                case "commands"->tree=CommandTreePacket.read(p);
                case "player_position"->{
                    SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                }
                case "chunk_batch_finished"->{
                    c.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    return new Peer(c,Objects.requireNonNull(tree,"command tree not sent"));
                }
                default->{}
            }
        }
        throw new AssertionError("no initial chunk");
    }

    private static void command(Peer p,String line,String expected)throws Exception{
        p.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));
        for(int i=0;i<256;i++){
            byte[] packet=p.client().read();
            if(!name(packet).equals("system_chat"))continue;
            var msg=PlayChatPresentation.decodeSystem(packet);check(!msg.overlay(),"unexpected overlay");
            if(expected==null)eq(msg.content(),new CompoundTag(Map.of("translate",str("command.unknown.command"))));
            else eq(msg.content(),str(expected));
            return;
        }
        throw new AssertionError("no reply for "+line);
    }

    private static void quiet(Peer peer,String line,int fence)throws Exception{
        peer.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(line)));
        peer.client().send(new PlayCommandSuggestions.Request(fence,"/trigger ").encode());
        for(int i=0;i<256;i++){
            var p=peer.client().read();
            check(!name(p).equals("system_chat"),"cancelled or invalid edit executed: "+line);
            if(name(p).equals("command_suggestions")){var r=new PacketReader(p);r.varInt();if(r.varInt()==fence)return;}
        }
        throw new AssertionError("no command fence");
    }

    private static CompoundTag spec(List<String> path,boolean argument,boolean global,String permission){
        var args=argument?List.<Tag>of(new CompoundTag(Map.of("name",str(ARGUMENT),"parser",str("word")))):List.<Tag>of();
        return new CompoundTag(Map.of("path",new ListTag(8,path.stream().map(s->(Tag)str(s)).toList()),
                "args",new ListTag(args.isEmpty()?0:10,args),"scope",str(global?"global":"region"),"permission",str(permission)));
    }

    private static final class JavaGuest implements CalciteV1PluginRuntime.Module {
        final Map<Long,Registered> commands=new HashMap<>();
        public int abiVersion(){return 0x10001;}
        public void close(){}
        public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api)throws Exception{
            for(var x:VALID)commands.put(register(api,t,spec(x.path(),x.argument(),x.global(),x.permission()),0),x);
            for(var path:INVALID)register(api,t,spec(path,false,false,""),-14);
            register(api,t,spec(VALID.getFirst().path(),false,false,""),-12);
            return 0;
        }
        private long register(CalciteV1Core api,CalciteV1.ContextToken t,CompoundTag spec,int expected)throws Exception{
            var data=NbtCodec.writeNetwork(spec);var m=Arrays.copyOf(data,data.length+8);
            eq(api.dispatch(80,t,m,0,data.length,data.length),expected);
            return java.nio.ByteBuffer.wrap(m,data.length,8).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong();
        }
        public int onCall(CalciteV1.ContextToken t,int kind,long handle,int length,CalciteV1Core api)throws Exception{
            eq(kind,1);var x=Objects.requireNonNull(commands.get(handle),"unknown command handle");
            eq(t.scope(),x.global()?CalciteV1.Scope.GLOBAL.code():CalciteV1.Scope.REGION.code());
            byte[] data=new byte[length];eq(api.dispatch(6,t,data,0,length),length);
            var fields=((CompoundTag)NbtCodec.readNetwork(data)).children();
            eq(fields.get("command"),str(x.path().getFirst()));
            eq(fields.get("path"),new ListTag(8,x.path().stream().map(s->(Tag)str(s)).toList()));
            eq(fields.get("sender"),str("player"));
            check(new CalciteV1.Handle(((LongTag)fields.get("player")).value()).isKind(1),"sender handle");
            var args=((CompoundTag)fields.get("args")).children();var raw=((CompoundTag)fields.get("raw")).children();
            if(x.argument()){check(args.get(ARGUMENT) instanceof StringTag,"missing argument");eq(raw,args);}
            else {eq(args.size(),0);eq(raw.size(),0);}
            var reply=NbtCodec.writeNetwork(str(x.reply()));return api.dispatch(81,t,reply,0,reply.length,0);
        }
    }

    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static StringTag str(String text){return new StringTag(text);}
    private static void eq(Object a,Object b){SavedWorldTcpAdmissionTest.equal(a,b);}
    private static void check(boolean c,String m){SavedWorldTcpAdmissionTest.require(c,m);}
}
