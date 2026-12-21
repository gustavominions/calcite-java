package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;

public final class HorizontalBiomeHandoffTest {
    public static void main(String[] args) {
        var random=new Random(819228L);
        int registry=ChunkProperties.vanilla26_4_1().biomeCount();
        for(int test=0;test<50;test++){
            var ids=new int[9];
            if(test%5==0)Arrays.fill(ids,test%registry);
            else for(int i=0;i<ids.length;i++)ids[i]=random.nextInt(test%2==0?7:registry);
            int x=test%4==0?-29_999_968:16*random.nextInt(-1024,1024);
            int z=test%7==0?29_999_968:16*random.nextInt(-1024,1024);
            int minY=test%2==0?-64:0,top=minY+(test%3==0?256:48);
            var zoom=BiomeZoom.forSeed(random.nextLong());
            var horizontal=zoom.new HorizontalColumn(x,z,ids);
            BiomeZoom.QuartSource source=(qx,qy,qz)->ids[((qz>>2)-(z>>4)+1)*3+(qx>>2)-(x>>4)+1];
            // Revisit sections out of order as well as using the ascending production order.
            int sectionCount=(top-minY)>>4;
            for(int i=0;i<sectionCount+2;i++){
                int y=i<sectionCount?minY+(i<<4):minY+((i-sectionCount)<<4);
                var reference=new RuntimePalette(RuntimePalette.Kind.BIOMES,registry,ids[4]);
                var compact=new RuntimePalette(RuntimePalette.Kind.BIOMES,registry,ids[4]);
                zoom.fillSection(source,x,y,z,reference);
                horizontal.fillSection(y,compact);
                // Identical unused seed entries, first-observed IDs and non-straddling words.
                if(!Arrays.equals(reference.wire(),compact.wire())
                        ||!Arrays.equals(reference.pack().palette(),compact.pack().palette())
                        ||!Arrays.equals(reference.pack().data(),compact.pack().data()))
                    throw new AssertionError("horizontal palette order or content changed");
            }
        }
        fallback("height",6);
        fallback("storage",6);
        fallback("tall",25);
        System.out.println("HorizontalBiomeHandoffTest: mixed/uniform, signed edges, fallbacks and exact wire/disk palette parity");
    }

    private static void fallback(String mode,int sections) {
        var props=ChunkProperties.vanilla26_4_1();
        int registry=props.biomeCount();
        var center=new ChunkPos(3,-5);
        var level=new NoiseTerrain.Level(-64,sections*16);
        int[] heights=new int[256];
        Arrays.fill(heights,level.minY());
        var marks=java.util.stream.IntStream.range(0,sections).mapToObj(i->List.<Integer>of()).toList();
        var ground=new NoiseTerrain.Chunk(level,new int[sections*4096],heights,heights,marks);
        var neighborhood=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        for(var at:FeatureDependencyPlan.window(center,1)){
            var palettes=new ArrayList<RuntimePalette>();
            for(int i=0;i<sections;i++){
                int id=mode.equals("height")&&i>2?9:5;
                var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry,id);
                if(mode.equals("storage")&&i==2){
                    palette.set(63,12);
                    palette.set(62,13);
                }
                palettes.add(palette);
            }
            neighborhood.put(at,List.copyOf(palettes));
        }
        long seed=-725;
        var zoo=BiomeZoom.forSeed(seed);
        var expected=new WorldChunk(level.minY(),sections,props);
        BiomeZoom.QuartSource sample=(qx,qy,qz)->{
            var at=new ChunkPos(qx>>2,qz>>2);
            int clamped=Math.clamp(qy,level.minY()>>2,(level.topExclusive()>>2)-1);
            return neighborhood.get(at).get((clamped-(level.minY()>>2))>>2).get(qx&3,clamped&3,qz&3);
        };
        for(int i=0;i<sections;i++){
            int y=level.minY()+(i<<4);
            var palette=new RuntimePalette(RuntimePalette.Kind.BIOMES,registry,neighborhood.get(center).get(i).get(0));
            zoo.fillSection(sample,center.x()<<4,y,center.z()<<4,palette);
            expected.restoreSection(y,null,palette);
        }
        var actual=TerrainHandoff.assemble(center,ground,seed,neighborhood).column();
        if(!Arrays.equals(expected.writePacketSections(),actual.writePacketSections()))
            throw new AssertionError("terrain handoff fallback differs for "+mode);
    }
}
