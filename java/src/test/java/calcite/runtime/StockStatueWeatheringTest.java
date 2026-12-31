package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPInputStream;

/** Native random tick and actual physical passive row retention, no actor or player path. */
public final class StockStatueWeatheringTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private record Source(int stage,int direction,int pose,int wet,int scene,int before,int neighbor,long seed,
                          int after,long raw,int writes,int flags,int reads){}
    private record Case(Source source,BlockPos pos,int guard){BlockPos near(){return pos.offset(-4,0,0);}}
    private record Edit(long pos,int state,int flags){}
    private static void check(boolean valid,String why){if(!valid)throw new AssertionError(why);}
    private static List<Source> source()throws IOException{
        var output=new ArrayList<Source>();var expectedReads=new ArrayList<BlockPos>();
        for(int dx=-4;dx<=4;dx++)for(int dy=-4;dy<=4;dy++)for(int dz=-4;dz<=4;dz++)
            if(Math.abs(dx)+Math.abs(dy)+Math.abs(dz)<=4&&(dx!=0||dy!=0||dz!=0))expectedReads.add(new BlockPos(8+dx,8+dy,8+dz));
        int[] row=null;int reads=0,totalReads=0,writes=0,admitted=0,admittedWrites=0;
        var projected=new HashSet<Integer>();
        try(var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockStatueWeatheringTest.class.getResourceAsStream("stock-statue-weathering-native.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(String line;(line=in.readLine())!=null;){var f=line.split("\\t");
                switch(f[0]){
                    case "C" -> {check(row==null,"unterminated native row");row=Arrays.stream(f,1,f.length).mapToInt(Integer::parseInt).toArray();reads=0;}
                    case "R" -> {check(row!=null&&reads<128,"unexpected native read");check(expectedReads.get(reads++).equals(new BlockPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]))),"native ordered radius read");}
                    case "Q" -> {
                        check(row!=null,"native end without start");int after=Integer.parseInt(f[1]),w=Integer.parseInt(f[3]),flags=Integer.parseInt(f[4]);
                        var s=new Source(row[0],row[1],row[2],row[3],row[4],row[5],row[6],row[7],after,Long.parseLong(f[2]),w,flags,reads);
                        check((w==1&&flags==3&&after!=s.before())||(w==0&&flags==0&&after==s.before()),"native edit flags");
                        int to=StockStatueWeathering.next(s.before());
                        if(s.stage()<3&&s.wet()==0){
                            check(to>=0&&R.hasBlockEntity(to),"dry projection admitted");admitted++;
                            if(w==1){check(to==after,"exact native dry property projection");projected.add(s.before());admittedWrites++;}
                        }else check(to<0,"terminal/waxed/wet not admitted");
                        output.add(s);row=null;totalReads+=reads;writes+=w;
                    }
                    default -> throw new AssertionError("unknown native witness row");
                }
            }
        }
        check(output.size()==2048&&row==null&&totalReads==77888&&writes==480&&admitted==384&&admittedWrites==240&&projected.size()==48,"complete source matrix");
        int transitions=0;for(int s=0;s<R.blockStates().size();s++)if(StockStatueWeathering.next(s)>=0)transitions++;
        check(transitions==48,"no extra state projections");
        System.out.println("native statue: 2048 exact source decisions, 77888 ordered reads, 480 writes; declared dry slice 384 rows/240 changes/all 48 adjacent states");
        return List.copyOf(output);
    }
    private static List<Case> physicalCases(List<Source> source){
        var result=new ArrayList<Case>();
        for(var s:source){boolean select=s.stage()<4&&s.wet()==0&&(s.scene()==2||s.stage()<3&&s.direction()==0&&s.pose()==0)
                ||s.stage()>=4&&s.wet()==0&&s.direction()==0&&s.pose()==0&&s.scene()==2
                ||s.stage()<4&&s.wet()==1&&s.direction()==0&&s.pose()==0&&s.scene()==2;
            if(select)result.add(new Case(s,position(result.size()),0));}
        var first=result.stream().map(Case::source).filter(s->s.stage()==0&&s.wet()==0&&s.scene()==2).findFirst().orElseThrow();
        for(int guard=1;guard<=4;guard++)result.add(new Case(first,position(result.size()),guard));
        result.add(new Case(first,new BlockPos(90*16,8,90*16+8),5)); // west is not held
        return List.copyOf(result);
    }
    private static BlockPos position(int i){return new BlockPos((80+2*(i/24))*16+8,-48+12*(i%24),90*16+8);}
    private static ChunkPos column(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static List<Tag> rows(Case c){
        if(c.guard()==1)return List.of(); // missing row
        var p=c.pos();var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(c.guard()==2?"minecraft:lectern":"minecraft:copper_golem_statue"));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        if(c.guard()==3)f.put("components",new CompoundTag(Map.of("minecraft:custom_name",new StringTag("unowned statue row"))));
        else if(c.source().pose()%2==0)f.put("components",new CompoundTag(Map.of()));
        if(c.source().direction()%2==0)f.put("keepPacked",new ByteTag((byte)0));
        var row=new CompoundTag(f);return c.guard()==4?List.of(row,row):List.of(row);
    }
    private static List<Tag> savedRows(ChunkNbtDocument doc,BlockPos p){return ((ListTag)doc.tag().children().get("block_entities")).elements().stream()
            .filter(raw->raw instanceof CompoundTag row&&new IntTag(p.x()).equals(row.children().get("x"))&&new IntTag(p.y()).equals(row.children().get("y"))&&new IntTag(p.z()).equals(row.children().get("z"))).toList();}
    private static List<ChunkPacket.BlockEntity> projected(ChunkPacket packet,BlockPos p){return packet.blockEntities().stream()
            .filter(e->e.x()==(p.x()&15)&&e.y()==p.y()&&e.z()==(p.z()&15)).toList();}
    private static Map<ChunkPos,List<Case>> columns(List<Case> cases){var cols=new LinkedHashMap<ChunkPos,List<Case>>();
        for(var c:cases)cols.computeIfAbsent(column(c.pos()),p->new ArrayList<>()).add(c);return cols;}
    private static void seed(Path root,Map<ChunkPos,List<Case>> columns)throws Exception{
        for(var entry:columns.entrySet()){
            var c=entry.getKey();var doc=ChunkNbtDocument.createFull(c,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            var be=new ArrayList<Tag>();var sections=new TreeMap<Integer,RuntimePalette>();
            for(var t:entry.getValue()){
                be.addAll(rows(t));var cells=new LinkedHashMap<BlockPos,Integer>();cells.put(t.pos(),t.source().before());
                cells.put(t.pos().offset(0,-1,0),STONE);if(t.guard()!=5)cells.put(t.near(),t.source().neighbor());
                cells.forEach((p,s)->sections.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                        .set(p.x()&15,p.y()&15,p.z()&15,s));
            }
            fields.put("block_entities",new ListTag(10,be));doc=doc.withTag(new CompoundTag(fields));
            for(var row:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(row.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),row.getValue()));
            try(var region=AnvilRegionFile.open(terrain(root),c.regionX(),c.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>stop)throw new AssertionError("statue holder did not arrive "+p);Thread.sleep(1);}
    }
    private static int saved(ChunkNbtDocument doc,BlockPos pos)throws Exception{
        return doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(pos.x()&15,pos.y()&15,pos.z()&15);
    }
    private static boolean exact(Case c){return c.guard()==0&&c.source().wet()==0;}
    private static int target(Case c){return exact(c)?c.source().after():c.source().before();}
    public static void main(String[] args)throws Exception{
        var source=source();String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=physicalCases(source);var columns=columns(cases);var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-statue-weathering");int changes=0,quiet=0,refused=0;boolean generic=false;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,columns);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var edits=new ArrayList<Edit>();var liveRef=new AtomicReference<LivePlayWorld>();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&e.block()!=null&&liveRef.get()!=null)edits.add(new Edit(e.block().packedPosition(),e.block().stateId(),liveRef.get().updateFlags()));
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();liveRef.set(world);
                    var items=owner.liveItems(DIM).orElseThrow();
                    for(var entry:columns.entrySet())try(var hold=level.holdSpawn(entry.getKey())){
                        var col=entry.getKey();load(level,col);int initialItems=items.views().size();
                        for(var c:entry.getValue()){
                            var p=c.pos();var s=c.source();var before=level.full(col).orElseThrow();
                            check(world.state(p).orElseThrow()==s.before()&&savedRows(before.document(),p).equals(rows(c)),"actual held source row "+c);
                            var oldPacket=projected(before.packet(),p);int next=StockStatueWeathering.next(s.before());
                            if(!generic&&next>=0&&c.guard()==0){
                                check(world.replace(p,next,3).isEmpty(),"ordinary cross-block BE editor remains rejected");generic=true;
                            }
                            if(c.guard()==5)check(world.state(p.offset(-1,0,0)).isEmpty(),"unheld side remained unavailable");
                            edits.clear();var random=new StockLevelRandom(s.seed());long initial=random.snapshot().seed();live.randomTick(p,random);
                            long raw=exact(c)?s.raw():initial;
                            if(c.guard()==5){var first=new StockLevelRandom(s.seed());first.nextFloat();raw=first.snapshot().seed();}
                            check(random.snapshot().seed()==raw,"exact native RNG/guard "+c+" got "+random.snapshot().seed()+" expected "+raw);
                            check(world.state(p).orElseThrow()==target(c),"exact weathered/retained shape "+c);
                            var after=level.full(col).orElseThrow();
                            check(savedRows(after.document(),p).equals(rows(c))&&projected(after.packet(),p).equals(oldPacket),"exact active retained row/projection "+c);
                            if(exact(c)&&s.writes()==1){check(edits.equals(List.of(new Edit(p.pack(),s.after(),3))),"one actual flags3 edit "+c+" "+edits);changes++;}
                            else {check(edits.isEmpty(),"quiet or refused row "+c);if(exact(c))quiet++;else refused++;}
                        }
                        check(items.views().size()==initialItems,"no loot generated");
                    }
                }
            }
            for(var entry:columns.entrySet())try(var region=AnvilRegionFile.openReadOnly(terrain(root),entry.getKey().regionX(),entry.getKey().regionZ())){
                var doc=ChunkNbtDocument.read(region.read(entry.getKey()).orElseThrow());
                for(var c:entry.getValue()){
                    check(saved(doc,c.pos())==target(c)&&savedRows(doc,c.pos()).equals(rows(c)),"cold exact statue/state/row "+c);
                    check(saved(doc,c.pos().offset(0,-1,0))==STONE,"retained support "+c);
                    if(c.guard()!=5)check(saved(doc,c.near())==c.source().neighbor(),"retained weather neighbor "+c);
                }
            }
            check(generic&&changes>=48&&refused==9,"positive full dry coverage and guard slice");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual stock statue: "+cases.size()+" selected owned ticks, "+changes+" flags3 writes, "+quiet+" native quiet, "+refused+" refusals; exact held/cold passive rows and packet projections");
    }
}
