package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

public final class FreshPoiChangesTest {
    public static void main(String[] args) throws Exception {
        String factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(factsPath==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var facts=FeatureFacts.open(Path.of(factsPath));
        var level=new NoiseTerrain.Level(-16,48);
        var center=new ChunkPos(0,0);
        var near=new ChunkPos(1,0);
        var chunks=new HashMap<ChunkPos,FeatureRegion.Chunk>();
        int home=state(facts,13),meeting=state(facts,14),lodestone=state(facts,18);
        for(var pos:FeatureDependencyPlan.window(center,1)) for(var at:FeatureDependencyPlan.window(pos,1)) {
            int[] blocks=new int[48*256];
            if(at.equals(center))blocks[47*256+15*16+7]=lodestone;
            chunks.put(at,new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,blocks,new int[256],new int[256],
                    List.of(List.of(),List.of(),List.of()))));
        }
        var first=region(center,chunks,facts);
        for(int i=0;i<44;i++)expect(first.set(point(i),i%2==0?home:meeting,16));
        var only=new FeatureRegion.Pos(16,16,15);
        expect(first.set(only,lodestone,16));
        var second=region(near,chunks,facts);
        for(int i=0;i<44;i++) {
            if(i%3==0)expect(second.set(point(i),FeatureRegion.AIR,16));
            else if(i%5==0)expect(second.set(point(i),lodestone,16));
        }
        expect(second.set(only,FeatureRegion.AIR,16));
        // Raw terrain did not produce a WorldGenRegion.setBlock change.
        expect(first.state(new FeatureRegion.Pos(7,31,15))==lodestone);
        var generated=chunks.get(center).savedPois();
        var emptied=chunks.get(near).savedPois();
        expect(generated.size()==1&&generated.get(0).records().size()==29);
        expect(emptied.size()==1&&emptied.get(1).valid()&&emptied.get(1).records().isEmpty());
        var temp=Files.createTempDirectory("calcite-fresh-poi-events");
        try {
            var writer=new GeneratedPoiAnvil(temp);
            expect(writer.initializeIfAbsent(center,-1,3,generated,1,()->{}));
            expect(writer.initializeIfAbsent(near,-1,3,emptied,2,()->{}));
            try(var file=AnvilRegionFile.openReadOnly(temp,0,0)) {
                // Calx faf2c24c Pois.add/remove -> PoiChunk.write in two generation passes.
                exact(file.read(center).orElseThrow(),"1f97f57d9dc8fa7788b728f4ffcfb5524f4a598c1670e07dea5df8ed8da0f4d1");
                exact(file.read(near).orElseThrow(),"613c192b03727ed6dc9b26ffc8bf2159c007041dc8f02e5deb70ad60b152cc3e");
            }
            System.out.println("Fresh POI changes: 29 native-ordered survivors and a valid emptied section across neighbor writes");
        } finally {
            try(var paths=Files.walk(temp)) {
                for(Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static FeatureRegion region(ChunkPos center,HashMap<ChunkPos,FeatureRegion.Chunk> chunks,FeatureFacts facts) {
        return new FeatureRegion(center.x(),center.z(),facts,FeatureDependencyPlan.window(center,1).stream()
                .map(chunks::get).toList(),42,null,null,0,48);
    }

    private static FeatureRegion.Pos point(int at) {
        int k=(at*29)%64;
        return new FeatureRegion.Pos(k%8,(k/8)%4,k/32);
    }

    private static int state(FeatureFacts facts,int type) {
        for(int state=0;state<ChunkProperties.vanilla26_4_1().stateCount();state++)if(facts.poi(state)==type)return state;
        throw new AssertionError("missing stock POI state "+type);
    }

    private static void exact(byte[] bytes,String expected) throws Exception {
        var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!hash.equals(expected))throw new AssertionError(hash+" != "+expected);
    }

    private static void expect(boolean condition) {
        if(!condition)throw new AssertionError("fresh POI change differs");
    }
}
