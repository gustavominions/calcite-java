package calcite.world;

import calcite.plugin.*;
import calcite.runtime.*;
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

public final class StockPluginSuggestionsTcpTest {
    private static final UUID SERVER=new UUID(814,40);
    private static final LoginPackets.Profile ORDINARY=new LoginPackets.Profile(new UUID(814,1),"Alex",List.of()),
            OP=new LoginPackets.Profile(new UUID(814,2),"Steve",List.of());
    private static final String PLUGIN="suggest";
    private record Registered(List<String> path,List<Tag> args,boolean global,String permission){}
    private static final Tag WORD=arg("word","word",true,Map.of());
    private static final Tag COUNT=arg("count","integer",false,Map.of("min",new IntTag(1),"max",new IntTag(9)));
    private static final List<Registered> SPECS=List.of(
            new Registered(List.of("/edit","undo"),List.of(WORD),false,""),
            new Registered(List.of("/edit","set"),List.of(COUNT,WORD),true,""),
            new Registered(List.of("/staff"),List.of(WORD),false,"suggest.staff"),
            new Registered(List.of("/greedy"),List.of(arg("rest","greedy_string",true,Map.of())),false,""),
            new Registered(List.of("/quoted"),List.of(arg("quoted","quoted_string",false,Map.of()),WORD),false,""),
            new Registered(List.of("edit"),List.of(),false,""));

