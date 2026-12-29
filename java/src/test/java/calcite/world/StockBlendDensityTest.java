package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Actual saved old edge columns and pinned native ordered density lerp. */
public final class StockBlendDensityTest {
    private static final ChunkPos AT=new ChunkPos(0,0);
    private static final NoiseTerrain.Level WORLD=new NoiseTerrain.Level(-64,384);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),BAMBOO=SurfaceAssets.state("minecraft:bamboo_block"),
            STRIPPED=SurfaceAssets.state("minecraft:stripped_bamboo_block");
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void facts()throws Exception{
        var supplied=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(supplied==null)return;
        var f=FeatureFacts.open(Path.of(supplied));
        var leaves=Set.copyOf(f.resolve("block","#minecraft:leaves"));var logs=Set.copyOf(f.resolve("block","#minecraft:logs"));
        var surface=Set.of("minecraft:podzol","minecraft:gravel","minecraft:grass_block","minecraft:stone",
                "minecraft:coarse_dirt","minecraft:sand","minecraft:red_sand","minecraft:mycelium",
                "minecraft:snow_block","minecraft:terracotta","minecraft:dirt");
        for(int state=0;state<REG.blockStates().size();state++){
            String name=REG.blockName(REG.blockType(state));
            boolean expected=!ChunkProperties.vanilla26_4_1().air(state)&&!leaves.contains(name)&&!logs.contains(name)&&
                    !name.equals("minecraft:brown_mushroom_block")&&!name.equals("minecraft:red_mushroom_block")&&!f.collisionEmpty(state);
            check(LegacyTerrainBlender.groundState(state)==expected&&LegacyTerrainBlender.surfaceState(state)==surface.contains(name),
                    "native stock blend table "+state+" "+name);
        }
        System.out.println("37840 native-pinned ground and surface facts exact (all six bamboo/stripped bamboo axis states)");
    }
    private static ChunkNbtDocument fixture(int mode){
        var doc=ChunkNbtDocument.createFull(AT,-4);
        for(int sy=0;sy<8;sy++){
            var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int y=16*sy+dy;
                int id=mode==0?(y<64?STONE:0):(y==0||y==64?STONE:y<64?((x+z)%2==0?BAMBOO:STRIPPED):0);
                states.set(x,dy,z,id);
            }
            doc=doc.withSection(ChunkSectionNbt.create(sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),states));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(8))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument cold(Path folder,ChunkNbtDocument doc)throws Exception{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
        try(var file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
            var read=ChunkNbtDocument.read(file.read(p).orElseThrow());
            check(Arrays.equals(read.bytes(),doc.bytes()),"cold old source changed");
            return read;
        }
    }
    public static void main(String[] args)throws Exception{
        facts();
        var folder=Files.createTempDirectory("native-weighted-blend");
        var olds=new ArrayList<ChunkNbtDocument>();
        try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                StockBlendDensityTest.class.getResourceAsStream("/calcite/world/stock-blend-density-calx.tsv.gz"))),StandardCharsets.US_ASCII))){
            int checked=0;
            for(int mode=0;mode<2;mode++){
                var saved=cold(folder,fixture(mode));olds.add(saved);
                var blender=new LegacyTerrainBlender.Region(List.of(saved),WORLD).at(AT);
                for(int x=0;x<5;x++)for(int z=0;z<5;z++)for(int y=0;y<17;y++)for(float input:new float[]{-.2f,-.1f,0,.1f,.2f}){
                    String actual=Integer.toUnsignedString(Float.floatToRawIntBits(blender.density(x*4,y*8,z*4,input)));
                    String expected=in.readLine();
                    check(actual.equals(expected),"native weighted density mode="+mode+" @"+x+","+y+","+z+" input "+input+": "+actual+" != "+expected);
                    checked++;
                }
                if(mode==0)check(Float.floatToRawIntBits(blender.density(4,8,4,-.2f))==0,"native cancellation strictly zero");
            }
            check(checked==4250&&in.readLine()==null,"native weighted sample count");
            // Native old_chunk_of does not accept a biome-only section as
            // a source column when its block container is absent.
            var ghost=ChunkNbtDocument.createFull(AT,-4);
            var tags=new LinkedHashMap<>(ghost.tag().children());
            tags.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(2))));
            ghost=ghost.withTag(new CompoundTag(tags));
            int ocean=REG.biomes().decode(new StringTag("minecraft:ocean"));
            var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),
                    new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),ocean));
            ghost=cold(folder,ghost.withSection(section));
            check(SavedTerrainColumns.quarts(ghost,WORLD).get(4).get(0)==ocean,"ordinary proto biome reader changed");
            check("minecraft:plains".equals(new LegacyTerrainBlender.Region(List.of(ghost),WORLD).at(AT).biome(0,0,0)),
                    "native old-chunk biome-only section became a source");
            System.out.println("4250 direct native f32 densities; positive-to-zero cancellation corrected, real bamboo/stripped bamboo ground, 3 cold MCA inputs, biome-only old section ignored");

            var surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");var carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
            if(surface!=null&&carvers!=null){
                var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
                var terrain=new CarverTerrain(SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carvers)),"minecraft:overworld",42,source,null,null);
                var target=new ChunkPos(1,0);var inputs=List.of(olds.getLast());
                var blend=new LegacyTerrainBlender.Region(inputs,WORLD).at(target);
                var generated=terrain.blendedChunk(target.x(),target.z(),WORLD,null,LegacyCarvingFilter.fromDocuments(target,inputs),blend,null);
                var plain=terrain.chunk(target.x(),target.z(),WORLD);int changed=0;
                var doc=ChunkNbtDocument.createFull(target,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("status",new StringTag("minecraft:terrain"));doc=doc.withTag(new CompoundTag(f));
                for(int sy=-4;sy<20;sy++){
                    var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int y=sy*16+dy,state=generated.state(x,y,z);
                        if(state!=plain.state(x,y,z))changed++;
                        states.set(x,dy,z,state);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),states));
                }
                check(changed>0,"ordinary blended carver did not use old ground");
                var restored=SavedTerrainColumns.blocks(cold(folder,doc),WORLD);
                for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(restored[((y+64)<<8)|(z<<4)|x]==generated.state(x,y,z),"cold generated blend");
                System.out.println("ordinary stock blended carver: "+changed+" blocks altered against unblended, all 98304 physical states exact cold");
            }
        }finally{try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
