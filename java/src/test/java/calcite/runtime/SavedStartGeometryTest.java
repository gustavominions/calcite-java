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
    private static final ChunkPos WING=new ChunkPos(0,0),START=new ChunkPos(6,0),CANONICAL=new ChunkPos(7,0);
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
            var oldTemplate=root.resolve("generated/fixture/structure/old.nbt");
            try(var out=new GZIPOutputStream(Files.newOutputStream(oldTemplate))){
                out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "DataVersion",new IntTag(99),"size",new ListTag(3,List.of(new IntTag(8),new IntTag(9),new IntTag(10))))))));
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
            // A separate FULL body exercises the persisted representation. Its
            // raw starts have stale boxes, old start id/position and mixed number types.
            var canonicalInput=new LinkedHashMap<>(starts.children());
            var jigsawRows=new ArrayList<CompoundTag>();
            jigsawRows.add(with(with(with(with(jigsaw(list,7,70,4,"CLOCKWISE_90"),
                    "O",new IntTag(-5)),"GD",new FloatTag(-0.5f)),"ground_level_delta",new ShortTag((short)7)),
                    "junctions",new ListTag(10,List.of(new CompoundTag(Map.of("source_x",new DoubleTag(-2.7),
                            "source_ground_y",new ShortTag((short)2),"dest_proj",new StringTag("other")))))));
            jigsawRows.add(jigsaw(feature,14,70,14,"NONE"));
            canonicalInput.put(VILLAGE,start(VILLAGE,jigsawRows));
            canonicalInput.put("minecraft:shipwreck",start("minecraft:shipwreck",List.of(
                    with(with(ship,"isBeached",new DoubleTag(-0.5)),"height_adjusted",new IntTag(256)))));
            canonicalInput.put("minecraft:ruined_portal",start("minecraft:ruined_portal",List.of(with(portal,"Properties",
                    new CompoundTag(Map.of("cold",new FloatTag(0.5f),"mossiness",new DoubleTag(0.2)))))));
            canonicalInput.put(IGLOO,start(IGLOO,List.of(with(igloo,"TPX",new FloatTag(-0.5f)))));
            // An inline processor codec and an old template needing a datafix
            // are not safe canonicalization inputs yet.
            canonicalInput.put("minecraft:trail_ruins",start("minecraft:trail_ruins",List.of(jigsaw(
                    with(stock,"processors",new ListTag(10,List.of())),7,70,4,"NONE"))));
            canonicalInput.put("minecraft:shipwreck_beached",start("minecraft:shipwreck_beached",List.of(
                    template("minecraft:shipwreck","fixture:old",4,80,33,"NONE"))));
            // Unknown registry entry and unsupported monument data must not be lost.
            canonicalInput.put("fixture:unknown",start("fixture:unknown",List.of(igloo)));
            var canonicalDoc=ChunkNbtDocument.createFull(CANONICAL,0);
            var canonicalFields=new LinkedHashMap<>(canonicalDoc.tag().children());
            canonicalFields.put("isLightOn",new ByteTag((byte)1));
            canonicalFields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(canonicalInput),
                    "References",new CompoundTag(Map.of(IGLOO,new LongArrayTag(new long[]{WING.pack()}))))));
            canonicalFields.put("fixture:unrelated",new IntTag(1778));
            canonicalDoc=canonicalDoc.withTag(new CompoundTag(canonicalFields));
            try(var file=AnvilRegionFile.open(region,0,0,false)){
                wing.writeTo(file,AnvilCompression.DEFLATE,77);
                startDoc.withTag(new CompoundTag(startFields)).writeTo(file,AnvilCompression.DEFLATE,77);
                canonicalDoc.writeTo(file,AnvilCompression.DEFLATE,77);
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
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CANONICAL,new Ticket(Type.PREGEN,33))));
                    level.startWork(CANONICAL,true);workers.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(CANONICAL,false);
                    var held=level.full(CANONICAL).orElseThrow().document();
                    checkCanonical(held,canonicalInput);
                    check(Arrays.equals(before,Files.readAllBytes(region.resolve(WING.regionFilename()))),"read must not edit Anvil");
                    var live=new LivePlayWorld(level,false,ignored->{});
                    var reg=VanillaWorldRegistries.v26_4_1().blockStates();
                    var edit=new BlockPos(CANONICAL.x()*16+8,15,8);
                    check(live.replace(edit,reg.decode(new StringTag("minecraft:stone"))).isPresent(),"first real save rejected original-byte comparison");
                    check(live.replace(edit,reg.decode(new StringTag("minecraft:glass"))).isPresent(),"second real save rejected canonical-source comparison");
                    try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
                        var reopened=ChunkNbtDocument.readFrom(file,CANONICAL).orElseThrow();
                        checkCanonical(reopened,canonicalInput);
                        check(reopened.tag().children().get("fixture:unrelated").equals(new IntTag(1778)),"unrelated root metadata");
                        check(reopened.tag().children().get("structures").equals(held.tag().children().get("structures")),"canonical structure not durable");
                        check(Arrays.equals(wing.bytes(),ChunkNbtDocument.readFrom(file,WING).orElseThrow().bytes()),"other chunk was rewritten");
                        check(Arrays.equals(startDoc.withTag(new CompoundTag(startFields)).bytes(),
                                ChunkNbtDocument.readFrom(file,START).orElseThrow().bytes()),"unheld proto was rewritten");
                    }
                }finally{workers.shutdownNow();}
            }
            // A fresh owner sees the canonical bytes without another write or
            // a generator, including the latest template resolution context.
            byte[] after=Files.readAllBytes(region.resolve(WING.regionFilename()));
            try(var reopened=SavedWorldStart.open(root);var settingsStream=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                reopened.bindSavedStructureAssets(assets);
                var settings=(CompoundTag)NbtCodec.readNamed(settingsStream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var disk=reopened.openStockChunkStorage("fixture:deep",(CompoundTag)settings.children().get("data"),
                        SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var held=disk.load(CANONICAL).orElseThrow().document();
                checkCanonical(held,canonicalInput);
                try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
                    check(Arrays.equals(held.bytes(),ChunkNbtDocument.readFrom(file,CANONICAL).orElseThrow().bytes()),
                            "canonical reload changed already canonical content");
                }
            }
            check(Arrays.equals(after,Files.readAllBytes(region.resolve(WING.regionFilename()))),"canonical reopen wrote region");
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("saved-start geometry and canonical NBT: stock/custom templates, no generation or read writes, typed pieces durable after two edits");
    }

    private static void checkCanonical(ChunkNbtDocument document,Map<String,Tag> original){
        var structures=(CompoundTag)document.tag().children().get("structures");
        var starts=((CompoundTag)structures.children().get("starts")).children();
        check(starts.get("fixture:unknown").equals(original.get("fixture:unknown"))
                &&starts.get("minecraft:trail_ruins").equals(original.get("minecraft:trail_ruins"))
                &&starts.get("minecraft:shipwreck_beached").equals(original.get("minecraft:shipwreck_beached")),
                "unresolved starts altered");
        var monument=canonical(startFields(starts,MONUMENT));
        check(monument.size()==1,"monument rooms were not rebuilt");
        expectBox(monument.getFirst(),3,39,3,60,61,60);
        var random=new Random(42);
        long xSeed=random.nextLong(),zSeed=random.nextLong();
        random.setSeed(START.x()*xSeed^START.z()*zSeed^42L);
        check(new IntTag((random.nextInt(4)+2)&3).equals(monument.getFirst().children().get("O"))
                &&new IntTag(0).equals(monument.getFirst().children().get("GD")),"monument orientation from saved coordinates");
        var references=(CompoundTag)structures.children().get("References");
        check(references.children().get(IGLOO).equals(new LongArrayTag(new long[]{WING.pack()})),"references changed");
        var vill=canonical(startFields(starts,VILLAGE));
        var jigsaw=vill.getFirst().children();
        expectBox(vill.getFirst(),1,70,4,7,76,10);
        expectBox(vill.get(1),14,70,14,14,70,14);
        check(new IntTag(1).equals(jigsaw.get("O"))&&new IntTag(-1).equals(jigsaw.get("GD"))
                &&new IntTag(7).equals(jigsaw.get("ground_level_delta")),"jigsaw typed fields");
        var row=(CompoundTag)((ListTag)jigsaw.get("junctions")).elements().getFirst();
        check(row.children().equals(Map.of("source_x",new IntTag(-2),"source_ground_y",new IntTag(2),"source_z",new IntTag(0),
                "delta_y",new IntTag(0),"dest_proj",new StringTag("terrain_matching"))),"junction codec fields");
        var outpost=canonical(startFields(starts,OUTPOST));
        expectBox(outpost.getFirst(),4,70,6,13,75,9);
        expectBox(outpost.get(1),29,69,4,30,70,5);
        templateBox(starts,IGLOO,0,70,2,7,74,8);
        templateBox(starts,"minecraft:mansion",34,80,27,40,87,33);
        templateBox(starts,"minecraft:end_city",31,80,24,40,83,33);
        var ship=templateBox(starts,"minecraft:shipwreck",32,80,44,59,88,52);
        check(new ByteTag((byte)1).equals(ship.children().get("isBeached"))
                &&new ByteTag((byte)0).equals(ship.children().get("height_adjusted")),"template numeric byteValue flags");
        templateBox(starts,"minecraft:nether_fossil",40,80,30,44,83,33);
        templateBox(starts,"minecraft:ocean_ruin_cold",40,80,33,45,86,39);
        var portal=templateBox(starts,"minecraft:ruined_portal",41,80,28,46,89,33);
        var props=(CompoundTag)portal.children().get("Properties");
        check(props.children().equals(Map.of("cold",new ByteTag((byte)1),"mossiness",new FloatTag(0.2f),
                "air_pocket",new ByteTag((byte)0),"overgrown",new ByteTag((byte)0),"vines",new ByteTag((byte)0),
                "replace_with_blackstone",new ByteTag((byte)0))),"portal codec booleans and defaults");
    }
    private static Map<String,Tag> startFields(Map<String,Tag> starts,String name){
        return ((CompoundTag)starts.get(name)).children();
    }
    private static List<CompoundTag> canonical(Map<String,Tag> start){
        check(start.keySet().equals(Set.of("ChunkX","ChunkZ","references","Children"))
                &&new IntTag(CANONICAL.x()).equals(start.get("ChunkX"))&&new IntTag(CANONICAL.z()).equals(start.get("ChunkZ")),
                "start coordinates/id not canonical: "+start);
        return ((ListTag)start.get("Children")).elements().stream().map(t->(CompoundTag)t).toList();
    }
    private static void expectBox(CompoundTag piece,int... box){
        check(new IntArrayTag(box).equals(piece.children().get("BB")),"canonical bounding box "+piece);
    }
    private static CompoundTag templateBox(Map<String,Tag> starts,String name,int... box){
        var piece=canonical(startFields(starts,name)).getFirst();expectBox(piece,box);
        check(new IntTag(2).equals(piece.children().get("O")),"template must face north "+name);
        return piece;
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
