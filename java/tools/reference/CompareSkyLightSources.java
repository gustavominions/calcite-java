import calcite.world.ChunkProperties;
import calcite.world.LightStates;
import calcite.world.SkyLightSources;
import calcite.world.WorldChunk;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class CompareSkyLightSources {
    private static Method section, place, onlyAir, isAir, lowest, highest, update, fill, byId, accessor;
    private static Constructor<?> createChunk, createPosition, createSky;
    private static Object registry, upgrade, factory;
    private static final MessageDigest digest = initDigest();
    private static int queries, edits, fills;

    private static MessageDigest initDigest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new AssertionError(e); }
    }

    private static void initialize() throws Exception {
        cls("net.minecraft.SharedConstants").getMethod("tryDetectVersion").invoke(null);
        cls("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null);
        Class<?> block = cls("net.minecraft.world.level.block.Block");
        Class<?> state = cls("net.minecraft.world.level.block.state.BlockState");
        Class<?> biomeSource = cls("net.minecraft.world.level.chunk.PalettedContainerFactory");
        Class<?> strategy = cls("net.minecraft.world.level.chunk.Strategy");
        Class<?> idMap = cls("net.minecraft.core.IdMap");
        Class<?> holder = cls("net.minecraft.core.Holder");
        Class<?> codec = cls("com.mojang.serialization.Codec");
        Class<?> chunkPos = cls("net.minecraft.world.level.ChunkPos");
        Class<?> proto = cls("net.minecraft.world.level.chunk.ProtoChunk");
        Class<?> height = cls("net.minecraft.world.level.LevelHeightAccessor");
        Class<?> upgradeType = cls("net.minecraft.world.level.chunk.UpgradeData");
        Class<?> blend = cls("net.minecraft.world.level.levelgen.blending.BlendingData");
        Class<?> chunkAccess = cls("net.minecraft.world.level.chunk.ChunkAccess");
        Class<?> chunkSection = cls("net.minecraft.world.level.chunk.LevelChunkSection");
        Class<?> sky = cls("net.minecraft.world.level.lighting.ChunkSkyLightSources");
        Class<?> blockGetter = cls("net.minecraft.world.level.BlockGetter");
        registry = block.getField("BLOCK_STATE_REGISTRY").get(null);
        byId = idMap.getMethod("byId",int.class);
        Object sampleBiome = holder.getMethod("direct",Object.class).invoke(null,"fixture-biome-not-used-for-light");
        var biomeIds = Proxy.newProxyInstance(idMap.getClassLoader(),new Class<?>[]{idMap},(p,m,a)->switch(m.getName()) {
            case "size" -> 1;
            case "getId" -> a[0] == sampleBiome ? 0 : -1;
            case "byId" -> (int)a[0]==0 ? sampleBiome : null;
            case "iterator" -> List.of(sampleBiome).iterator();
            default -> throw new UnsupportedOperationException(m.getName());
        });
        Object blocks = strategy.getMethod("createForBlockStates",idMap).invoke(null,registry);
        Object noise = strategy.getMethod("createForNoiseBiomes",idMap).invoke(null,biomeIds);
        Object biomes = strategy.getMethod("createForBiomes",idMap).invoke(null,biomeIds);
        factory = biomeSource.getConstructor(strategy,state,codec,holder,strategy,codec,strategy,codec)
                .newInstance(blocks,byId.invoke(registry,0),null,sampleBiome,noise,null,biomes,null);
        createPosition=chunkPos.getConstructor(int.class,int.class);
        createChunk=proto.getConstructor(chunkPos,upgradeType,height,biomeSource,blend);
        createSky=sky.getConstructor(height);
        upgrade=upgradeType.getField("EMPTY").get(null);
        accessor=height.getMethod("create",int.class,int.class);
        section=chunkAccess.getMethod("getSection",int.class);
        place=chunkSection.getMethod("setBlockState",int.class,int.class,int.class,state);
        onlyAir=chunkSection.getMethod("hasOnlyAir");
        isAir=state.getMethod("isAir");
        update=sky.getMethod("update",blockGetter,int.class,int.class,int.class);
        lowest=sky.getMethod("getLowestSourceY",int.class,int.class);
        highest=sky.getMethod("getHighestLowestSourceY");
        fill=sky.getMethod("fillFrom",chunkAccess);
    }

    private static Class<?> cls(String name) throws Exception { return Class.forName(name); }

    private static final class World {
        final WorldChunk ours;
        final SkyLightSources ourSky;
        final Object vanilla, vanillaSky;
        final int minY;
        World(int minY,int sections,int cx,int cz) throws Exception {
            this.minY=minY;
            ours=new WorldChunk(minY,sections,ChunkProperties.vanilla26_4_1());
            ourSky=new SkyLightSources(ours,LightStates.vanilla26_4_1());
            Object dim=accessor.invoke(null,minY,sections*16);
            vanilla=createChunk.newInstance(createPosition.newInstance(cx,cz),upgrade,dim,factory,null);
            vanillaSky=createSky.newInstance(dim);
        }
        void put(int x,int y,int z,int id,boolean incremental) throws Exception {
            x &= 15; z &= 15;
            Object st=byId.invoke(registry,id);
            Object sec=section.invoke(vanilla,(y-minY)>>4);
            if (!((boolean) onlyAir.invoke(sec) && (boolean) isAir.invoke(st))) place.invoke(sec,x,y&15,z,st);
            ours.setBlock(x,y,z,id);
            if (incremental) {
                boolean javaChanged=ourSky.update(x,y,z);
                boolean vanillaChanged=(boolean)update.invoke(vanillaSky,vanilla,x,y,z);
                if (javaChanged!=vanillaChanged) throw new AssertionError("change flag "+x+","+y+","+z+" state "+id);
                edits++;
                compare(ourSky.lowestSourceY(x,z),(int)lowest.invoke(vanillaSky,x,z));
                compare(ourSky.highestLowestSourceY(),(int)highest.invoke(vanillaSky));
            }
        }
        void fillAll() throws Exception {
            ourSky.fillFrom(); fill.invoke(vanillaSky,vanilla); fills++;
            for (int z=0;z<16;z++) for(int x=0;x<16;x++)
                compare(ourSky.lowestSourceY(x,z),(int)lowest.invoke(vanillaSky,x,z));
            compare(ourSky.highestLowestSourceY(),(int)highest.invoke(vanillaSky));
        }
    }

    private static void compare(int actual,int expected) {
        if(actual!=expected) throw new AssertionError("expected Vanilla "+expected+" got "+actual);
        digest.update(ByteBuffer.allocate(4).putInt(expected).array()); queries++;
    }

    private static long key(int x,int z) { return (x&0xffffffffL)|((long)z<<32); }

    public static void main(String[] args) throws Exception {
        initialize();
        int min=0,sections=0;
        Map<Long,World> worlds=new HashMap<>();
        for(String line : Files.readAllLines(Path.of(args[0]))) {
            String[] fields=line.split("\t");
            int[] a=java.util.Arrays.stream(fields).skip(1).mapToInt(Integer::parseInt).toArray();
            switch(fields[0]) {
                case "case" -> { min=a[0]; sections=a[1]; worlds.clear(); }
                case "chunk" -> worlds.put(key(a[0],a[1]),new World(min,sections,a[0],a[1]));
                case "fill" -> {
                    for(int y=a[1];y<=a[4];y++) for(int x=a[0];x<=a[3];x++) for(int z=a[2];z<=a[5];z++)
                        worlds.get(key(x>>4,z>>4)).put(x,y,z,a[6],false);
                }
                case "set" -> worlds.get(key(a[0]>>4,a[2]>>4)).put(a[0],a[1],a[2],a[3],true);
                case "sources" -> worlds.get(key(a[0],a[1])).fillAll();
                default -> throw new AssertionError(fields[0]);
            }
        }
        var random = new Random(0x260401);
        for (int bottom : new int[]{-64,0,16}) {
            var w = new World(bottom,4,0,0);
            for (int edit=0;edit<8000;edit++) {
                if (edit % 79 == 0) w.fillAll();
                int state=switch(edit % 6) { case 0,1 -> 0; case 2 -> 1; case 3 -> 89; case 4 -> 4926; default -> random.nextInt(37840); };
                w.put(random.nextInt(16),bottom+random.nextInt(64),random.nextInt(16),state,true);
            }
        }
        System.out.println("Official Mojang SkyLightSources matches: edits="+edits+", full rescans="+fills+", thresholds="+queries+
                ", SHA-256="+HexFormat.of().formatHex(digest.digest()));
    }
}
