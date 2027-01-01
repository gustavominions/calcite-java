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

/** Real held ordinary stock random callback, exact source math and cold Anvil. */
public final class StockSulfurSpikeGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(-91,106);
    private static final int X=COLUMN.x()*16+4,Z=COLUMN.z()*16+8;
    private record Notice(BlockPos pos,int state,int flags){}
    private record Row(int n,int scene,long seed,int tick,BlockPos root,List<Integer> before,List<Integer> after,
                       long rng,List<Notice> notices){}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static List<Integer> ints(String value){return Arrays.stream(value.split(",")).map(Integer::parseInt).toList();}
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockSulfurSpikeGrowthTest.class.getResourceAsStream("stock-sulfur-spike-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                String[] a=line.split("\t");eq(a.length,8);
                var p=new BlockPos(X+7*(out.size()/18),300-19*(out.size()%18),Z);
                var notices=new ArrayList<Notice>();
                if(!a[7].equals("-"))for(var item:a[7].split(";")){
                    String[] q=item.split(":");
                    notices.add(new Notice(p.offset(0,1-Integer.parseInt(q[0]),0),Integer.parseInt(q[1]),Integer.parseInt(q[2])));
                }
                out.add(new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Long.parseLong(a[2]),Integer.parseInt(a[3]),
                        p,ints(a[4]),ints(a[5]),Long.parseLong(a[6]),List.copyOf(notices)));
            }
        }
        eq(out.size(),36);return List.copyOf(out);
    }
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,List<Row> rows)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
        var palettes=new TreeMap<Integer,RuntimePalette>();
        for(var row:rows)for(int i=0;i<row.before.size();i++){
            var p=row.root.offset(0,1-i,0);
            palettes.computeIfAbsent(p.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                .set(p.x()&15,p.y()&15,p.z()&15,row.before.get(i));
        }
        // One independent guarded root with an occupied lateral shell.
        var guard=new BlockPos(X, -48,Z);
        int spike=rows.getFirst().before.get(1),sulfur=rows.getFirst().before.get(0);
        for(var e:Map.of(guard,spike,guard.offset(0,1,0),sulfur,
                guard.offset(1,-1,0),R.blockStates().decode(new StringTag("minecraft:stone"))).entrySet()){
            var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
        }
        for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey())
            .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue())
            .withLight(false,new NibbleLayer(0)).withLight(true,new NibbleLayer(15)));
        Files.createDirectories(region(root));
        try(var disk=AnvilRegionFile.open(region(root),COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(disk,AnvilCompression.DEFLATE,1);
        }
    }
    private static int physical(ChunkNbtDocument doc,BlockPos p)throws Exception{
        return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
            .get(p.x()&15,p.y()&15,p.z()&15);
    }
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(conf==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var rows=rows();var assets=Path.of(conf);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-sulfur-spike");
        int changes=0,edits=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,rows);
            try(var save=SavedWorldStart.open(root)){
                var notices=new ArrayList<Notice>();var ref=new AtomicReference<LivePlayWorld>();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,new LiveBlockPublications(),
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&ref.get()!=null&&e.block()!=null)notices.add(new Notice(BlockPos.unpack(e.block().packedPosition()),
                                    e.block().stateId(),ref.get().updateFlags()));
                        },(java.util.function.BooleanSupplier)()->false,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();ref.set(live.world());
                    try(var hold=level.holdSpawn(COLUMN)){
                        StockLocalBlockCommandOwnerTest.load(level,COLUMN);owner.tick();
                        var count=owner.liveItems(DIM).orElseThrow().views().size();
                        for(var row:rows){
                            for(int i=0;i<row.before.size();i++)eq(live.world().state(row.root.offset(0,1-i,0)).orElseThrow(),row.before.get(i));
                            var random=new StockLevelRandom(row.seed);notices.clear();
                            live.randomTick(row.root.offset(0,1-row.tick,0),random);
                            if(random.snapshot().seed()!=row.rng)throw new AssertionError("RNG mismatch "+row+" got "+random.snapshot().seed());
                            for(int i=0;i<row.after.size();i++)eq(live.world().state(row.root.offset(0,1-i,0)).orElseThrow(),row.after.get(i));
                            eq(notices,row.notices);
                            if(!notices.isEmpty())changes++;
                            edits+=notices.size();
                        }
                        var guard=new BlockPos(X,-48,Z);int before=live.world().state(guard).orElseThrow();
                        var random=new StockLevelRandom(5121);long rng=random.snapshot().seed();notices.clear();
                        live.randomTick(guard,random);eq(random.snapshot().seed(),rng);
                        eq(live.world().state(guard).orElseThrow(),before);eq(notices,List.of());
                        eq(owner.liveItems(DIM).orElseThrow().views().size(),count);
                    }
                }
            }
            try(var disk=AnvilRegionFile.openReadOnly(region(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(disk.read(COLUMN).orElseThrow());
                for(var row:rows)for(int i=0;i<row.after.size();i++)eq(physical(doc,row.root.offset(0,1-i,0)),row.after.get(i));
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("36 native sulfur-spike source rows, "+changes+" positive growths, "+edits+" ordered notices, 576 cold states; shell refusal");
    }
}
