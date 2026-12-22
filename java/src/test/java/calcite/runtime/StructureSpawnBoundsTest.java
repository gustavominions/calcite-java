package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import calcite.world.SavedStructureIndex;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class StructureSpawnBoundsTest {
    private static class World implements LiveItemEntities.World {
        SavedStructureIndex index;
        List<String> order;
        boolean bricks;
        public java.util.Optional<List<String>> structureReferences(BlockPos p) {
            return java.util.Optional.of(order==null?index.referenceNames():order);
        }
        public boolean netherBricksBelow(BlockPos p) {return bricks;}
        public boolean available(ChunkPos p) { return true; }
        public LiveItemEntities.Move move(Vec3 at,Vec3 velocity) { return new LiveItemEntities.Move(at,velocity,true); }
        public LiveItemEntities.Fluid fluid(Vec3 p) { return LiveItemEntities.Fluid.NONE; }
        public double groundFriction(Vec3 p) { return .6; }
        public int minY() { return -64; }
        public boolean structureContains(BlockPos p,String name,boolean piece,int padding) {
            return index.references(name).contains(0L)&&index.contains(name,p.x(),p.y(),p.z(),piece,padding);
        }
    }

    public static void main(String[] args)throws Exception {
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(jar==null)StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(jar));
        var world=new World();
        var picker=new LiveNaturalSpawning(world,null,settings);
        var fallback=settings.entries("minecraft:plains","monster");
        int n=0;
        for(String key:List.of("pillager_outpost","ancient_city","monument","trial_chambers","swamp_hut","fortress")) {
            String name="minecraft:"+key;
            boolean expanded=key.equals("pillager_outpost")||key.equals("ancient_city");
            var rule=settings.structures().get(name).get("monster");
            var spawns=rule.entries();
            if(rule.padding()!=(expanded?12:0)||spawns.equals(fallback))throw new AssertionError("stock override "+name);
            var raw=ChunkNbtDocument.createFull(new ChunkPos(0,0),0);
            var fields=new HashMap<>(raw.tag().children());
            var piece=new CompoundTag(Map.of("id",new StringTag("msroom"),"BB",new IntArrayTag(new int[]{0,60,0,20,80,20})));
            var start=new CompoundTag(Map.of("Children",new ListTag(10,List.of(piece))));
            fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(name,start)),
                    "References",new CompoundTag(Map.of(name,new LongArrayTag(new long[]{0}))))));
            world.index=raw.withTag(new CompoundTag(fields)).stockStructures();
            for(int axis=0;axis<3;axis++)for(int sign:new int[]{-1,1})for(int distance:new int[]{0,1,11,12,13}) {
                int[] xyz={10,70,10};xyz[axis]+=sign*(10+distance);
                var pos=new BlockPos(xyz[0],xyz[1],xyz[2]);
                var actual=picker.spawnEntries("minecraft:plains","monster",pos);
                if(!actual.equals(distance==0||expanded&&distance<=12?spawns:fallback))
                    throw new AssertionError(name+" at "+pos+" returned "+actual);
                n++;
            }
            if(world.index.contains(name,32,64,10,true,12))throw new AssertionError("piece box expanded");
        }
        precedence(settings,world,picker);
        System.out.printf("%d natural spawn selections across all six stock structure overrides%n",n);
    }

    private static void precedence(StockSpawnSettings settings,World world,LiveNaturalSpawning picker) {
        String fortress="minecraft:fortress",outpost="minecraft:pillager_outpost",city="minecraft:ancient_city";
        var raw=ChunkNbtDocument.createFull(new ChunkPos(0,0),0);
        var fields=new HashMap<>(raw.tag().children());
        var a=new CompoundTag(Map.of("id",new StringTag("msroom"),"BB",new IntArrayTag(new int[]{0,60,0,5,80,20})));
        var b=new CompoundTag(Map.of("id",new StringTag("msroom"),"BB",new IntArrayTag(new int[]{15,60,0,20,80,20})));
        var start=new CompoundTag(Map.of("Children",new ListTag(10,List.of(a,b))));
        var ref=new LongArrayTag(new long[]{0});
        fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(fortress,start,outpost,start,city,start)),
                "References",new CompoundTag(Map.of(outpost,ref,city,ref,fortress,ref)))));
        world.index=raw.withTag(new CompoundTag(fields)).stockStructures();
        if(!world.index.referenceNames().equals(List.of(fortress,city,outpost)))
            throw new AssertionError("saved structure reference iteration order");
        var gap=new BlockPos(10,70,10);
        var cityRule=settings.structures().get(city).get("monster").entries();
        var outpostRule=settings.structures().get(outpost).get("monster").entries();
        if(!picker.spawnEntries("minecraft:plains","monster",gap).equals(cityRule))throw new AssertionError("first eligible reference lost");
        world.order=List.of(outpost,fortress,city);
        if(!picker.spawnEntries("minecraft:plains","monster",gap).equals(outpostRule))throw new AssertionError("reference order not respected");
        world.bricks=true;
        if(!picker.spawnEntries("minecraft:plains","monster",gap).equals(StockSpawnSettings.FORTRESS_ENEMIES))
            throw new AssertionError("fortress gap over nether bricks");
        var outside=new BlockPos(21,70,10);
        if(!picker.spawnEntries("minecraft:plains","monster",outside).equals(outpostRule))throw new AssertionError("fortress bounds widened");
        world.order=List.of(fortress);
        if(!picker.spawnEntries("minecraft:plains","creature",gap).equals(settings.entries("minecraft:plains","creature")))
            throw new AssertionError("fortress affects non-monsters");
        world.bricks=false;
        if(!picker.spawnEntries("minecraft:plains","monster",gap).equals(settings.entries("minecraft:plains","monster")))
            throw new AssertionError("piece gap without bricks");
        if(!picker.spawnEntries("minecraft:plains","monster",new BlockPos(2,70,10))
                .equals(settings.structures().get(fortress).get("monster").entries()))throw new AssertionError("fortress piece");
        world.order=List.of();world.bricks=true;
        if(!picker.spawnEntries("minecraft:plains","monster",gap).equals(settings.entries("minecraft:plains","monster")))
            throw new AssertionError("queried a non-referenced start");
    }
}
