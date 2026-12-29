package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pinned native edge columns, read cold from physical stock MCA bytes. */
public final class LegacyBlendColumnTest {
    private static final ChunkPos AT=new ChunkPos(0,0);
    private static final NoiseTerrain.Level WORLD=new NoiseTerrain.Level(-64,384);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),WATER=SurfaceAssets.state("minecraft:water");
    private static final int PLAINS=REG.biomes().decode(new StringTag("minecraft:plains")),
                             OCEAN=REG.biomes().decode(new StringTag("minecraft:ocean"));
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static int cx(int i){return i<7?Math.max(0,3-i):Math.min(i-7,4);}
    private static int cz(int i){return i<7?Math.max(0,i-3):4-Math.max(0,i-11);}
    private static int block(int c){return c==4?15:c*4;}
    private static ChunkNbtDocument fixture(int mode){
        var doc=ChunkNbtDocument.createFull(AT,-4);
        var states=new RuntimePalette[24];
        for(int i=0;i<24;i++)states[i]=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var height=new BitStorage(9,256);
        int bottom=mode==4?-80:0,top=mode==4?-48:32;
        for(int i=0;i<16;i++){
            int x=block(cx(i)),z=block(cz(i)),low=mode==4?-64+i%8:5+i,high=mode==4?-52+i%3:20+i%5;
            int wet=mode==4?-55:13;
            for(int y=Math.max(-64,bottom);y<top;y++){
                int state=y<=low||y==high?STONE:y==wet?WATER:0;
                states[(y+64)>>4].set(x,y&15,z,state);
            }
            height.set(z*16+x,low+65);
        }
        for(int i=0;i<24;i++){
            int biome=i==0&&mode==4?OCEAN:PLAINS;
            var sec=ChunkSectionNbt.create(i-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),states[i])
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),biome));
            doc=doc.withSection(sec);
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(bottom>>4),"max_section",new IntTag(top>>4))));
        fields.put("status",new StringTag(mode==3?"minecraft:noise_biomes":mode==1||mode==2?"minecraft:terrain":"minecraft:full"));
        if(mode<=2)fields.put("Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE_WG",new LongArrayTag(mode==2?new long[]{0}:height.words()))));
        if(mode==1)fields.put("retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:spawn"),"has_below_zero_retrogen",new ByteTag((byte)1))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static String bits(float f){return Integer.toUnsignedString(Float.floatToRawIntBits(f));}
    public static void main(String[] args)throws Exception{
        var folder=Files.createTempDirectory("legacy-native-blend-edge");
        var out=new ArrayList<String>();ChunkNbtDocument caller=null;
        try{
            for(int mode=0;mode<5;mode++){
                var doc=fixture(mode);
                try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,71);}
                ChunkNbtDocument saved;
                try(var f=AnvilRegionFile.open(folder,0,0,false)){saved=ChunkNbtDocument.read(f.read(AT).orElseThrow());}
                check(Arrays.equals(saved.bytes(),doc.bytes()),"physical cold MCA changed");
                var blender=new LegacyTerrainBlender.Region(List.of(saved),WORLD).at(AT);
                check(!blender.empty(),"old area not retained");
                int bottom=mode==4?-80:0,top=mode==4?-48:32;
                for(int i=0;i<16;i++){
                    int x=cx(i)*4,z=cz(i)*4;
                    check(blender.alpha(x,z)==0,"old exact edge missing "+mode+"/"+i);
                    var row=new StringBuilder(mode+"|"+i+"|"+bits(blender.offset(x,z)));
                    for(int y=bottom;y<=top;y+=8)row.append("|").append(bits(blender.density(x,y,z,0.17f)));
                    out.add(row.toString());
                }
                if(mode==4)check("minecraft:ocean".equals(blender.biome(0,-20,0)),"old quart below world did not clamp");
                if(mode==1)caller=saved;
            }
            String expected;
            try(var in=LegacyBlendColumnTest.class.getResourceAsStream("/calcite/world/legacy-blend-edge-calx.tsv")){
                expected=new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8).strip();
            }
            var expectedRows=expected.lines().toList();
            for(int i=0;i<out.size();i++)check(out.get(i).equals(expectedRows.get(i)),"native edge differed: "+out.get(i)+" vs "+expectedRows.get(i));
            check(out.size()==80&&expectedRows.size()==80,"native edge count");
            var surfaceAssets=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
            var carverAssets=System.getenv("CALCITE_TEST_CARVER_ASSETS");
            if(surfaceAssets!=null&&carverAssets!=null){
                var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
                var generator=new CarverTerrain(SurfaceAssets.open(Path.of(surfaceAssets)),CarverAssets.open(Path.of(carverAssets)),
                        "minecraft:overworld",12L,source,null,null);
                var generated=generator.retrogen(caller,WORLD,List.of());
                var old=SavedTerrainColumns.blocks(caller,WORLD);
                for(int y=0;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(generated.state(x,y,z)==old[((y+64)<<8)|(z<<4)|x],"actual carver changed old terrain");
                int newStone=0;
                for(int y=-64;y<0;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)if(generated.state(x,y,z)!=0)newStone++;
                check(newStone>0,"actual retrogen did not regenerate below zero");
                System.out.println("actual stock carver retrogen retained 81,920 old blocks and generated "+newStone+" below-zero non-air cells");
            }
            System.out.println("native blender: 80 edge rows (alpha, offset, 400 density values); five cold MCA inputs; primed WG/full/invalid/pre-terrain/world bounds and clamped biome");
        }finally{try(var walk=Files.walk(folder)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