    public static void main(String[] args)throws Exception{run(JavaGuest::new,true);}
    public static void run(CalciteV1PluginRuntime.Factory guest)throws Exception{run(guest,false);}
    private static void run(CalciteV1PluginRuntime.Factory guest,boolean accumulatorCases)throws Exception{
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        Path root=Files.createTempDirectory("calcite-suggestions");
        try{
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(ORDINARY,OP))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of()),"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(root,PinnedVanillaRegistrySnapshot.load(Path.of(export)),guest,accumulatorCases);
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry,CalciteV1PluginRuntime.Factory guest,boolean accumulatorCases)throws Exception {
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,1200,Duration.ofSeconds(5));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var observer=new PreparedCohortService.AfterTick(){
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public int operatorLevel(UUID id){return id.equals(OP.id())?4:0;}
        };
        var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module(PLUGIN,30,1,guest)),root.resolve("plugins"),observer);
        var current=new WireServer.Status(2,0,"Plugin suggestions");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,15000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registry,
                    (name,digest,ip)->List.of(ORDINARY,OP).stream().filter(p->p.name().equals(name)).findFirst(),
                    policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(current,observer.operatorLevel(ack.profile().id()),2,0,
                    rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                    Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),runtime));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,address,ORDINARY);var b=join(sb,address,OP);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                eq(CalciteV1Commands.roots(a.tree()).contains("/staff"),false);eq(CalciteV1Commands.roots(b.tree()).contains("/staff"),true);
                for(var peer:List.of(a,b)){
                    int count=0;
                    for(var n:peer.tree().nodes())if(n.kind() instanceof CommandTreePacket.Argument arg&&
                            arg.suggestion().filter(s->s.kind()==0).isPresent()&&arg.name().equals("word"))count++;
                    check(count>=6,"plugin suggestion provider not projected");
                }
                expect(a,1,"//edit undo un",12,List.of("undo-more","Undo-other"));
                expect(a,2,"/suggest:/edit undo un",20,List.of("undo-more","Undo-other"));
                expect(a,3,"//edit set 3 se",13,List.of("set-next"));
                expect(a,4,"//greedy foo ba",13,List.of("bar","baz"));
                expect(a,5,"//quoted \"two words\" t",21,List.of("two"));
                expect(a,6,"//edit undo fail",0,List.of());
                fallback(a,7,"//edit set 0 se");
                fallback(a,8,"/edit undo un");
                fallback(a,9,"//staff st");
                expect(b,10,"//staff st",8,List.of("staff-next"));
                if(accumulatorCases){
                    // The same actual guest callback/owner loan and wire
                    // request, not a new plugin route or detached encoder.
                    expect(a,11,"//greedy unicode",9,List.of("b","\uE000","𐐀","😀"));
                    expect(a,12,"//greedy a😀",11,List.of("word"));
                }
                // A suggestion callback cannot issue replies or mutate authorized player mode/data.
                // The next ordinary command still follows its normal writable command path.
                a.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("/edit undo done")));
                boolean replied=false;
                for(int i=0;i<128;i++){
                    var p=a.client().read();if(!name(p).equals("system_chat"))continue;
                    eq(PlayChatPresentation.decodeSystem(p).content(),str("command ran"));replied=true;break;
                }
                check(replied,"ordinary command lost its command loan");
                sa.shutdownOutput();sb.shutdownOutput();SavedWorldTcpAdmissionTest.until(()->playing.get().isEmpty());
            }finally{stop.set(true);var result=drive.get(20,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy peers "+result.exits());}
        }
        System.out.println("CAL-1635 ask_server: two encrypted players, exact UTF-16 ranges, namespace/path, numeric and quoted predecessors, greedy from, permission filtering, negative rollback, read-only mutation denial"+(accumulatorCases?", two native Unicode collector packets":""));
    }

    private record Peer(SavedWorldTcpAdmissionTest.Client client,CommandTreePacket.Tree tree){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,true);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish");
        c.send(ConfigurationPackets.acceptedFinish());CommandTreePacket.Tree tree=null;
        for(int i=0;i<256;i++){
            var p=c.read();switch(name(p)){
                case "commands"->tree=CommandTreePacket.read(p);
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,Objects.requireNonNull(tree));}
                default->{}
            }
        }
        throw new AssertionError("no initial chunk");
    }
    private static PlayCommandSuggestions.Response query(Peer peer,int id,String line)throws Exception{
        peer.client().send(new PlayCommandSuggestions.Request(id,line).encode());
        for(int i=0;i<256;i++){
            var p=peer.client().read();check(!name(p).equals("system_chat"),"suggestion published command reply");
            if(!name(p).equals("command_suggestions"))continue;
            var r=new PacketReader(p);r.varInt();int got=r.varInt(),start=r.varInt(),length=r.varInt(),count=r.varInt();
            var texts=new ArrayList<String>();for(int n=0;n<count;n++){texts.add(r.string(32767));check(!r.bool(),"unexpected tooltip");}r.finish();
            eq(got,id);return new PlayCommandSuggestions.Response(got,start,length,texts);
        }
        throw new AssertionError("no suggestion response");
    }
    private static void expect(Peer peer,int id,String line,int start,List<String> options)throws Exception{
        eq(query(peer,id,line),new PlayCommandSuggestions.Response(id,start,options.isEmpty()?0:line.length()-start,options));
    }
    private static void fallback(Peer peer,int id,String line)throws Exception{eq(query(peer,id,line).suggestions(),List.of());}

    private static final class JavaGuest implements CalciteV1PluginRuntime.Module{
        private final Map<Long,Registered> commands=new HashMap<>();
        public int abiVersion(){return 0x10001;}public void close(){}
        public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api)throws Exception{
            for(var spec:SPECS){
                byte[] data=NbtCodec.writeNetwork(new CompoundTag(Map.of("path",new ListTag(8,spec.path().stream().map(s->(Tag)str(s)).toList()),
                        "args",new ListTag(spec.args().isEmpty()?0:10,spec.args()),"scope",str(spec.global()?"global":"region"),
                        "permission",str(spec.permission()))));
                byte[] mem=Arrays.copyOf(data,data.length+8);eq(api.dispatch(80,t,mem,0,data.length,data.length),0);
                commands.put(java.nio.ByteBuffer.wrap(mem,data.length,8).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(),spec);
            }
            return 0;
        }
        public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception{
            eq(kind,1);var spec=Objects.requireNonNull(commands.get(target));eq(t.scope(),spec.global()?2:1);
            byte[] data=new byte[length];eq(api.dispatch(6,t,data,0,length),length);
            var fields=((CompoundTag)NbtCodec.readNetwork(data)).children();
            eq(fields.get("path"),new ListTag(8,spec.path().stream().map(s->(Tag)str(s)).toList()));eq(fields.get("command"),str(spec.path().getFirst()));
            long player=((LongTag)fields.get("player")).value();
            if(!(fields.get("suggest") instanceof CompoundTag sug)){
                byte[] text=NbtCodec.writeNetwork(str("command ran"));return api.dispatch(81,t,text,0,text.length,0);
            }
            eq(fields.get("args"),new CompoundTag(Map.of()));check(!fields.containsKey("raw"),"suggestions don't have raw args");
            String arg=((StringTag)sug.children().get("arg")).value(),partial=((StringTag)sug.children().get("partial")).value();
            eq(arg,spec.path().equals(List.of("/greedy"))?"rest":"word");
            var name=new byte[32];int len=api.dispatch(27,t,name,player,0,name.length);check(len>0,"identity read unavailable");
            byte[] text=NbtCodec.writeNetwork(str("must not reach chat"));
            eq(api.dispatch(81,t,text,0,text.length,0),-4);
            eq(api.dispatch(34,t,new byte[0],player,1),spec.global()?-5:-4);
            eq(api.dispatch(86,t,new byte[32],0,0,0,0,1,1,1),-4);
            Tag value=switch(spec.path().getFirst()){
                case "/edit"->spec.path().getLast().equals("undo")?options("undo-more",partial,"Undo-other","undo-more"):options("set-next");
                case "/staff"->options("staff-next");
                case "/greedy"->partial.equals("unicode")?options("😀","𐐀","\uE000","b","unicode","𐐀"):
                        partial.equals("a😀")?new CompoundTag(Map.of("from",new IntTag(2),"options",options("?","word"))):
                        new CompoundTag(Map.of("from",new IntTag(4),"options",options("baz","ba","bar")));
                case "/quoted"->options("two");
                default->throw new AssertionError("wrong suggestion");
            };
            byte[] output=NbtCodec.writeNetwork(value);eq(api.dispatch(7,t,output,0,output.length),0);
            return partial.equals("fail")?-1:0;
        }
    }
    private static Tag arg(String name,String parser,boolean ask,Map<String,Tag> props){
        var fields=new LinkedHashMap<String,Tag>();fields.put("name",str(name));fields.put("parser",str(parser));
        if(ask)fields.put("suggest",str("ask_server"));if(!props.isEmpty())fields.put("props",new CompoundTag(props));
        return new CompoundTag(fields);
    }
    private static ListTag options(String... text){return new ListTag(8,Arrays.stream(text).map(s->(Tag)str(s)).toList());}
    private static StringTag str(String text){return new StringTag(text);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void eq(Object a,Object b){SavedWorldTcpAdmissionTest.equal(a,b);}
    private static void check(boolean c,String m){SavedWorldTcpAdmissionTest.require(c,m);}
}
