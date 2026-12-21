package calcite.world;

import calcite.data.JsonReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.nio.file.Files;

/** Checks every pinned block tag against recursive holder expansion for all states. */
public final class FeatureFactsTagTest {
    public static void main(String[] args) throws Exception {
        String path=System.getProperty("calcite.featureFacts",System.getenv("CALCITE_FEATURE_FACTS"));
        if(path==null) System.exit(77);
        var facts=FeatureFacts.open(Path.of(path));
        List<String> tags;
        // Read the verified export's tag names without exposing mutable production data.
        try(var gzip=new GZIPInputStream(Files.newInputStream(Path.of(path)))) {
            var data=new java.io.DataInputStream(gzip);
            data.skipNBytes(8L+37840L*8);
            var json=SurfaceAssets.map(JsonReader.parseFrame(new String(data.readAllBytes(),StandardCharsets.US_ASCII)));
            tags=SurfaceAssets.map(json.get("block")).keySet().stream().map(Object::toString).sorted().toList();
        }
        var expected=new ArrayList<HashSet<String>>();
        for(String tag:tags) expected.add(new HashSet<>(facts.resolve("block","#"+tag)));
        String[] blocks=new String[37840];
        for(int state=0;state<blocks.length;state++) blocks[state]=FeatureFacts.block(state);
        try(var workers=Executors.newFixedThreadPool(4)) {
            var tasks=new ArrayList<java.util.concurrent.Future<?>>();
            for(int worker=0;worker<4;worker++) {
                final int first=worker;
                tasks.add(workers.submit(()->{
                    for(int i=first;i<tags.size();i+=4) for(int state=0;state<blocks.length;state++) {
                        boolean want=expected.get(i).contains(blocks[state]);
                        if(facts.inBlockTag(state,tags.get(i))!=want)
                            throw new AssertionError(tags.get(i)+" state "+state);
                    }
                    if(facts.inBlockTag(0,"minecraft:missing_tag")) throw new AssertionError("missing tag");
                }));
            }
            for(var task:tasks) task.get();
        }
        System.out.println("FeatureFactsTagTest: "+tags.size()+" tags match recursive expansion for all states");
    }
}
