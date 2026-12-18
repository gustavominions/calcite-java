package calcite.world;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class FixedBlockLightTest {
    private static final String GOLDEN = "e530961a00b6abfce6cc05f9f42afeaa1eddd4ec9bc394e5448ef6a5f19c5aba";
    private static Method section, place, onlyAir, isAir, byId, accessor;
    private static Constructor<?> createChunk, createPosition;
    private static Object registry, upgrade, factory;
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
        upgrade=upgradeType.getField("EMPTY").get(null);
        accessor=height.getMethod("create",int.class,int.class);
        section=chunkAccess.getMethod("getSection",int.class);
        place=chunkSection.getMethod("setBlockState",int.class,int.class,int.class,state);
        onlyAir=chunkSection.getMethod("hasOnlyAir");
        isAir=state.getMethod("isAir");
    }

    private static Class<?> cls(String name) throws Exception { return Class.forName(name); }

    private static final class World {
        final int minY, sections;
        final Map<ChunkPos, WorldChunk> chunks = new HashMap<>();
        final Map<ChunkPos, Object> vanillaChunks = new HashMap<>();
        final MessageDigest hash;
        final boolean runVanilla;
        FixedBlockLight ours;
        Object original;
        Method nativeSection, nativeGet, nativePropagate, nativeRun, nativeCheck;
        Constructor<?> makeBlockPos;
        List<FixedBlockLight.Section> tracked = new ArrayList<>();
        long compared;
        int drains;

        World(int minY, int sections, MessageDigest hash, boolean runVanilla) throws Exception {
            this.minY = minY; this.sections = sections; this.hash = hash; this.runVanilla = runVanilla;
        }

        void addChunk(int cx, int cz) throws Exception {
            var key = new ChunkPos(cx, cz);
            chunks.put(key, new WorldChunk(minY, sections, ChunkProperties.vanilla26_4_1()));
            if (runVanilla) {
                Object dim = accessor.invoke(null, minY, sections * 16);
                Object chunk = createChunk.newInstance(createPosition.newInstance(cx,cz), upgrade, dim, factory, null);
                vanillaChunks.put(key, chunk);
            }
        }

        int state(int x, int y, int z) {
            var chunk = chunks.get(new ChunkPos(x >> 4,z >> 4));
            return chunk == null ? FixedBlockLight.MISSING_CHUNK_STATE : chunk.block(x & 15,y,z & 15);
        }

        void prepare() throws Exception {
            var columns = chunks.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
            Object vanilla;
            final Class<?> sectionPos;
            Method of;
            if (runVanilla) {
                Class<?> getter = cls("net.minecraft.world.level.chunk.LightChunkGetter");
                Class<?> blockEngine = cls("net.minecraft.world.level.lighting.BlockLightEngine");
                Class<?> nativeBlockPos = cls("net.minecraft.core.BlockPos");
                Class<?> chunkPos = cls("net.minecraft.world.level.ChunkPos");
                sectionPos = cls("net.minecraft.core.SectionPos");
                of = sectionPos.getMethod("of", int.class, int.class, int.class);
                Class<?> lightEngine = cls("net.minecraft.world.level.lighting.LightEngine");
                Method status = lightEngine.getMethod("updateSectionStatus", sectionPos, boolean.class);
                nativeSection = lightEngine.getMethod("getDataLayerData", sectionPos);
                nativeGet = lightEngine.getMethod("getLightValue", nativeBlockPos);
                nativeRun = lightEngine.getMethod("runLightUpdates");
                nativeCheck = lightEngine.getMethod("checkBlock",nativeBlockPos);
                nativePropagate = blockEngine.getMethod("propagateLightSources",chunkPos);
                makeBlockPos = nativeBlockPos.getConstructor(int.class,int.class,int.class);
                var proxy = Proxy.newProxyInstance(getter.getClassLoader(),new Class<?>[]{getter},(p,m,a)->switch(m.getName()) {
                    case "getChunkForLighting" -> vanillaChunks.get(new ChunkPos((int)a[0],(int)a[1]));
                    case "getLevel" -> vanillaChunks.get(columns.getFirst());
                    case "onLightUpdate" -> null;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
                vanilla = blockEngine.getConstructor(getter).newInstance(proxy);
                original = vanilla;
                for (ChunkPos column : columns) for (int y = 0; y < sections; y++)
                    status.invoke(vanilla,of.invoke(null,column.x(),(minY >> 4)+y,column.z()),false);
                nativeRun.invoke(vanilla);
            } else {
                sectionPos = null; of = null;
            }
            var set = new java.util.HashSet<FixedBlockLight.Section>();
            for (var cp : columns)
                for (int bx=-1;bx<=1;bx++) for(int bz=-1;bz<=1;bz++) for(int yi=-1;yi<=sections;yi++)
                    set.add(new FixedBlockLight.Section(cp.x()+bx,(minY>>4)+yi,cp.z()+bz));
            tracked = set.stream().sorted(Comparator.comparingInt(FixedBlockLight.Section::x)
                    .thenComparingInt(FixedBlockLight.Section::y).thenComparingInt(FixedBlockLight.Section::z)).toList();
            if (runVanilla) for (var key : tracked)
                if (nativeSection.invoke(original,of.invoke(null,key.x(),key.y(),key.z())) == null)
                    throw new AssertionError("not tracked in original: "+key);
            ours = new FixedBlockLight(LightStates.vanilla26_4_1(),this::state,tracked);
            for (ChunkPos cp : columns) {
                if (runVanilla) nativePropagate.invoke(original,createPosition.newInstance(cp.x(),cp.z()));
                var sources = new ArrayList<BlockPos>();
                for(int y=minY;y<minY+sections*16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    int bx=cp.x()*16+x,bz=cp.z()*16+z;
                    if (LightStates.vanilla26_4_1().emission(state(bx,y,bz)) > 0) sources.add(new BlockPos(bx,y,bz));
                }
                ours.propagateLightSources(cp,sources);
            }
            drain();
        }

        void put(int x,int y,int z,int id,boolean edit) throws Exception {
            var key = new ChunkPos(x>>4,z>>4);
            chunks.get(key).setBlock(x&15,y,z&15,id);
            if (runVanilla) {
                Object sec = section.invoke(vanillaChunks.get(key),(y-minY)>>4), st = byId.invoke(registry,id);
                if (!((boolean)onlyAir.invoke(sec) && (boolean)isAir.invoke(st))) place.invoke(sec,x&15,y&15,z&15,st);
                if (edit) nativeCheck.invoke(original,makeBlockPos.newInstance(x,y,z));
            }
            if (edit) ours.checkBlock(new BlockPos(x,y,z));
        }

        void drain() throws Exception {
            int count = ours.runUpdates();
            if (runVanilla) {
                int expected = (int)nativeRun.invoke(original);
                if (expected != count) throw new AssertionError("queue count at drain="+drains+": "+expected+" vs "+count);
            }
            hash.update(ByteBuffer.allocate(4).putInt(count).array());
            drains++;
        }

        void compare(int x,int y,int z) throws Exception {
            int value=ours.level(new BlockPos(x,y,z));
            if (runVanilla) {
                int expected=(int)nativeGet.invoke(original,makeBlockPos.newInstance(x,y,z));
                if(expected != value) throw new AssertionError(x+","+y+","+z+": "+expected+" vs "+value);
            }
            hash.update((byte)value); compared++;
        }

        void compareAllLoaded() throws Exception {
            var sorted=chunks.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
            for(var key:sorted) for (int y=minY-3;y<minY+sections*16+3;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                compare(key.x()*16+x,y,key.z()*16+z);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean official=args.length!=0 && args[0].equals("--official");
        if(official) initialize();
        var digest=MessageDigest.getInstance("SHA-256");
        World originalEdits = replayOriginal(digest, official);
        World fixture=new World(-64,3,digest,official);
        for(int z=-1;z<=1;z++) for(int x=-1;x<=1;x++) fixture.addChunk(x,z);
        int[][] starters={{15,-48,8,9099},{17,-47,8,4926},{-1,-33,-1,9099},{-2,-33,0,4926},
                {5,-48,5,89},{8,-44,8,9099},{1,-63,2,1},{0,-50,0,9099}};
        for(int[] a:starters) fixture.put(a[0],a[1],a[2],a[3],false);
        fixture.prepare();
        fixture.compareAllLoaded();
        // An emission decrease across both chunk and Y section borders; pull in the surviving torch.
        fixture.put(15,-48,8,0,true); fixture.drain(); fixture.compareAllLoaded();
        fixture.put(16,-48,8,1,true); fixture.put(17,-47,8,0,true); fixture.drain(); fixture.compareAllLoaded();
        fixture.put(16,-48,8,0,true); fixture.put(-1,-33,-1,0,true); fixture.drain(); fixture.compareAllLoaded();

        var rng=new Random(0x2a60401);
        int total=0;
        for(int tick=0;tick<12;tick++) {
            int count=tick%3==2?600:37;
            for(int i=0;i<count;i++) {
                int x=rng.nextInt(48)-16,y=rng.nextInt(48)-64,z=rng.nextInt(48)-16;
                int id=switch(i%8) { case 0,7 -> 9099; case 1,4 -> 0; case 2 -> 4926;
                    case 3 -> 1; case 5 -> 89; default -> rng.nextInt(37840); };
                fixture.put(x,y,z,id,true); total++;
            }
            fixture.drain();
            for(int i=0;i<5000;i++) fixture.compare(rng.nextInt(48)-16,rng.nextInt(56)-68,rng.nextInt(48)-16);
        }
        fixture.compareAllLoaded();
        String hash=HexFormat.of().formatHex(digest.digest());
        int drains = fixture.drains + originalEdits.drains;
        long values = fixture.compared + originalEdits.compared;
        if (!GOLDEN.equals(hash) || total + 48 != 2744 || drains != 61 || values != 682098)
            throw new AssertionError("pinned vanilla fixed-block-light golden mismatch: " + hash);
        System.out.println("Fixed block light "+(official?"official Mojang matches":"Java standalone")+
                ": edits="+(total+48)+", drains="+drains+", values="+values+", SHA-256="+hash);
    }

    private static World replayOriginal(MessageDigest hash, boolean official) throws Exception {
        try (var resource = FixedBlockLightTest.class.getResourceAsStream("fixed-block-light-edits-26.4.1.tsv");
             var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            String[] first = reader.readLine().split("\t");
            var world = new World(Integer.parseInt(first[1]), Integer.parseInt(first[2]), hash, official);
            for (String line; (line = reader.readLine()) != null;) {
                String[] fields = line.split("\t");
                int[] v = Arrays.stream(fields).skip(1).mapToInt(Integer::parseInt).toArray();
                switch(fields[0]) {
                    case "chunk" -> world.addChunk(v[0], v[1]);
                    case "fill" -> {
                        for (int y = v[1]; y <= v[4]; y++)
                            for (int x = v[0]; x <= v[3]; x++)
                                for (int z = v[2]; z <= v[5]; z++) world.put(x, y, z, v[6], false);
                    }
                    case "prepare" -> world.prepare();
                    case "run" -> world.drain();
                    case "set" -> world.put(v[0], v[1], v[2], v[3], true);
                    case "value" -> world.compare(v[0], v[1], v[2]);
                    default -> throw new IllegalArgumentException("unrecognized original light edit " + fields[0]);
                }
            }
            return world;
        }
    }
}
