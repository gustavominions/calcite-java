package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.util.*;

/** Bounded NoiseBasedChunkGenerator original-mob lane. The worker owns
 * only immutable decisions, never global constructor IDs or entity-map state.
 * Proven placement failures wander; proven collision/tag failures repeat at
 * the same spot without draws. Unknown geometry or a constructor that could
 * fail after making a body still declines the entire plan. */
final class StockGenerationFarm {
    record Animal(String type,Vec3 position,float yaw,StockFarmSpawn traits){}
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int AIR_STATE=REG.blockStates().decode(new StringTag("minecraft:air"));
    private static final int GRASS=REG.blockTypeId("minecraft:grass_block");
    private static final int MYCELIUM=REG.blockTypeId("minecraft:mycelium");
    private static final Set<Integer> AIR=Set.of(REG.blockTypeId("minecraft:air"),
            REG.blockTypeId("minecraft:cave_air"),REG.blockTypeId("minecraft:void_air"));
    /** The pinned stock animals/mooshrooms tags contain only grass/mycelium.
     * These ordinary full blocks are cell-contained regardless of context. */
    private static final Set<Integer> FLOORS=types("grass_block","mycelium","stone","dirt","coarse_dirt","podzol",
            "andesite","diorite","granite","deepslate","tuff","calcite","sand","red_sand","gravel",
            "terracotta","snow_block","packed_ice","ice","bedrock","glass");
    private static final Set<Integer> FLUIDS=types("water","lava");
    // No offset, context-dependent or overhanging shapes in this lane:
    // the native spawn and movement tables use the same static box IDs.
    private static final Set<Integer> PARTIAL=types("snow","farmland","dirt_path","moss_carpet","lily_pad");
    private static final Set<Integer> PLANTS=types("short_grass","tall_grass","fern","large_fern","dead_bush","bush",
            "dandelion","poppy","blue_orchid","allium","azure_bluet","red_tulip","orange_tulip","white_tulip","pink_tulip",
            "oxeye_daisy","cornflower","lily_of_the_valley","sunflower","lilac","rose_bush","peony");
    private static final class Shapes {
        static final MovementShapeCatalog CATALOG=load();
        static MovementShapeCatalog load(){
            try{var catalog=MovementShapeCatalog.builtin();if(!catalog.pinnedStock())throw new IllegalStateException("stock farm shape identity");return catalog;}
            catch(java.io.IOException failure){throw new ExceptionInInitializerError(failure);}
        }
    }
    private static Set<Integer> types(String... names){
        var ids=new HashSet<Integer>();for(String name:names){int id=REG.blockTypeId("minecraft:"+name);if(id<0)throw new IllegalStateException("unknown stock farm block "+name);ids.add(id);}return Set.copyOf(ids);
    }
    private static boolean known(int state){return state>=0&&state<REG.blockStates().size();}
    private static final class Land {
        private static final byte[] STOCK=load();
        private static byte[] load(){
            var resource=StockGenerationFarm.class.getResourceAsStream("/calcite/world/stock-land-paths-26.4.1.bin.gz");
            if(resource==null)throw new IllegalStateException("missing stock land path facts");
            try(var in=new java.util.zip.GZIPInputStream(resource)){
                var b=in.readNBytes(4731);
                if(b.length!=4730||REG.blockStates().size()!=37840)throw new java.io.IOException("stock land path fact count");
                return b;
            }catch(java.io.IOException failure){throw new ExceptionInInitializerError(failure);}
        }
        private static boolean pathfindable(int state){return (STOCK[state>>>3]&(1<<(state&7)))!=0;}
    }
    // Native spawn/movement shape selectors agree for these exact dry,
    // nonoffset, nonlarge, non-BE cell-contained stock states. All other
    // classes retain the old narrow proof or refuse.
    static final class CellShapes {
        private static final byte[] STATIC=load();
        private static byte[] load(){
            var resource=StockGenerationFarm.class.getResourceAsStream("/calcite/world/stock-farm-cell-shapes-26.4.1.bin.gz");
            if(resource==null)throw new IllegalStateException("missing native stock cell collision facts");
            try(var in=new java.util.zip.GZIPInputStream(resource)){
                var bytes=in.readNBytes(37841);
                if(bytes.length!=37840||REG.blockStates().size()!=37840)throw new java.io.IOException("stock cell collision fact count");
                for(byte value:bytes)if(value < -1 || value > 2)throw new java.io.IOException("stock cell collision fact value");
                return bytes;
            }catch(java.io.IOException failure){throw new ExceptionInInitializerError(failure);}
        }
        static int shape(int state){return known(state)?STATIC[state]:-1;}
    }

