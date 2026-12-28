package calcite.plugin;

import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse.Face;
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

/** Actual cobblestone pickup of the same mined UUID through real native
 * entity motion, contact, inventory and durable empty sidecar. */
public final class DeclaredCobblePickupOwnerTest {
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        if(args.length==1&&args[0].equals("basalt")){
            var basalt=DeclaredStockHarvest.BASALT;var names=VanillaWorldRegistries.v26_4_1();
            eq(names.commandText(basalt.placementState(Face.WEST)),"minecraft:basalt[axis=x]");
            eq(basalt.placementState(Face.WEST),basalt.placementState(Face.EAST));
            eq(names.commandText(basalt.placementState(Face.NORTH)),"minecraft:basalt[axis=z]");
            eq(basalt.placementState(Face.NORTH),basalt.placementState(Face.SOUTH));
            eq(names.commandText(basalt.placementState(Face.UP)),"minecraft:basalt[axis=y]");
            eq(basalt.placementState(Face.UP),basalt.placementState(Face.DOWN));
            for(var face:List.of(Face.WEST,Face.NORTH,Face.UP))run(Path.of(assets),false,true,basalt,true,face);
        }else if(args.length==1&&args[0].equals("pillars")){
            var faces=List.of(Face.WEST,Face.NORTH,Face.UP);
            var names=VanillaWorldRegistries.v26_4_1();
            int index=0;
            for(var family:DeclaredStockHarvest.values())if(family.orientedSource()){
                family.verifyPinnedFacts();
                for(var face:Face.values()){
                    String axis=switch(face){case UP,DOWN->"y";case WEST,EAST->"x";case NORTH,SOUTH->"z";};
                    eq(names.commandText(family.sourceState(face)),family.source()+"[axis="+axis+"]");
                    check(family.matchesSource(family.sourceState(face)),"source pillar axis refused");
                    eq(names.commandText(family.placementState(face)),family.item()+(family.oriented()?"[axis="+axis+"]":""));
                }
                // Basalt already has the full six-face integration witness above.
                if(family!=DeclaredStockHarvest.BASALT)run(Path.of(assets),false,true,family,true,faces.get(index++%faces.size()));
            }
        }else if(args.length==1&&args[0].equals("catalog")){
            for(var family:DeclaredStockHarvest.values())if(family.code()>=3)run(Path.of(assets),false,true,family,true);
        }else if(args.length==1&&args[0].startsWith("catalog-")){
            run(Path.of(assets),false,true,DeclaredStockHarvest.valueOf(args[0].substring(8).toUpperCase(java.util.Locale.ROOT)),true);
        }else if(args.length==1&&args[0].equals("absent-fault"))run(Path.of(assets),true,false,DeclaredStockHarvest.STONE,true);
        else if(args.length==1&&args[0].equals("deepslate"))run(Path.of(assets),false,true,DeclaredStockHarvest.DEEPSLATE,false);
        else if(args.length==1&&args[0].equals("cycle"))run(Path.of(assets),false,true,DeclaredStockHarvest.STONE,false);
        else{run(Path.of(assets),false,false,DeclaredStockHarvest.STONE,false);run(Path.of(assets),true,false,DeclaredStockHarvest.STONE,false);}
    }
    private static void run(Path assets,boolean fault,boolean cycle,DeclaredStockHarvest family,boolean absent)throws Exception{
        run(assets,fault,cycle,family,absent,Face.UP);
    }
    private static void run(Path assets,boolean fault,boolean cycle,DeclaredStockHarvest family,boolean absent,Face face)throws Exception{
        Face sourceFace=switch(face){case WEST,EAST->Face.NORTH;case NORTH,SOUTH->Face.UP;case UP,DOWN->Face.WEST;};
        int sourceState=family.sourceState(sourceFace);
        Path temp=Files.createTempDirectory("declared-cobble-pickup"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var region=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
            var entityFolder=Files.createDirectories(region.getParent().resolve("entities"));
            var columns=new ArrayList<ChunkPos>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){var at=new ChunkPos(x,z);columns.add(at);seed(region,at);}
            if(family!=DeclaredStockHarvest.STONE){
                // Independent stock FULL fixture before any declared marker:
                // one default stock full cube, retained exact heightmaps
                // and a dark opaque cell in the otherwise sky-lit section.
                var doc=ChunkNbtDocument.read(raw(region,CENTER));
                var section=doc.section(5).orElseThrow();var names=VanillaWorldRegistries.v26_4_1().blockStates();
                var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,names).orElseThrow();
                palette.set(4,0,3,sourceState);var sky=new NibbleLayer(15);sky.set(4,0,3,0);
                doc=doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,names,palette).withLight(true,sky));
                var fields=new LinkedHashMap<>(doc.tag().children());
                var old=(CompoundTag)fields.get("Heightmaps");var heights=new LinkedHashMap<String,Tag>();
                for(var entry:old.children().entrySet()){
                    var height=new BitStorage(9,256,((LongArrayTag)entry.getValue()).value());height.set(3*16+4,145);
                    heights.put(entry.getKey(),new LongArrayTag(height.words()));
                }
                fields.put("Heightmaps",new CompoundTag(heights));doc=doc.withTag(new CompoundTag(fields));
                try(var file=AnvilRegionFile.open(region,0,0,true)){doc.writeTo(file,AnvilCompression.DEFLATE,9);file.force();}
            }
            try(var file=AnvilRegionFile.open(entityFolder,0,0,true)){
                var slot=absent?NEIGHBOR:CENTER;
                file.write(slot,NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(slot,List.of()))),AnvilCompression.DEFLATE,7);
            }
            byte[] neighbor=absent?raw(entityFolder,NEIGHBOR):null;
            if(absent)check(new ItemEntityAnvil(entityFolder).read(CENTER).digest().isEmpty(),"catalog source not a real absent slot");
            UUID player=new UUID(1743,101);long hi=player.getMostSignificantBits(),lo=player.getLeastSignificantBits();
            var plain=new ScalarItemStacks.Stack(StockItemData.id("minecraft:wooden_pickaxe"),1,List.of());
            var max=(ScalarItemStacks.NumberValue)ScalarItemStacks.builtin().effective(plain,ScalarItemStacks.Component.MAX_DAMAGE);
            var stack=new ScalarItemStacks.Stack(plain.item(),1,List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.DAMAGE,
                    new ScalarItemStacks.NumberValue(max.value()-1))));
            var tool=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());tool.put("Slot",new ByteTag((byte)3));
            var data=PlayerSaveFiles.withPose(new CompoundTag(Map.of(
                    "UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}),
                    "Health",new FloatTag(18),"playerGameType",new IntTag(0),"SelectedItemSlot",new IntTag(3),
                    "Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(7))),
                            new CompoundTag(tool))))),"minecraft:overworld",new SavedPlayerPosition.Position(1.5,80,1.5),new SavedPlayerPosition.Rotation(30,12));
            var files=new PlayerSaveFiles(world.resolve("players/data"),java.time.Clock.systemUTC());files.save(player,data);files.save(player,data);
            Path primary=world.resolve("players/data/"+player+".dat"),backup=world.resolve("players/data/"+player+".dat_old");
            var stats=new PlayerStatisticsFiles(world);var initial=new PlayerStatistics(false);
            initial.award("minecraft:mined",family.source(),9);initial.award("minecraft:used","minecraft:wooden_pickaxe",6);
            initial.award("minecraft:broken","minecraft:wooden_pickaxe",2);initial.award("minecraft:picked_up",family.item(),8);stats.save(player,initial);
            var intent=world.resolve("calcite-java-declared-survival-intent.bin");
            var breakPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
            var pickupPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
            var placedPrimary=new java.util.concurrent.atomic.AtomicReference<byte[]>();
            var newborn=new java.util.concurrent.atomic.AtomicReference<UUID>();
            var stock=VanillaWorldRegistries.v26_4_1().blockStates();int stone=stock.decode(new StringTag("minecraft:stone")),base=stock.size();
            var target=new BlockPos(4,80,3);
            try(var runtime=host(temp.resolve("plugin"))){
                runtime.load(candidate("alpha","registries"));
                var snapshot=runtime.stageTrustedBlockDescriptors("alpha",List.of(marble(false),slate()),false,false);runtime.freezeTrustedBlockDescriptors();
                try(var saved=SavedWorldStart.open(world);var storage=saved.openDeclaredBlockStorage(runtime.trustedBlockEpoch())){
                    storage.replace(storage.readCell(1,79,1),snapshot.facts().registry().names().encode(base));
                }
                try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                        var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                    while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cobble FULLs missing");Thread.sleep(1);}
                    if(family==DeclaredStockHarvest.STONE)live.replaceOrdinary(target,stone);
                    eq(live.typedState(target),sourceState);
                    // Side face must correspond to an actually held stock
                    // solid cell, not an invented hit for orientation.
                    if(face==Face.WEST)live.replaceOrdinary(new BlockPos(6,80,3),stone);
                    else if(face==Face.NORTH)live.replaceOrdinary(new BlockPos(5,80,4),stone);
                    if(fault)DeclaredCoupledIntentFixture.interruptLivePickupAfterEntity(startup.storage());
                    var pristine=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
                    var profile=new LoginPackets.Profile(player,"Alex",List.of());var sessionId=new UUID(1743,102);
                    var verifier=new LoginConfigurationSession((login,hash,address)->Optional.of(profile),
                            LoginConfigurationSession.Configuration.fromPinnedVanilla(pristine,"declared survival cobble pickup"),sessionId,32,true);
                    try(var source=startup.capturePoseSource(player,live);
                            var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                        var client=DeclaredPreviewClient.breakDirt(listener,profile,player,sessionId,new DeclaredPreviewClient.StoneCycleReceipt(){
                            public boolean placeRequested(){return cycle;}
                            public DeclaredStockHarvest harvest(){return family;}
                            public Face placementFace(){return face;}
                            public int wornDamage(){return max.value();}
                            public boolean toolBroken(){return true;}
                            public boolean faultExpected(){return fault;}
                            public void beforeMiningTime()throws Exception{
                                check(new ItemEntityAnvil(entityFolder).read(CENTER).entities().isEmpty(),"premature stone break");
                            }
                            public void durable(UUID uuid)throws Exception{
                                newborn.set(uuid);var bodies=new ItemEntityAnvil(entityFolder).read(CENTER).entities();eq(bodies.size(),1);
                                eq(calcite.game.EntityUuids.read(bodies.getFirst().children().get("UUID")),uuid);
                                eq(((CompoundTag)bodies.getFirst().children().get("Item")).children().get("id"),new StringTag(family.item()));
                                eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up",family.item()),8);
                                breakPrimary.set(Files.readAllBytes(primary));
                            }
                            public void collected(UUID uuid)throws Exception{
                                check(!fault&&uuid.equals(newborn.get()),"foreign cobblestone pickup UUID");
                                check(new ItemEntityAnvil(entityFolder).read(CENTER).digest().isEmpty(),"take before durable native clear");
                                check(Files.notExists(intent)&&Arrays.equals(breakPrimary.get(),Files.readAllBytes(backup)),"take before exact checkpoint/retirement");
                                eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up",family.item()),9);
                                verifyInventory(files,player,1,family);pickupPrimary.set(Files.readAllBytes(primary));
                            }
                            public void placed(UUID uuid)throws Exception{
                                check(cycle&&uuid.equals(newborn.get()),"foreign recovered cobble placement");
                                var physical=SavedChunkFeed.readStored(region,new SavedChunkFeed.Dimension(-64,24,true),CENTER,snapshot.facts().registry()).orElseThrow();
                                eq(physical.world().block(5,80,3),family.placementState(face));
                                check(Files.notExists(intent)&&Arrays.equals(pickupPrimary.get(),Files.readAllBytes(backup)),"placement ACK before exact pickup backup/retirement");
                                eq(stats.load(player,false).orElseThrow().value("minecraft:used",family.item()),1);
                                verifyInventory(files,player,0,family);
                                eq(files.load(player).orElseThrow().data().children().get("SelectedItemSlot"),new IntTag(0));
                                placedPrimary.set(Files.readAllBytes(primary));
                            }
                        });
                        if(fault)refuses(()->live.serveVerifiedSurvivalStonePickup(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                                assets.resolve("server-26.4.1.jar"),new java.util.Random(15)),"real cobblestone pickup fault after clear");
                        else if(cycle)eq(live.serveVerifiedSurvivalHarvestCycle(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                                assets.resolve("server-26.4.1.jar"),new java.util.Random(15),family).profile(),profile);
                        else eq(live.serveVerifiedSurvivalStonePickup(listener.accept(),verifier,pristine,source,Set.copyOf(columns),
                                assets.resolve("server-26.4.1.jar"),new java.util.Random(15)).profile(),profile);
                        eq(client.get(10,TimeUnit.SECONDS),25);
                    }
                }
                if(fault){
                    check(Files.isRegularFile(intent)&&Arrays.equals(breakPrimary.get(),Files.readAllBytes(primary)),"cobble clear fault lost receipt or published player early");
                    DeclaredCoupledIntentFixture.assertPickupCleared(world,entityFolder);
                    eq(stats.load(player,false).orElseThrow().value("minecraft:picked_up",family.item()),8);
                    refuses(()->DeclaredCoupledIntentFixture.interruptAfterPlayer(world,runtime.trustedBlockEpoch()),"cobble player cut");
                    DeclaredCoupledIntentFixture.assertPlayerAfter(world);
                    pickupPrimary.set(Files.readAllBytes(primary));
                    SavedWorldStart.recoverDeclaredSurvivalIntent(world,runtime.trustedBlockEpoch());
                    check(Arrays.equals(pickupPrimary.get(),Files.readAllBytes(primary)),"cobblestone recovery repeated inventory");
                }else check(Arrays.equals(cycle?placedPrimary.get():pickupPrimary.get(),Files.readAllBytes(backup)),"clean departure lost cobble checkpoint");
                check(Files.notExists(intent)&&new ItemEntityAnvil(entityFolder).read(CENTER).digest().isEmpty(),"cold cobble item revived");
                if(absent)try(var file=AnvilRegionFile.openReadOnly(entityFolder,0,0)){
                    check(Arrays.equals(neighbor,file.read(NEIGHBOR).orElseThrow())&&file.timestamp(NEIGHBOR)==7,
                            "typed absent slot publication touched neighbor");
                }
                verifyInventory(files,player,cycle?0:1,family);var finalStats=stats.load(player,false).orElseThrow();
                eq(finalStats.value("minecraft:picked_up",family.item()),9);eq(finalStats.value("minecraft:picked_up","minecraft:dirt"),0);
                eq(finalStats.value("minecraft:mined",family.source()),10);eq(finalStats.value("minecraft:broken","minecraft:wooden_pickaxe"),3);
                eq(finalStats.value("minecraft:used","minecraft:wooden_pickaxe"),7);
                eq(finalStats.value("minecraft:used",family.item()),cycle?1:0);
                try(var startup=SavedWorldStart.openDeclaredForStockPoseStartup(world,runtime.trustedBlockEpoch());
                        var live=TicketedStockWorld.openDeclaredTerrain(startup.storage(),CENTER,2)){
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                    while(!live.poll()){if(System.nanoTime()>deadline)throw new AssertionError("cold cobble FULLs missing");Thread.sleep(1);}
                    eq(live.typedState(target),0);eq(live.typedState(new BlockPos(1,79,1)),base);
                    if(cycle)eq(live.typedState(new BlockPos(5,80,3)),family.placementState(face));
                }
            }
            System.out.println("native last-use "+family.source()+"→same "+family.item()+" UUID→pickup"+(cycle?"→selected recovered slot→one durable placement":"")+": "+(fault?"entity/player cuts and cold recovery":"physical families before native packets")+"; count"+(cycle?0:1)+", native stats exact"+(absent?", existing MCA absent-slot/neighbor exact":"")+(family.orientedSource()?", "+sourceFace+" source → "+face+" face "+VanillaWorldRegistries.v26_4_1().commandText(family.placementState(face)):""));
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void verifyInventory(PlayerSaveFiles files,UUID player,int cobble,DeclaredStockHarvest family)throws Exception{
        var inventory=files.stockInventory().restore(files.load(player).orElseThrow().data());
        eq(inventory.menuSlot(39),null);
        var slots=inventory.snapshot(3).items();
        eq(slots.stream().filter(row->row.stack().item()==StockItemData.id(family.item())).mapToInt(row->row.stack().count()).sum(),cobble);
        eq(slots.stream().filter(row->row.stack().item()==StockItemData.id("minecraft:stone")).mapToInt(row->row.stack().count()).sum(),7);
    }
}
