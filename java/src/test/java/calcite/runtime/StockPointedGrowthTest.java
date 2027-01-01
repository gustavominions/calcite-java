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
public final class StockPointedGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(-91,106);
    private static final int X=COLUMN.x()*16+3,Z=COLUMN.z()*16+4;
    private static final BlockPos RECEIVER=new BlockPos(COLUMN.x()*16+14,-35,COLUMN.z()*16+7);
    private static final BlockPos SHELL=new BlockPos(COLUMN.x()*16+14,-35,COLUMN.z()*16+14);
    private record Notice(BlockPos pos,int state,int flags){}
    private record Row(int n,int scene,long seed,int tick,BlockPos root,int source,List<Integer> before,List<Integer> after,
                       long rng,List<Notice> notices){}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static List<Integer> ints(String value){return Arrays.stream(value.split(",")).map(Integer::parseInt).toList();}
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockPointedGrowthTest.class.getResourceAsStream("stock-pointed-growth-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                String[] a=line.split("\t");eq(a.length,9);
                var p=new BlockPos(X+4*((out.size()/15)%3),310-25*(out.size()%15),Z+7*(out.size()/45));
                var notices=new ArrayList<Notice>();
                if(!a[8].equals("-"))for(var item:a[8].split(";")){
                    String[] q=item.split(":");
                    notices.add(new Notice(p.offset(0,1-Integer.parseInt(q[0]),0),Integer.parseInt(q[1]),Integer.parseInt(q[2])));
                }
                out.add(new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Long.parseLong(a[2]),Integer.parseInt(a[3]),
                        p,Integer.parseInt(a[4]),ints(a[5]),ints(a[6]),Long.parseLong(a[7]),List.copyOf(notices)));
            }
        }
        eq(out.size(),90);return List.copyOf(out);
    }
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,List<Row> rows)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
        var palettes=new TreeMap<Integer,RuntimePalette>();
        for(var row:rows){
            for(int i=0;i<row.before.size();i++){
                var p=row.root.offset(0,1-i,0);
                palettes.computeIfAbsent(p.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                    .set(p.x()&15,p.y()&15,p.z()&15,row.before.get(i));
            }
            put(palettes,row.root.offset(0,2,0),row.source);
        }
        // Dry growth with a real cauldron would invoke transfer; that
        // remains outside the new no-fluid owner. Occupied side shell
        // must also refuse before consuming a draw.
        int spike=rows.getFirst().before.get(1),roof=rows.getFirst().before.get(0),water=rows.getFirst().source;
        for(var p:List.of(RECEIVER,SHELL)){
            put(palettes,p,spike);put(palettes,p.offset(0,1,0),roof);put(palettes,p.offset(0,2,0),water);
        }
        put(palettes,RECEIVER.offset(0,-3,0),R.blockStates().decode(new StringTag("minecraft:cauldron")));
        put(palettes,SHELL.offset(1,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
        for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey())
            .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue())
            .withLight(false,new NibbleLayer(0)).withLight(true,new NibbleLayer(15)));
        Files.createDirectories(region(root));
        try(var disk=AnvilRegionFile.open(region(root),COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(disk,AnvilCompression.DEFLATE,1);
        }
    }
    private static void put(Map<Integer,RuntimePalette> palettes,BlockPos p,int s){
        palettes.computeIfAbsent(p.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                .set(p.x()&15,p.y()&15,p.z()&15,s);
    }
    private static int physical(ChunkNbtDocument doc,BlockPos p)throws Exception{
        return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
            .get(p.x()&15,p.y()&15,p.z()&15);
    }
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(conf==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var rows=rows();var assets=Path.of(conf);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-pointed-growth");
        int changes=0,edits=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,rows);
            try(var save=SavedWorldStart.open(root)){
                var notices=new ArrayList<Notice>();var ref=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&ref.get()!=null&&e.block()!=null)notices.add(new Notice(BlockPos.unpack(e.block().packedPosition()),
                                    e.block().stateId(),ref.get().updateFlags()));
                        },(java.util.function.BooleanSupplier)()->false,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();ref.set(live.world());
                    try(var hold=level.holdSpawn(COLUMN)){
                        StockLocalBlockCommandOwnerTest.load(level,COLUMN);owner.tick();pubs.drain();
                        var count=owner.liveItems(DIM).orElseThrow().views().size();
                        for(var row:rows){
                            eq(live.world().state(row.root.offset(0,2,0)).orElseThrow(),row.source);
                            for(int i=0;i<row.before.size();i++)eq(live.world().state(row.root.offset(0,1-i,0)).orElseThrow(),row.before.get(i));
                            var random=new StockLevelRandom(row.seed);notices.clear();
                            live.randomTick(row.root.offset(0,1-row.tick,0),random);
                            if(random.snapshot().seed()!=row.rng)throw new AssertionError("RNG mismatch "+row+" got "+random.snapshot().seed());
                            for(int i=0;i<row.after.size();i++)eq(live.world().state(row.root.offset(0,1-i,0)).orElseThrow(),row.after.get(i));
                            eq(notices,row.notices);
                            eq(live.world().state(row.root.offset(0,2,0)).orElseThrow(),row.source);
                            eq(pubs.drain().stream().filter(packet->packet.effect()!=null).toList(),List.of());
                            if(!notices.isEmpty())changes++;
                            edits+=notices.size();
                        }
                        for(var guard:List.of(RECEIVER,SHELL)){
                            int before=live.world().state(guard).orElseThrow();
                            var random=new StockLevelRandom(4293);long rng=random.snapshot().seed();notices.clear();
                            live.randomTick(guard,random);eq(random.snapshot().seed(),rng);
                            eq(live.world().state(guard).orElseThrow(),before);eq(notices,List.of());eq(pubs.drain(),List.of());
                        }
                        eq(owner.liveItems(DIM).orElseThrow().views().size(),count);
                    }
                }
            }
            try(var disk=AnvilRegionFile.openReadOnly(region(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(disk.read(COLUMN).orElseThrow());
                for(var row:rows){
                    eq(physical(doc,row.root.offset(0,2,0)),row.source);
                    for(int i=0;i<row.after.size();i++)eq(physical(doc,row.root.offset(0,1-i,0)),row.after.get(i));
                }
                var queue=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                eq(queue.fluids(),List.of());eq(queue.blocks(),List.of());
                eq(physical(doc,RECEIVER.offset(0,-3,0)),R.blockStates().decode(new StringTag("minecraft:cauldron")));
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("90 native pointed-dripstone source rows, "+changes+" positive growths, "+edits+" ordered notices, 2160 cold states/source blocks, no queued fluid/transfer, cauldron and shell refusal");
    }
}
