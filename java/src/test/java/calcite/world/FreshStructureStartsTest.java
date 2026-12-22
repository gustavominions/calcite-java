package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FreshStructureStartsTest {
    public static void main(String[] args) throws Exception {
        var center=new ChunkPos(2,-1);
        var piece=new StructureStarts.Piece("minecraft:msroom",new StructureStarts.Box(33,4,-15,39,9,-8),-1,0,Map.of());
        var start=new StructureStarts.Start("minecraft:mineshaft",center.x(),center.z(),List.of(piece));
        var names=new SavedChunkTicks.Names() {
            public int id(String ignored) {throw new AssertionError();}
            public String name(int ignored) {throw new AssertionError();}
        };
        var properties=ChunkProperties.vanilla26_4_1();
        var level=new NoiseTerrain.Level(0,16);
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,properties.biomeCount(),properties.plainsBiome());
        var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var pos:FeatureDependencyPlan.window(center,1)) {
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(pos,1)) quarts.put(neighbor,List.of(plains));
            var terrain=TerrainHandoff.assembleFlat(pos,level,new int[]{1},3L,quarts,properties);
            var starts=StructureStarts.keyedTags(pos.equals(center)?List.of(start):List.of());
            var references=new CompoundTag(Map.of(start.id(),new LongArrayTag(new long[]{center.pack()})));
            var structures=new CompoundTag(Map.of("starts",starts,"References",references));
            columns.put(pos,new FreshStockDecoration.Column(terrain,new SavedChunkTicks.Queues(List.of(),List.of()),structures));
        }
        var storage=FreshStockLighting.finish(center,columns,false,new SavedChunkTicks(names,names),0L).document().bytes();
        var reloaded=ChunkNbtDocument.read(storage);
        var structures=(CompoundTag)reloaded.tag().children().get("structures");
        var starts=(CompoundTag)structures.children().get("starts");
        var fields=((CompoundTag)starts.children().get(start.id())).children();
        assert starts.children().size()==1 && fields.keySet().equals(Set.of("ChunkX","ChunkZ","Children","references"));
        assert fields.get("ChunkX").equals(new IntTag(2)) && fields.get("ChunkZ").equals(new IntTag(-1));
        assert fields.get("references").equals(new IntTag(0));
        var child=(CompoundTag)((ListTag)fields.get("Children")).elements().getFirst();
        assert child.children().get("id").equals(new StringTag(piece.id()));
        assert java.util.Arrays.equals(((IntArrayTag)child.children().get("BB")).value(),new int[]{33,4,-15,39,9,-8});
        var refs=(CompoundTag)structures.children().get("References");
        assert java.util.Arrays.equals(((LongArrayTag)refs.children().get(start.id())).value(),new long[]{center.pack()});
        System.out.println("fresh chunk start keyed once; references and piece id survive save/reload");
    }
}
