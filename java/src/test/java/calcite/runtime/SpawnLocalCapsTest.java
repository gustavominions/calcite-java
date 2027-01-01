package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SpawnLocalCapsTest {
    static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    static final int[][] PHASES={
        {1,0,0,9},{1,0,0,1},{1,0,0,5},{0,8,0,69},{0,8,0,1},
        {1,20,0,10},{1,32,0,10},{0,-64,0,70},{0,-20,0,70},{0,-4,0,70},
        {0,20,0,70},{0,32,0,70},{0,43,0,70},{0,64,0,70},
        {1,-64,0,10},{1,-20,0,10},{1,-4,0,10},{1,43,0,10},{1,64,0,10},{1,8,0,10}
    };
    static String nativeRows()throws Exception{
        var players=java.util.stream.DoubleStream.of(-320,-192,-64,8,136,135.75,328,512,520,700,-1024,1024)
                .mapToObj(x->new Vec3(x,64,8)).toList();
        var columns=List.of(new ChunkPos(-64,0),new ChunkPos(-20,0),new ChunkPos(-12,0),new ChunkPos(-4,0),new ChunkPos(0,0),
                new ChunkPos(8,0),new ChunkPos(20,0),new ChunkPos(32,0),new ChunkPos(43,0),new ChunkPos(64,0),new ChunkPos(0,8),new ChunkPos(100,100));
        var index=new SpawnPlayerIndex(players);int[][] counts={new int[12],new int[12]};int[] limits={70,10};
        var caps=new SpawnLocalCaps(index,counts,limits);var row=new StringBuilder();
        var spans=columns.stream().map(index::matchingPlayers).toList();
        for(int phase=-1;phase<PHASES.length;phase++){
            if(phase>=0){var p=PHASES[phase];for(int n=0;n<p[3];n++)caps.charge(p[0],new ChunkPos(p[1],p[2]));}
            var rebuilt=new SpawnLocalCaps(index,new int[][]{counts[0].clone(),counts[1].clone()},limits);
            eq(rebuilt.generation(),caps.generation());eq(rebuilt.underMask(),caps.underMask());
            row.append(phase<0?"initial":Integer.toString(phase)).append('|').append(caps.generation()).append('|').append(caps.underMask());
            for(int i=0;i<columns.size();i++){
                var c=columns.get(i);var mask=caps.mask(c,null);
                eq(mask,caps.mask(c,spans.get(i)));eq(mask,rebuilt.mask(c,null));
                eq((mask&1)!=0,index.allowed(c,counts[0],70));eq((mask&2)!=0,index.allowed(c,counts[1],10));
                row.append('|').append(mask);
            }
            for(int i=0;i<12;i++)row.append('|').append(counts[0][i]).append(':').append(counts[1][i]);
            row.append('\n');
        }
        eq(caps.underMask(),0);
        return row.toString();
    }

    private static final List<ChunkPos> CENTERS=List.of(new ChunkPos(0,0),new ChunkPos(64,0));
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int GRASS=REG.blockStates().decode(new StringTag("minecraft:grass_block"));
    private static final int PLAINS=REG.biomes().decode(new StringTag("minecraft:plains"));
    static final class Disk implements TicketedStockChunks.Storage {
        final Path dir;Disk(Path dir){this.dir=dir;}
        ChunkNbtDocument read(ChunkPos at)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(f,at).orElseThrow();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var at=doc.position();try(var f=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        void seed(ChunkPos at)throws IOException{
            var doc=ChunkNbtDocument.createFull(at,-4);
            var world=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
            var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){pal.set(x+z*16,GRASS);world.setBlock(x,-64,z,GRASS);}
            var biome=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),PLAINS);
            var section=ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),pal)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),biome)
                    .withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
            doc=doc.withSection(section);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            var heights=new LinkedHashMap<String,Tag>();
            for(var k:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                heights.put(k.name(),new LongArrayTag(world.heightWords(k)));
            fields.put("Heightmaps",new CompoundTag(heights));write(doc.withTag(new CompoundTag(fields)));
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            var d=read(at);var c=SavedChunkFeed.decodeStock(d,new SavedChunkFeed.Dimension(-64,24,true));
            return Optional.of(new FreshStockLighting.Full(c.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),d));
        }
        public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            if(!permit.get()||!Arrays.equals(read(at).bytes(),before.bytes()))throw new IOException("physical terrain changed");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated g,AtomicBoolean p){throw new AssertionError("no generation");}
    }
    static void follow(LiveResidentMobs mobs){
        for(int i=0;i<2;i++){
            var at=new Vec3(CENTERS.get(i).x()*16+64,-63,8);var zero=new Vec3(0,0,0);
            mobs.follow(new UUID(44,i),500+i,new Snapshot(new Physics(at,zero,false,false,false,false,null,false),
                    new Angles(0,0),Profile.SURVIVAL,at,at,zero,0,0,0,false,0,true,false));
        }
    }
    static LiveResidentMobs mobs(LiveItemPhysics world,Set<ChunkPos> changed){
        var ids=new AtomicInteger(1000);var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(100,ids.get()+1),changed);
        mobs.bindBodySeeds(i->102345L+i);follow(mobs);return mobs;
    }
    static Map<ChunkPos,List<CompoundTag>> save(LiveResidentMobs mobs,Collection<ChunkPos> cols){
        var out=new TreeMap<ChunkPos,List<CompoundTag>>(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        for(var c:cols){var roots=mobs.save(c);if(!roots.isEmpty())out.put(c,roots);}
        return out;
    }
    static String bytes(Map<ChunkPos,List<CompoundTag>> rows)throws Exception{
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        var keys=rows.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
        for(var c:keys)for(var row:rows.get(c))
            digest.update(calcite.wire.NbtCodec.writeNamed(new Named("",row)));
        return HexFormat.of().formatHex(digest.digest());
    }
    static void persist(ItemEntityAnvil store,Map<ChunkPos,List<CompoundTag>> rows,Collection<ChunkPos> cols)throws IOException{
        var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        for(var c:cols){var old=store.read(c);var next=rows.getOrDefault(c,List.of());if(old.entities().equals(next))continue;before.put(c,old);after.put(c,next);}
        if(!after.isEmpty())store.write(before,after,2,()->{});
    }
    static LiveResidentMobs reopen(ItemEntityAnvil store,LiveItemPhysics world,Collection<ChunkPos> cols)throws IOException{
        var mobs=mobs(world,new HashSet<>());
        for(var c:cols)for(var row:store.read(c).entities())if(!mobs.load(row,c))throw new AssertionError("cold physical resident refused");
        return mobs;
    }
    record Result(long rng,List<LiveItemEntities.NaturalSpawn> attempts,Map<ChunkPos,List<CompoundTag>> rows,int population){}
    static Result run(LiveResidentMobs mobs,LiveItemPhysics world,StockSpawnSettings settings,List<ChunkPos> candidates,
            Set<ChunkPos> held,RegionLayout.Snapshot layout,boolean manual)throws Exception{
        var owner=new LiveNaturalSpawning(world,mobs,settings);owner.rules(()->true,()->false);owner.skyDarkening(()->0);
        var attempts=new ArrayList<LiveItemEntities.NaturalSpawn>();owner.gate(e->{attempts.add(e);return true;});
        var random=new WorldgenRandom.Legacy(132545);
        var players=mobs.playerPositions();var index=new SpawnPlayerIndex(players);int[] local=new int[2];
        for(var mob:mobs.population("creature",settings))index.charge(local,ChunkPos.containing(mob.x(),mob.z()));
        eq(Arrays.toString(local),"[10, 9]");
        if(manual){
            var order=new ArrayList<>(candidates);for(int i=order.size();i>1;i--)Collections.swap(order,i-1,random.nextInt(i));
            for(var c:order)if(index.allowed(c,local,10))owner.attempt(c,"creature",players,held,0,1,random,ignored->{},local);
        }else{
            owner.publishRegionCut(layout,0,Runnable::run);
            owner.tickCandidates(578,candidates,held,400,1,ignored->{},ignored->0,random);
        }
        return new Result(random.rawSeed(),List.copyOf(attempts),save(mobs,held),mobs.population("creature",settings).size());
    }
    static void physical(Path root,StockSpawnSettings settings)throws Exception{
        var disk=new Disk(Files.createDirectory(root.resolve("terrain")));
        var store=new ItemEntityAnvil(Files.createDirectory(root.resolve("entities")));
        var held=new LinkedHashSet<ChunkPos>();var candidates=new ArrayList<ChunkPos>();var layoutPlayers=new ArrayList<RegionLayout.Player>();
        for(int i=0;i<2;i++){
            var c=CENTERS.get(i);layoutPlayers.add(new RegionLayout.Player(i+1,0,c.x(),c.z(),2,i));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                var at=new ChunkPos(c.x()+x,c.z()+z);held.add(at);
                if(Math.abs(x)<=1&&Math.abs(z)<=1)candidates.add(at);
            }
        }
        try(var level=TicketedStockReadinessTest.level(disk)){
            level.restoreTickets(held.stream().map(c->new TicketSavedData.Restored(c,new Ticket(Type.PREGEN,33))).toList());
            for(var c:level.fullDemand()){disk.seed(c);TicketedStockReadinessTest.install(level,c);}
            level.settleBetweenTicks();
            var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),-64,320);
            var initial=mobs(physics,new HashSet<>());
            for(int region=0;region<2;region++)for(int i=0;i<(region==0?10:9);i++){
                var at=new Vec3(CENTERS.get(region).x()*16+33+i,-63,33);
                if(!initial.spawn(initial.reserve("minecraft:cow",at,0,0)))throw new AssertionError("initial resident");
            }
            persist(store,save(initial,held),held);
            eq(reopen(store,physics,held).population("creature",settings).size(),19);
            var layout=new RegionLayout();layout.update(layoutPlayers,List.of());
            var manual=run(reopen(store,physics,held),physics,settings,candidates,held,layout.snapshot(),true);
            var actual=run(reopen(store,physics,held),physics,settings,candidates,held,layout.snapshot(),false);
            eq(actual,manual);eq(bytes(actual.rows()),bytes(manual.rows()));
            if(actual.population()<=19||actual.attempts().isEmpty())throw new AssertionError("no native supported local-cap crossing");
            for(var event:actual.attempts())if(event.position().x()<512)throw new AssertionError("saturated initial local cap spent RNG");
            persist(store,actual.rows(),held);
            var coldRows=new HashMap<ChunkPos,List<CompoundTag>>();
            for(var c:held){var rows=store.read(c).entities();if(!rows.isEmpty())coldRows.put(c,rows);}
            eq(bytes(coldRows),bytes(actual.rows()));
            var cold=reopen(store,physics,held);
            eq(cold.population("creature",settings).size(),actual.population());
            eq(cold.population("creature",settings).stream().filter(p->p.x()<512).count(),10L);
            System.out.println("50 physically held stock columns: initial local caps 10/9, "+(actual.population()-19)+" admitted on second region only; native owner order/RNG and raw resident sidecar rows match, cold population "+actual.population());
        }
    }

    public static void main(String[] args)throws Exception{
        String rows=nativeRows();String expected;
        try(var stream=Objects.requireNonNull(SpawnLocalCapsTest.class.getResourceAsStream("spawn-local-caps-native.tsv"))){expected=new String(stream.readAllBytes(),StandardCharsets.UTF_8);}
        eq(rows,expected);
        System.out.println("21 actual native local-cap snapshots, strict boundary, 12 players, both categories and generation match");
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null){calcite.test.StandaloneSkip.missing("stock server bundle");return;}
        var dir=Files.createTempDirectory("spawn-local-caps");
        try{physical(dir,StockSpawnSettings.load(Path.of(bundle)));}finally{try(var stream=Files.walk(dir)){for(var at:stream.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(at);}}
    }
}
