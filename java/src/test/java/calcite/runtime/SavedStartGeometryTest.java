package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class SavedStartGeometryTest {
    private static final ChunkPos WING=new ChunkPos(0,0),START=new ChunkPos(6,0);
    private static final String VILLAGE="minecraft:village_plains",IGLOO="minecraft:igloo",
            MONUMENT="minecraft:monument",OUTPOST="minecraft:pillager_outpost";
    private static final String HOUSE="minecraft:village/plains/houses/plains_small_house_1";

    public static void main(String[] args)throws Exception {
        String path=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if(path==null)StandaloneSkip.missing("stock structure assets");
        var assets=StructureAssets.open(Path.of(path));
        var root=Files.createTempDirectory("saved-start-box");
        try {
            SavedWorldStartTest.setUp(root);
            var region=root.resolve("dimensions/fixture/deep/region");
            var custom=root.resolve("generated/fixture/structure/custom.nbt");
            Files.createDirectories(custom.getParent());
            try(var out=new GZIPOutputStream(Files.newOutputStream(custom))){
                out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1),
                        "size",new ListTag(3,List.of(new IntTag(4),new IntTag(6),new IntTag(10))),
                        "blocks",new ListTag(10,List.of()),"palette",new ListTag(10,List.of()))))));
            }
            // An unreadable generated override must fall through to the authenticated template.
            var broken=root.resolve("generated/minecraft/structure/village/plains/houses/plains_small_house_1.nbt");
            Files.createDirectories(broken.getParent());Files.write(broken,new byte[]{1,2,3});
            var stock=single(HOUSE);
            var feature=new CompoundTag(Map.of("element_type",new StringTag("minecraft:feature_pool_element"),
                    "feature",new StringTag("minecraft:oak"),"projection",new StringTag("rigid")));
            var empty=new CompoundTag(Map.of("element_type",new StringTag("minecraft:empty_pool_element")));
            var list=new CompoundTag(Map.of("element_type",new StringTag("minecraft:list_pool_element"),
                    "projection",new StringTag("rigid"),"elements",new ListTag(10,List.of(empty,stock,feature))));
            var igloo=template("minecraft:iglu","minecraft:igloo/top",0,70,0,"CLOCKWISE_90");
            var monumentPieces=List.of(piece("minecraft:omb",3,18,3,4,19,4),piece("minecraft:omsimple",200,100,200,209,109,209));
            var mansion=with(template("minecraft:wmp","1x1_a1",40,80,33,"COUNTERCLOCKWISE_90"),"Mi",new StringTag("LEFT_RIGHT"));
            var end=template("minecraft:ecp","base_floor",40,80,33,"CLOCKWISE_180");
            var ship=template("minecraft:shipwreck","minecraft:shipwreck/rightsideup_full",40,80,33,"CLOCKWISE_90");
            var fossil=template("minecraft:nefos","minecraft:nether_fossils/fossil_1",40,80,33,"COUNTERCLOCKWISE_90");
            var ruin=with(template("minecraft:orp","minecraft:underwater_ruin/brick_1",40,80,33,"NONE"),"BiomeType",new StringTag("COLD"));
            var portal=with(with(with(template("minecraft:rupo","minecraft:ruined_portal/portal_1",40,80,33,"NONE"),
                    "Mirror",new StringTag("FRONT_BACK")),"Rotation",new StringTag("CLOCKWISE_90")),"VerticalPlacement",new StringTag("underground"));
            portal=with(portal,"Properties",new CompoundTag(Map.of()));
            var starts=new CompoundTag(Map.of(
                    VILLAGE,start(VILLAGE,List.of(jigsaw(list,7,70,4,"CLOCKWISE_90"),jigsaw(feature,14,70,14,"NONE"))),
                    IGLOO,start(IGLOO,List.of(igloo)),
                    MONUMENT,start(MONUMENT,monumentPieces),
                    OUTPOST,start(OUTPOST,List.of(jigsaw(single("fixture:custom"),13,70,6,"CLOCKWISE_90"),
                            jigsaw(single("fixture:missing"),30,70,5,"NONE"))),
                    "minecraft:mansion",start("minecraft:mansion",List.of(mansion)),
                    "minecraft:end_city",start("minecraft:end_city",List.of(end)),
                    "minecraft:shipwreck",start("minecraft:shipwreck",List.of(ship)),
                    "minecraft:nether_fossil",start("minecraft:nether_fossil",List.of(fossil)),
                    "minecraft:ocean_ruin_cold",start("minecraft:ocean_ruin_cold",List.of(ruin)),
                    "minecraft:ruined_portal",start("minecraft:ruined_portal",List.of(portal))));
            var wingFields=new LinkedHashMap<>(ChunkNbtDocument.createFull(WING,0).tag().children());
            wingFields.put("isLightOn",new ByteTag((byte)1));
            wingFields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(
                    IGLOO,start(IGLOO,List.of(igloo)))),"References",new CompoundTag(Map.of(
                    VILLAGE,new LongArrayTag(new long[]{START.pack()}),
                    IGLOO,new LongArrayTag(new long[]{WING.pack()}),
                    MONUMENT,new LongArrayTag(new long[]{START.pack()}),
                    OUTPOST,new LongArrayTag(new long[]{START.pack()}))))));
            var wing=ChunkNbtDocument.createFull(WING,0).withTag(new CompoundTag(wingFields));
            var startDoc=ChunkNbtDocument.createFull(START,0);
            var startFields=new LinkedHashMap<>(startDoc.tag().children());
            startFields.put("status",new StringTag("minecraft:structure_starts"));
            startFields.put("structures",new CompoundTag(Map.of("starts",starts)));
            try(var file=AnvilRegionFile.open(region,0,0,false)){
                wing.writeTo(file,AnvilCompression.DEFLATE,77);
                startDoc.withTag(new CompoundTag(startFields)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
            byte[] before=Files.readAllBytes(region.resolve(WING.regionFilename()));
            try(var world=SavedWorldStart.open(root);var settingsStream=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                world.bindSavedStructureAssets(assets);
                var settings=(CompoundTag)NbtCodec.readNamed(settingsStream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var ticks=SavedChunkTicks.stockOwner();
                var storage=world.openStockChunkStorage("fixture:deep",(CompoundTag)settings.children().get("data"),
                        ticks,FreshStockLighting::project);
                var unheld=storage.savedStarts(START).orElseThrow();
                // 7x7x7 rotated clockwise about the origin: x=1..7, z=4..10.
                check(unheld.contains(VILLAGE,1,76,10,true)&&unheld.contains(VILLAGE,14,70,14,true)
                        &&!unheld.contains(VILLAGE,8,70,4,true),"stock rotated list/feature boxes");
                // Igloo pivot (3,5) means x=1..8,z=2..8 after clockwise rotation.
                check(unheld.contains(IGLOO,1,70,2,true)&&unheld.contains(IGLOO,8,74,8,true)
                        &&!unheld.contains(IGLOO,0,70,2,true),"igloo loaded pivot");
                check(unheld.contains(MONUMENT,3,39,3,true)&&unheld.contains(MONUMENT,60,61,60,true)
                        &&!unheld.contains(MONUMENT,200,100,200,false),"recreated monument ignores later rooms");
                check(unheld.contains(OUTPOST,4,75,9,true)&&!unheld.contains(OUTPOST,3,70,6,true),"world-generated template sizes");
                check(unheld.contains(OUTPOST,29,69,4,true)&&unheld.contains(OUTPOST,30,70,5,true)
                        &&!unheld.contains(OUTPOST,31,70,5,true),"empty missing template keeps native zero-size box");
                // Corners for every saved template family in native cal_1778.
                box(unheld,"minecraft:mansion",34,80,27,40,87,33);
                box(unheld,"minecraft:end_city",31,80,24,40,83,33);
                box(unheld,"minecraft:shipwreck",32,80,44,59,88,52);
                box(unheld,"minecraft:nether_fossil",40,80,30,44,83,33);
                box(unheld,"minecraft:ocean_ruin_cold",40,80,33,45,86,39);
                box(unheld,"minecraft:ruined_portal",41,80,28,46,89,33);
                var workers=Executors.newSingleThreadExecutor();
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation "+p);},
                        workers,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(WING,new Ticket(Type.PREGEN,33))));
                    level.startWork(WING,true);workers.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(WING,false);
                    check(level.available(WING)&&!level.available(START),"resident wing only");
                    check(level.structureContains(new BlockPos(1,76,10),VILLAGE,true,0)
                            &&level.structureContains(new BlockPos(1,70,2),IGLOO,true,0)
                            &&level.structureContains(new BlockPos(4,75,9),OUTPOST,true,0)
                            &&level.structureContains(new BlockPos(3,39,3),MONUMENT,true,0),"live held and unheld geometry");
                    check(level.full(START).isEmpty()&&level.editable(START).isEmpty(),"query promoted no holder");
                }finally{workers.shutdownNow();}
            }
            check(Arrays.equals(before,Files.readAllBytes(region.resolve(WING.regionFilename()))),"query must not edit Anvil");
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("saved-start geometry: stock and generated templates, rotated pivots, regenerated monument, no generation or Anvil writes");
    }

    private static void box(SavedStructureIndex i,String name,int x,int y,int z,int xx,int yy,int zz){
        check(i.contains(name,x,y,z,true)&&i.contains(name,xx,yy,zz,true)
                &&!i.contains(name,x-1,y,z,true)&&!i.contains(name,x,y-1,z,true)&&!i.contains(name,x,y,z-1,true)
                &&!i.contains(name,xx+1,yy,zz,true)&&!i.contains(name,xx,yy+1,zz,true)&&!i.contains(name,xx,yy,zz+1,true),name);
    }
    private static CompoundTag with(CompoundTag c,String key,Tag val){
        var fields=new LinkedHashMap<>(c.children());fields.put(key,val);return new CompoundTag(fields);
    }
    private static CompoundTag piece(String name,int... box){return new CompoundTag(Map.of("id",new StringTag(name),
            "BB",new IntArrayTag(box),"O",new IntTag(-1),"GD",new IntTag(0)));}
    private static CompoundTag single(String name){return new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
            "location",new StringTag(name),"projection",new StringTag("rigid"),"processors",new StringTag("minecraft:empty")));}
    private static CompoundTag start(String name,List<CompoundTag> pieces){return new CompoundTag(Map.of("id",new StringTag(name),
            "ChunkX",new IntTag(START.x()),"ChunkZ",new IntTag(START.z()),"references",new IntTag(0),
            "Children",new ListTag(10,new ArrayList<Tag>(pieces))));}
    private static CompoundTag jigsaw(CompoundTag element,int x,int y,int z,String rotation){
        var fields=new LinkedHashMap<>(piece("minecraft:jigsaw",0,0,0,1,1,1).children());
        fields.put("pool_element",element);fields.put("rotation",new StringTag(rotation));
        fields.put("PosX",new IntTag(x));fields.put("PosY",new IntTag(y));fields.put("PosZ",new IntTag(z));
        return new CompoundTag(fields);
    }
    private static CompoundTag template(String kind,String name,int x,int y,int z,String rotation){
        var fields=new LinkedHashMap<>(piece(kind,0,0,0,1,1,1).children());
        fields.put("Template",new StringTag(name));fields.put("Rot",new StringTag(rotation));
        fields.put("TPX",new IntTag(x));fields.put("TPY",new IntTag(y));fields.put("TPZ",new IntTag(z));
        return new CompoundTag(fields);
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
