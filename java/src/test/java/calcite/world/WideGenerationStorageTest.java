package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WideGenerationStorageTest {
    public static void main(String[] args) throws Exception {
        var stock=GeneratedBlockRegistry.stock(); int first=stock.names().size();
        var solid=new ChunkProperties.CustomState(false,false,false,false,true);
        var ordered=new ArrayList<GeneratedBlockRegistry.State>();
        for(int id=first;id<=70000;id++) {
            Tag name=id<69700 ? new StringTag("test:state_"+id) : new CompoundTag(Map.of("id",new StringTag("test:vein"),
                    "properties",new CompoundTag(Map.of("grade",new StringTag(""+(id-69700))))));
            ordered.add(new GeneratedBlockRegistry.State(name,solid));
        }
        var registered=GeneratedBlockRegistry.withAppendedStates(ordered);
        var level=new NoiseTerrain.Level(-16,32); var pos=new ChunkPos(-1,2);
        var base=FlatTerrain.registeredColumn(level,new int[]{65535,65536,70000},registered.properties());
        var region=new FeatureRegion.Chunk(base);
        for(int i=0;i<4096;i++) region.store(new FeatureRegion.Pos(i&15,i>>8,(i>>4)&15),69700+(i%301));
        var neighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
        int biomeCount=registered.properties().biomeCount();
        for(var near:FeatureDependencyPlan.window(pos,1)) {
            var q1=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomeCount,2);
            var q2=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomeCount,3);
            q1.set(2,1,0,4); neighborhood.put(near,List.of(q1,q2));
        }
        var terrain=FeatureRegion.handoff(pos,region,123,neighborhood).terrain();
        var doc=ChunkNbtDocument.createFull(pos,-1);
        var fields=new LinkedHashMap<String,Tag>(doc.tag().children()); fields.put("status",new StringTag("minecraft:features"));
        doc=doc.withTag(new CompoundTag(fields));
        doc=doc.withSection(terrain.storageSection(-1,registered,true)).withSection(terrain.storageSection(0,registered,true));
        var stored=doc.section(0).orElseThrow();
        var names=(ListTag)((CompoundTag)stored.tag().children().get("block_states")).children().get("palette");
        if(names.elements().size()!=301||!names.elements().contains(registered.names().encode(70000)))
            throw new AssertionError("wide disk palette is not named");
        var dir=Files.createTempDirectory("wide-generation-section");
        try {
            try(var file=AnvilRegionFile.open(dir,-1,0,true)) { doc.writeTo(file,AnvilCompression.DEFLATE,912); }
            ChunkNbtDocument loaded;
            try(var file=AnvilRegionFile.openReadOnly(dir,-1,0)) { loaded=ChunkNbtDocument.readFrom(file,pos).orElseThrow(); }
            if(loaded.tag().children().containsKey("isLightOn")||!loaded.status().orElseThrow().equals("minecraft:features"))
                throw new AssertionError("unexpected finished status");
            var live=registered.readTerrain(loaded,level);
            if(!live.wide||live.properties!=registered.properties())throw new AssertionError("lost registry");
            var reused=new FeatureRegion.Chunk(live);
            for(int y=-16;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                int expected=y<0?(y==-16?65535:y==-15?65536:y==-14?70000:0):69700+(((y<<8)|(z<<4)|x)%301);
                if(reused.state(new FeatureRegion.Pos(x,y,z))!=expected ||
                        terrain.column().block(x,y,z)!=expected)throw new AssertionError("wide section data "+x+","+y+","+z);
            }
            if(live.oceanFloor(3,14)!=16 || live.worldSurface(14,3)!=16)throw new AssertionError("neighbor heights");
            var quarts=SavedTerrainColumns.quarts(loaded,level);
            if(quarts.get(0).get(2,1,0)!=4||quarts.get(1).get(1,1,2)!=3)throw new AssertionError("saved quarts");
            Collections.swap(ordered,70000-first,69999-first);
            var reordered=GeneratedBlockRegistry.withAppendedStates(ordered);
            if(reordered.readTerrain(loaded,level).state(0,-14,0)!=69999)throw new AssertionError("IDs were saved, not names");
            refuses(()->stock.readTerrain(loaded,level)); refuses(()->terrain.storageSection(0,reordered,false));
            refuses(()->GeneratedBlockRegistry.withAppendedStates(List.of(ordered.get(0),ordered.get(0))));
            refuses(()->GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(new StringTag("minecraft:air"),solid))));
        } finally {
            try(var paths=Files.walk(dir)) { for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path); }
        }
        System.out.println("wide generation storage: 8192 cells, 301 named states in one section, reordered registry and reopened anvil");
    }
    private static void refuses(Runnable call) {
        try { call.run(); } catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("expected registry refusal");
    }
}
