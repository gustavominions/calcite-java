package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.util.*;

/** The first bounded NoiseBasedChunkGenerator original-mob lane. The
 * worker owns only immutable decisions, never global constructor IDs or
 * entity-map state. Unknown placement geometry or selected species declines
 * the entire pack rather than consuming a guessed regional RNG stream.
 */
final class StockGenerationFarm {
    record Animal(String type,Vec3 position,float yaw,StockFarmSpawn traits){}
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int GRASS=REG.blockTypeId("minecraft:grass_block");
    private static final int MYCELIUM=REG.blockTypeId("minecraft:mycelium");
    private static final Set<Integer> AIR=Set.of(REG.blockTypeId("minecraft:air"),
            REG.blockTypeId("minecraft:cave_air"),REG.blockTypeId("minecraft:void_air"));
    static Optional<List<Animal>> plan(long seed,StockSpawnSettings settings,ChunkPos at,WorldChunk world){
        int top=world.maxYExclusive()-1;
        String corner=biome(world,0,top,0);
        if(!settings.defaultGenerationProbability("minecraft:overworld",corner))return Optional.empty();
        var entries=settings.entries(corner,"creature");
        if(entries.isEmpty())return Optional.of(List.of());
        int total=entries.stream().mapToInt(StockSpawnSettings.Entry::weight).sum();
        int xo=at.x()*16,zo=at.z()*16;
        var selection=new WorldgenRandom(new WorldgenRandom.Legacy(0));
        selection.setDecorationSeed(seed,xo,zo);
        var regional=new WorldgenRandom.Xoroshiro(seed).forkPositional()
                .fromHashOf("minecraft:worldgen_region_random").forkPositional().at(xo,0,zo);
        var region=new java.util.random.RandomGenerator(){
            @Override public int nextInt(int bound){return regional.nextInt(bound);}
            @Override public long nextLong(){return regional.nextLong();}
            @Override public float nextFloat(){return regional.nextFloat();}
            @Override public double nextDouble(){return regional.nextDouble();}
        };
        var animals=new ArrayList<Animal>();
        while(selection.nextFloat()<.1f){
            int pick=selection.nextInt(total);
            StockSpawnSettings.Entry selected=null;
            for(var e:entries){pick-=e.weight();if(pick<0){selected=e;break;}}
            if(selected==null)throw new IllegalStateException("invalid pinned creature weights");
            String type=selected.type();
            float half;
            switch(type){
                case "minecraft:cow","minecraft:mooshroom" -> {half=.45f;}
                case "minecraft:pig" -> {half=.45f;}
                case "minecraft:sheep" -> {half=.45f;}
                case "minecraft:chicken" -> {half=.2f;}
                default -> {return Optional.empty();}
            }
            int count=selected.uniform()?selected.min()+selection.nextInt(selected.max()-selected.min()+1):selected.min();
            int x=selection.nextInt(16),z=selection.nextInt(16),startX=x,startZ=z;
            int group=0;
            for(int i=0;i<count;i++){
                // For this positive lane all individual members must be
                // on a grass/mycelium full top and entirely open to the sky.
                int y=world.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z);
                int floor=type.equals("minecraft:mooshroom")?MYCELIUM:GRASS;
                if(y<=world.minY()||y+1>top||REG.blockType(world.block(x,y-1,z))!=floor
                        ||!ResidentSpawnPosition.allows(type,world.block(x,y-1,z),world.block(x,y,z),world.block(x,y+1,z)))return Optional.empty();
                double width=half*2.0f;
                double fx=Math.max(width,Math.min(x,16-width)),fz=Math.max(width,Math.min(z,16-width));
                int bx=(int)Math.floor(fx),bz=(int)Math.floor(fz);
                if(REG.blockType(world.block(bx,y-1,bz))!=floor)return Optional.empty();
                // Exact no-block/no-fluid box plus open sky proves brightness 15.
                for(int dz=(int)Math.floor(fz-half);dz<Math.ceil(fz+half);dz++)
                    for(int dx=(int)Math.floor(fx-half);dx<Math.ceil(fx+half);dx++)
                        for(int by=y;by<=top;by++)
                            if(!AIR.contains(REG.blockType(world.block(dx,by,dz))))return Optional.empty();
                float yaw=selection.nextFloat()*360.0f;
                animals.add(new Animal(type,new Vec3(xo+fx,y,zo+fz),yaw,StockFarmSpawn.draw(type,biome(world,bx,y,bz),group++,region)));
                x+=selection.nextInt(5)-selection.nextInt(5);z+=selection.nextInt(5)-selection.nextInt(5);
                while(x<0||x>=16||z<0||z>=16){
                    x=startX+selection.nextInt(5)-selection.nextInt(5);
                    z=startZ+selection.nextInt(5)-selection.nextInt(5);
                }
            }
        }
        return Optional.of(List.copyOf(animals));
    }
    private static String biome(WorldChunk world,int x,int y,int z){
        return ((StringTag)REG.biomes().encode(world.biome(x,y,z))).value();
    }
}
