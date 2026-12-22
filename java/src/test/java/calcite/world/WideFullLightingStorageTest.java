package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WideFullLightingStorageTest {
    private static final ChunkPos CENTER=new ChunkPos(-1,2);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int id) { throw new AssertionError("unexpected tick"); }
        public int id(String name) { throw new AssertionError("unexpected tick"); }
    };
    private static final SavedChunkTicks TICKS=new SavedChunkTicks(NAMES,NAMES);

    public static void main(String[] args) throws Exception {
        var stock=GeneratedBlockRegistry.stock();
        int on=stock.names().decode(lamp("minecraft:redstone_lamp",true));
        int off=stock.names().decode(lamp("minecraft:redstone_lamp",false));
        var solid=new ChunkProperties.CustomState(false,false,false,false,true);
        var unlit=new LightStates.CustomState(off,null,null);
        var rows=new ArrayList<GeneratedBlockRegistry.State>();
        for(int id=stock.names().size();id<=70000;id++) {
            var name=switch(id) {
                case 65535 -> lamp("test:lamp",false);
                case 65536 -> lamp("test:lamp",true);
                case 70000 -> lamp("test:bright",true);
                default -> new StringTag("test:state_"+id);
            };
            var light=switch(id) {
                case 65536 -> new LightStates.CustomState(on,null,null);
                case 70000 -> new LightStates.CustomState(on,null,12);
                default -> unlit;
            };
            rows.add(new GeneratedBlockRegistry.State(name,solid,light));
        }
        var registry=GeneratedBlockRegistry.withAppendedStates(rows);
        var neighborhood=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var at:FeatureDependencyPlan.window(CENTER,1)) neighborhood.put(at,column(at,registry));
        var body=neighborhood.get(CENTER).terrain().column();
        body.setBlock(1,8,1,65536); body.setBlock(14,8,14,70000); body.setBlock(14,8,1,65535);
        var expected=List.of(15,0,12);
        if(!List.of(registry.lighting().emission(65536),registry.lighting().emission(65535),
                    registry.lighting().emission(70000)).equals(expected))throw new AssertionError("light facts");

        var folder=Files.createTempDirectory("wide-full-light");
        try {
            for(boolean sky:List.of(false,true)) {
                var saved=FreshStockLighting.finishStorage(CENTER,neighborhood,sky,TICKS,92,registry);
                var dim=new SavedChunkFeed.Dimension(0,1,sky);
                try(var file=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),true)) {
                    saved.document().writeTo(file,AnvilCompression.DEFLATE,11);
                }
                var loaded=SavedChunkFeed.readStored(folder,dim,CENTER,registry).orElseThrow();
                var host=loaded.world();var light=loaded.block().get(1);
                var biomeNames=VanillaWorldRegistries.v26_4_1().biomes();
                var retained=loaded.document().section(0).orElseThrow().palette(RuntimePalette.Kind.NOISE_BIOMES,biomeNames).orElseThrow();
                if(retained.get(3,0,2)!=registry.properties().plainsBiome())throw new AssertionError("missing retained noise biome");
                if(light.get(1,8,1)!=15||light.get(2,8,1)!=14||light.get(14,8,14)!=12||light.get(13,8,14)!=11)
                    throw new AssertionError("full center light or spread differs");
                if(host.block(1,8,1)!=65536 || host.block(14,8,1)!=65535 || host.block(14,8,14)!=70000
                    ||host.height(WorldChunk.Heightmap.OCEAN_FLOOR,14,14)!=9)throw new AssertionError("full center states/heights");
                if(!loaded.document().tag().children().get("LastUpdate").equals(new LongTag(92))
                    ||!(loaded.document().tag().children().get("isLightOn") instanceof ByteTag flag) ||flag.value()!=1)
                    throw new AssertionError("save lost light status or age");
                if(sky && (loaded.sky().size()!=3||loaded.sky().get(1).get(7,15,7)!=15) || !sky&&!loaded.sky().isEmpty())
                    throw new AssertionError("saved sky span or level");
                try { SavedChunkFeed.vanilla(folder,dim,FreshStockLighting::project).read(CENTER); throw new AssertionError("stock feed accepted custom names"); }
                catch(java.io.IOException expectedException) { /* unknown custom names */ }
            }
            Collections.swap(rows,69999-stock.names().size(),70000-stock.names().size());
            var rebound=GeneratedBlockRegistry.withAppendedStates(rows);
            var restarted=SavedChunkFeed.readStored(folder,new SavedChunkFeed.Dimension(0,1,true),CENTER,rebound).orElseThrow();
            if(restarted.world().block(14,8,14)!=69999 || restarted.block().get(1).get(14,8,14)!=12)
                throw new AssertionError("numeric ID leaked to Anvil");
            var near=new ChunkPos(CENTER.x()+1,CENTER.z());
            var original=neighborhood.put(near,column(near,rebound));
            rejects(()->FreshStockLighting.finishStorage(CENTER,neighborhood,false,TICKS,92,registry));
            neighborhood.put(near,original);
            rejects(()->FreshStockLighting.finish(CENTER,neighborhood,false,TICKS,92));
            var factsOnly=new GeneratedBlockRegistry(registry.properties(),registry.names());
            rejects(()->FreshStockLighting.finishStorage(CENTER,neighborhood,false,TICKS,92,factsOnly));
        } finally {
            try(var files=Files.walk(folder)) { for(var file:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file); }
        }
        System.out.println("wide full anvil: custom 0/15/12 lamp states and light spread, sky on/off, remapped reload, no stock send");
    }

    private static FreshStockDecoration.Column column(ChunkPos pos,GeneratedBlockRegistry registry) {
        var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
        var p=registry.properties();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,p.biomeCount(),p.plainsBiome());
        for(var near:FeatureDependencyPlan.window(pos,1)) quarts.put(near,List.of(plains));
        return new FreshStockDecoration.Column(TerrainHandoff.assembleFlat(pos,LEVEL,new int[]{},1,quarts,p),EMPTY);
    }
    private static CompoundTag lamp(String key,boolean lit) {
        return new CompoundTag(Map.of("id",new StringTag(key),"properties",new CompoundTag(Map.of("lit",new StringTag(""+lit)))));
    }
    private static void rejects(Runnable action) {
        try { action.run(); } catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("registry mismatch accepted");
    }
}
