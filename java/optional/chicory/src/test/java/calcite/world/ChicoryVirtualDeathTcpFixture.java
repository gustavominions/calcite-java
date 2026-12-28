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
        boolean earlyEof=Arrays.asList(args).contains("--early-eof");
        boolean earlyRespawn=Arrays.asList(args).contains("--early-respawn");
        boolean full=Arrays.asList(args).contains("--full");
        boolean early=earlyEof||earlyRespawn||full;
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-stock-menu");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            ChunkSectionNbt floorSection=null;
            if(earlyRespawn){
                var states=VanillaWorldRegistries.v26_4_1().blockStates();
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,states.decode(new StringTag("minecraft:stone")));
                floorSection=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
            }
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);
                if(floorSection!=null)doc=doc.withSection(floorSection);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
                try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
            }
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var held=StockItemData.toSavedPlay(item(p==A?stone:dirt,8));
                var fields=new HashMap<>(held.children());fields.put("Slot",new ByteTag((byte)8));
                var inventory=new ArrayList<Tag>();inventory.add(new CompoundTag(fields));
                if(full&&p==B){
                    inventory.clear();
                    for(int slot=0;slot<36;slot++){
                        var stock=new HashMap<>(StockItemData.toSavedPlay(item(stone,64)).children());
                        stock.put("Slot",new ByteTag((byte)slot));inventory.add(new CompoundTag(stock));
                    }
                }
                var data=new CompoundTag(Map.of("playerGameType",new IntTag(0),"Health",new FloatTag(1),
                        "foodLevel",new IntTag(15),"foodSaturationLevel",new FloatTag(0),
                        "Inventory",new ListTag(10,inventory)));
                saves.save(p.id(),PlayerSaveFiles.withPose(data,OVER,
                        new SavedPlayerPosition.Position(p==A?1.5:8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of(full?"fixtures/stock-virtual-death-full.hex":"fixtures/stock-virtual-death.hex")).replaceAll("\\s",""));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            try{ChicoryEndpoint.module("menus",bytes).open();throw new AssertionError("default ABI linked new menu imports");}
            catch(IllegalArgumentException refused){check(refused.getMessage().contains("requires ABI 1.4"),"default import denial: "+refused);}
            var priorErr=System.err;var logs=new java.io.ByteArrayOutputStream();
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{exercise(root,assets,tmp.resolve("plugin-data"),approved,earlyEof,earlyRespawn,full);}finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            var logged=logs.toString(java.nio.charset.StandardCharsets.UTF_8);
            for(String gone:early?List.of("dirt-gone"):List.of("stone-gone","dirt-gone"))check(
                    logged.lines().filter(l->l.equals("plugin menus [2] "+gone)).count()==1,"exact gone top and no dead player lookup "+gone);
            var dead=saves.load(A.id()).orElseThrow().data();var kept=saves.load(B.id()).orElseThrow().data();
            check(kept.children().get("Health").equals(new FloatTag(earlyRespawn?20:0)),"actual Steve death/respawn");
            if(early)check(dead.children().get("Health").equals(new FloatTag(1))&&dead.children().get("Inventory") instanceof ListTag own&&
                    own.elements().size()==1&&StockItemData.fromSavedPlay((CompoundTag)own.elements().getFirst()).stack().equals(item(stone,8)),"live peer unaffected");
            else{
                check(dead.children().get("Health").equals(new FloatTag(0)),"actual Alex death");
                check(!(dead.children().get("Inventory") instanceof ListTag own)||own.elements().isEmpty(),"ordinary inventory and cursor both dropped without keep");
            }
            if(full){
                check(kept.children().get("Inventory") instanceof ListTag bag&&bag.elements().size()==36
                        &&bag.elements().stream().allMatch(n->StockItemData.fromSavedPlay((CompoundTag)n).stack().equals(item(stone,64))),"all 2304 cold inventory stone retained");
            }else check(kept.children().get("Inventory") instanceof ListTag inv&&inv.elements().size()==1&&
                    StockItemData.fromSavedPlay((CompoundTag)inv.elements().getFirst()).stack().equals(item(dirt,4)),
                    "exact retained stock on "+(earlyEof?"native held-body early EOF":"native timed removal"));
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));int stones=0,dirts=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities()){
                if(row.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:item")&&row.children().get("Item") instanceof CompoundTag saved){
                    var item=StockItemData.fromSavedPlay(saved).stack();
                    check(calcite.game.DroppedItem.read(row,saved).thrower()==null,"unthrown native death cursor has no thrower");
                    if(item.item()==stone)stones+=item.count();else if(item.item()==dirt)dirts+=item.count();else throw new AssertionError("unexpected physical death item "+item);
                }
            }
            check(stones==(early?0:7)&&dirts==3,"physical death counts stone="+stones+" dirt="+dirts);
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println(full?
                "ok: real full 36-slot keep-inventory guest death, 2304 cold stone and one guest top dirt + three physical dirt; "+(earlyEof?"exact held-body before early detach":"native 20-tick removal"):
                earlyEof?
                "ok: actual clean EOF during pending dead guest menu: three physical unthrown dirt, four cold dirt and one guest display item conserved":
                earlyRespawn?"ok: accepted early respawn retires the exact pending dead guest view once, three physical dirt + four cold dirt + one guest top":
                "ok: actual encrypted stock guest menus, both 20-tick death removals exactly observed; 7 physical stone, 3 physical dirt, 4 retained dirt, 2 guest top items = 16");
    }
    static final int dirt=StockItemData.id("minecraft:dirt");
    static Stack item(int id,int count){return count==0?null:new Stack(id,count,List.of());}
    static void exercise(Path root,Path assets,Path data,CalciteV1PluginRuntime.Factory approved,boolean earlyEof,boolean earlyRespawn,boolean full)throws Exception{
        boolean early=earlyEof||earlyRespawn||full;
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(early?20:40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-menu",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var strike=new AtomicInteger();
        var owner=new AtomicReference<PreparedCohortService.TicketedWorld>();var tick=new AtomicLong();
        var deadA=new AtomicLong(-1);var deadB=new AtomicLong(-1);var doneA=new AtomicLong(-1);var doneB=new AtomicLong(-1);
        var departedB=new AtomicLong(-1);var strikeB=new AtomicLong(-1);var borderRestored=new AtomicBoolean();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner.set(value);value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);value.setGameRule("keep_inventory",0);
                var border=value.border(OVER);border.setSize(PreparedWorldBorder.MAX_SIZE,0);border.setDamage(true,0);border.setDamage(false,10);
            }
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                tick.set(n);
                if(players.stream().filter(p->(p.id().equals(A.id())||p.id().equals(B.id()))&&p.motion().loaded()&&!p.motion().awaitingTeleport()).count()==2)ready.set(true);
                // Observe the real held physical item store on every completed owner turn,
                // rather than inferring death timing from client or wall clock packets.
                var items=owner.get().liveItems(OVER).orElseThrow().views();
                int stones=items.stream().filter(v->v.stack().item()==stone).mapToInt(v->v.stack().count()).sum();
                int dirts=items.stream().filter(v->v.stack().item()==dirt).mapToInt(v->v.stack().count()).sum();
                for(var player:players)if(player.health()<=0){
                    boolean alex=player.id().equals(A.id());
                    var first=alex?deadA:deadB;var done=alex?doneA:doneB;int actual=alex?stones:dirts;
                    first.compareAndSet(-1,n);
                    long age=n-first.get();
                    if(earlyEof){check(dirts==0,"early EOF must not publish a physical menu item while the exact dead player is still active");}
                    else if(earlyRespawn){check(dirts==0||dirts==3,"early respawn may admit the cursor only once");}
                    else if(age<19)check(actual==(alex?4:0),"cursor dropped early at death tick "+(age+1)+": "+actual);
                    else {check(actual==(alex?7:3),"cursor absent at death tick "+(age+1)+": "+actual);done.compareAndSet(-1,n);}
                }
                if(earlyRespawn&&dirts==3)doneB.compareAndSet(-1,n);
                if(earlyEof&&strikeB.get()>=0&&players.stream().noneMatch(p->p.id().equals(B.id())))departedB.compareAndSet(-1,n);
                int stage=strike.getAndSet(0);
                if(stage==3){owner.get().border(OVER).setSize(PreparedWorldBorder.MAX_SIZE,0);borderRestored.set(true);}
                else if(stage!=0){
                    if(stage==2){check(owner.get().setGameRule("keep_inventory",1),"actual live keep_inventory change");strikeB.set(n);}
                    var border=owner.get().border(OVER);border.setCenter(stage==1?8.5:1.5,1.5);border.setSize(3,0);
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
                if(early){
                    LocalStockMenuTcpTest.Screen second;
                    if(full){
                        d.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                        second=new LocalStockMenuTcpTest.Screen();second.waitFor(d,()->second.slots!=null);
                        check(second.slots.get(0).equals(item(dirt,4))&&second.slots.subList(9,45).stream().allMatch(v->v.equals(item(stone,64))),"actual full bag + guest top");
                        var h=new PlayContainerPackets.Header(second.id,second.state,(short)0,(byte)0,0);
                        d.send(PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
                        second.waitFor(d,()->second.slots.get(0)==null&&Objects.equals(second.cursor,item(dirt,4)));
                        click(d,second,0,item(stone,64),item(dirt,1),item(dirt,3));
                    }else second=openAndCarry(d,dirt);
                    strike.set(2);
                    for(int i=0;i<4096;i++){
                        var p=d.read();String kind=name(p);
                        check(!kind.equals("container_close"),"death view must still be tracked before tick20");
                        if(kind.equals("chunk_batch_finished"))d.send(PlayWorldPackets.writeBatchAcknowledged(64));
                        if(kind.equals("set_health")&&PlayRespawnPackets.readHealth(p).health()==0)break;
                    }
                    if(earlyEof){
                        other.shutdownOutput();while(d.next()!=null){}
                        SavedWorldTcpAdmissionTest.until(()->departedB.get()>=0);
                        long first=deadB.get()>=0?deadB.get():strikeB.get();
                        check(departedB.get()-first<19,"EOF arrived before native death removal: "+(departedB.get()-first));
                        socket.shutdownOutput();stop.set(true);while(c.next()!=null){}
                    }else if(full&&!earlyRespawn){
                        SavedWorldTcpAdmissionTest.until(()->doneB.get()>=0&&deadB.get()>=0);
                        check(doneB.get()-deadB.get()==19,"full bag native tick20 removal");
                        socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
                    }else{
                        strike.set(3);SavedWorldTcpAdmissionTest.until(borderRestored::get);
                        d.send(PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN));
                        boolean closed=false,respawn=false,loaded=false;
                        for(int i=0;i<4096&&!loaded;i++){
                            var p=d.read();switch(name(p)){
                                case "container_close"->closed=true;
                                case "respawn"->{check(closed,"old dead guest view must close before respawn");respawn=true;}
                                case "player_position"->{if(respawn){SavedWorldTcpAdmissionTest.ack(d,PlayJoinBootstrap.readPosition(p));d.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));loaded=true;}}
                                case "chunk_batch_finished"->d.send(PlayWorldPackets.writeBatchAcknowledged(64));
                            }
                        }
                        check(loaded&&closed&&respawn,"actual early accepted respawn");
                        SavedWorldTcpAdmissionTest.until(()->doneB.get()>=0&&deadB.get()>=0);
                        check(doneB.get()-deadB.get()<19,"actual respawn must precede death tick20");
                        socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
                    }
                }else{
                    var screen=openAndCarry(c,stone);var second=openAndCarry(d,dirt);
                    strike.set(1);waitDeath(c,screen);
                    strike.set(2);waitDeath(d,second);
                    long until=tick.get()+4;SavedWorldTcpAdmissionTest.until(()->tick.get()>=until);
                    check(doneA.get()-deadA.get()==19&&doneB.get()-deadB.get()==19,"exact native death tick 20 for both peers");
                    socket.shutdownOutput();other.shutdownOutput();stop.set(true);while(c.next()!=null){}while(d.next()!=null){}
                }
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
