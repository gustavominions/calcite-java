package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/** Exact native current holders, actual stock template save owner and cold FULL. */
public final class StockTrialSpawnerRegistryTest {
    private static final String KIND="minecraft:trial_spawner";
    private static final String BIOME="minecraft:plains";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static void check(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static CompoundTag parsed(String text){
        return (CompoundTag)CommandSnbtPrefix.read(text,0).orElseThrow().value();
    }
    public static void main(String[] args)throws Exception{
        var expected=new ArrayList<String[]>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockTrialSpawnerRegistryTest.class.getResourceAsStream("stock-trial-spawner-native.tsv")),StandardCharsets.UTF_8))){
            for(String row;(row=in.readLine())!=null;)expected.add(row.split("\t",-1));
        }
        var stock=StockTrialSpawnerData.stock();
        byte[] body=stock.nativeRegistry();
        int compiled=0,typed=0,named=0,bad=0;
        var checks=new PacketWriter();
        var templateExpected=new HashMap<String,String[]>();
        for(var row:expected)switch(row[0]){
            case "R" -> {
                var bytes=NbtCodec.writeNetwork(stock.rows().get(row[1]).body());
                check(bytes.length==Integer.parseInt(row[2])&&sha(bytes).equals(row[3]),row[1]+" native body");
                compiled++;
            }
            case "T" -> {
                var decoded=stock.rows().get(row[1]);
                int total=(int)Math.floor(decoded.totalMobs()+decoded.totalAdded()*3f);
                int simultaneous=(int)Math.floor(decoded.simultaneousMobs()+decoded.simultaneousAdded()*3f);
                check(total==Integer.parseInt(row[2])&&simultaneous==Integer.parseInt(row[3])
                        &&decoded.spawns().stream().mapToInt(StockTrialSpawnerData.Spawn::weight).sum()==Integer.parseInt(row[4])
                        &&decoded.loot().stream().mapToInt(StockTrialSpawnerData.Loot::weight).sum()==Integer.parseInt(row[5])
                        &&sha(NbtCodec.writeNetwork(decoded.body())).equals(row[6]),row[1]+" native typed values/defaults");
                typed++;
            }
            case "S" -> {
                CRC32 crc=new CRC32();crc.update(body);
                check(stock.rows().size()==Integer.parseInt(row[1])&&body.length==Integer.parseInt(row[2])
                        &&sha(body).equals(row[3])&&crc.getValue()==Long.parseLong(row[4]),"native registry");
            }
            case "N" -> {
                var got=BlockEntitySaveOracle.run(Map.of("id",KIND,"snbt","{normal_config:\""+row[1]+"\"}","problems",true),
                        registry->Set.of(row[1])); // untrusted/synthetic name set must not broaden stock
                check(got.get("problems").equals(List.of("|"+row[2])),row[1]+" refusal");
                bad++;
            }
            case "P" -> templateExpected.put(row[1]+"/"+row[2],row);
            case "V" -> {
                for(String id:stock.rows().keySet())for(String name:List.of(id,id.substring(10))){
                    var got=BlockEntitySaveOracle.run(Map.of("id",KIND,"snbt","{normal_config:\""+name+"\"}","problems",true));
                    check(got.get("problems").equals(List.of()),name+" detached holder");
                    var fields=parsed((String)got.get("snbt"));
                    check(fields.children().equals(Map.of("normal_config",new StringTag(id))),name+" canonical holder");
                    checks.byteArray(NbtCodec.writeNetwork(fields),1<<20);named++;
                }
                for(var neg:expected)if(neg[0].equals("N")){
                    var got=BlockEntitySaveOracle.run(Map.of("id",KIND,"snbt","{normal_config:\""+neg[1]+"\"}","problems",true));
                    checks.byteArray(NbtCodec.writeNetwork(parsed((String)got.get("snbt"))),1<<20);
                }
                byte[] bytes=checks.toByteArray();
                check(named+bad==Integer.parseInt(row[1])&&bytes.length==Integer.parseInt(row[2])
                        &&sha(bytes).equals(row[3]),"all native named save outputs");
            }
            default -> throw new AssertionError("unknown native record");
        }
        check(compiled==28&&typed==28&&named==56&&bad==2,"complete native trial registry");
        body[0]^=1;
        check(!Arrays.equals(body,stock.nativeRegistry()),"private native registry bytes");
        try{StockTrialSpawnerData.load(Map.of());throw new AssertionError("unverified source admitted");}catch(IOException expectedFailure){}
        var changed=new HashMap<String,Object>();
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockTrialSpawnerRegistryTest.class.getResourceAsStream("stock-trial-spawners-26.4.1.tsv")),StandardCharsets.UTF_8))){
            for(String row;(row=input.readLine())!=null;)if(!row.startsWith("#")){
                String[] parts=row.split("\t",-1);changed.put(parts[0],calcite.data.JsonReader.parseDocument(parts[1]));
            }
        }
        String first=stock.rows().keySet().iterator().next();
        var original=changed.remove(first);
        try{StockTrialSpawnerData.load(changed);throw new AssertionError("missing stock row accepted");}catch(IOException expectedFailure){}
        var mutation=new HashMap<Object,Object>((Map<?,?>)original);
        mutation.put("total_mobs",new calcite.data.JsonReader.NumberToken("99"));
        changed.put(first,mutation);
        try{StockTrialSpawnerData.load(changed);throw new AssertionError("changed stock body accepted");}catch(IOException expectedFailure){}
        String path=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE"),feature=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null||feature==null)calcite.test.StandaloneSkip.missing("stock trial template bundle and facts");
        var bundle=VerifiedVanillaBundle.open(Path.of(path));
        var environment=EnvironmentOracle.open(bundle,false);
        check(environment.entryNames(KIND).equals(stock.rows().keySet()),"actual verified environment holder source");
        byte[] physical=templates(bundle,FeatureFacts.open(Path.of(feature)),stock,templateExpected);
        System.out.printf("stock trial registry: %d/%d native typed rows, %d bytes, %d native names, %d refusals; %d native template rows, cold FULL %d bytes SHA %s%n",
                compiled,typed,stock.nativeRegistry().length,named,bad,templateExpected.size(),physical.length,sha(physical));
    }

    private static byte[] templates(VerifiedVanillaBundle bundle,FeatureFacts facts,StockTrialSpawnerData stock,
                                    Map<String,String[]> expected)throws Exception{
        var ts=StockStructureTemplates.open(bundle);
        var pos=new ChunkPos(0,0);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int row=0;row<9;row++)chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,new int[LEVEL.height()*256],
                new int[256],new int[256],Collections.nCopies(4,List.of()))));
        var region=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42,(x,y,z)->BIOME,null,0,64,false);
        var random=WorldgenRandom.xoroshiro(73);var control=WorldgenRandom.xoroshiro(73);
        int placed=0;
        var saved=new HashMap<FeatureRegion.Pos,Map<String,Tag>>();
        for(String id:stock.rows().keySet())if(id.endsWith("/normal")){
            String name=id.substring(24,id.length()-7);
            if(name.equals("breeze"))name="breeze/breeze";
            var template=ts.template("minecraft:trial_chambers/spawner/"+name);
            int found=0;
            for(var block:template.palettes().getFirst()){
                if(block.data()==null||!new StringTag(KIND).equals(block.data().children().get("id")))continue;
                var fields=BlockEntitySaveOracle.loadTemplateFields(KIND,new HashMap<>(block.data().children()));
                var bytes=NbtCodec.writeNetwork(new CompoundTag(fields));
                var witness=expected.get(id+"/"+found++);
                check(witness!=null&&bytes.length==Integer.parseInt(witness[3])&&sha(bytes).equals(witness[4]),id+" native template saved body "+bytes.length+" "+sha(bytes)+" "+new CompoundTag(fields));
                var at=new FeatureRegion.Pos(placed%16,16,placed/16);
                check(region.set(at,block.state(),0),"existing template block owner");
                region.templateEntity(at,block.state(),block.data(),random);
                saved.put(at,Map.copyOf(fields));placed++;
            }
            check(found>0,id+" stock template has trial body");
        }
        check(placed==expected.size()&&random.nextLong()==control.nextLong(),"template registry cells and RNG");
        var center=region.chunk(0,0);
        var entities=FeatureRegion.blockEntityTags(center);
        check(entities.size()==placed,"physical trial bodies");
        for(var tag:entities){
            var fields=new HashMap<>(tag.children());
            var at=new FeatureRegion.Pos(((IntTag)fields.remove("x")).value(),((IntTag)fields.remove("y")).value(),((IntTag)fields.remove("z")).value());
            check(new StringTag(KIND).equals(fields.remove("id"))&&new ByteTag((byte)0).equals(fields.remove("keepPacked")),"real trial metadata");
            fields.remove("components");check(fields.equals(saved.get(at)),"real saved native trial fields");
        }
        var p=ChunkProperties.vanilla26_4_1();
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,p.biomeCount(),VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag(BIOME)));
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(4,biome));
            var c=region.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,42,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var doc=FreshStockLighting.finishStorage(pos,all,false,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        var folder=Files.createTempDirectory("stock-trial-spawner");
        try{
            try(var mca=AnvilRegionFile.open(folder,0,0,false)){doc.writeTo(mca,AnvilCompression.DEFLATE,123);}
            for(int pass=0;pass<2;pass++)try(var mca=AnvilRegionFile.openReadOnly(folder,0,0)){
                var cold=ChunkNbtDocument.read(mca.read(pos).orElseThrow());
                check(Arrays.equals(cold.bytes(),doc.bytes()),"cold stock trial FULL bytes");
                check(cold.tag().children().get("block_entities").equals(new ListTag(10,new ArrayList<Tag>(entities))),"cold exact trial block entities");
                check(Arrays.equals(SavedTerrainColumns.blocks(cold,LEVEL),center.blocks),"cold actual trial states");
            }
        }finally{try(var paths=Files.walk(folder)){for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        return doc.bytes();
    }
}
