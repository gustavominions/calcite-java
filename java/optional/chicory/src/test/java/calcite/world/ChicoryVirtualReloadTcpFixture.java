package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.LocalStockMenuTcpTest.*;

/** Actual immutable guest replacements crossing the native interactive menu readiness cut. */
public final class ChicoryVirtualReloadTcpFixture {
    static final LoginPackets.Profile B=ChicoryVirtualMenuTcpFixture.B;
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-directional-menu");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(A.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(1.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            saves.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(1))),OVER,
                    new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var modules=new ArrayList<CalciteV1CohortRuntime.Module>();
            for(int v=1;v<=3;v++){
                var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-reload-"+v+".hex")).strip());
                modules.add(new CalciteV1CohortRuntime.Module("menus",69,33,ChicoryEndpoint.reloadableStockMenuModule(manifest,bytes,v+".0.0")));
            }
            exercise(root,assets,tmp.resolve("plugin-data"),modules);
            var cold=saves.load(A.id()).orElseThrow().data();
            int count=0;for(var tag:((ListTag)cold.children().get("Inventory")).elements()){
                var stack=StockItemData.fromSavedPlay((CompoundTag)tag).stack();check(stack.item()==stone,"unexpected cold item");count+=stack.count();
            }
            check(count==8,"two returned cursors (4+4); guest final snapshots 3+3; 14 total: "+count);
            System.out.println("ok: real encrypted old/new interactive menus, frozen reload arrival cut, native on_reload version, old CLOSED before unload, eight physical cold player items and six guest final top items");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    static final PlayContainerPackets.Bounds bounds=new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount());
    static void exercise(Path root,Path assets,Path data,List<CalciteV1CohortRuntime.Module> modules)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-directional",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();
        var events=new CopyOnWriteArrayList<String>();var owner=new AtomicReference<CalciteV1CohortRuntime>();
        var lateAccepted=new AtomicBoolean();var oldErr=System.err;
        var capture=new java.io.PrintStream(oldErr,true){
            @Override public void println(String line){
                super.println(line);
                if(!line.startsWith("plugin menus [2] "))return;
                String event=line.substring("plugin menus [2] ".length());events.add(event);
                if(event.equals("closed-1"))lateAccepted.set(owner.get().queueTrustedMenuReload(modules.get(2)));
            }
        };
        var actions=new PreparedCohortService.AfterTick(){
            public void beforeTick(long tick){if(events.contains("reload-2")&&!events.contains("unload-2")&&!events.contains("epoch-cut"))events.add("epoch-cut");}
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);}
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players){
                if(players.size()==2&&players.stream().allMatch(p->p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(modules.getFirst()),data,actions);owner.set(host);
        check(!host.queueTrustedMenuReload(new CalciteV1CohortRuntime.Module("menus",65,33,modules.get(1).factory())),"grant change refused");
        System.setErr(capture);
        try{
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"guest menu",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):n.equals(B.name())?Optional.of(B):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100)));
            try(var socket=new Socket();var other=new Socket()){
                var c=ChicoryVirtualMenuTcpFixture.connect(socket,addr,A);var d=ChicoryVirtualMenuTcpFixture.connect(other,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(c,()->screen.slots!=null);
                check(screen.slots.get(0).equals(stack(7))&&screen.title.equals("vault-1"),"actual old guest menu");
                screen.click(c,screen.state,0,1,0,3,0,4,0);
                check(host.queueTrustedMenuReload(modules.get(1)),"ready approved same-id replacement");
                boolean repaired=false;
                for(int i=0;i<4096&&!repaired;i++){
                    var p=c.read();String kind=name(p);screen.accept(p);
                    if(kind.equals("container_set_content")){
                        var contents=PlayContainerPackets.readContent(p,codec.stockMapCodec());
                        repaired=contents.container()==0&&contents.slots().stream().anyMatch(s->Objects.equals(s,stack(4)));
                    }
                    if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                }
                check(repaired,"real close returned old cursor before new instance");
                SavedWorldTcpAdmissionTest.until(()->events.contains("reload-3"));
                check(lateAccepted.get()&&events.indexOf("closed-1")<events.indexOf("unload-1")
                        &&events.indexOf("unload-1")<events.indexOf("reload-2")
                        &&events.indexOf("reload-2")<events.indexOf("epoch-cut")
                        &&events.indexOf("epoch-cut")<events.indexOf("unload-2")
                        &&events.indexOf("unload-2")<events.indexOf("reload-3"),"frozen ready epoch and old receipts "+events);
                var second=new LocalStockMenuTcpTest.Screen();
                c.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                second.waitFor(c,()->second.slots!=null);
                check(second.title.equals("vault-3")&&second.slots.get(0).equals(stack(7)),"new guest actual menu");
                second.click(c,second.state,0,1,0,3,0,4,second.slots.get(44)==null?0:second.slots.get(44).count());
                c.send(PlayContainerPackets.writeClose(second.id));
                repaired=false;
                for(int i=0;i<4096&&!repaired;i++){
                    var p=c.read();String kind=name(p);
                    if(kind.equals("container_set_content"))repaired=PlayContainerPackets.readContent(p,codec.stockMapCodec()).container()==0;
                    if(kind.equals("chunk_batch_finished"))c.send(PlayWorldPackets.writeBatchAcknowledged(64));
                }
                check(repaired&&events.contains("closed-3"),"new final top receipt");
                socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==2&&r.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"clean saves "+r.exits());
        }
        }finally{System.setErr(oldErr);}
    }
}