    /** Immutable ordinary shape facts only: empty (0), full (1), pinned
     * partial (2), pure liquid (3). -1 is unproved geometry. No unknown
     * or conditional collision is substituted by an empty shape. */
    private static int body(int state){
        if(!known(state))return -1;
        int staticShape=CellShapes.shape(state);
        if(staticShape>=0)return staticShape;
        int kind=REG.blockType(state);
        if(AIR.contains(kind))return 0;
        if(FLUIDS.contains(kind))return 3;
        if(PARTIAL.contains(kind)&&!ChunkProperties.vanilla26_4_1().fluid(state))return 2;
        if(FLOORS.contains(kind)&&ResidentSpawnPosition.fullCollision(state))return 1;
        if(PLANTS.contains(kind)&&Shapes.CATALOG.byState(state).boxes().isEmpty()&&LightStates.vanilla26_4_1().dampening(state)==0)return 0;
        String name=REG.blockName(kind);
        if((name.endsWith("_log")||name.endsWith("_leaves"))&&ResidentSpawnPosition.fullCollision(state)&&
                !REG.commandText(state).contains("waterlogged=true"))return 1;
        return -1;
    }
    // Exact positive open-sky light proof. An opaque or otherwise
    // unproved sky column is not treated as deterministically too dark.
    private static boolean openSky(WorldChunk world,int x,int y,int z){
        // The final world-surface height proves that no non-air state exists
        // at or above it. Retain checks for every intervening occupied cell,
        // without scanning the remaining empty sky.
        int surface=world.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z);
        // Empty collision is not a light proof. In the expanded dry
        // lane check actual optical dampening/face occlusion too.
        var light=LightStates.vanilla26_4_1();
        int above=AIR_STATE;
        for(int by=surface-1;by>=y;by--){
            int state=world.block(x,by,z);
            if(body(state)!=0||light.dampening(state)!=0||light.occluded(above,state,0))return false;
            above=state;
        }
        return true;
    }
    static boolean partialOverlap(int state,int x,int y,int z,
                                  double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        // Native non-full Shapes.joinIsNotEmpty requires >1e-7 on each axis.
        for(var box:Shapes.CATALOG.byState(state).boxes()){
            if(Math.min(maxX,x+box.maxX())-Math.max(minX,x+box.minX())>1e-7&&
                    Math.min(maxY,y+box.maxY())-Math.max(minY,y+box.minY())>1e-7&&
                    Math.min(maxZ,z+box.maxZ())-Math.max(minZ,z+box.minZ())>1e-7)return true;
        }
        return false;
    }

    private static int room(ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> columns,WorldChunk world,
                            double fx,int y,double fz,float half,float height){
        int minX=(int)Math.floor(fx-half),maxX=(int)Math.ceil(fx+half),minZ=(int)Math.floor(fz-half),maxZ=(int)Math.ceil(fz+half);
        int maxY=(int)Math.ceil(y+(double)height);
        int x0=(int)Math.floor(fx-half-1e-7)-1,x1=(int)Math.floor(fx+half+1e-7)+1;
        int z0=(int)Math.floor(fz-half-1e-7)-1,z1=(int)Math.floor(fz+half+1e-7)+1;
        int y0=(int)Math.floor(y-1e-7)-1,y1=(int)Math.floor(y+(double)height+1e-7)+1;
        // Native CollisionStates queries a one-cell shell to include blocks
        // whose context/offset collision can project outside their own cell.
        // The already generated 3x3 column cut covers it, including edges.
        // Only static cell-contained shapes and pure liquids below are proved.
        for(int dz=z0;dz<=z1;dz++)for(int dx=x0;dx<=x1;dx++){
            WorldChunk source=world;
            if(dx<0||dx>=16||dz<0||dz>=16){
                var column=columns.get(new ChunkPos(at.x()+(dx>>4),at.z()+(dz>>4)));
                if(column==null)return -1;
                source=column.terrain().column();
            }
            for(int by=y0;by<=y1;by++){
                if(by<source.minY()||by>=source.maxYExclusive())continue; // outside vertical world, no blocks
                int state=source.block(dx&15,by,dz&15),known=body(state);
                if(known<0)return -1;
                if(known==1&&dx>=minX&&dx<maxX&&dz>=minZ&&dz<maxZ&&by>=y&&by<maxY)return 1;
                if(known==2&&partialOverlap(state,dx,by,dz,fx-half,y,fz-half,fx+half,y+(double)height,fz+half))return 1;
                if(known==3&&dx>=minX&&dx<=(int)Math.floor(fx+half)&&dz>=minZ&&dz<=(int)Math.floor(fz+half)&&
                        by>=y&&by<=(int)Math.floor(y+(double)height)){
                    // Pure liquids do not collide before construction. A later
                    // species obstruction failure would consume constructor
                    // state; that path is not yet representable by this plan.
                    return -1;
                }
            }
        }
        return 0;
    }
    static Optional<List<Animal>> plan(long seed,StockSpawnSettings settings,ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> columns){
        return plan(seed,settings,at,columns,null);
    }
    static Optional<List<Animal>> plan(long seed,StockSpawnSettings settings,ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> columns,
                                       FreshStockLighting.CenterLight light){
        if(light!=null&&!light.owns(at,columns))return Optional.empty();
        var center=columns.get(at);if(center==null)return Optional.empty();
        var world=center.terrain().column();
        int top=world.maxYExclusive()-1;
        String corner=biome(world,0,top,0);
        var probability=settings.stockGenerationProbability("minecraft:overworld",corner);
        if(probability.isEmpty())return Optional.empty();
        final float chance=probability.get();
        var entries=settings.entries(corner,"creature");
        if(entries.isEmpty())return Optional.of(List.of());
        int xo=at.x()*16,zo=at.z()*16;
        var selection=new WorldgenRandom(new WorldgenRandom.Legacy(0));
        selection.setDecorationSeed(seed,xo,zo);
        // A negative initial roll has no observable regional random draw
        // and needs neither the named positional hash nor a pack allocation.
        if(!(selection.nextFloat()<chance))return Optional.of(List.of());
        int total=entries.stream().mapToInt(StockSpawnSettings.Entry::weight).sum();
        if(total==0)return Optional.of(List.of());
        var regional=new WorldgenRandom.Xoroshiro(seed).forkPositional()
                .fromHashOf("minecraft:worldgen_region_random").forkPositional().at(xo,0,zo);
        var region=new java.util.random.RandomGenerator(){
            @Override public int nextInt(int bound){return regional.nextInt(bound);}
            @Override public long nextLong(){return regional.nextLong();}
            @Override public float nextFloat(){return regional.nextFloat();}
            @Override public double nextDouble(){return regional.nextDouble();}
        };
        var animals=new ArrayList<Animal>();
        do{
            int pick=selection.nextInt(total);
            StockSpawnSettings.Entry selected=null;
            for(var e:entries){pick-=e.weight();if(pick<0){selected=e;break;}}
            if(selected==null)throw new IllegalStateException("invalid pinned creature weights");
            String type=selected.type();
            float half,height;
            switch(type){
                case "minecraft:cow","minecraft:mooshroom" -> {half=.45f;height=1.4f;}
                case "minecraft:pig" -> {half=.45f;height=.9f;}
                case "minecraft:sheep" -> {half=.45f;height=1.3f;}
                case "minecraft:chicken" -> {half=.2f;height=.7f;}
                default -> {return Optional.empty();}
            }
            int count=selected.uniform()?selected.min()+selection.nextInt(selected.max()-selected.min()+1):selected.min();
            int x=selection.nextInt(16),z=selection.nextInt(16),startX=x,startZ=z;
            int group=0;
            for(int i=0;i<count;i++){
                boolean success=false;
                for(int attempts=0;!success&&attempts<4;attempts++){
                    int y=world.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z);
                    if(y<=world.minY()||y+1>top)return Optional.empty();
                    // Native top_non_colliding selects the motion-blocking
                    // no-leaves height, then adjusts down one for LAND
                    // pathfindable states (including water, unlike lava).
                    int surface=world.block(x,y-1,z);
                    if(body(surface)<0)return Optional.empty();
                    if(Land.pathfindable(surface))y--;
                    if(y<=world.minY())return Optional.empty();
                    int support=world.block(x,y-1,z),feet=world.block(x,y,z),head=world.block(x,y+1,z);
                    if(body(support)<0||body(feet)<0||body(head)<0)return Optional.empty();
                    if(ResidentSpawnPosition.allows(type,support,feet,head)){
                        double width=half*2.0f;
                        double fx=Math.max(width,Math.min(x,16-width)),fz=Math.max(width,Math.min(z,16-width));
                        int bx=(int)Math.floor(fx),bz=(int)Math.floor(fz);
                        int room=room(at,columns,world,fx,y,fz,half,height);
                        if(room<0)return Optional.empty();
                        if(room!=0)continue; // native collision: no yaw or wander
                        int floor=type.equals("minecraft:mooshroom")?MYCELIUM:GRASS;
                        if(REG.blockType(world.block(bx,y-1,bz))!=floor)continue; // native spawn rule: no wander
                        // Native raw_brightness_gt(...,0,8) returns 15 outside the world limit
                        // and short-circuits on sky. The level lookup itself spends no randomness.
                        int wx=xo+bx,wz=zo+bz;
                        if(wx>=-30000000&&wz>=-30000000&&wx<30000000&&wz<30000000){
                            int sky=light==null?-1:light.level(true,wx,y,wz);
                            if(sky<0){
                                if(!openSky(world,bx,y,bz))return Optional.empty();
                            }else if(sky<=8&&light.level(false,wx,y,wz)<=8)continue;
                        }
                        float yaw=selection.nextFloat()*360.0f;
                        animals.add(new Animal(type,new Vec3(xo+fx,y,zo+fz),yaw,StockFarmSpawn.draw(type,biome(world,bx,y,bz),group++,region)));
                        success=true;
                    }
                    // Native placement rejection does not take the no-wander
                    // continue. A successful member also spends this walk.
                    x+=selection.nextInt(5)-selection.nextInt(5);z+=selection.nextInt(5)-selection.nextInt(5);
                    while(x<0||x>=16||z<0||z>=16){
                        x=startX+selection.nextInt(5)-selection.nextInt(5);
                        z=startZ+selection.nextInt(5)-selection.nextInt(5);
                    }
                }
            }
        }while(selection.nextFloat()<chance);
        return Optional.of(List.copyOf(animals));
    }
    private static String biome(WorldChunk world,int x,int y,int z){
        return ((StringTag)REG.biomes().encode(world.biome(x,y,z))).value();
    }
}
