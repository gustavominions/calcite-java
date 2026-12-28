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

/** Real clean authenticated guest leave, then cold replay of its actual durable paired frame. */
public final class ChicoryVirtualLeaveTcpFixture {
    static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(1781,3),"Steve",List.of());
    static final int dirt=StockItemData.id("minecraft:dirt");
    static final String playerKey="players/data/"+B.id()+".dat";
    static final ChunkPos dropAt=new ChunkPos(0,0);
    static final String entityKey="dimensions/minecraft/overworld/entities/c.0.0.chunk";
    static final CompoundTag STALE_ROW=new CompoundTag(Map.of("id",new StringTag("minecraft:armor_stand"),
            "UUID",new IntArrayTag(new int[]{0,1781,0,55}),
            "Pos",new ListTag(6,List.of(new DoubleTag(9.5),new DoubleTag(64),new DoubleTag(1.5)))));
    record Cut(String name,String level,byte[] journal,byte[] levelImage,byte[] candidate,byte[] entity){}
    static Stack dirt(int count){return count==0?null:new Stack(dirt,count,List.of());}
    public static void main(String[] args)throws Exception{
        boolean stale=Arrays.asList(args).contains("--stale"),shutdown=Arrays.asList(args).contains("--shutdown");
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null)throw new IllegalStateException("stock play assets required");
        Path assets=Path.of(a),tmp=Files.createTempDirectory("chicory-guest-leave");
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
            for(int count:List.of(9,5)){
                var item=StockItemData.toSavedPlay(dirt(count));var stock=new HashMap<>(item.children());stock.put("Slot",new ByteTag((byte)8));
                saves.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("playerGameType",new IntTag(0),"Health",new FloatTag(20),
                        "Inventory",new ListTag(10,List.of(new CompoundTag(stock))))),OVER,
                        new SavedPlayerPosition.Position(8.5,64,1.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            byte[] prior=Files.readAllBytes(root.resolve(playerKey)),old=Files.readAllBytes(root.resolve(playerKey+"_old"));
            Path journal=Files.createDirectory(tmp.resolve("rescue"));
            var manifest=new CalciteV1LoaderPreview.Descriptor("menus",1,25,List.of(779L),List.of("events","virtual","world_write"));
            var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-virtual-death.hex")).strip());
            var approved=ChicoryEndpoint.stockMenuModule(manifest,bytes);
            var logs=new java.io.ByteArrayOutputStream();var priorErr=System.err;
            final Cut cut;
            try(var capture=new java.io.PrintStream(logs,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(capture);try{cut=exercise(root,assets,tmp.resolve("plugin-data"),journal,approved,prior,stale,shutdown);}
                finally{System.setErr(priorErr);priorErr.print(logs.toString(java.nio.charset.StandardCharsets.UTF_8));}
            }
            check(logs.toString(java.nio.charset.StandardCharsets.UTF_8).lines().filter(l->l.equals("plugin menus [2] dirt-gone")).count()==1,
                    "exact single guest CLOSED-gone top dirt1, no live departing subject");
            if(stale){
                var saved=saves.load(B.id()).orElseThrow().data();
                check(saved.children().get("Inventory") instanceof ListTag inv&&inv.elements().size()==1&&
                        StockItemData.fromSavedPlay((CompoundTag)inv.elements().getFirst()).stack().equals(dirt(4)),"known stale preflight returns exact cursor to player");
                var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
                check(disk.read(dropAt).entities().equals(List.of(STALE_ROW)),"external stale before-image unchanged, no physical dirt");
                System.out.println("ok: stale physical held entity before-image refused before journal; exactly four cold returned dirt and one guest top, no new drop");return;
            }
            verify(root);
            if(shutdown){
                check(Arrays.equals(Files.readAllBytes(root.resolve(playerKey+"_old")),prior),"stop coupled player's prior backup preserved");
                System.out.println("ok: actual owner shutdown while encrypted guest menu held cursor; CLOSED-gone before guest unload, exact cold one unthrown dirt4, top dirt1, prior player backup preserved");return;
            }
            check(Arrays.equals(Files.readAllBytes(root.resolve(playerKey)),cut.candidate()),"actual ordinary player writer published same paired bytes");
            check(Arrays.equals(Files.readAllBytes(root.resolve(playerKey+"_old")),prior),"physical backup is the pre-leave current primary");
            // Reconstruct a crash cut using actual retained before-images and the exact original journal bytes through the paired frame.
            // The world was closed normally before copying; only this private fixture's files are changed.
            Path cold=tmp.resolve("cold-world");copy(root,cold);
            Files.write(cold.resolve("level.dat"),cut.levelImage());Files.write(cold.resolve(playerKey),prior);Files.write(cold.resolve(playerKey+"_old"),old);
            Path entities=cold.resolve("dimensions/minecraft/overworld/entities");
            try(var files=Files.list(entities)){for(Path file:files.toList())Files.delete(file);}
            Path replay=Files.createDirectory(tmp.resolve("cold-rescue"));Files.write(replay.resolve(cut.name()),cut.journal());
            try(var reopened=SavedWorldStart.openWithRescueJournal(cold,replay,cut.level(),32L<<20)){verify(cold);}
            check(Arrays.equals(Files.readAllBytes(cold.resolve(playerKey)),cut.candidate()),"cold paired player image exact");
            check(Arrays.equals(Files.readAllBytes(cold.resolve(playerKey+"_old")),old),"existing native recovery retains untouched old player backup");
            // Opening again cannot re-admit a duplicate item from a retired copy of the journal.
            try(var reopened=SavedWorldStart.openWithRescueJournal(cold,replay,cut.level(),32L<<20)){verify(cold);}
            System.out.println("ok: actual guest alive leave, one forced paired durable player/entity frame, physical backup exact, cold replay twice only four dirt + one guest display item");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    static void copy(Path from,Path to)throws Exception{
        try(var files=Files.walk(from)){for(var p:files.toList()){
            Path next=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(next);else Files.copy(p,next);
        }}
    }
    static void verify(Path world)throws Exception{
        var saved=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).load(B.id()).orElseThrow().data();
        check(!(saved.children().get("Inventory") instanceof ListTag inv)||inv.elements().isEmpty(),"departed cursor excluded from real saved player");
        var disk=new ItemEntityAnvil(world.resolve("dimensions/minecraft/overworld/entities"));int count=0,rows=0;
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(var row:disk.read(new ChunkPos(x,z)).entities())
            if(row.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:item")){
                var nbt=(CompoundTag)row.children().get("Item");var item=StockItemData.fromSavedPlay(nbt).stack();
                check(item.equals(dirt(4))&&calcite.game.DroppedItem.read(row,nbt).thrower()==null,"exact unthrown cursor entity");
                count+=item.count();rows++;
            }
        check(count==4&&rows==1,"one and only one cold physical cursor drop");
    }
    static Cut actualCut(Path root,Path journal)throws Exception{
        try(var files=Files.list(journal)){
            for(Path log:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                byte[] raw=Files.readAllBytes(log);var read=RescueJournalFrames.read(raw);
                if(read.problem()!=null||read.torn()!=0||read.header()==null)continue;
                int end=RescueJournalFrames.fileStart(read.header()).length;
                for(var batch:read.batches()){
                    end+=RescueJournalFrames.frame(batch).length;
                    if(batch.records().size()!=2||!batch.records().get(0).key().equals(playerKey)||!batch.records().get(1).key().equals(entityKey))continue;
                    var player=batch.records().get(0).payload();var entity=batch.records().get(1).payload();
                    if(!Arrays.equals(Files.readAllBytes(root.resolve(playerKey)),player))continue; // actual async ordinary writer accepted
                    byte[] level=null;
                    for(String name:List.of("level.dat","level.dat_old")){
                        Path p=root.resolve(name);if(!Files.exists(p))continue;byte[] candidate=Files.readAllBytes(p);
                        if(SavedWorldWritePlan.digest(candidate).equals(read.header().levelHash())){level=candidate;break;}
                    }
                    check(level!=null&&end<=raw.length,"exact actual paired journal header source");
                    byte[] prefix=Arrays.copyOf(raw,end);var checked=RescueJournalFrames.read(prefix);
                    check(checked.problem()==null&&checked.torn()==0&&checked.batches().getLast().sequence()==batch.sequence(),"actual frame cut, no reconstructed payload");
                    return new Cut(log.getFileName().toString(),read.header().level(),prefix,level,player,entity);
                }
            }
        }return null;
    }
    static Cut exercise(Path root,Path assets,Path data,Path journal,CalciteV1PluginRuntime.Factory approved,byte[] prior,boolean stale,boolean shutdown)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();rate.setRate(40);var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("guest-leave",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(10));
        var stop=new AtomicBoolean();var ready=new AtomicBoolean();var cut=new AtomicReference<Cut>();var fallbackSaved=new AtomicBoolean();
        var owner=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var actions=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner.set(value);value.bindFunctionRunner(ignored->{});value.setGameRule("spawn_mobs",0);value.setGameRule("random_tick_speed",0);
            }
            public boolean continuePlaying(long n,List<PreparedCohortService.Player> players)throws java.io.IOException{
                if(players.size()==2&&players.stream().allMatch(p->p.motion().loaded()&&!p.motion().awaitingTeleport()))ready.set(true);
                if(ready.get()&&cut.get()==null&&players.stream().noneMatch(p->p.id().equals(B.id()))){
                    var drops=owner.get().liveItems(OVER).orElseThrow().views();
                    if(stale){
                        check(drops.stream().noneMatch(v->v.stack().item()==dirt),"stale before-image produces no item");
                        if(!Arrays.equals(Files.readAllBytes(root.resolve(playerKey)),prior)){
                            try(var files=Files.list(journal)){
                                for(Path file:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                                    var read=RescueJournalFrames.read(Files.readAllBytes(file));
                                    for(var batch:read.batches())check(!(batch.records().stream().anyMatch(r->r.key().equals(playerKey))
                                            &&batch.records().stream().anyMatch(r->r.key().equals(entityKey))),"refused family must not appear in journal");
                                }
                            }
                            fallbackSaved.set(true);
                        }
                    }else if(drops.stream().anyMatch(v->v.stack().equals(dirt(4))))try{
                        var observed=actualCut(root,journal);if(observed!=null)cut.set(observed);
                    }catch(Exception error){throw new java.io.IOException("cannot observe actual paired frame",error);}
                }
                return !stop.get();
            }
        };
        var host=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("menus",69,33,approved)),data,actions);
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"guest leave",List.of(),Optional.empty(),true,"");
        var key=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var pool=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();var drive=pool.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,h,ip)->n.equals(A.name())?Optional.of(A):n.equals(B.name())?Optional.of(B):Optional.empty(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    host,factory,pub,new PreparedCohortService.ChatPolicy(List.of(key),100,100),new PreparedCohortService.RescueOptions(journal,32L<<20)));
            try(var socket=new Socket();var other=new Socket()){
                var c=ChicoryVirtualDeathTcpFixture.connect(socket,addr,A);var d=ChicoryVirtualDeathTcpFixture.connect(other,addr,B);
                SavedWorldTcpAdmissionTest.until(ready::get);
                d.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("vault")));
                var screen=new LocalStockMenuTcpTest.Screen();screen.waitFor(d,()->screen.slots!=null);
                check(screen.slots.get(44).equals(dirt(5)),"actual live stock five dirt");
                click(d,screen,44,0,null,null,dirt(5));
                click(d,screen,0,1,null,dirt(1),dirt(4));
                if(stale){
                    // Deliberately violate only this private fixture's external physical
                    // before-image after the owner has already held the exact column.
                    var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
                    check(disk.initializeIfAbsent(dropAt,List.of(STALE_ROW),1,()->{}),"install actual stale physical row");
                }
                if(shutdown){
                    // Both authenticated transports remain open. The ordinary owner
                    // stop, not client EOF, must drain the sealed menu.
                    stop.set(true);while(d.next()!=null){}while(c.next()!=null){}
                }else{
                other.shutdownOutput();while(d.next()!=null){}
                SavedWorldTcpAdmissionTest.until(()->stale?fallbackSaved.get():cut.get()!=null);
                if(!stale)check(!Arrays.equals(prior,cut.get().candidate()),"new actual player image");
                socket.shutdownOutput();stop.set(true);while(c.next()!=null){}
                }
            }catch(Exception|AssertionError e){stop.set(true);try{var r=drive.get(25,TimeUnit.SECONDS);e.addSuppressed(new IllegalStateException("server exits "+r.exits()));}catch(Exception x){e.addSuppressed(x);}throw e;}finally{stop.set(true);}
            var r=drive.get(30,TimeUnit.SECONDS);check(r.exits().size()==2&&r.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"clean saves "+r.exits());
        }
        return cut.get();
    }
    static void click(SavedWorldTcpAdmissionTest.Client client,LocalStockMenuTcpTest.Screen screen,int slot,int button,Stack physical,Stack top,Stack held)throws Exception{
        int state=screen.state;screen.cursor=null;
        var h=new PlayContainerPackets.Header(screen.id,state,(short)slot,(byte)button,0);
        client.send(PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(codec.itemCount(),codec.componentCount())));
        screen.waitFor(client,()->screen.state!=state&&Objects.equals(screen.slots.get(44),physical)&&Objects.equals(screen.slots.get(0),top)&&Objects.equals(screen.cursor,held));
    }
}
