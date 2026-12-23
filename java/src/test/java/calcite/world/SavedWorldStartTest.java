package calcite.world;

import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PinnedJoinWire;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.world.SavedWorldStart.Prepared.PlayerSaveOrigin;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

public final class SavedWorldStartTest {
    private static final String OVERWORLD="minecraft:overworld", DEEP="fixture:deep", END="minecraft:the_end";
    private static final UUID PLAYER=new UUID(501,1), OTHER=new UUID(501,2), FIRST=new UUID(501,3), MISSING=new UUID(501,4);
    private static final Result VERIFIED=result(PLAYER,"LoadedPlayer");
    private static final ChunkPos PLAYER_CHUNK=new ChunkPos(-1,-1), WORLD_CHUNK=new ChunkPos(0,0);
    private static final SavedPlayerPosition.Position POSE=new SavedPlayerPosition.Position(-.5,64,-.5);
    private static final SavedPlayerPosition.Rotation ROTATION=new SavedPlayerPosition.Rotation(-45,12);
    private static final BlockPos SPAWN=new BlockPos(8,64,8);

    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory("calcite-saved-start");
        try{
            Path world=Files.createDirectory(scratch.resolve("world"));
            setUp(world);
            Path level=world.resolve("level.dat");
            byte[] before=Files.readAllBytes(level);
            var current=world.resolve("players/data/"+PLAYER+".dat");
            byte[] playerBefore=Files.readAllBytes(current);
            var centerBytes=regionBytes(world,DEEP,PLAYER_CHUNK);
            var oldOnly=new UUID(501,5);var broken=new UUID(501,6);var wrongVersion=new UUID(501,7);
            Path dir=world.resolve("players/data");
            var store=new PlayerSaveFiles(dir,Clock.systemUTC());
            store.save(oldOnly,player());
            Files.move(dir.resolve(oldOnly+".dat"),dir.resolve(oldOnly+".dat_old"));
            Files.write(dir.resolve(broken+".dat"),new byte[]{1,2,3});
            store.save(wrongVersion,player());
            Files.move(dir.resolve(wrongVersion+".dat"),dir.resolve(wrongVersion+".dat_old"));
            try(var out=new GZIPOutputStream(Files.newOutputStream(dir.resolve(wrongVersion+".dat")))){
                out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(1))))));
            }
            var pinDir=Files.createDirectory(world.resolve("storage"));
            var pin=pinDir.resolve("pin.txt");
            String pinText="calcite storage pin\nformat=1\nprovider=kept-world\nprovider-format=4294967295\nworld=00112233445566778899aabbccddeeff\n";
            Files.writeString(pin,pinText);
            var journal=scratch.resolve("pinned-rescue");
            rejects(()->SavedWorldStart.open(world),"requires storage provider kept-world");
            rejects(()->SavedWorldStart.openForStockStartup(world,journal,"world",4<<20),"requires storage provider kept-world");
            require(Files.notExists(journal),"provider check must precede Anvil journal creation or retirement");
            require(Arrays.equals(before,Files.readAllBytes(level))&&pinText.equals(Files.readString(pin)),
                    "refused owner must preserve native world and pin");
            for(String bad:List.of(pinText.replace("4294967295","4294967296"),pinText.replace("kept-world","Kept"),
                    pinText.replace("format=1","format=01"),pinText.stripTrailing(), pinText+"extra\n")){
                Files.writeString(pin,bad);
                rejects(()->SavedWorldStart.open(world),"invalid storage pin");
            }
            Files.move(pin,pinDir.resolve("pin.txt.part"));
            // An unpublished .part does not select a provider.
            try(var start=SavedWorldStart.open(world)){
                rejects(()->SavedWorldStart.open(world),"already held");
                equal(start.metadata().name(),"Earlier world");
                equal(start.realms().stream().map(SavedWorldStart.Realm::name).toList(),List.of(OVERWORLD,END,DEEP));
                equal(start.realms().getFirst().bounds(),new SavedChunkFeed.Dimension(-64,24,true));
                equal(start.realms().getLast().bounds(),new SavedChunkFeed.Dimension(0,16,false));
                equal(start.clocks(),List.of(new PinnedJoinWire.NamedClock(OVERWORLD,6000,.25f,2.5f),
                        new PinnedJoinWire.NamedClock(END,120,.75f,0)));
                equal(start.worldSpawn(),new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(OVERWORLD,SPAWN),91,2));
                equal(start.border(),new PlayLevelInfoPackets.Border(40,-12,3000,3000,0,29_999_984,8,300));
                rejects(()->start.prepare(result(MISSING,"MissingPlayer")),"missing required FULL Anvil");

                var candidate=start.prepare(VERIFIED);
                rejects(()->candidate.begin(result(OTHER,"DifferentPlayer"),()->17),"does not belong");
                var nativeRegistry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
                if(nativeRegistry!=null){
                    var registry=PinnedVanillaRegistrySnapshot.load(Path.of(nativeRegistry));
                    checkBridge(start,candidate,registry,centerBytes);
                }else{
                    var admitted=assertAdmitted(candidate.begin(VERIFIED,()->17),candidate,centerBytes);
                    equal(candidate.playerSaveOrigin(VERIFIED,admitted),PlayerSaveOrigin.CURRENT);
                }

                var first=start.prepare(result(FIRST,"FirstPlayer"));
                var placement=first.begin(result(FIRST,"FirstPlayer"),()->17);
                equal(placement.tick(),PlayerPlacement.State.READY);
                var joined=placement.commit(()->102);
                equal(joined.dimension(),OVERWORLD);equal(joined.position(),new SavedPlayerPosition.Position(8.5,64,8.5));
                equal(joined.rotation(),new SavedPlayerPosition.Rotation(91,2));
                equal(joined.mode(),PlayJoinPackets.GameMode.SURVIVAL);
                equal(first.playerSaveOrigin(result(FIRST,"FirstPlayer"),joined),PlayerSaveOrigin.NO_FILES_AT_PREPARATION);
                rejects(()->first.playerSaveOrigin(result(OTHER,"Fallback"),joined),"belongs to another profile");
                var copied=new PlayerPlacement.Join(joined.player(),joined.entityId(),joined.dimension(),joined.position(),
                        joined.rotation(),joined.mode(),joined.previousMode(),joined.selectedSlot(),joined.abilities(),
                        joined.mayBuild(),joined.savedData());
                rejects(()->first.playerSaveOrigin(result(FIRST,"FirstPlayer"),copied),"committed placement");

                var fallback=start.prepare(result(OTHER,"Fallback"));
                var restored=fallback.begin(result(OTHER,"Fallback"),()->17);
                equal(restored.tick(),PlayerPlacement.State.READY);
                var fallbackJoin=restored.commit(()->103);
                equal(fallbackJoin.position(),POSE);
                equal(fallback.playerSaveOrigin(result(OTHER,"Fallback"),fallbackJoin),PlayerSaveOrigin.PREVIOUS);
                var oldResult=result(oldOnly,"PreviousOnly");
                var old=start.prepare(oldResult);
                var oldPlacement=old.begin(oldResult,()->17);
                equal(oldPlacement.tick(),PlayerPlacement.State.READY);
                equal(old.playerSaveOrigin(oldResult,oldPlacement.commit(()->104)),PlayerSaveOrigin.PREVIOUS);
                rejects(()->start.prepare(result(broken,"Broken")),"Not in GZIP format");
                rejects(()->start.prepare(result(wrongVersion,"WrongVersion")),"player data version");
                try(var files=Files.list(world.resolve("players/data"))){
                    require(files.noneMatch(f->f.getFileName().toString().contains("_corrupted_")),"bootstrap did not make corruption copies");
                }
                var readOnly=PlayerSaveFiles.readOnly(world.resolve("players/data"));
                rejects(()->readOnly.save(PLAYER,player()),"read-only");
            }
            require(Arrays.equals(before,Files.readAllBytes(level)),"level.dat was not changed");
            require(Arrays.equals(playerBefore,Files.readAllBytes(current)),"player data was not changed");
            require(Arrays.equals(centerBytes,regionBytes(world,DEEP,PLAYER_CHUNK)),"region bytes were not changed");
            require(Files.notExists(world.resolve("players/data/"+FIRST+".dat")),"first player save not fabricated");
            Path alias=scratch.resolve("world-link");
            Files.createSymbolicLink(alias,world);
            rejects(()->SavedWorldStart.open(alias),"expected a real directory");

            var entities=Files.createDirectories(realm(world,DEEP).resolve("entities"));
            try(var region=AnvilRegionFile.open(entities,PLAYER_CHUNK.regionX(),PLAYER_CHUNK.regionZ(),false)){
                var orb=new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb")));
                var record=EntityChunkData.writeCurrent(PLAYER_CHUNK,List.of(orb));
                region.write(PLAYER_CHUNK,NbtCodec.writeNamed(new Named("",record)),AnvilCompression.DEFLATE,77);
            }
            try(var fresh=SavedWorldStart.open(world)){
                rejects(()->fresh.prepare(VERIFIED),"unloaded or invalid entities");
            }
            System.out.println("Saved world bootstrap: real level.dat, saved dimension/clock data, locked Anvil readiness, matched player files, fail-closed entities and no save writes");
        } finally {
            try(var files=Files.walk(scratch)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }

    public static void setUp(Path root)throws Exception{
        var level=new LevelData("Earlier world",0,new LevelData.Difficulty("hard",true,true),false,12345,
                new LevelData.Spawn(OVERWORLD,SPAWN,91,2),true,List.of("vanilla"),false,List.of(),List.of(),
                Optional.empty(),Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of())),LevelData.VANILLA_FEATURES);
        LevelDatFile.saveCurrent(root,level,20000);

        Path meta=Files.createDirectories(root.resolve("data/minecraft"));
        var dimensions=new LinkedHashMap<String,Tag>();
        // Deliberately arrange the serialized stems out of the pinned canonical order.
        dimensions.put(DEEP,stem("the_nether","noise","nether"));
        dimensions.put(END,stem("the_end","noise","end"));
        dimensions.put(OVERWORLD,stem("overworld","flat",null));
        save(meta.resolve("world_gen_settings.dat"),new CompoundTag(Map.of("seed",new LongTag(42),"dimensions",new CompoundTag(dimensions))),true);
        save(meta.resolve("world_clocks.dat"),new CompoundTag(Map.of("overworld",new CompoundTag(Map.of(
                "total_ticks",new LongTag(6000),"partial_tick",new FloatTag(.25f),"rate",new FloatTag(2.5f))),
                END,new CompoundTag(Map.of("total_ticks",new LongTag(120),"partial_tick",new FloatTag(.75f),"paused",new ByteTag((byte)1))))),false);
        save(meta.resolve("game_rules.dat"),new CompoundTag(Map.of("minecraft:respawn_radius",new IntTag(0),
                "reduced_debug_info",new ByteTag((byte)1),"limited_crafting",new ByteTag((byte)1))),true);
        save(meta.resolve("world_border.dat"),new CompoundTag(Map.of("center_x",new DoubleTag(40),
                "center_z",new DoubleTag(-12),"size",new DoubleTag(3000),"warning_blocks",new IntTag(8))),true);

        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        players.save(PLAYER,player());
        players.save(MISSING,PlayerSaveFiles.withPose(null,DEEP,new SavedPlayerPosition.Position(200,64,200),ROTATION));
        players.save(OTHER,player());
        Files.move(root.resolve("players/data/"+OTHER+".dat"),root.resolve("players/data/"+OTHER+".dat_old"));
        Files.write(root.resolve("players/data/"+OTHER+".dat"),new byte[]{1,2,3});
        fill(root,OVERWORLD,WORLD_CHUNK,-4);
        fill(root,DEEP,PLAYER_CHUNK,0);
    }

    private static CompoundTag stem(String type,String generator,String settings){
        var gen=new LinkedHashMap<String,Tag>();gen.put("type",new StringTag("minecraft:"+generator));
        if(settings!=null)gen.put("settings",new StringTag("minecraft:"+settings));
        return new CompoundTag(Map.of("type",new StringTag("minecraft:"+type),"generator",new CompoundTag(gen)));
    }
    private static CompoundTag player(){
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("SelectedItemSlot",new IntTag(5),
                "playerGameType",new IntTag(1),"PortalCooldown",new IntTag(9))),DEEP,POSE,ROTATION);
    }
    private static Result result(UUID id,String name) {
        return new Result(new LoginPackets.Profile(id,name,List.of()),new ConfigurationPackets.ClientInformation("pt_br",(byte)4,
                ConfigurationPackets.ChatVisibility.FULL,true,127,ConfigurationPackets.MainHand.RIGHT,false,true,
                ConfigurationPackets.ParticleStatus.ALL),Optional.empty(),true);
    }
    private static void save(Path file,CompoundTag data,boolean gzip)throws Exception{
        byte[] raw=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))));
        if(gzip)try(var out=new GZIPOutputStream(Files.newOutputStream(file))){out.write(raw);}else Files.write(file,raw);
    }
    private static Path realm(Path root,String name){return root.resolve("dimensions/"+name.replace(':','/'));}
    private static void fill(Path root,String name,ChunkPos center,int min)throws Exception {
        Path dir=realm(root,name).resolve("region");
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        palette.set(8,15,8,1);
        var floor=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette);
        for(int x=center.x()-3;x<=center.x()+3;x++)for(int z=center.z()-3;z<=center.z()+3;z++){
            var p=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(p,min).withSection(floor);
            var rootTags=new LinkedHashMap<>(doc.tag().children());rootTags.put("isLightOn",new ByteTag((byte)1));
            try(var region=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),false)){
                doc.withTag(new CompoundTag(rootTags)).writeTo(region,AnvilCompression.DEFLATE,77);
            }
        }
    }
    private static byte[] regionBytes(Path root,String name,ChunkPos position)throws Exception {
        try(var region=AnvilRegionFile.openReadOnly(realm(root,name).resolve("region"),position.regionX(),position.regionZ())){
            return region.read(position).orElseThrow();
        }
    }

    private static PlayerPlacement.Join assertAdmitted(PlayerPlacement p,SavedWorldStart.Prepared prepared,byte[] centerBytes)throws Exception{
        equal(p.tick(),PlayerPlacement.State.READY);
        var joined=p.commit(()->101);
        compareJoined(joined,prepared,centerBytes);
        return joined;
    }
    private static void compareJoined(PlayerPlacement.Join joined,SavedWorldStart.Prepared prepared,byte[] centerBytes)throws Exception {
        equal(joined.player(),PLAYER);equal(joined.entityId(),101);equal(joined.dimension(),DEEP);
        equal(joined.position(),POSE);equal(joined.rotation(),ROTATION);equal(joined.selectedSlot(),5);
        equal(joined.mode(),PlayJoinPackets.GameMode.CREATIVE);
        var feed=new SavedChunkFeed(Path.of("."),new SavedChunkFeed.Dimension(0,16,false),ChunkProperties.vanilla26_4_1(),
                VanillaWorldRegistries.v26_4_1().blockStates(),VanillaWorldRegistries.v26_4_1().biomes(),(c,e)->Optional.empty());
        require(Arrays.equals(prepared.packet(PLAYER_CHUNK).orElseThrow().encode(),feed.fromDocument(ChunkNbtDocument.read(centerBytes)).encode()),
                "preloaded packet is exactly the real saved terrain");
    }

    private static void checkBridge(SavedWorldStart start,SavedWorldStart.Prepared prepared,PinnedVanillaRegistrySnapshot registry,byte[] centerBytes)throws Exception {
        start.configuration(registry,"calcite-fixture");
        var wireTime=PlayLevelInfoPackets.readTime(PlayLevelInfoPackets.writeTime(start.time(registry)));
        equal(wireTime,new PlayLevelInfoPackets.Time(12345,
                List.of(new PlayLevelInfoPackets.Clock(0,6000,.25f,2.5f),new PlayLevelInfoPackets.Clock(1,120,.75f,0))));
        var allocated=new AtomicInteger();
        var bridge=new ConfigSpawnBridge(new ConfigSpawnBridge.Host(){
            public PlayerPlacement begin(Result result)throws IOException{return prepared.begin(result,()->17);}
            public void recheckAdmission(Result result){equal(result.profile(),VERIFIED.profile());}
            public int nextEntityId(){allocated.incrementAndGet();return 101;}
            public PlayJoinBootstrap.Bootstrap bootstrap(Result result,PlayerPlacement.Join joined)throws IOException{
                try{compareJoined(joined,prepared,centerBytes);equal(prepared.playerSaveOrigin(result,joined),PlayerSaveOrigin.CURRENT);}catch(Exception e){throw new IOException(e);}
                var prefix=prepared.prefix(registry,result,joined,20,4,5,false);
                var tab=new PlayRecipePackets.BookTab(false,false);
                var pos=joined.position();var rot=joined.rotation();
                return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                        new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),
                        new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0),
                        new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                        new PlayJoinBootstrap.PlayerPosition(1,pos.x(),pos.y(),pos.z(),0,0,0,rot.yaw(),rot.pitch(),0),
                        new PlayJoinBootstrap.ServerData(new StringTag("Saved world"),Optional.empty()));
            }
        },1,Duration.ofSeconds(5));
        try(var network=Executors.newVirtualThreadPerTaskExecutor()){
            var ready=network.submit(()->bridge.prepare(VERIFIED));tickUntil(bridge,ready);
            var handoff=ready.get(5,TimeUnit.SECONDS);
            equal(allocated.get(),0);
            var ack=network.submit(()->handoff.admit(VERIFIED));tickUntil(bridge,ack);
            var prefix=ack.get(5,TimeUnit.SECONDS).prefix();
            equal(allocated.get(),1);
            var login=PlayJoinPackets.readLogin(prefix.encode().getFirst());
            equal(login.dimensions(),List.of(OVERWORLD,END,DEEP));equal(login.entityId(),101);
            equal(login.spawn().dimensionType(),3);equal(login.spawn().seaLevel(),32);
            equal(login.spawn().portalCooldown(),9);require(login.spawn().flat(),"overworld is actually flat in saved gen settings");
            require(login.hardcore()&&login.reducedDebug()&&login.limitedCrafting(),"persisted metadata/rules in join");
            equal(prefix.difficulty(),new PlayJoinPackets.DifficultyChange(PlayJoinPackets.Difficulty.HARD,true));
            handoff.close();bridge.shutdownOnCoordinator();
            System.out.println("Saved bootstrap projected real official dimension/clock IDs through ConfigSpawnBridge, before/after client ACK");
        }
    }
    private static void tickUntil(ConfigSpawnBridge bridge,Future<?> f)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!f.isDone()&&System.nanoTime()<deadline){bridge.tick();Thread.sleep(1);}
        require(f.isDone(),"owner launch bridge did not finish");
    }
    @FunctionalInterface private interface Effect { void run()throws Exception; }
    private static void rejects(Effect a,String expected)throws Exception{
        try{a.run();throw new AssertionError("expected refusal: "+expected);}
        catch(IOException e){require(e.getMessage().contains(expected),"expected "+expected+", got "+e);}
    }
    private static void equal(Object a,Object b){require(Objects.equals(a,b),a+" != "+b);}
    private static void require(boolean value,String why){if(!value)throw new AssertionError(why);}
}
