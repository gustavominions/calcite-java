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

/** Actual encrypted stock peer with an operator-admitted, explicitly granted local Wasm menu. */
public final class ChicoryVirtualDeathTcpFixture {
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1781,3),"Steve",List.of());
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-stock-menu");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var held=StockItemData.toSavedPlay(item(p==A?stone:dirt,8));
                var fields=new HashMap<>(held.children());fields.put("Slot",new ByteTag((byte)8));
                var data=new CompoundTag(Map.of("playerGameType",new IntTag(0),"Health",new FloatTag(1),
                        "foodLevel",new IntTag(15),"foodSaturationLevel",new FloatTag(0),
                        "Inventory",new ListTag(10,List.of(new CompoundTag(fields)))));
                saves.save(p.id(),PlayerSaveFiles.withPose(data,OVER,
                        new SavedPlayerPosition.Position(p==A?1.5:8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-death.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            try{ChicoryEndpoint.module("menus",bytes).open();throw new AssertionError("default ABI linked new menu imports");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.4"),"default import denial: "+refused);}
            var priorErr=System.err;var logs=new java.io.ByteArrayOutputStream();
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{exercise(root,assets,tmp.resolve("plugin-data"),approved);}finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            var logged=logs.toString(java.nio.charset.StandardCharsets.UTF_8);
            for(String gone:List.of("stone-gone","dirt-gone"))check(
                    logged.lines().filter(l->l.equals("plugin menus [2] "+gone)).count()==1,"exact gone top and no dead player lookup "+gone);
            var dead=saves.load(A.id()).orElseThrow().data();var kept=saves.load(B.id()).orElseThrow().data();
            check(dead.children().get("Health").equals(new FloatTag(0))&&kept.children().get("Health").equals(new FloatTag(0)),"both actual deaths");
            check(!(dead.children().get("Inventory") instanceof ListTag own)||own.elements().isEmpty(),"ordinary inventory and cursor both dropped without keep");
            check(kept.children().get("Inventory") instanceof ListTag inv&&inv.elements().size()==1&&
                    StockItemData.fromSavedPlay((CompoundTag)inv.elements().getFirst()).stack().equals(item(dirt,4)),"keep retains exactly physical four dirt, not cursor");
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));int stones=0,dirts=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities()){
                if(row.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:item")&&row.children().get("Item") instanceof CompoundTag saved){
                    var item=StockItemData.fromSavedPlay(saved).stack();
                    check(calcite.game.DroppedItem.read(row,saved).thrower()==null,"unthrown native death cursor has no thrower");
                    if(item.item()==stone)stones+=item.count();else if(item.item()==dirt)dirts+=item.count();else throw new AssertionError("unexpected physical death item "+item);
                }
            }
            check(stones==7&&dirts==3,"physical death counts stone="+stones+" dirt="+dirts);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual two encrypted stock guest menu deaths, both current keep rules: 7 physical stone, 3 physical dirt, 4 retained dirt, 2 guest top items = 16; CLOSED-gone cannot look up the dead player");
    }
    static final int dirt=StockItemData.id("minecraft:dirt");
    static Stack item(int id,int count){return count==0?null:new Stack(id,count,List.of());}
    static void exercise(Path root,Path assets,Path data,CalciteV1PluginRuntime.Factory approved)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-menu",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var strike=new AtomicInteger();
        var owner=new AtomicReference<PreparedCohortService.TicketedWorld>();var tick=new AtomicLong();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner.set(value);value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);value.setGameRule("keep_inventory",0);
                var border=value.border(OVER);border.setSize(PreparedWorldBorder.MAX_SIZE,0);border.setDamage(true,0);border.setDamage(false,10);
            }
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                tick.set(n);
                if(players.stream().filter(p->(p.id().equals(A.id())||p.id().equals(B.id()))&&p.motion().loaded()&&!p.motion().awaitingTeleport()).count()==2)ready.set(true);
                int stage=strike.getAndSet(0);
                if(stage!=0){
                    var selected=players.stream().filter(p->p.id().equals(stage==1?B.id():A.id())).findFirst().orElseThrow();
                    if(stage==2)check(owner.get().setGameRule("keep_inventory",1),"actual live keep_inventory change");
                    var border=owner.get().border(OVER);border.setCenter(selected.motion().position().x(),selected.motion().position().z());border.setSize(3,0);
                }
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("menus",69,33,approved)),data,actions);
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
                var c=connect(socket,addr,A);var d=connect(other,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                var screen=openAndCarry(c,stone);var second=openAndCarry(d,dirt);
                strike.set(1);waitDeath(c,screen); // real border damage, no synthetic health mutation
                strike.set(2);waitDeath(d,second);
                long until=tick.get()+24;SavedWorldTcpAdmissionTest.until(()->tick.get()>=until);
                socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==2&&r.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"clean saves "+r.exits());
        }
    }
    static LocalStockMenuTcpTest.Screen openAndCarry(SavedWorldTcpAdmissionTest.Client client,int species)throws Exception{
        client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
        var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(client,()->screen.slots!=null);
        check(screen.slots.size()==45&&screen.slots.get(44).equals(item(species,8)),"initial actual stock");
        click(client,screen,44,item(species,4),null,item(species,4));
        click(client,screen,0,item(species,4),item(species,1),item(species,3));return screen;
    }
    static void click(SavedWorldTcpAdmissionTest.Client client,LocalStockMenuTcpTest.Screen screen,int slot,Stack physical,Stack top,Stack held)throws Exception{
        int state=screen.state;screen.cursor=null;
        var h=new PlayContainerPackets.Header(screen.id,state,(short)slot,(byte)1,0);
        client.send(PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
        screen.waitFor(client,()->screen.state!=state&&Objects.equals(screen.slots.get(44),physical)&&Objects.equals(screen.slots.get(0),top)&&Objects.equals(screen.cursor,held));
    }
    static void waitDeath(SavedWorldTcpAdmissionTest.Client client,LocalStockMenuTcpTest.Screen screen)throws Exception{
        boolean closed=false,dead=false;
        for(int i=0;i<4096&&!(closed&&dead);i++){
            var p=client.read();switch(name(p)){
                case "container_close"->closed=true;
                case "set_health"->{if(PlayRespawnPackets.readHealth(p).health()==0)dead=true;}
                case "chunk_batch_finished"->client.send(PlayWorldPackets.writeBatchAcknowledged(64));
            }
        }check(closed&&dead,"real closed death screen");
    }
    static SavedWorldTcpAdmissionTest.Client connect(Socket socket,InetSocketAddress addr,LoginPackets.Profile profile)throws Exception{
        socket.connect(addr);socket.setSoTimeout(15000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,addr.getPort(),profile.id(),SERVER,false);check(Arrays.equals(client.read(),ConfigurationPackets.finish()),"finish");client.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<2048;i++){
            var p=client.read();if(name(p).equals("player_position")){SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(p));client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));return client;}
        }throw new AssertionError("no initial position");
    }
}
