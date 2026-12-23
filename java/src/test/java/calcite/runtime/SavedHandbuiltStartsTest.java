package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

public final class SavedHandbuiltStartsTest {
    private static final String DIM="fixture:deep";
    private static final ChunkPos HAND=new ChunkPos(96,96);
    private static final String MONUMENT="minecraft:monument";
    private static final IntArrayTag INVERTED=new IntArrayTag(new int[]{5,10,-1,1,8,-3});
    private static final IntArrayTag NORMAL=new IntArrayTag(new int[]{1,8,-3,5,10,-1});

    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if(path==null)StandaloneSkip.missing("stock structure assets");
        var assets=StructureAssets.open(Path.of(path));
        var root=Files.createTempDirectory("saved-handbuilt-starts");
        try {
            SavedWorldStartTest.setUp(root);
            Path dir=root.resolve("dimensions/fixture/deep/region");
            var pieces=handbuilt();
            var source=new LinkedHashMap<String,Tag>();var expected=new LinkedHashMap<String,Tag>();
            for(var entry:pieces.entrySet()){
                source.put(entry.getKey(),start(new ChunkPos(11,-4),entry.getValue().stream().map(Case::raw).toList()));
                expected.put(entry.getKey(),canonicalStart(HAND,2,entry.getValue().stream().map(Case::expected).toList()));
            }
            var opaque=start(HAND,List.of(rawPiece("fixture:opaque",Map.of())));
            source.put("minecraft:trail_ruins",opaque);expected.put("minecraft:trail_ruins",opaque);
            var fixtures=new LinkedHashMap<ChunkPos,Map<String,Tag>>();
            fixtures.put(HAND,expected);write(dir,body(HAND,source));
            for(int i=0;i<24;i++){
                var at=new ChunkPos(i*37-400,91-i*53);
                // A start can name its old coordinates; native draws before rewriting them.
                var saved=i==23?new ChunkPos(at.x()-17,at.z()+3):at;
                int o=i==0?1:-1;
                var original=monument(at,saved,o);
                write(dir,original);
                fixtures.put(at,Map.of(MONUMENT,monumentExpected(at,saved,o)));
            }
            var originalFiles=files(dir);
            try(var world=SavedWorldStart.open(root)){
                var storage=storage(world,root,assets);
                for(var entry:fixtures.entrySet()){
                    var doc=storage.load(entry.getKey()).orElseThrow().document();
                    check(starts(doc).equals(entry.getValue()),"canonical starts "+entry.getKey()+": "+starts(doc));
                }
                check(files(dir).equals(originalFiles),"stock structure load wrote Anvil");
                for(var entry:fixtures.entrySet()){
                    var at=entry.getKey();
                    var held=storage.load(at).orElseThrow().document();
                    var fields=new LinkedHashMap<>(held.tag().children());
                    fields.put("LastUpdate",new LongTag(1778));
                    storage.save(at,held,held.withTag(new CompoundTag(fields)),new AtomicBoolean(true));
                    check(starts(read(dir,at)).equals(entry.getValue()),"canonical save "+at);
                }
            }
            try(var world=SavedWorldStart.open(root)){
                var storage=storage(world,root,assets);
                for(var entry:fixtures.entrySet()){
                    var held=storage.load(entry.getKey()).orElseThrow().document();
                    check(starts(held).equals(entry.getValue())&&new LongTag(1778).equals(held.tag().children().get("LastUpdate")),
                            "fresh owner canonical save "+entry.getKey());
                    check(Arrays.equals(held.bytes(),read(dir,entry.getKey()).bytes()),"reload changed already canonical data");
                }
            }
            // Only a dummy path marker in this disposable fixture. This is not a
            // real secret and the saved-start loader checks presence, never contents.
            Path guarded=Files.createDirectories(root.resolve("data/calcite")).resolve("worldgen_secret.dat");
            Files.createFile(guarded);
            var unknown=new ChunkPos(160,160);var explicit=new ChunkPos(161,160);
            var old=monument(unknown,unknown,-1);write(dir,old);
            write(dir,monument(explicit,explicit,1));
            try(var world=SavedWorldStart.open(root)){
                var storage=storage(world,root,assets);
                check(starts(storage.load(unknown).orElseThrow().document()).equals(starts(old)),"keyed draw was fabricated");
                check(starts(storage.load(explicit).orElseThrow().document()).equals(Map.of(MONUMENT,monumentExpected(explicit,explicit,1))),
                        "explicit direction need not draw a seed");
                check(Files.size(guarded)==0,"guard file was changed");
            }
            System.out.println("hand-built starts: "+pieces.values().stream().mapToInt(List::size).sum()+
                    " typed pieces, 24 stock monuments incl old coords, real Anvil saves/reopen, keyed draw refused");
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
            }
        }
    }

    private record Case(CompoundTag raw,CompoundTag expected){}
    private static Map<String,List<Case>> handbuilt(){
        var out=new LinkedHashMap<String,List<Case>>();
        var corridor=pair("mscorridor",Map.of("MST",new IntTag(2),"hr",new IntTag(256),"sc",new DoubleTag(-0.1),"Num",new FloatTag(3.8f)),
                Map.of("MST",new IntTag(0),"hr",flag(false),"sc",flag(true),"hps",flag(false),"Num",new IntTag(3)));
        var crossing=pair("mscrossing",Map.of("MST",new ByteTag((byte)1),"tf",new FloatTag(0.5f),"D",new ShortTag((short)-7)),
                Map.of("MST",new IntTag(1),"tf",flag(false),"D",new ByteTag((byte)3)));
        var room=pair("msroom",Map.of("Entrances",new ListTag(11,List.of(INVERTED,new IntArrayTag(new int[]{2,3})))),
                Map.of("MST",new IntTag(0),"Entrances",new ListTag(11,List.of(NORMAL))));
        out.put("minecraft:mineshaft",List.of(corridor,crossing,room,pair("msstairs",Map.of(),Map.of("MST",new IntTag(0)))));
        out.put("minecraft:fortress",List.of(
                pair("nebef",Map.of("Seed",new LongTag(4294967298L)),Map.of("Seed",new IntTag(2))),
                pair("nesclt",Map.of("Chest",new IntTag(1)),Map.of("Chest",flag(true))),
                pair("nescrt",Map.of(),Map.of("Chest",flag(false))),
                pair("nemt",Map.of("Mob",new ShortTag((short)1)),Map.of("Mob",flag(true))),
                pair("nebcr",Map.of(),Map.of())));
        out.put("minecraft:stronghold",List.of(
                door("shcc",Map.of("Chest",new IntTag(1)),Map.of("Chest",flag(true))),
                door("shpr",Map.of(),Map.of("Mob",flag(false))),
                door("shfc",Map.of("Steps",new FloatTag(-0.5f)),Map.of("Steps",new IntTag(-1))),
                door("sh5c",Map.of("leftLow",new ByteTag((byte)1)),Map.of("leftLow",flag(true),"leftHigh",flag(false),"rightLow",flag(false),"rightHigh",flag(false))),
                door("shli",Map.of(),Map.of("Tall",flag(false))),
                door("shrc",Map.of("Type",new ShortTag((short)3)),Map.of("Type",new IntTag(3))),
                door("shsd",Map.of(),Map.of("Source",flag(false))),
                door("shstart",Map.of("Source",new IntTag(256)),Map.of("Source",flag(false))),
                door("shs",Map.of("Right",new IntTag(1)),Map.of("Left",flag(false),"Right",flag(true))),
                door("shlt",Map.of(),Map.of())));
        out.put("minecraft:buried_treasure",List.of(pair("btp",Map.of("ignored",new IntTag(77)),Map.of())));
        out.put("minecraft:desert_pyramid",List.of(scattered("tedp","hasPlacedChest0","hasPlacedChest1","hasPlacedChest2","hasPlacedChest3")));
        out.put("minecraft:jungle_pyramid",List.of(scattered("tejp","placedMainChest","placedHiddenChest","placedTrap1","placedTrap2")));
        out.put("minecraft:swamp_hut",List.of(scattered("tesh","Witch","Cat")));
        return out;
    }
    private static Case scattered(String kind,String... flags){
        var raw=new LinkedHashMap<String,Tag>();raw.put("Width",new ShortTag((short)8));raw.put("Height",new FloatTag(-0.5f));
        raw.put(flags[0],new IntTag(1));
        var expected=new LinkedHashMap<String,Tag>();expected.put("Width",new IntTag(8));expected.put("Height",new IntTag(-1));
        expected.put("Depth",new IntTag(0));expected.put("HPos",new IntTag(0));
        for(int i=0;i<flags.length;i++)expected.put(flags[i],flag(i==0));
        return pair(kind,raw,expected);
    }
    private static Case door(String kind,Map<String,Tag> raw,Map<String,Tag> expected){
        return pair(kind,with(raw,"EntryDoor",new StringTag("IRON_DOOR")),with(expected,"EntryDoor",new StringTag("IRON_DOOR")));
    }
    private static Map<String,Tag> with(Map<String,Tag> base,String key,Tag value){
        var out=new LinkedHashMap<>(base);out.put(key,value);return out;
    }
    private static ByteTag flag(boolean value){return new ByteTag((byte)(value?1:0));}
    private static Case pair(String kind,Map<String,Tag> raw,Map<String,Tag> expected){
        var fields=basePiece("minecraft:"+kind,NORMAL,1,-1);fields.putAll(expected);
        return new Case(rawPiece("minecraft:"+kind,raw),new CompoundTag(fields));
    }
    private static CompoundTag rawPiece(String kind,Map<String,Tag> raw){
        var fields=basePiece(kind,INVERTED,-5,0);fields.put("GD",new DoubleTag(-0.5));
        fields.put("fixture:discard",new IntTag(77));fields.putAll(raw);
        return new CompoundTag(fields);
    }
    private static LinkedHashMap<String,Tag> basePiece(String kind,IntArrayTag box,int o,int depth){
        return new LinkedHashMap<>(Map.of("id",new StringTag(kind),"BB",box,"O",new IntTag(o),"GD",new IntTag(depth)));
    }
    private static CompoundTag start(ChunkPos saved,List<CompoundTag> pieces){
        var fields=new LinkedHashMap<>(canonicalStart(saved,2,pieces).children());
        fields.put("id",new StringTag("obsolete"));
        fields.put("references",new FloatTag(2.9f));
        return new CompoundTag(fields);
    }
    private static CompoundTag canonicalStart(ChunkPos at,int refs,List<CompoundTag> pieces){
        return new CompoundTag(Map.of("ChunkX",new IntTag(at.x()),"ChunkZ",new IntTag(at.z()),"references",new IntTag(refs),
                "Children",new ListTag(10,new ArrayList<Tag>(pieces))));
    }
    private static ChunkNbtDocument body(ChunkPos at,Map<String,Tag> starts){
        var doc=ChunkNbtDocument.createFull(at,0);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",flag(true));fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(starts))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument monument(ChunkPos at,ChunkPos saved,int o){
        var first=new CompoundTag(basePiece("minecraft:omb",new IntArrayTag(new int[]{at.x()*16,39,at.z()*16,at.x()*16+57,61,at.z()*16+57}),o,0));
        var room=new CompoundTag(basePiece("minecraft:omsimple",new IntArrayTag(new int[]{120,40,200,127,43,207}),0,1));
        return body(at,Map.of(MONUMENT,start(saved,List.of(first,room))));
    }
    private static CompoundTag monumentExpected(ChunkPos at,ChunkPos saved,int o){
        if(o==-1){
            // Independent java.util.Random equivalent of native LegacyRandom and seed_start.
            var r=new Random(42);long x=r.nextLong(),z=r.nextLong();r.setSeed(saved.x()*x^saved.z()*z^42L);
            o=(r.nextInt(4)+2)&3;
        }
        return canonicalStart(at,2,List.of(new CompoundTag(basePiece("minecraft:omb",new IntArrayTag(
                new int[]{at.x()*16,39,at.z()*16,at.x()*16+57,61,at.z()*16+57}),o,0))));
    }
    private static TicketedStockChunks.Storage storage(SavedWorldStart world,Path root,StructureAssets assets)throws Exception{
        world.bindSavedStructureAssets(assets);
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var settings=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            return world.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        }
    }
    private static Map<String,Tag> starts(ChunkNbtDocument doc){
        return ((CompoundTag)((CompoundTag)doc.tag().children().get("structures")).children().get("starts")).children();
    }
    private static void write(Path dir,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    private static ChunkNbtDocument read(Path dir,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(file,at).orElseThrow();}
    }
    private static Map<Path,String> files(Path dir)throws IOException{
        var out=new HashMap<Path,String>();try(var paths=Files.list(dir)){
            for(var p:paths.toList())out.put(p,HexFormat.of().formatHex(hash(Files.readAllBytes(p))));
        }
        return out;
    }
    private static byte[] hash(byte[] bytes){
        try{return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
