package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Actual cold random tick, native RNG/shape source and physical held Anvil. */
public final class StockColdIcicleGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(110,90);
    private static final int X=COL.x()*16+8,Z=COL.z()*16+8;
    private static final int AIR=0,PACKED=R.blockStates().decode(new StringTag("minecraft:packed_ice")),
            MAGMA=R.blockStates().decode(new StringTag("minecraft:magma_block"));
    private static final BlockPos HOT=new BlockPos(X,-59,Z),WET=new BlockPos(X,312,Z);
    private record Notice(BlockPos pos,int state,int flags){}
    private record Case(int n,int scene,int chosen,int ceiling,List<Integer> before,List<Integer> after,long raw,
                        BlockPos root,List<Notice> notices){}
    private static void require(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static List<Integer> ints(String text){return Arrays.stream(text.split(", ")).map(Integer::parseInt).toList();}
    private static List<Case> cases()throws Exception{
        var result=new ArrayList<Case>();
        try(var in=Objects.requireNonNull(StockColdIcicleGrowthTest.class.getResourceAsStream("stock-cold-icicle-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var row=line.split("\\t",-1);
                var pos=new BlockPos(X,-48+12*result.size(),Z);
                var changes=new ArrayList<Notice>();if(!row[7].equals("-"))for(var text:row[7].split(";")){
                    var parts=text.split(":");
                    changes.add(new Notice(pos.offset(0,Integer.parseInt(parts[0])-64,0),Integer.parseInt(parts[1]),Integer.parseInt(parts[2])));
                }
                result.add(new Case(Integer.parseInt(row[0]),Integer.parseInt(row[1]),Integer.parseInt(row[2]),Integer.parseInt(row[3]),
                        ints(row[4]),ints(row[5]),Long.parseLong(row[6]),pos,List.copyOf(changes)));
            }
        }
        require(result.size()==30,"complete native matrix");return List.copyOf(result);
    }
    private static Path regions(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static int icicle(boolean attached,boolean wet){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:icicle"),"properties",
                new CompoundTag(Map.of("attached",new StringTag(Boolean.toString(attached)),"vertical_direction",new StringTag("down"),
                        "thickness",new StringTag("tip"),"waterlogged",new StringTag(Boolean.toString(wet)))))));
    }
    private static void seed(Path root,List<Case> cases)throws Exception{
        var doc=ChunkNbtDocument.createFull(COL,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
        var entries=new LinkedHashMap<BlockPos,Integer>();
        for(var c:cases){
            entries.put(c.root().offset(0,1,0),c.ceiling());
            for(int i=0;i<c.before().size();i++)entries.put(c.root().offset(0,-i,0),c.before().get(i));
        }
        // The unsupported hot non-start would create a native falling
        // body. Do not admit it or draw RNG. The wet root is fenced too.
        entries.put(HOT.offset(0,2,0),PACKED);
        entries.put(HOT.offset(0,1,0),R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:icicle"),"properties",
                new CompoundTag(Map.of("attached",new StringTag("true"),"vertical_direction",new StringTag("down"),
                        "thickness",new StringTag("frustum"),"waterlogged",new StringTag("false")))))));
        entries.put(HOT,icicle(false,false));entries.put(HOT.offset(0,-1,0),MAGMA);
        entries.put(WET.offset(0,1,0),PACKED);entries.put(WET,icicle(true,true));
        var palettes=new TreeMap<Integer,RuntimePalette>();
        for(var e:entries.entrySet()){
            var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,
                    R.blockStates().size(),AIR)).set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
        }
        for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
        try(var r=AnvilRegionFile.open(regions(root),COL.regionX(),COL.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates())
                .orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(System.nanoTime()>end)throw new AssertionError("held icicle column unavailable");
            Thread.sleep(1);
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=cases();var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-cold-icicle");int changed=0,notices=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,cases);
            try(var save=SavedWorldStart.open(root)){
                var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                                var p=BlockPos.unpack(e.block().packedPosition());
                                edits.add(new Notice(p,e.block().stateId(),worldRef.get().updateFlags()));
                            }
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();worldRef.set(live.world());
                    try(var keep=level.holdSpawn(COL)){
                        load(level);var items=owner.liveItems(DIM).orElseThrow();int count=items.views().size();
                        for(var c:cases){
                            for(int i=0;i<c.before().size();i++)require(live.world().state(c.root().offset(0,-i,0)).orElseThrow()==c.before().get(i),"held native input "+c);
                            var random=new StockLevelRandom(c.scene()==0?0:5120);edits.clear();
                            live.randomTick(c.root().offset(0,-c.chosen(),0),random);
                            require(random.snapshot().seed()==c.raw(),"native RNG "+c+" actual "+random.snapshot());
                            for(int i=0;i<c.after().size();i++)require(live.world().state(c.root().offset(0,-i,0)).orElseThrow()==c.after().get(i),"native cold shapes "+c);
                            require(edits.equals(c.notices()),"actual creation/thickness publication order "+edits+" expected "+c.notices());
                            if(!edits.isEmpty())changed++;notices+=edits.size();
                        }
                        for(var pos:List.of(HOT,WET)){
                            int before=live.world().state(pos).orElseThrow();var random=new StockLevelRandom(5120);long raw=random.snapshot().seed();
                            edits.clear();live.randomTick(pos,random);
                            require(edits.isEmpty()&&random.snapshot().seed()==raw&&live.world().state(pos).orElseThrow()==before,
                                    "unsupported falling/wet path retains source");
                        }
                        require(items.views().size()==count,"cold growth or refusal did not spawn any drops/residents");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(regions(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(f.read(COL).orElseThrow());
                for(var c:cases){
                    require(saved(doc,c.root().offset(0,1,0))==c.ceiling(),"cold ceiling");
                    for(int i=0;i<c.after().size();i++)require(saved(doc,c.root().offset(0,-i,0))==c.after().get(i),"cold retained shape/air "+c);
                }
                require(saved(doc,HOT)==icicle(false,false)&&saved(doc,WET)==icicle(true,true),"cold unsupported bodies");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("30 exact cold icicle native rows, "+changed+" positive growths, "+notices+" ordered physical publications, 210 cold block rows and two untouched hot/wet controls");
    }
}
