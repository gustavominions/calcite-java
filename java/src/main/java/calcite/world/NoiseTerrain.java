package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.util.Arrays;
import java.util.Objects;

/** Fresh pre-surface blocks for pinned built-in settings with the global (disabled) aquifer. */
public final class NoiseTerrain {
    private enum Setting {
        NETHER("nether",0,128,32,"lava"), END("end",0,128,0,"air"),
        CAVES("caves",-64,192,32,"water"), FLOATING_ISLANDS("floating_islands",0,256,-64,"water");

        final String id, fluid;
        final int minY, height, sea;
        Setting(String id,int minY,int height,int sea,String fluid) {
            this.id=id; this.minY=minY; this.height=height; this.sea=sea; this.fluid=fluid;
        }

        static Setting from(String name) {
            for (var s:values()) if (name.equals(s.id)||name.equals("minecraft:"+s.id)) return s;
            throw new IllegalArgumentException("base terrain requires a pinned setting with no local aquifers");
        }
    }

    /** Caller-owned dimension limits. */
    public record Level(int minY,int height) {
        public Level {
            if ((minY&15)!=0 || (height&15)!=0 || height<=0 || minY < -2032 || ((long)minY+height)>2032)
                throw new IllegalArgumentException("level must use whole sections within the world");
        }
        public int topExclusive() { return minY+height; }
    }

    /** Detached pre-surface chunk. Blocks use Y/Z/X; neither carving nor post-processing ran. */
    public static final class Chunk {
        private final Level level;
        private final int[] states, oceanFloor, worldSurface;
        private Chunk(Level level,int[] states,int[] oceanFloor,int[] worldSurface) {
            this.level=level; this.states=states; this.oceanFloor=oceanFloor; this.worldSurface=worldSurface;
        }

        public Level level() { return level; }
        public int state(int x,int y,int z) { return states[(Objects.checkIndex(y-level.minY,level.height)<<8)|horizontal(x,z)]; }
        public int worldSurface(int x,int z) { return worldSurface[horizontal(x,z)]; }
        public int oceanFloor(int x,int z) { return oceanFloor[horizontal(x,z)]; }
        public PackedPalette section(int sectionY) {
            int at=Objects.checkIndex(sectionY-(level.minY>>4),level.height>>4)*4096;
            return PackedPalette.blocks(Arrays.copyOfRange(states,at,at+4096));
        }
    }

    /** One base column, with no-hit heights equal to its clamped bottom, not the level bottom. */
    public static final class Column {
        private final int minY, floor, surface;
        private final int[] states;
        private Column(int minY,int[] states,int floor,int surface) {
            this.minY=minY; this.states=states; this.floor=floor; this.surface=surface;
        }

        public int minY() { return minY; }
        public int height() { return states.length; }
        public int state(int y) { return states[Objects.checkIndex(y-minY,states.length)]; }
        public int worldSurface() { return surface; }
        public int oceanFloor() { return floor; }
    }

    private static final VanillaWorldRegistries REGISTRIES=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=stateId("air"), STONE=stateId("stone"), LAVA=stateId("lava");
    private final Setting settings;
    private final TerrainDensity density;
    private final int fluid;

    public NoiseTerrain(String noiseSettings,long seed) {
        settings=Setting.from(noiseSettings);
        density=new TerrainDensity(settings.id,seed);
        fluid=stateId(settings.fluid);
    }

    public Chunk chunk(int chunkX,int chunkZ,Level level) {
        int bx=Math.multiplyExact(chunkX,16), bz=Math.multiplyExact(chunkZ,16);
        int[] blocks=new int[level.height*256];
        if (AIR!=0) Arrays.fill(blocks,AIR);
        int[] floor=new int[256], surface=new int[256];
        Arrays.fill(floor,level.minY); Arrays.fill(surface,level.minY);
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        if (high>low) {
            float[] sample=density.densityVolume(density.context(),new TerrainNoise.Volume(16,high-low,16,bx,low,bz,1,1,1));
            int ai=0;
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
                int c=horizontal(x,z);
                for(int y=low;y<high;y++) {
                    int id=material(y,sample[ai++]);
                    blocks[((y-level.minY)<<8)|c]=id;
                    if(id!=AIR) surface[c]=y+1;
                    if(id==STONE) floor[c]=y+1;
                }
            }
        }
        return new Chunk(level,blocks,floor,surface);
    }

    public Column column(int blockX,int blockZ,Level level) {
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        int floor=low, surface=low;
        int[] blocks=new int[Math.max(0,high-low)];
        if (high>low) {
            float[] samples=density.densityVolume(density.context(),new TerrainNoise.Volume(1,high-low,1,blockX,low,blockZ,1,1,1));
            for(int y=low;y<high;y++) {
                int id=material(y,samples[y-low]);
                blocks[y-low]=id;
                if(id!=AIR) surface=y+1;
                if(id==STONE) floor=y+1;
            }
        }
        return new Column(low,blocks,floor,surface);
    }

    private int material(int y,float d) {
        if (d>0f) return STONE;
        if (y<Math.min(-54,settings.sea)) return LAVA;
        return y<settings.sea?fluid:AIR;
    }

    private static int horizontal(int x,int z) { return (Objects.checkIndex(z,16)<<4)|Objects.checkIndex(x,16); }
    private static int stateId(String name) { return REGISTRIES.blockStates().decode(new StringTag("minecraft:"+name)); }
}
