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

/** A real encrypted stock session alongside the explicit Wasm1.23 world-state profile. */
public final class ChicoryStockWorldStateTcpFixture {
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("chicory-stock-world-state");var root=tmp.resolve("world");
        var oldErr=System.err;var capture=new java.io.ByteArrayOutputStream();
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                    doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            byte[] bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-world-state.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("almanac",1,23,List.of(779L),List.of("events","world_write"));
            try{ChicoryEndpoint.module("almanac",bytes).open();throw new AssertionError("default ABI linked stock world-state");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.23"),"default import denial "+refused);}
            try{ChicoryEndpoint.stockWorldStateModule(new CalciteV1LoaderPreview.Descriptor("almanac",1,22,List.of(779L),List.of("events","world_write")),bytes);throw new AssertionError("underdeclared ABI");}
            catch(IllegalArgumentException expected){}
            var approved=ChicoryEndpoint.stockWorldStateModule(manifest,bytes);
            try(var redirected=new java.io.PrintStream(capture,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(redirected);
                exercise(root,assets,tmp.resolve("plugin-data"),approved);
            }finally{System.setErr(oldErr);}
            String log=capture.toString(java.nio.charset.StandardCharsets.UTF_8);
            check(log.contains("projected-state")&&log.contains("committed-state")&&log.contains("rule-notice"),"actual executable guest logs "+log);
            check(log.lines().filter(s->s.contains("state-notice")).count()==4,"exact four cause3 coalesced guest state notices "+log);
            check(log.lines().filter(s->s.contains("rule-notice")).count()==1,"one game rule notice "+log);
            check(log.lines().filter(s->s.contains("returned -1")).count()==1,"one intentionally rolled back guest call "+log);
            try(var save=SavedWorldStart.open(root)){
                var clocks=save.stockClockStart().clocks();
                long local=clocks.effective(OVER).clocks().stream().filter(c->c.name().equals(OVER)).findFirst().orElseThrow().totalTicks();
                long shared=clocks.global().clocks().stream().filter(c->c.name().equals(OVER)).findFirst().orElseThrow().totalTicks();
                var border=save.borderSettings().get(OVER);
                check(local>=48000&&shared<48000&&Boolean.FALSE.equals(border.pvp())&&Boolean.FALSE.equals(border.spawning())&&
                      border.difficulty()==PlayJoinPackets.Difficulty.EASY,"cold local and shared rows must differ: "+local+" "+shared+" "+border);
            }
            System.out.println("native stock Wasm1.23: actual projected and cold state, four ordered cause3 events, game rule event, rollback and unchanged default ABI");
        }finally{System.setErr(oldErr);try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    static void exercise(Path root,Path assets,Path data,CalciteV1PluginRuntime.Factory approved)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("stock-state",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var edited=new AtomicBoolean();
        var worldOwner=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{worldOwner.set(value);value.bindFunctionRunner(ignored->{});}
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                if(n>=4&&edited.compareAndSet(false,true))worldOwner.get().setGameRule("random_tick_speed",0);
                if(n>=5&&players.stream().anyMatch(p->p.id().equals(A.id())&&p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("almanac",5,1,approved)),data,actions);
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"guest state",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var socket=new Socket()){
                var client=ChicoryVirtualMenuTcpFixture.connect(socket,addr,A);
                SavedWorldTcpAdmissionTest.until(ready::get);
                socket.shutdownOutput();stop.set(true);while(client.next()!=null){}
            }catch(Exception|AssertionError failure){stop.set(true);try{failure.addSuppressed(new IllegalStateException("server exits "+drive.get(25,TimeUnit.SECONDS).exits()));}
                catch(Exception x){failure.addSuppressed(x);}throw failure;}finally{stop.set(true);}
            var result=drive.get(30,TimeUnit.SECONDS);
            check(result.exits().size()==1&&result.exits().getFirst().saved()&&result.exits().getFirst().failure().isEmpty(),"clean encrypted save "+result.exits());
        }
    }
}
