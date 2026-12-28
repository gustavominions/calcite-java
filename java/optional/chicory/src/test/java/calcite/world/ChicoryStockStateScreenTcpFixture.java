package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.LocalStockMenuTcpTest.*;
import static calcite.wire.PlayGameRulePackets.*;

/** Two actual encrypted stock peers: only existing game-master screen permission, ABI1.23 cause4. */
public final class ChicoryStockStateScreenTcpFixture {
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1781,3),"Bob",List.of());
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("stock-state-screen");var root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B))saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            exercise(root,assets,tmp.resolve("plugin-data"));
            try(var save=SavedWorldStart.open(root)){
                check(save.stockClockStart().metadata().difficulty().name().equals("normal"),"cold difficulty");
                var rules=save.stockGameRules();
                check(rules.flag("keep_inventory")&&rules.value("random_tick_speed")==0&&rules.flag("pvp")&&!rules.known("max_minecart_speed"),"cold rule values");
            }
            System.out.println("native stock client screen: authenticated level2 operator, level0/1 refused, exact cause4 notices, unchanged/reverted/invalid/disabled rule suppression, physical save");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    static CalciteV1PluginRuntime.Factory guest(List<Map.Entry<Long,CompoundTag>> notices)throws Exception{
        byte[] bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-state-screen.hex")).trim());
        var manifest=new CalciteV1LoaderPreview.Descriptor("observer",1,23,List.of(779L),List.of("events"));
        var factory=ChicoryEndpoint.stockWorldStateModule(manifest,bytes);
        return ()->{
            var module=factory.open();
            return new CalciteV1PluginRuntime.Module(){
                public int abiVersion()throws Exception{return module.abiVersion();}
                public boolean bind()throws Exception{return module.bind();}
                public boolean stockWorldStateProfile(){return module.stockWorldStateProfile();}
                public String stockWorldStateOwnerId(){return module.stockWorldStateOwnerId();}
                public long stockWorldStateRequestedGrants(){return module.stockWorldStateRequestedGrants();}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core c)throws Exception{return module.onLoad(t,c);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int len,CalciteV1Core c)throws Exception{
                    int status=module.onCall(t,kind,target,len,c);check(status==0,"actual guest read");
                    notices.add(Map.entry(target,(CompoundTag)NbtCodec.readNetwork(c.output())));return status;
                }
                public int onUnload(CalciteV1.ContextToken t,CalciteV1Core c)throws Exception{return module.onUnload(t,c);}
                public void close()throws Exception{module.close();}
            };
        };
    }
    static void exercise(Path root,Path assets,Path data)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("stock-screen",SERVER,32,true,rate,()->17L,2,2400,Duration.ofSeconds(10));
        var notices=new CopyOnWriteArrayList<Map.Entry<Long,CompoundTag>>();
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var bobLevel=new AtomicInteger();var observed=new AtomicReference<String>();
        var worldOwner=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                worldOwner.set(value);value.bindFunctionRunner(ignored->{});value.changeDifficulty(PlayJoinPackets.Difficulty.EASY);
                value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",3);value.setGameRule("keep_inventory",0);value.setGameRule("pvp",1);
            }
            public int operatorLevel(UUID id){return id.equals(A.id())?2:bobLevel.get();}
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                var w=worldOwner.get();observed.set(w.difficulty().orElseThrow().difficulty()+":"+w.gameRule("keep_inventory")+":"+w.gameRule("random_tick_speed")+":"+w.gameRule("pvp"));
                if(players.size()==2&&players.stream().allMatch(p->p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("observer",1,1,guest(notices))),data,actions);
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"stock screen",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,actions.operatorLevel(ack.profile().id()),2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var aSocket=new Socket();var bSocket=new Socket()){
                var a=ChicoryVirtualMenuTcpFixture.connect(aSocket,addr,A);
                var b=ChicoryVirtualMenuTcpFixture.connect(bSocket,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                for(int level=0;level<=1;level++){
                    bobLevel.set(level);
                    b.send(new ChangeDifficulty(PlayJoinPackets.Difficulty.HARD).encode());
                    b.send(new EditRules(List.of(new Edit(Rule.KEEP_INVENTORY,"true"),new Edit(Rule.RANDOM_TICK_SPEED,"0"))).encode());
                    fence(b,100+level);
                    check(observed.get().equals("EASY:0:3:1")&&notices.isEmpty(),"below GAMEMASTERS no mutation "+observed+" "+notices);
                }
                bobLevel.set(0);
                a.send(new ChangeDifficulty(PlayJoinPackets.Difficulty.NORMAL).encode());
                a.send(new EditRules(List.of(new Edit(Rule.KEEP_INVENTORY,"'true'"),new Edit(Rule.RANDOM_TICK_SPEED,"0"),
                        new Edit(Rule.PVP,"false"),new Edit(Rule.PVP,"true"),
                        new Edit(Rule.MAX_MINECART_SPEED,"9"),new Edit(Rule.RANDOM_TICK_SPEED,"-1"))).encode());
                a.send(new ChangeDifficulty(PlayJoinPackets.Difficulty.NORMAL).encode());
                var output=fence(a,102);var other=fence(b,103);
                SavedWorldTcpAdmissionTest.until(()->notices.size()>=5&&observed.get().equals("NORMAL:1:0:1"));
                check(notices.size()==5,"exact three realm difficulty and two rule notices: "+notices);
                var handles=new HashSet<Long>();
                for(var notice:notices){
                    var f=notice.getValue().children();check(f.get("cause").equals(new IntTag(4)),"client cause4 "+f);
                    if(notice.getKey()==80){check(f.get("what").equals(new IntTag(2))&&f.get("before").equals(new LongTag(1))&&f.get("after").equals(new LongTag(2)),"difficulty state "+f);handles.add(((LongTag)f.get("world")).value());}
                    else {String rule=((StringTag)f.get("rule")).value();check(rule.equals("minecraft:keep_inventory")&&f.get("before").equals(new StringTag("false"))&&f.get("after").equals(new StringTag("true"))||
                            rule.equals("minecraft:random_tick_speed")&&f.get("before").equals(new StringTag("3"))&&f.get("after").equals(new StringTag("0")),"rule notice "+f);}
                }
                check(handles.size()==3,"three distinct realm handles");
                check(output.stream().anyMatch(p->difficulty(p,PlayJoinPackets.Difficulty.NORMAL))&&other.stream().anyMatch(p->difficulty(p,PlayJoinPackets.Difficulty.NORMAL)),"both actual peers receive effective difficulty");
                check(output.stream().filter(p->systemRuleMessage(p)).count()==5&&other.stream().noneMatch(p->systemRuleMessage(p)),"operators only, disabled valid value feedback and invalid ignored");
                aSocket.shutdownOutput();bSocket.shutdownOutput();stop.set(true);while(a.next()!=null){}while(b.next()!=null){}
            }catch(Exception|AssertionError failure){
                stop.set(true);try{failure.addSuppressed(new IllegalStateException("server exits "+drive.get(25,TimeUnit.SECONDS).exits()));}catch(Exception x){failure.addSuppressed(x);}throw failure;
            }finally{stop.set(true);}
            var result=drive.get(30,TimeUnit.SECONDS);check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"two clean encrypted saves "+result.exits());
        }
    }
    static List<byte[]> fence(SavedWorldTcpAdmissionTest.Client c,int id)throws Exception{
        c.send(new PlayCommandSuggestions.Request(id,"/").encode());var seen=new ArrayList<byte[]>();
        for(int i=0;i<4096;i++){
            byte[] p=c.read();String n=name(p);
            if(n.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
            if(n.equals("command_suggestions")){var r=new PacketReader(p);r.varInt();if(r.varInt()==id)return seen;}
            seen.add(p);
        }throw new AssertionError("missing FIFO fence "+id);
    }
    static boolean difficulty(byte[] p,PlayJoinPackets.Difficulty value){
        try{return name(p).equals("change_difficulty")&&PlayJoinPackets.readDifficulty(p).difficulty()==value;}catch(Exception e){throw new AssertionError(e);}
    }
    static boolean systemRuleMessage(byte[] p){
        try{return name(p).equals("system_chat")&&PlayChatPresentation.decodeSystem(p).content() instanceof CompoundTag c&&
                c.children().get("translate").equals(new StringTag("commands.gamerule.set"));}
        catch(Exception e){throw new AssertionError(e);}
    }
}
