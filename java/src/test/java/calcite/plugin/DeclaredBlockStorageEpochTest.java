package calcite.plugin;

import calcite.world.*;
import calcite.runtime.TicketedStockWorld;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.game.BlockPos;
import calcite.wire.*;
import java.net.*;
import java.util.concurrent.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.io.IOException;
import static calcite.plugin.TrustedBlockDescriptorStageTest.*;

/** Actual frozen descriptor owner -> exclusive saved world -> physical named FULL Anvil state. */
public final class DeclaredBlockStorageEpochTest {
    static final ChunkPos CENTER=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0);
    static final int X=1,Y=64,Z=1;
    static CalciteV1PluginRuntime host(Path data)throws IOException{
        var target=new CalciteV1LoaderPreview.Target(1,779,1);
        var policy=new CalciteV1LoaderPreview.OperatorPolicy(Set.of("alpha","beta"),Map.of("alpha",rule("registries"),"beta",rule("registries","modded_clients")),CalciteV1LoaderPreview.Budgets.defaults());
        return new CalciteV1PluginRuntime(data,new CalciteV1DataService.Owners(){
            public UUID player(long handle){return null;}public String world(long handle){return null;}
        },handle->null,null,target,policy,16,5,Duration.ofSeconds(10),s->{});
    }
    static CalciteV1PluginRuntime.TrustedBlockRequest marble(boolean explicit)throws IOException{
        return req("marble",explicit?compound(Map.of("template",new StringTag("stone"))):compound(Map.of()),
                compound(Map.of("properties",compound(Map.of("axis",values("x","y","z"))),"default",compound(Map.of("axis",new StringTag("y"))))));
    }
    static CalciteV1PluginRuntime.TrustedBlockRequest slate()throws IOException{return req("slate",compound(Map.of()),null);}
    static ChunkNbtDocument seed(Path folder,ChunkPos pos)throws Exception{
        var vanilla=VanillaWorldRegistries.v26_4_1();var names=vanilla.blockStates();var biomes=vanilla.biomes();
        var stone=names.decode(new StringTag("minecraft:stone"));var dirt=names.decode(new StringTag("minecraft:dirt"));
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),stone);
        blocks.set(2,0,2,dirt);
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomes.size(),biomes.decode(new StringTag("minecraft:plains")));
        var section=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,blocks)
                .withPalette(RuntimePalette.Kind.BIOMES,biomes,plains).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
        var other=ChunkSectionNbt.create(5).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),0))
                .withPalette(RuntimePalette.Kind.BIOMES,biomes,plains).withLight(true,new NibbleLayer(15));
        var document=ChunkNbtDocument.createFull(pos,-4).withSection(section).withSection(other);
        var fields=new LinkedHashMap<>(document.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var heights=new BitStorage(9,256);for(int i=0;i<256;i++)heights.set(i,144);
        var heightmaps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heightmaps.put(kind.name(),new LongArrayTag(heights.words()));
        fields.put("Heightmaps",new CompoundTag(heightmaps));fields.put("fixture_retained",new StringTag("untouched"));document=document.withTag(new CompoundTag(fields));
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){document.writeTo(file,AnvilCompression.DEFLATE,1);}
        return document;
    }
    static byte[] raw(Path folder,ChunkPos pos)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){return file.read(pos).orElseThrow();}
    }
    static Map<String,Tag> except(CompoundTag tag,String key){var result=new LinkedHashMap<>(tag.children());result.remove(key);return result;}
    /** Existing live light owner can explicitly publish a zero layer which
     * native physical save omits. Do not conflate this known form with
     * differing present payloads, typed state slots or heightmaps. */
    private static void mappedPacketEquals(ChunkPacket cold,ChunkPacket live)throws Exception{
        eq(cold.position(),live.position());eq(cold.blockEntities(),live.blockEntities());
        check(Arrays.equals(cold.sections(),live.sections()),"mapped physical palette slots/bytes differ "+cold.position());
        eq(cold.heightmaps().size(),live.heightmaps().size());
        for(int i=0;i<cold.heightmaps().size();i++){
            eq(cold.heightmaps().get(i).kind(),live.heightmaps().get(i).kind());
            check(Arrays.equals(cold.heightmaps().get(i).words(),live.heightmaps().get(i).words()),"mapped heightmap differ "+cold.position());
        }
        var c=cold.light();var l=live.light();
        check(Arrays.equals(c.skyMask(),l.skyMask())&&Arrays.equals(c.blockMask(),l.blockMask()),"present light mask differs "+cold.position());
        check(Arrays.deepEquals(c.sky().toArray(),l.sky().toArray())&&Arrays.deepEquals(c.block().toArray(),l.block().toArray()),"present light payload differs "+cold.position());
        var sky=BitSet.valueOf(c.emptySkyMask());sky.andNot(BitSet.valueOf(l.emptySkyMask()));
        var block=BitSet.valueOf(c.emptyBlockMask());block.andNot(BitSet.valueOf(l.emptyBlockMask()));
        check(sky.isEmpty()&&block.isEmpty(),"cold explicit empty layer missing on live "+cold.position());
    }
    private static void multiTerrain(Path temp,Path assets)throws Exception{
        var world=temp.resolve("multi-world");StockWorldInitializer.createFlat(world,assets,42);
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
        var columns=new ArrayList<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var at=new ChunkPos(x,z);columns.add(at);seed(region,at);
        }
        int base=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var stock=VanillaWorldRegistries.v26_4_1().blockStates();
        int stone=stock.decode(new StringTag("minecraft:stone")),dirt=stock.decode(new StringTag("minecraft:dirt"));
        Tag named;var namedCenter=new BlockPos(1,Y,1);var namedEast=new BlockPos(17,Y,1);
        try(var runtime=host(temp.resolve("multi-plugins1"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);
            runtime.freezeTrustedBlockDescriptors();named=snapshot.facts().registry().names().encode(base);
            try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                storage.replace(storage.readCell(namedCenter.x(),namedCenter.y(),namedCenter.z()),named);
                storage.replace(storage.readCell(1,79,1),named); // actual pose support
                storage.replace(storage.readCell(namedEast.x(),namedEast.y(),namedEast.z()),named);
            }
        }
        // Physical unlit FULL is a genuine ticketed halo input. Do not
        // change the named palette; only remove saved light in the closed fixture.
        var before=ChunkNbtDocument.read(raw(region,CENTER));var noLight=before;
        for(var section:before.sections())noLight=noLight.withSection(section.withLight(true,null).withLight(false,null));
        var fields=new LinkedHashMap<>(noLight.tag().children());fields.put("isLightOn",new ByteTag((byte)0));
        noLight=noLight.withTag(new CompoundTag(fields));
        try(var file=AnvilRegionFile.open(region,0,0,false)){
            noLight.writeTo(file,AnvilCompression.DEFLATE,3);file.force();
        }
        var beforePackets=new LinkedHashMap<ChunkPos,ChunkPacket>();
        var afterPhysical=new LinkedHashMap<ChunkPos,byte[]>();
        try(var runtime=host(temp.resolve("multi-plugins2"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);
            runtime.freezeTrustedBlockDescriptors();
            var registry=snapshot.facts().registry();
            var approvals=new LinkedHashMap<Tag,Integer>();
            for(int id=base;id<registry.names().size();id++)approvals.put(registry.names().encode(id),stone);
            var projection=StockChunkBlockView.ofApprovedDeclarations(snapshot.facts(),approvals);
            var feed=SavedChunkFeed.forStockClient(region,new SavedChunkFeed.Dimension(-64,24,true),projection);
            try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(storage,CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){
                    if(System.nanoTime()>deadline)throw new AssertionError("declared 25 FULL/halo not published");
                    Thread.sleep(1);
                }
                var relit=ChunkNbtDocument.read(raw(region,CENTER));
                eq(relit.tag().children().get("isLightOn"),new ByteTag((byte)1));
                eq(relit.section(4).orElseThrow().tag().children().get("block_states"),
                        before.section(4).orElseThrow().tag().children().get("block_states"));
                eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
                eq(live.stockPhysicsState(namedCenter),stone);eq(live.stockPhysicsState(namedEast),stone);
                for(var at:columns)mappedPacketEquals(feed.read(at).orElseThrow(),live.stockPacket(at));
                var rejected=raw(region,CENTER);
                refuses(()->live.replaceOrdinary(namedCenter,dirt),"ordinary editor cannot mutate custom declared cell");
                check(Arrays.equals(rejected,raw(region,CENTER)),"refused custom edit changed Anvil");
                var adjacent=new BlockPos(2,Y,2);var eastAdjacent=new BlockPos(18,Y,2);
                eq(live.typedState(adjacent),dirt);eq(live.typedState(eastAdjacent),dirt);
                var far=new ChunkPos(-2,-2);var farBefore=raw(region,far);
                var staleNamed=live.readCell(namedCenter);
                live.replaceOrdinary(adjacent,stone);live.replaceOrdinary(eastAdjacent,stone);
                refuses(()->live.replace(staleNamed,named),"named cell receipt before ordinary neighbor edit");
                eq(live.typedState(adjacent),stone);eq(live.typedState(eastAdjacent),stone);
                eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
                check(Arrays.equals(farBefore,raw(region,far)),"same-light ordinary edit affected far chunk");
                for(var at:columns){
                    var packet=live.stockPacket(at);
                    mappedPacketEquals(feed.read(at).orElseThrow(),packet);
                    beforePackets.put(at,packet);afterPhysical.put(at,raw(region,at));
                }
            }
        }
        // Existing physical player primary+backup, not a fabricated
        // authenticated Result and not an ordinary startup migration.
        var player=new UUID(1743,77);long hi=player.getMostSignificantBits(),lo=player.getLeastSignificantBits();
        var baseData=new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}),
                "Health",new FloatTag(18),"Inventory",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(7)))))));
        var storedPlayer=PlayerSaveFiles.withPose(baseData,"minecraft:overworld",new SavedPlayerPosition.Position(1.5,80,1.5),
                new SavedPlayerPosition.Rotation(30,12));
        var files=new PlayerSaveFiles(world.resolve("players/data"),java.time.Clock.systemUTC());
        files.save(player,storedPlayer);files.save(player,storedPlayer);
        var primary=world.resolve("players/data/"+player+".dat");var backup=world.resolve("players/data/"+player+".dat_old");
        byte[] priorPlayer=Files.readAllBytes(primary),priorBackup=Files.readAllBytes(backup);
        byte[] priorLevel=Files.readAllBytes(world.resolve("level.dat")),priorLock=Files.readAllBytes(world.resolve("session.lock"));
        byte[] priorMarker=Files.readAllBytes(world.resolve("calcite-java-declared-block-epoch.txt"));
        try(var wrong=host(temp.resolve("multi-wrong-startup"))){
            wrong.load(candidate("alpha","registries"));
            wrong.stageTrustedBlockDescriptors("alpha",List.of(marble(true),slate()),false,false);wrong.freezeTrustedBlockDescriptors();
            refuses(()->{try(var ignored=SavedWorldStart.openDeclaredForStockPoseStartup(world,wrong.trustedBlockEpoch())){}},
                    "same numbering changed descriptor before declared pose startup");
        }
        check(Arrays.equals(priorLevel,Files.readAllBytes(world.resolve("level.dat")))&&
                Arrays.equals(priorLock,Files.readAllBytes(world.resolve("session.lock")))&&
                Arrays.equals(priorMarker,Files.readAllBytes(world.resolve("calcite-java-declared-block-epoch.txt")))&&
                Arrays.equals(priorPlayer,Files.readAllBytes(primary))&&Arrays.equals(priorBackup,Files.readAllBytes(backup)),
                "mismatched early epoch modified physical startup/player state");
        try(var runtime=host(temp.resolve("multi-plugins3"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);
            runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){
                    if(System.nanoTime()>deadline)throw new AssertionError("cold multi FULL not published");
                    Thread.sleep(1);
                }
                eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
                eq(live.typedState(new BlockPos(2,Y,2)),stone);eq(live.typedState(new BlockPos(18,Y,2)),stone);
                for(var at:columns){
                    check(Arrays.equals(afterPhysical.get(at),raw(region,at)),"cold multi FULL rewrote named physical body "+at);
                    mappedPacketEquals(live.stockPacket(at),beforePackets.get(at));
                }
                eq(live.typedState(new BlockPos(1,79,1)),base);
                try(var pose=startup.capturePoseSource(player,live)){
                    eq(pose.player(),player);eq(pose.pose().position().orElseThrow(),new SavedPlayerPosition.Position(1.5,80,1.5));
                    pose.verify();
                    var decoded=NbtCodec.readCompressedNamed(new java.io.ByteArrayInputStream(pose.unchangedCheckpointCandidate()),NbtCodec.DEFAULT_LIMITS);
                    eq(decoded.tag(),storedPlayer);
                    refuses(()->startup.capturePoseSource(player,live),"duplicate local declared pose source");
                    refuses(()->startup.capturePoseSource(new UUID(1743,78),live),"missing existing declared pose primary");
                    // Distinct stale primary/backup identity, a fixture-only
                    // outside write while the exact source is reserved.
                    var oldTime=Files.getLastModifiedTime(backup);
                    Files.write(backup,new byte[]{1,2,3});
                    try{refuses(pose::verify,"stale physical backup image");}
                    finally{Files.write(backup,priorBackup);Files.setLastModifiedTime(backup,oldTime);}
                    pose.verify();
                    var support=live.readCell(new BlockPos(1,79,1));
                    var other=snapshot.facts().registry().names().encode(base+3);
                    var changed=live.replace(support,other);
                    refuses(pose::verify,"typed pose FULL receipt replaced despite identical stock support");
                    live.replace(changed,named);
                    refuses(pose::verify,"typed pose FULL receipt ABA");
                }
                try(var pose=startup.capturePoseSource(player,live)){
                    pose.verify();
                    runtime.revoke("alpha",CalciteV1Catalog.CAPABILITIES.get("registries"));
                    refuses(pose::verify,"revoked early declared pose source");
                    refuses(startup::storage,"revoked declared startup storage");
                }
            }
        }
        check(Arrays.equals(priorLevel,Files.readAllBytes(world.resolve("level.dat")))&&
                Arrays.equals(priorLock,Files.readAllBytes(world.resolve("session.lock")))&&
                Arrays.equals(priorMarker,Files.readAllBytes(world.resolve("calcite-java-declared-block-epoch.txt")))&&
                Arrays.equals(priorPlayer,Files.readAllBytes(primary))&&Arrays.equals(priorBackup,Files.readAllBytes(backup)),
                "early declared pose prerequisite rewrote world/player files");
        // Actual local verified pose session under the same early epoch:
        // existing stock inventory and 25 ticketed FULLs, one native accepted
        // dry horizontal move, clean framed EOF and durable player checkpoint.
        try(var runtime=host(temp.resolve("multi-walking-plugins"))){
            runtime.load(candidate("alpha","registries"));
            runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("pose session FULLs missing");Thread.sleep(1);}
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var config=LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared pose");
                var profile=new LoginPackets.Profile(player,"Alex",List.of());
                var foreign=new LoginPackets.Profile(new UUID(1743,79),"Steve",List.of());
                var sessionId=new UUID(1743,80);var calls=new java.util.concurrent.atomic.AtomicInteger();
                var verifier=new LoginConfigurationSession((login,hash,address)->{
                    check(address.isLoopbackAddress()&&!hash.isEmpty(),"ordinary verifier/address boundary");
                    calls.incrementAndGet();return Optional.of(login.equals(profile.name())?profile:foreign);
                },config,sessionId,32,true);
                try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    try(var source=startup.capturePoseSource(player,live)){
                        var denied=DeclaredPreviewClient.start(listener,foreign,player,sessionId,false);
                        refuses(()->live.serveVerifiedPose(listener.accept(),verifier,pristine,source),"foreign verified pose claims owner UUID");
                        denied.get(8,TimeUnit.SECONDS);
                        check(Arrays.equals(priorPlayer,Files.readAllBytes(primary))&&Arrays.equals(priorBackup,Files.readAllBytes(backup)),
                                "foreign pose touched prior player images");
                        var rejected=DeclaredPreviewClient.walk(listener,profile,foreign.id(),sessionId,true);
                        refuses(()->live.serveVerifiedPose(listener.accept(),verifier,pristine,source),"actual gameplay edit refused after authenticated movement");
                        eq(rejected.get(10,TimeUnit.SECONDS),25);
                        check(Arrays.equals(priorPlayer,Files.readAllBytes(primary))&&Arrays.equals(priorBackup,Files.readAllBytes(backup)),
                                "rejected gameplay committed actor pose");
                        eq(live.typedState(new BlockPos(1,79,1)),base);
                    }
                    try(var source=startup.capturePoseSource(player,live)){
                        var client=DeclaredPreviewClient.walk(listener,profile,foreign.id(),sessionId);
                        eq(live.serveVerifiedPose(listener.accept(),verifier,pristine,source).profile(),profile);
                        eq(client.get(10,TimeUnit.SECONDS),25);eq(calls.get(),3);
                        refuses(source::verify,"departing player source was already committed");
                    }
                }
            }
        }
        var finalPlayer=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(player).orElseThrow().data();
        var wanted=PlayerSaveFiles.withPose(storedPlayer,"minecraft:overworld",new SavedPlayerPosition.Position(2.5,80,1.5),
                new SavedPlayerPosition.Rotation(45,10));
        eq(finalPlayer,wanted);
        check(Arrays.equals(priorPlayer,Files.readAllBytes(backup)),"actual player checkpoint did not preserve exact prior primary");
        for(var at:columns)check(Arrays.equals(afterPhysical.get(at),raw(region,at)),"verified ordinary pose session changed terrain "+at);
        // Separate exact Creative player, already authorized local site;
        // actual ordinary UseItemOn owner, no Survival item loss or drops.
        var creative=new UUID(1743,81);
        var creativeFields=new LinkedHashMap<>(baseData.children());
        long ch=creative.getMostSignificantBits(),cl=creative.getLeastSignificantBits();
        creativeFields.put("UUID",new IntArrayTag(new int[]{(int)(ch>>>32),(int)ch,(int)(cl>>>32),(int)cl}));
        creativeFields.put("playerGameType",new IntTag(1));creativeFields.put("SelectedItemSlot",new IntTag(2));
        var creativeData=PlayerSaveFiles.withPose(new CompoundTag(creativeFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(1.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(creative,creativeData);files.save(creative,creativeData);
        var creativePrimary=world.resolve("players/data/"+creative+".dat");
        var creativeBackup=world.resolve("players/data/"+creative+".dat_old");
        byte[] previousCreative=Files.readAllBytes(creativePrimary);
        try(var runtime=host(temp.resolve("multi-creative-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("creative placement FULLs missing");Thread.sleep(1);}
                eq(live.typedState(new BlockPos(3,80,1)),0);eq(live.typedState(new BlockPos(1,79,1)),base);
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var profile=new LoginPackets.Profile(creative,"Alex",List.of());var sessionId=new UUID(1743,82);
                var verifier=new LoginConfigurationSession((login,hash,address)->{
                    check(address.isLoopbackAddress()&&!hash.isEmpty(),"creative ordinary verifier/address boundary");
                    return Optional.of(profile);
                },LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared creative placement"),sessionId,32,true);
                try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    try(var source=startup.capturePoseSource(creative,live)){
                        var client=DeclaredPreviewClient.refusedPlacement(listener,profile,player,sessionId);
                        // Even an explicitly selected site cannot turn a
                        // declared state into an ordinary block interaction.
                        var customSite=new TicketedStockWorld.DeclaredTerrain.PlacementSite(new BlockPos(1,79,1),calcite.game.PlayerBlockUse.Face.UP);
                        refuses(()->live.serveVerifiedCreativePlacement(listener.accept(),verifier,pristine,source,customSite),
                                "actual verified Creative placement against declared clicked state");
                        eq(client.get(10,TimeUnit.SECONDS),25);
                        eq(live.typedState(new BlockPos(1,80,1)),0);eq(live.typedState(new BlockPos(1,79,1)),base);
                        check(Arrays.equals(previousCreative,Files.readAllBytes(creativePrimary)),"refused Creative action saved pose");
                    }
                    try(var source=startup.capturePoseSource(creative,live)){
                        var client=DeclaredPreviewClient.place(listener,profile,player,sessionId);
                        var site=new TicketedStockWorld.DeclaredTerrain.PlacementSite(new BlockPos(3,79,1),calcite.game.PlayerBlockUse.Face.UP);
                        eq(live.serveVerifiedCreativePlacement(listener.accept(),verifier,pristine,source,site).profile(),profile);
                        eq(client.get(10,TimeUnit.SECONDS),25);
                    }
                }
                eq(live.typedState(new BlockPos(3,80,1)),stone);
                eq(live.typedState(new BlockPos(1,79,1)),base);
                eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
                var physical=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                eq(physical.world().block(3,80,1),stone);eq(physical.world().block(1,79,1),base);
            }
        }
        var finalCreative=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(creative).orElseThrow().data();
        eq(finalCreative,PlayerSaveFiles.withPose(creativeData,"minecraft:overworld",new SavedPlayerPosition.Position(2.5,80,1.5),
                new SavedPlayerPosition.Rotation(45,10)));
        check(Arrays.equals(previousCreative,Files.readAllBytes(creativeBackup)),"creative ordinary placement changed saved inventory or previous primary");
        var areaPlayer=new UUID(1743,83);long ah=areaPlayer.getMostSignificantBits(),al=areaPlayer.getLeastSignificantBits();
        creativeFields.put("UUID",new IntArrayTag(new int[]{(int)(ah>>>32),(int)ah,(int)(al>>>32),(int)al}));
        var areaData=PlayerSaveFiles.withPose(new CompoundTag(creativeFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(14.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(areaPlayer,areaData);files.save(areaPlayer,areaData);
        byte[] beforeArea=Files.readAllBytes(world.resolve("players/data/"+areaPlayer+".dat"));
        try(var runtime=host(temp.resolve("multi-area-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("creative area FULLs missing");Thread.sleep(1);}
                var custom=new BlockPos(15,79,2);live.replace(live.readCell(custom),named);
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var profile=new LoginPackets.Profile(areaPlayer,"Alex",List.of());var sessionId=new UUID(1743,84);
                var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                        LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared creative area"),sessionId,32,true);
                try(var source=startup.capturePoseSource(areaPlayer,live);
                        var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    var client=DeclaredPreviewClient.area(listener,profile,player,sessionId);
                    eq(live.serveVerifiedCreativeArea(listener.accept(),verifier,pristine,source,Set.copyOf(columns)).profile(),profile);
                    eq(client.get(10,TimeUnit.SECONDS),25);
                }
                eq(live.typedState(new BlockPos(16,80,1)),0);
                eq(live.typedState(new BlockPos(14,80,2)),stone);
                eq(live.typedState(custom),base);
                var centerBody=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                var eastBody=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),NEIGHBOR,snapshot.facts().registry()).orElseThrow();
                eq(centerBody.world().block(14,80,2),stone);eq(eastBody.world().block(0,80,1),0);eq(centerBody.world().block(15,79,2),base);
            }
        }
        eq(PlayerSaveFiles.readOnly(world.resolve("players/data")).load(areaPlayer).orElseThrow().data(),
                PlayerSaveFiles.withPose(areaData,"minecraft:overworld",new SavedPlayerPosition.Position(15.5,80,1.5),
                        new SavedPlayerPosition.Rotation(45,10)));
        check(Arrays.equals(beforeArea,Files.readAllBytes(world.resolve("players/data/"+areaPlayer+".dat_old"))),
                "creative area inventory or previous primary changed");
        // Actual Survival held stack and actual live FULL edit prepared
        // together. No network placement or family publication is allowed
        // until the durable intent can recover a partially published cut.
        var survival=new UUID(1743,90);long sh=survival.getMostSignificantBits(),sl=survival.getLeastSignificantBits();
        var survivalFields=new LinkedHashMap<>(creativeFields);
        survivalFields.put("UUID",new IntArrayTag(new int[]{(int)(sh>>>32),(int)sh,(int)(sl>>>32),(int)sl}));
        survivalFields.put("playerGameType",new IntTag(0));
        var survivalData=PlayerSaveFiles.withPose(new CompoundTag(survivalFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(10.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(survival,survivalData);files.save(survival,survivalData);
        var survivalPrimary=world.resolve("players/data/"+survival+".dat");var survivalBackup=world.resolve("players/data/"+survival+".dat_old");
        byte[] beforeSurvival=Files.readAllBytes(survivalPrimary),beforeSurvivalBackup=Files.readAllBytes(survivalBackup);
        var physicalBefore=new LinkedHashMap<ChunkPos,byte[]>();for(var at:columns)physicalBefore.put(at,raw(region,at));
        var intent=world.resolve("calcite-java-declared-survival-intent.bin");
        try(var runtime=host(temp.resolve("multi-survival-intent-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("coupled survival FULLs missing");Thread.sleep(1);}
                try(var source=startup.capturePoseSource(survival,live)){
                    var site=new TicketedStockWorld.DeclaredTerrain.PlacementSite(new BlockPos(11,79,1),calcite.game.PlayerBlockUse.Face.UP);
                    eq(live.typedState(new BlockPos(11,80,1)),0);
                    int durable=live.stageSurvivalPlacement(source,site);
                    check(durable==Files.size(intent),"coupled intent durable readback length");
                    var expectedInventory=new LinkedHashMap<>(survivalData.children());
                    expectedInventory.put("Inventory",new ListTag(10,List.of(new CompoundTag(Map.of(
                            "Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(6))))));
                    // Existing stock writer may add canonical equipment fields:
                    // obtain its exact expected snapshot through the same stock codec.
                    var expectedOwner=new calcite.runtime.StockPlayInventoryOwner(survivalData,2,()->true);
                    check(expectedOwner.consumeHeld(expectedOwner.held()),"expected actual held consumption");
                    var expected=files.stockInventory().write(survivalData,expectedOwner.inventory(),2);
                    DeclaredCoupledIntentFixture.assertCandidate(world,snapshot.facts().registry(),survival,expected,CENTER,11,80,1,stone);
                    refuses(live::stockPacket,"prospectively mutated local owner cannot expose unpublished state");
                }
            }
            check(Files.isRegularFile(intent),"abandoned intent missing");
            refuses(()->{try(var ignored=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch())){}},
                    "unresolved coupled intent must fence declared startup");
            refuses(()->{try(var ignored=SavedWorldStart.open(world)){}},
                    "unresolved coupled intent must fence ordinary open");
            var stamp=Files.getLastModifiedTime(survivalBackup);
            Files.write(survivalBackup,new byte[]{1,2,3});
            try{refuses(()->SavedWorldStart.abortUnpublishedDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch()),
                    "changed player family must retain coupled intent");}
            finally{Files.write(survivalBackup,beforeSurvivalBackup);Files.setLastModifiedTime(survivalBackup,stamp);}
            check(Files.isRegularFile(intent),"changed before-image removed coupled intent");
            SavedWorldStart.abortUnpublishedDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch());
            check(Files.notExists(intent),"proved entirely unpublished intent did not retire");
        }
        check(Arrays.equals(beforeSurvival,Files.readAllBytes(survivalPrimary))&&Arrays.equals(beforeSurvivalBackup,Files.readAllBytes(survivalBackup)),
                "coupled staging/abort published player family");
        for(var at:columns)check(Arrays.equals(physicalBefore.get(at),raw(region,at)),"coupled staging/abort published terrain "+at);
        // Repeat the same actual intent and fault between the two durable
        // families. Neither the before-player nor AFTER-player cut may
        // duplicate consumption or publish an unexpected terrain image.
        try(var runtime=host(temp.resolve("multi-survival-replay-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("replay survival FULLs missing");Thread.sleep(1);}
                try(var source=startup.capturePoseSource(survival,live)){
                    var site=new TicketedStockWorld.DeclaredTerrain.PlacementSite(new BlockPos(11,79,1),calcite.game.PlayerBlockUse.Face.UP);
                    live.stageSurvivalPlacement(source,site);
                }
            }
            var stamp=Files.getLastModifiedTime(survivalBackup);
            Files.write(survivalBackup,new byte[]{1,2,3});
            try{refuses(()->SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch()),
                    "unknown player image before coupled terrain publication");}
            finally{Files.write(survivalBackup,beforeSurvivalBackup);Files.setLastModifiedTime(survivalBackup,stamp);}
            for(var at:columns)check(Arrays.equals(physicalBefore.get(at),raw(region,at)),"unknown player cut published terrain");
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterTerrain(world,runtime.trustedBlockEpoch()),"actual interrupted coupled terrain cut");
            DeclaredCoupledIntentFixture.assertTerrainAfter(world,region);
            check(Arrays.equals(beforeSurvival,Files.readAllBytes(survivalPrimary))&&Arrays.equals(beforeSurvivalBackup,Files.readAllBytes(survivalBackup)),
                    "terrain cut consumed player inventory too early");
            check(Files.isRegularFile(intent),"terrain cut lost durable intent");
            var afterTerrain=new LinkedHashMap<ChunkPos,byte[]>();for(var at:columns)afterTerrain.put(at,raw(region,at));
            // Actual between-backup-and-primary representation; replay must
            // never consume a second stack or replace the prior primary.
            var currentStamp=Files.getLastModifiedTime(survivalPrimary);
            Files.write(survivalBackup,beforeSurvival);Files.setLastModifiedTime(survivalBackup,currentStamp);
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterPlayer(world,runtime.trustedBlockEpoch()),"actual interrupted coupled player cut");
            DeclaredCoupledIntentFixture.assertTerrainAfter(world,region);DeclaredCoupledIntentFixture.assertPlayerAfter(world);
            byte[] afterPlayer=Files.readAllBytes(survivalPrimary);
            check(Files.isRegularFile(intent),"player cut lost durable intent");
            SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch());
            check(Files.notExists(intent),"fully replayed coupled intent did not retire");
            check(Arrays.equals(afterPlayer,Files.readAllBytes(survivalPrimary))&&Arrays.equals(beforeSurvival,Files.readAllBytes(survivalBackup)),
                    "idempotent replay changed player pair");
            for(var at:columns)check(Arrays.equals(afterTerrain.get(at),raw(region,at)),"idempotent replay changed physical terrain");
            var expectedOwner=new calcite.runtime.StockPlayInventoryOwner(survivalData,2,()->true);
            check(expectedOwner.consumeHeld(expectedOwner.held()),"expected stock consumption");
            eq(PlayerSaveFiles.readOnly(world.resolve("players/data")).load(survival).orElseThrow().data(),
                    files.stockInventory().write(survivalData,expectedOwner.inventory(),2));
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold coupled replay FULLs missing");Thread.sleep(1);}
                eq(live.typedState(new BlockPos(11,80,1)),stone);
                eq(live.typedState(namedCenter),base);
                eq(live.typedState(namedEast),base);
                for(var at:columns)check(Arrays.equals(afterTerrain.get(at),raw(region,at)),"cold coupled replay rewrote terrain");
            }
        }
        // Real encrypted Survival action on the same held ticket owner.
        // Validate both physical families from the client at the moment
        // of ACK, before clean departure can replace the consumed primary.
        var livePlayer=new UUID(1743,91);long lh=livePlayer.getMostSignificantBits(),ll=livePlayer.getLeastSignificantBits();
        survivalFields.put("UUID",new IntArrayTag(new int[]{(int)(lh>>>32),(int)lh,(int)(ll>>>32),(int)ll}));
        var liveData=PlayerSaveFiles.withPose(new CompoundTag(survivalFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(1.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(livePlayer,liveData);files.save(livePlayer,liveData);
        Path livePrimary=world.resolve("players/data/"+livePlayer+".dat"),liveBackup=world.resolve("players/data/"+livePlayer+".dat_old");
        byte[] liveBefore=Files.readAllBytes(livePrimary);
        var expectedInventory=new calcite.runtime.StockPlayInventoryOwner(liveData,2,()->true);
        check(expectedInventory.consumeHeld(expectedInventory.held()),"real Survival candidate");
        var consumedData=files.stockInventory().write(liveData,expectedInventory.inventory(),2);
        var consumedRaw=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        try(var runtime=host(temp.resolve("multi-survival-live-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("actual Survival FULLs missing");Thread.sleep(1);}
                eq(live.typedState(new BlockPos(3,80,2)),0);
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var profile=new LoginPackets.Profile(livePlayer,"Alex",List.of());var sessionId=new UUID(1743,92);
                var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                        LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared survival area"),sessionId,32,true);
                try(var source=startup.capturePoseSource(livePlayer,live);
                        var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    var client=DeclaredPreviewClient.survive(listener,profile,player,sessionId,()->{
                        eq(PlayerSaveFiles.readOnly(world.resolve("players/data")).load(livePlayer).orElseThrow().data(),consumedData);
                        check(Arrays.equals(liveBefore,Files.readAllBytes(liveBackup)),"ACK before exact backup");
                        var doc=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                        eq(doc.world().block(3,80,2),stone);eq(doc.world().block(1,79,1),base);
                        check(Files.notExists(intent),"ACK before coupled retirement");
                        consumedRaw.set(Files.readAllBytes(livePrimary));
                    });
                    eq(live.serveVerifiedSurvivalArea(listener.accept(),verifier,pristine,source,Set.copyOf(columns)).profile(),profile);
                    eq(client.get(10,TimeUnit.SECONDS),25);
                }
                eq(live.typedState(new BlockPos(3,80,2)),stone);eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
            }
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold actual Survival FULLs missing");Thread.sleep(1);}
                eq(live.typedState(new BlockPos(3,80,2)),stone);eq(live.typedState(namedCenter),base);
                eq(PlayerSaveFiles.readOnly(world.resolve("players/data")).load(livePlayer).orElseThrow().data(),
                        PlayerSaveFiles.withPose(consumedData,"minecraft:overworld",new SavedPlayerPosition.Position(2.5,80,1.5),
                                new SavedPlayerPosition.Rotation(45,10)));
                check(Arrays.equals(consumedRaw.get(),Files.readAllBytes(liveBackup)),"departure did not rebase consumed primary");
            }
        }
        // Native actual selected bare-hand dirt harvest becomes a four
        // family durable intent, but not a wire action. Any cuts after the
        // terrain, item, player or mined stats must reuse the exact newborn.
        var breakPlayer=new UUID(1743,93);long bh=breakPlayer.getMostSignificantBits(),bl=breakPlayer.getLeastSignificantBits();
        survivalFields.put("UUID",new IntArrayTag(new int[]{(int)(bh>>>32),(int)bh,(int)(bl>>>32),(int)bl}));
        survivalFields.put("SelectedItemSlot",new IntTag(3));
        var breakData=PlayerSaveFiles.withPose(new CompoundTag(survivalFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(2.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(breakPlayer,breakData);files.save(breakPlayer,breakData);
        Path breakPrimary=world.resolve("players/data/"+breakPlayer+".dat");
        byte[] breakBefore=Files.readAllBytes(breakPrimary);
        var stats=new calcite.runtime.PlayerStatisticsFiles(world);var beforeStats=new calcite.runtime.PlayerStatistics(false);
        beforeStats.award("minecraft:mined","minecraft:dirt",9);stats.save(breakPlayer,beforeStats);
        var statsPath=world.resolve("players/stats/"+breakPlayer+".json");byte[] statisticBefore=Files.readAllBytes(statsPath);
        var entityFolder=Files.createDirectories(region.getParent().resolve("entities"));
        try(var entityFile=AnvilRegionFile.open(entityFolder,CENTER.regionX(),CENTER.regionZ(),true)){
            entityFile.write(CENTER,NbtCodec.writeNamed(new NbtCodec.Named("",EntityChunkData.writeCurrent(CENTER,List.of()))),AnvilCompression.DEFLATE,14);
        }
        byte[] entityBefore=raw(entityFolder,CENTER);
        try(var runtime=host(temp.resolve("multi-survival-break-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            var target=new BlockPos(3,80,2);
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("break FULLs missing");Thread.sleep(1);}
                live.replaceOrdinary(target,dirt);eq(live.typedState(target),dirt);
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                try(var source=startup.capturePoseSource(breakPlayer,live)){
                    refuses(()->live.stageSurvivalDirtBreak(source,new BlockPos(1,79,1),pristine,
                            assets.resolve("server-26.4.1.jar"),new java.util.Random(9)),"coupled break custom source refused");
                    live.stageSurvivalDirtBreak(source,target,pristine,assets.resolve("server-26.4.1.jar"),new java.util.Random(10));
                }
            }
            check(Arrays.equals(entityBefore,raw(entityFolder,CENTER))&&Arrays.equals(breakBefore,Files.readAllBytes(breakPrimary))&&
                    Arrays.equals(statisticBefore,Files.readAllBytes(statsPath)),"prepared break published storage early");
            Files.write(statsPath,new byte[]{1,2,3});
            try{refuses(()->SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch()),"unknown mined statistic cut");}
            finally{Files.write(statsPath,statisticBefore);}
            check(Arrays.equals(entityBefore,raw(entityFolder,CENTER)),"unknown statistic published drop");
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterTerrain(world,runtime.trustedBlockEpoch()),"break terrain fault");
            DeclaredCoupledIntentFixture.assertTerrainAfter(world,region);DeclaredCoupledIntentFixture.assertBreakEntityPhase(world,entityFolder,false);
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterEntity(world,runtime.trustedBlockEpoch()),"break entity fault");
            DeclaredCoupledIntentFixture.assertBreakEntityPhase(world,entityFolder,true);
            byte[] entityAfter=raw(entityFolder,CENTER);
            check(Arrays.equals(breakBefore,Files.readAllBytes(breakPrimary))&&Arrays.equals(statisticBefore,Files.readAllBytes(statsPath)),
                    "entity cut published a later family");
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterPlayer(world,runtime.trustedBlockEpoch()),"break player fault");
            DeclaredCoupledIntentFixture.assertPlayerAfter(world);check(Arrays.equals(statisticBefore,Files.readAllBytes(statsPath)),"player cut published mined statistic");
            refuses(()->DeclaredCoupledIntentFixture.interruptAfterStatistics(world,runtime.trustedBlockEpoch()),"break statistics fault");
            byte[] playerAfter=Files.readAllBytes(breakPrimary),statisticAfter=Files.readAllBytes(statsPath);
            SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch());
            check(Files.notExists(intent)&&Arrays.equals(entityAfter,raw(entityFolder,CENTER))&&
                    Arrays.equals(playerAfter,Files.readAllBytes(breakPrimary))&&Arrays.equals(statisticAfter,Files.readAllBytes(statsPath)),
                    "cold break recovery repeated a drop or statistic");
            eq(stats.load(breakPlayer,false).orElseThrow().value("minecraft:mined","minecraft:dirt"),10);
            var drop=new ItemEntityAnvil(entityFolder).read(CENTER).entities();eq(drop.size(),1);
            eq(drop.getFirst().children().get("id"),new StringTag("minecraft:item"));
            var after=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(breakPlayer).orElseThrow().data();
            eq(after.children().get("foodExhaustionLevel"),new FloatTag(.005F));eq(after.children().get("Inventory"),breakData.children().get("Inventory"));
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold break FULLs missing");Thread.sleep(1);}
                eq(live.typedState(target),0);eq(live.typedState(namedCenter),base);eq(live.typedState(namedEast),base);
            }
        }
        // Actual verified stock PlayerDigging delayed STOP. The adjacent
        // sidecar starts physically empty; the same newborn UUID paired on
        // the real encrypted client is the exact persisted item.
        var liveBreak=new UUID(1743,94);long lb=liveBreak.getMostSignificantBits(),lr=liveBreak.getLeastSignificantBits();
        survivalFields.put("UUID",new IntArrayTag(new int[]{(int)(lb>>>32),(int)lb,(int)(lr>>>32),(int)lr}));
        var liveBreakData=PlayerSaveFiles.withPose(new CompoundTag(survivalFields),"minecraft:overworld",
                new SavedPlayerPosition.Position(14.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        files.save(liveBreak,liveBreakData);files.save(liveBreak,liveBreakData);
        stats.save(liveBreak,beforeStats);
        Path liveBreakPrimary=world.resolve("players/data/"+liveBreak+".dat"),liveBreakBackup=world.resolve("players/data/"+liveBreak+".dat_old");
        byte[] liveBreakBefore=Files.readAllBytes(liveBreakPrimary);
        try(var entityFile=AnvilRegionFile.open(entityFolder,NEIGHBOR.regionX(),NEIGHBOR.regionZ(),true)){
            entityFile.write(NEIGHBOR,NbtCodec.writeNamed(new NbtCodec.Named("",EntityChunkData.writeCurrent(NEIGHBOR,List.of()))),AnvilCompression.DEFLATE,15);
        }
        byte[] liveDropBefore=raw(entityFolder,NEIGHBOR);
        var liveDropAfter=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        var liveConsumed=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        try(var runtime=host(temp.resolve("multi-survival-live-break-plugins"))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            var target=new BlockPos(16,80,2);
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("live break FULLs missing");Thread.sleep(1);}
                live.replaceOrdinary(target,dirt);eq(live.typedState(target),dirt);
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var profile=new LoginPackets.Profile(liveBreak,"Alex",List.of());var sessionId=new UUID(1743,95);
                var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                        LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared survival dirt break"),sessionId,32,true);
                try(var source=startup.capturePoseSource(liveBreak,live);
                        var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    var client=DeclaredPreviewClient.breakDirt(listener,profile,player,sessionId,new DeclaredPreviewClient.DirtBreakReceipt(){
                        @Override public void beforeMiningTime()throws Exception{
                            check(Arrays.equals(liveDropBefore,raw(entityFolder,NEIGHBOR))&&Arrays.equals(liveBreakBefore,Files.readAllBytes(liveBreakPrimary)),
                                    "client tick burst advanced the real mining clock");
                            var doc=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),NEIGHBOR,snapshot.facts().registry()).orElseThrow();
                            eq(doc.world().block(0,80,2),dirt);
                        }
                        @Override public void durable(UUID newborn)throws Exception{
                            var doc=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),NEIGHBOR,snapshot.facts().registry()).orElseThrow();
                            eq(doc.world().block(0,80,2),0);
                            var bodies=new ItemEntityAnvil(entityFolder).read(NEIGHBOR).entities();eq(bodies.size(),1);
                            eq(calcite.game.EntityUuids.read(bodies.getFirst().children().get("UUID")),newborn);
                            eq(stats.load(liveBreak,false).orElseThrow().value("minecraft:mined","minecraft:dirt"),10);
                            var next=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(liveBreak).orElseThrow().data();
                            eq(next.children().get("foodExhaustionLevel"),new FloatTag(.005F));
                            eq(next.children().get("Inventory"),liveBreakData.children().get("Inventory"));
                            check(Arrays.equals(liveBreakBefore,Files.readAllBytes(liveBreakBackup))&&Files.notExists(intent),
                                    "STOP ACK before player backup or retirement");
                            liveConsumed.set(Files.readAllBytes(liveBreakPrimary));liveDropAfter.set(raw(entityFolder,NEIGHBOR));
                        }
                    });
                    eq(live.serveVerifiedSurvivalDirtBreak(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                            assets.resolve("server-26.4.1.jar"),new java.util.Random(12)).profile(),profile);
                    eq(client.get(10,TimeUnit.SECONDS),25);
                }
                eq(live.typedState(target),0);eq(live.typedState(new BlockPos(15,79,2)),base);
            }
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold live break FULLs missing");Thread.sleep(1);}
                eq(live.typedState(target),0);eq(live.typedState(namedEast),base);
                check(Arrays.equals(liveDropAfter.get(),raw(entityFolder,NEIGHBOR))&&Arrays.equals(liveConsumed.get(),Files.readAllBytes(liveBreakBackup)),
                        "cold live break repeated entity or lost player checkpoint rebase");
                var after=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(liveBreak).orElseThrow().data();
                eq(SavedPlayerPosition.read(after).position().orElseThrow(),new SavedPlayerPosition.Position(15.5,80,1.5));
            }
        }
        System.out.println("actual verified PlayerDigging delayed STOP, no client tick acceleration, exact newborn wire UUID and four durable families");
        System.out.println("actual prepared bare hand dirt break: exact terrain/entity/player/mined statistics, four fault cuts and no repeated newborn");
        System.out.println("25 declared FULL/halo, verified Creative and Survival actions, durable ACK and exact consumed departure; two-family terrain/player fault cuts and idempotent recovery");

    }

    private static void pickupWorld(Path temp,Path assets,boolean fault)throws Exception{
        var world=temp.resolve("pickup-world-"+fault);StockWorldInitializer.createFlat(world,assets,42);
        var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
        var entityFolder=Files.createDirectories(region.getParent().resolve("entities"));
        var columns=new ArrayList<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){var at=new ChunkPos(x,z);columns.add(at);seed(region,at);}
        try(var file=AnvilRegionFile.open(entityFolder,0,0,true)){
            file.write(CENTER,NbtCodec.writeNamed(new NbtCodec.Named("",EntityChunkData.writeCurrent(CENTER,List.of()))),AnvilCompression.DEFLATE,7);
        }
        var player=new UUID(1743,fault?96:97);long hi=player.getMostSignificantBits(),lo=player.getLeastSignificantBits();
        var data=PlayerSaveFiles.withPose(new CompoundTag(Map.of(
                "UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}),
                "Health",new FloatTag(18),"playerGameType",new IntTag(0),"SelectedItemSlot",new IntTag(3),
                "Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)2),
                        "id",new StringTag("minecraft:stone"),"count",new IntTag(7))))))),
                "minecraft:overworld",new SavedPlayerPosition.Position(1.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
        var files=new PlayerSaveFiles(world.resolve("players/data"),java.time.Clock.systemUTC());
        files.save(player,data);files.save(player,data);
        Path primary=world.resolve("players/data/"+player+".dat"),backup=world.resolve("players/data/"+player+".dat_old");
        var stats=new calcite.runtime.PlayerStatisticsFiles(world);var initial=new calcite.runtime.PlayerStatistics(false);
        initial.award("minecraft:mined","minecraft:dirt",9);initial.award("minecraft:picked_up","minecraft:dirt",8);stats.save(player,initial);
        var intent=world.resolve("calcite-java-declared-survival-intent.bin");
        var breakPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        var pickupPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        var newborn=new java.util.concurrent.atomic.AtomicReference<UUID>();
        var stock=VanillaWorldRegistries.v26_4_1().blockStates();int dirt=stock.decode(new StringTag("minecraft:dirt")),base=stock.size();
        var target=new BlockPos(4,80,3);
        try(var runtime=host(temp.resolve("pickup-plugins-"+fault))){
            runtime.load(candidate("alpha","registries"));
            var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
            try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                storage.replace(storage.readCell(1,79,1),snapshot.facts().registry().names().encode(base));
            }
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("pickup FULLs missing");Thread.sleep(1);}
                live.replaceOrdinary(target,dirt);
                if(fault)DeclaredCoupledIntentFixture.interruptLivePickupAfterEntity(startup.storage());
                var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                var profile=new LoginPackets.Profile(player,"Alex",List.of());var sessionId=new UUID(1743,98);
                var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                        LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared survival dirt pickup"),sessionId,32,true);
                try(var source=startup.capturePoseSource(player,live);
                        var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    var client=DeclaredPreviewClient.breakDirt(listener,profile,player,sessionId,new DeclaredPreviewClient.DirtPickupReceipt(){
                        public boolean faultExpected(){return fault;}
                        public void beforeMiningTime()throws Exception{
                            check(new ItemEntityAnvil(entityFolder).read(CENTER).entities().isEmpty(),"premature pickup-world break");
                        }
                        public void durable(UUID uuid)throws Exception{
                            newborn.set(uuid);
                            var bodies=new ItemEntityAnvil(entityFolder).read(CENTER).entities();eq(bodies.size(),1);
                            eq(calcite.game.EntityUuids.read(bodies.getFirst().children().get("UUID")),uuid);
                            eq(stats.load(player,false).orElseThrow().value("minecraft:mined","minecraft:dirt"),10);
                            eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up","minecraft:dirt"),8);
                            breakPrimary.set(Files.readAllBytes(primary));
                        }
                        public void collected(UUID uuid)throws Exception{
                            check(!fault&&uuid.equals(newborn.get()),"foreign pickup UUID");
                            check(new ItemEntityAnvil(entityFolder).read(CENTER).digest().isEmpty(),"take before durable native slot clear");
                            check(Files.notExists(intent)&&Arrays.equals(breakPrimary.get(),Files.readAllBytes(backup)),
                                    "take before durable receipt retirement or backup");
                            eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up","minecraft:dirt"),9);
                            var next=files.load(player).orElseThrow().data();
                            var inventory=files.stockInventory().restore(next);
                            int count=inventory.snapshot(3).items().stream().filter(row->row.stack().item()==StockItemData.id("minecraft:dirt"))
                                    .mapToInt(row->row.stack().count()).sum();eq(count,1);
                            pickupPrimary.set(Files.readAllBytes(primary));
                        }
                    });
                    if(fault)refuses(()->live.serveVerifiedSurvivalDirtPickup(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                            assets.resolve("server-26.4.1.jar"),new java.util.Random(12)),"actual live pickup interrupted after entity clear");
                    else eq(live.serveVerifiedSurvivalDirtPickup(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                            assets.resolve("server-26.4.1.jar"),new java.util.Random(12)).profile(),profile);
                    eq(client.get(10,TimeUnit.SECONDS),25);
                }
            }
            if(fault){
                check(Files.isRegularFile(intent)&&Arrays.equals(breakPrimary.get(),Files.readAllBytes(primary)),"pickup fault lost intent or published player early");
                DeclaredCoupledIntentFixture.assertPickupCleared(world,entityFolder);
                eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up","minecraft:dirt"),8);
                refuses(()->DeclaredCoupledIntentFixture.interruptAfterPlayer(world,runtime.trustedBlockEpoch()),"pickup player fault");
                DeclaredCoupledIntentFixture.assertPlayerAfter(world);
                refuses(()->DeclaredCoupledIntentFixture.interruptAfterStatistics(world,runtime.trustedBlockEpoch()),"pickup statistics fault");
                pickupPrimary.set(Files.readAllBytes(primary));
                SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch());
                check(Arrays.equals(pickupPrimary.get(),Files.readAllBytes(primary)),"pickup recovery changed already durable player");
            }else check(Arrays.equals(pickupPrimary.get(),Files.readAllBytes(backup)),"clean departure lost pickup checkpoint rebase");
            check(Files.notExists(intent)&&new ItemEntityAnvil(entityFolder).read(CENTER).digest().isEmpty(),"cold pickup slot or journal revived");
            var after=files.load(player).orElseThrow().data();
            int count=files.stockInventory().restore(after).snapshot(3).items().stream().filter(row->row.stack().item()==StockItemData.id("minecraft:dirt"))
                    .mapToInt(row->row.stack().count()).sum();eq(count,1);
            eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up","minecraft:dirt"),9);
            eq(stats.load(player,false).orElseThrow().value("minecraft:mined","minecraft:dirt"),10);
            try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                    var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold pickup FULLs missing");Thread.sleep(1);}
                eq(live.typedState(target),0);eq(live.typedState(new BlockPos(1,79,1)),base);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assets==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path temp=Files.createTempDirectory("declared-block-physical-owner"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,Path.of(assets),42);
            var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
            var original=seed(region,CENTER);seed(region,NEIGHBOR);var neighbor=raw(region,NEIGHBOR);
            int base=VanillaWorldRegistries.v26_4_1().blockStates().size();
            String digest;Tag named;DeclaredBlockStorage.Cell priorLeaseCell;
            try(var runtime=host(temp.resolve("plugins1"))){
                runtime.load(candidate("alpha","registries"));
                runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false)),false,false);runtime.freezeTrustedBlockDescriptors();
                var stale=runtime.trustedBlockEpoch();
                var generation=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),true,true);
                named=generation.facts().registry().names().encode(base); // non-default axis=x durable compound
                check(named instanceof CompoundTag,"non-default named state");
                try(var saved=SavedWorldStart.open(world)){
                    refuses(()->saved.openDeclaredBlockStorage(stale),"stale generation before physical publication");
                    check(Files.notExists(world.resolve("calcite-java-declared-block-epoch.txt")),"stale epoch left marker");
                    try(var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                        refuses(()->runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),true,false),"reload under active physical epoch");
                        refuses(runtime::trustedBlockEpoch,"second active epoch");
                        refuses(()->saved.registry(null),"ordinary registry while physical owner held");
                        var old=storage.readCell(X,Y,Z);eq(old.state(),new StringTag("minecraft:stone"));
                        var staleCell=storage.readCell(X,Y,Z);
                        refuses(()->storage.readCell(2,Y,2),"nonpassive stock cell");
                        refuses(()->storage.replace(old,new StringTag("outsider:unknown")),"unknown state");
                        refuses(()->storage.replace(old,new StringTag("minecraft:dirt")),"unapproved stock state");
                        var changed=storage.replace(old,named);eq(changed.state(),named);digest=changed.physicalSha256();priorLeaseCell=changed;
                        refuses(()->storage.replace(old,named),"consumed cell");
                        refuses(()->storage.replace(staleCell,named),"stale physical before-image");
                        var persisted=ChunkNbtDocument.read(raw(region,CENTER));
                        eq(except(persisted.tag(),"sections"),except(original.tag(),"sections"));
                        eq(except(persisted.section(4).orElseThrow().tag(),"block_states"),except(original.section(4).orElseThrow().tag(),"block_states"));
                        eq(persisted.section(5).orElseThrow().tag(),original.section(5).orElseThrow().tag());
                        check(Arrays.equals(neighbor,raw(region,NEIGHBOR)),"neighbor untouched");
                        // The real PREGEN/FULL publication owner receives only the
                        // frozen passive stock representation. Its typed local
                        // receipt is still the named physical Anvil state.
                        var block=new BlockPos(X,Y,Z);
                        var stock=VanillaWorldRegistries.v26_4_1().blockStates();
                        int stone=stock.decode(new StringTag("minecraft:stone"));
                        var fallback=new LinkedHashMap<Tag,Integer>();
                        for(int state=base;state<generation.facts().registry().names().size();state++)
                            fallback.put(generation.facts().registry().names().encode(state),stone);
                        var exactView=StockChunkBlockView.ofApprovedDeclarations(generation.facts(),fallback);
                        var expectedPacket=SavedChunkFeed.forStockClient(region,new SavedChunkFeed.Dimension(-64,24,true),exactView)
                                .read(CENTER).orElseThrow().encode();
                        try(var live=TicketedStockWorld.openDeclaredTerrain(storage,CENTER)){
                            refuses(()->storage.replace(changed,named),"physical edit while actual ticket attached");
                            refuses(()->TicketedStockWorld.openDeclaredTerrain(storage,NEIGHBOR),"second live owner");
                            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
                            while(!live.poll()){
                                if(System.nanoTime()>deadline)throw new AssertionError("declared actual FULL not published");
                                Thread.sleep(1);
                            }
                            eq(live.typedState(block),base);eq(live.stockPhysicsState(block),stone);
                            eq(live.typedState(new BlockPos(2,Y,2)),stock.decode(new StringTag("minecraft:dirt")));
                            check(Arrays.equals(expectedPacket,live.stockPacket().encode()),"actual FULL packet differs from vanilla stone");
                            var snapshot=PinnedVanillaRegistrySnapshot.load(Path.of(assets).resolve("registry-wire-779.bin"));
                            var config=LoginConfigurationSession.Configuration.fromPinnedVanilla(snapshot,"declared preview");
                            var changedSnapshot=snapshot.withRegistryEntries(Map.of("minecraft:dimension_type",
                                    Map.of("test:foreign",new CompoundTag(Map.of()))));
                            check(!changedSnapshot.pristineVerifiedExport(),"registry overlay accepted as pristine");
                            var approved=new LoginPackets.Profile(new UUID(1743,51),"Alex",List.of());
                            var foreign=new LoginPackets.Profile(new UUID(1743,52),"Steve",List.of());
                            var sessionId=new UUID(1743,53);var calls=new java.util.concurrent.atomic.AtomicInteger();
                            var verified=new LoginConfigurationSession((name,hash,address)->{
                                check(address.isLoopbackAddress()&&!hash.isEmpty(),"existing direct verifier/address boundary");
                                calls.incrementAndGet();
                                return Optional.of(name.equals(approved.name())?approved:foreign);
                            },config,sessionId,32,true);
                            try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                                var refused=DeclaredPreviewClient.start(listener,foreign,approved.id(),sessionId,false);
                                var connection=listener.accept();
                                refuses(()->live.serveVerifiedPreview(connection,verified,snapshot,approved.id(),new BlockPos(1,80,1)),
                                        "foreign authenticated profile claiming local approved UUID");
                                refused.get(8,TimeUnit.SECONDS);
                                var client=DeclaredPreviewClient.start(listener,approved,foreign.id(),sessionId,true);
                                var accepted=live.serveVerifiedPreview(listener.accept(),verified,snapshot,approved.id(),new BlockPos(1,80,1));
                                eq(accepted.profile(),approved);
                                check(Arrays.equals(expectedPacket,client.get(8,TimeUnit.SECONDS)),"verified TCP FULL differs from stock");
                                eq(calls.get(),2);
                            }
                            check(Arrays.equals(neighbor,raw(region,NEIGHBOR)),"verified preview modified neighbor");
                            check(Arrays.equals(persisted.bytes(),raw(region,CENTER)),"verified preview modified named physical terrain");

                            var oldTyped=live.readCell(block);var slateState=generation.facts().registry().names().encode(base+3);
                            var onTicket=live.replace(oldTyped,slateState);
                            eq(live.typedState(block),base+3);eq(live.stockPhysicsState(block),stone);
                            eq(ChunkNbtDocument.read(raw(region,CENTER)).section(4).orElseThrow()
                                    .palette(RuntimePalette.Kind.BLOCK_STATES,generation.facts().registry().names()).orElseThrow().get(X,Y&15,Z),base+3);
                            check(Arrays.equals(expectedPacket,live.stockPacket().encode()),"passive replacement changed published packet");
                            refuses(()->live.replace(oldTyped,slateState),"stale live typed receipt");
                            refuses(()->live.replace(onTicket,new StringTag("minecraft:dirt")),"incompatible live replacement");
                            var restored=live.replace(onTicket,named);
                            digest=restored.physicalSha256();priorLeaseCell=restored;
                            eq(live.typedState(block),base);
                            check(Arrays.equals(expectedPacket,live.stockPacket().encode()),"restored named state changed stock packet");
                        }
                        check(Arrays.equals(neighbor,raw(region,NEIGHBOR)),"ticketed owner rewrote neighbor");
                    }
                }
            }
            check(Files.isRegularFile(world.resolve("calcite-java-declared-block-epoch.txt")),"durable epoch marker missing");
            var after=raw(region,CENTER);
            refuses(()->{try(var ignored=SavedWorldStart.openForStockStartup(world,null,"world",0)){}},"ordinary server cannot admit named custom states");
            try(var runtime=host(temp.resolve("plugins2"))){
                runtime.load(candidate("alpha","registries"));
                var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                    var cold=storage.readCell(X,Y,Z);eq(cold.state(),named);eq(cold.physicalSha256(),digest);
                    var retiredCell=priorLeaseCell;refuses(()->storage.replace(retiredCell,new StringTag("minecraft:stone")),"foreign retired physical receipt");
                    check(Arrays.equals(after,raw(region,CENTER)),"cold reopen did not rewrite NBT");
                    var decoded=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                    eq(decoded.world().block(X,Y,Z),base);
                    try(var live=TicketedStockWorld.openDeclaredTerrain(storage,CENTER)){
                        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
                        while(!live.poll()){
                            if(System.nanoTime()>deadline)throw new AssertionError("cold declared FULL not published");
                            Thread.sleep(1);
                        }
                        eq(live.typedState(new BlockPos(X,Y,Z)),base);
                        var pristine=PinnedVanillaRegistrySnapshot.load(Path.of(assets).resolve("registry-wire-779.bin"));
                        var signed=new LoginPackets.Profile(new UUID(1743,54),"Alex",List.of());
                        var sessionId=new UUID(1743,55);
                        var verifier=new LoginConfigurationSession((name,hash,address)->{
                            runtime.revoke("alpha",CalciteV1Catalog.CAPABILITIES.get("registries"));
                            return Optional.of(signed);
                        },LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared preview"),sessionId,32,true);
                        try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                            var client=DeclaredPreviewClient.start(listener,signed,signed.id(),sessionId,false);
                            refuses(()->live.serveVerifiedPreview(listener.accept(),verifier,pristine,signed.id(),new BlockPos(1,80,1)),
                                    "descriptor revoked by owner during actual authentication");
                            client.get(8,TimeUnit.SECONDS);
                        }
                        refuses(live::stockPacket,"revoked actual ticket packet");
                        refuses(()->live.typedState(new BlockPos(X,Y,Z)),"revoked actual ticket typed state");
                        refuses(()->live.replace(cold,new StringTag("minecraft:stone")),"revoked actual ticket mutation");
                    }
                    refuses(()->storage.replace(cold,new StringTag("minecraft:stone")),"revoked epoch mutation");
                    check(Arrays.equals(after,raw(region,CENTER)),"revoked epoch changed terrain");
                }
            }
            try(var runtime=host(temp.resolve("plugins3"))){
                runtime.load(candidate("alpha","registries"));
                runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(true),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world)){
                    // Same numbering and passive facts, different actual native
                    // declaration. The physical marker refuses silent adoption.
                    refuses(()->saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch()),"changed descriptor with identical numbering");
                }
            }
            try(var runtime=host(temp.resolve("plugins4"))){
                runtime.load(candidate("beta","registries","modded_clients"));
                runtime.stageTrustedBlockDescriptors("beta",List.of(req("glow",compound(Map.of("light",new IntTag(7))),null)),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world)){refuses(()->saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch()),"nonpassive modded descriptor");}
            }
            check(Arrays.equals(after,raw(region,CENTER))&&Arrays.equals(neighbor,raw(region,NEIGHBOR)),"refusals changed saved terrain");
            multiTerrain(temp,Path.of(assets));
            pickupWorld(temp,Path.of(assets),false);pickupWorld(temp,Path.of(assets),true);
            System.out.println("native item age/contact pickup, physical clear/player/statistic cuts, exact once in real verified peer");
            System.out.println("actual exclusive SavedWorldStart declared epoch + actual ticketed FULL stock projection, verified loopback TCP and passive replacement: frozen host lease, passive named state physical FULL CAS/force, unchanged light/heightmaps/neighbors, exact cold NBT/inline digest, stale/foreign/changed/revoked/nonpassive and ordinary startup refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
