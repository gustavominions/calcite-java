package calcite.plugin;

import calcite.game.BlockPos;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PlayerStatistics;
import calcite.runtime.PlayerStatisticsFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.TicketedStockWorld;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static calcite.plugin.DeclaredBlockStorageEpochTest.*;
import static calcite.plugin.TrustedBlockDescriptorStageTest.*;

/** Real encrypted stock wooden-pickaxe stone harvest, through the declared
 * typed realm's existing durable terrain/entity/player/statistics owner. */
public final class DeclaredStoneMiningOwnerTest {
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path bundle=Path.of(assets),temp=Files.createTempDirectory("declared-stone-mining-owner"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,bundle,42);
            var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
            var entityFolder=Files.createDirectories(region.getParent().resolve("entities"));
            var columns=new ArrayList<ChunkPos>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){var at=new ChunkPos(x,z);columns.add(at);seed(region,at);}
            try(var file=AnvilRegionFile.open(entityFolder,0,0,true)){
                file.write(NEIGHBOR,NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(NEIGHBOR,List.of()))),AnvilCompression.DEFLATE,5);
            }
            UUID player=new UUID(1743,99);long hi=player.getMostSignificantBits(),lo=player.getLeastSignificantBits();
            var stack=new ScalarItemStacks.Stack(StockItemData.id("minecraft:wooden_pickaxe"),1,List.of(
                    new ScalarItemStacks.Change(ScalarItemStacks.Component.DAMAGE,new ScalarItemStacks.NumberValue(12))));
            var tool=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());tool.put("Slot",new ByteTag((byte)3));
            var data=PlayerSaveFiles.withPose(new CompoundTag(Map.of(
                    "UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}),
                    "Health",new FloatTag(18),"playerGameType",new IntTag(0),"SelectedItemSlot",new IntTag(3),
                    "Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(7))),
                            new CompoundTag(tool))))),"minecraft:overworld",new SavedPlayerPosition.Position(14.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
            var files=new PlayerSaveFiles(world.resolve("players/data"),java.time.Clock.systemUTC());files.save(player,data);files.save(player,data);
            Path primary=world.resolve("players/data/"+player+".dat"),backup=world.resolve("players/data/"+player+".dat_old");
            byte[] before=Files.readAllBytes(primary);
            var stats=new PlayerStatisticsFiles(world);var initial=new PlayerStatistics(false);
            initial.award("minecraft:mined","minecraft:stone",9);stats.save(player,initial);
            var stock=VanillaWorldRegistries.v26_4_1().blockStates();int stone=stock.decode(new StringTag("minecraft:stone")),base=stock.size();
            var target=new BlockPos(16,80,2);var custom=new BlockPos(15,79,2);
            var wornPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
            var bodyBytes=new java.util.concurrent.atomic.AtomicReference<byte[]>();
            try(var runtime=host(temp.resolve("plugin"))){
                runtime.load(candidate("alpha","registries"));
                var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);
                runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                    storage.replace(storage.readCell(custom.x(),custom.y(),custom.z()),snapshot.facts().registry().names().encode(base));
                }
                try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                        var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                    while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("stone FULLs missing");Thread.sleep(1);}
                    live.replaceOrdinary(target,stone);eq(live.typedState(target),stone);
                    var pristine=PinnedVanillaRegistrySnapshot.load(bundle.resolve("registry-wire-779.bin"));
                    var profile=new LoginPackets.Profile(player,"Alex",List.of());var sessionId=new UUID(1743,100);
                    var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                            LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared survival stone mining"),sessionId,32,true);
                    try(var source=startup.capturePoseSource(player,live);
                            var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                        var client=DeclaredPreviewClient.breakDirt(listener,profile,player,sessionId,new DeclaredPreviewClient.StoneMiningReceipt(){
                            public int wornDamage(){return 13;}
                            public void beforeMiningTime()throws Exception{
                                check(Arrays.equals(before,Files.readAllBytes(primary))&&new ItemEntityAnvil(entityFolder).read(NEIGHBOR).entities().isEmpty(),
                                        "client advanced stone mining clock");
                            }
                            public void durable(UUID newborn)throws Exception{
                                var body=new ItemEntityAnvil(entityFolder).read(NEIGHBOR).entities();eq(body.size(),1);
                                eq(calcite.game.EntityUuids.read(body.getFirst().children().get("UUID")),newborn);
                                var loot=(CompoundTag)body.getFirst().children().get("Item");
                                eq(loot.children().get("id"),new StringTag("minecraft:cobblestone"));
                                var loaded=files.load(player).orElseThrow().data();
                                var worn=files.stockInventory().restore(loaded).menuSlot(39);
                                eq(ScalarItemStacks.builtin().effective(worn,ScalarItemStacks.Component.DAMAGE),new ScalarItemStacks.NumberValue(13));
                                eq(loaded.children().get("foodExhaustionLevel"),new FloatTag(.005F));
                                eq(stats.load(player,false).orElseThrow().value("minecraft:mined","minecraft:stone"),10);
                                var physical=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),NEIGHBOR,snapshot.facts().registry()).orElseThrow();
                                eq(physical.world().block(0,80,2),0);
                                check(Arrays.equals(before,Files.readAllBytes(backup))&&Files.notExists(world.resolve("calcite-java-declared-survival-intent.bin")),
                                        "stone ACK before exact durability");
                                wornPrimary.set(Files.readAllBytes(primary));bodyBytes.set(raw(entityFolder,NEIGHBOR));
                            }
                        });
                        eq(live.serveVerifiedSurvivalStoneMining(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                                bundle.resolve("server-26.4.1.jar"),new java.util.Random(19)).profile(),profile);
                        eq(client.get(10,TimeUnit.SECONDS),25);
                    }
                    eq(live.typedState(target),0);eq(live.typedState(custom),base);
                }
                try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                        var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                    while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold stone FULLs missing");Thread.sleep(1);}
                    eq(live.typedState(target),0);eq(live.typedState(custom),base);
                    check(Arrays.equals(wornPrimary.get(),Files.readAllBytes(backup))&&Arrays.equals(bodyBytes.get(),raw(entityFolder,NEIGHBOR)),
                            "stone cold save did not retain exact wear/drop");
                    eq(stats.load(player,false).orElseThrow().value("minecraft:mined","minecraft:stone"),10);
                }
            }
            System.out.println("actual verified wooden pickaxe stone harvest, damage12→13, one cobblestone UUID, mined9→10, four-family ACK and cold exact");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
