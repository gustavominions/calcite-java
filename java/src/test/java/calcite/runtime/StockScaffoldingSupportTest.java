package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exact native supported shape/tick body, real producer, physical pending
 * queue on cold reopen, one changed write and one subsequent stable tick. */
public final class StockScaffoldingSupportTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(112,95);
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final int AIR=0,STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
            KIND=R.blockStates().decode(new StringTag("minecraft:scaffolding"));
    private static final BlockPos UNSUPPORTED=at(30),WET=at(31);
    private record Native(int old,boolean bottom,int scene,int before,int below,int[] sides,int after,
                          int writes,int flags,int shapeAttempts,boolean nextTick){}
    private record Case(BlockPos pos,Native row,boolean placement){}
    private record Notice(BlockPos pos,int state,int flags){}
    private static void require(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static BlockPos at(int n){return new BlockPos(COL.x()*16+8,-48+8*n,COL.z()*16+8);}
    private static int state(int distance,boolean bottom,boolean wet){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:scaffolding"),
                "properties",new CompoundTag(Map.of("bottom",new StringTag(Boolean.toString(bottom)),
                        "distance",new StringTag(Integer.toString(distance)),
                        "waterlogged",new StringTag(Boolean.toString(wet)))))));
    }
    private static int distance(int id){
        String text=R.commandText(id);int off=text.indexOf("distance=")+9;
        return Character.digit(text.charAt(off),10);
    }
    private static List<Native> nativeRows()throws Exception{
        var result=new ArrayList<Native>();
        try(var in=Objects.requireNonNull(StockScaffoldingSupportTest.class.getResourceAsStream("stock-scaffolding-support-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                int[] r=Arrays.stream(line.split("\t")).mapToInt(Integer::parseInt).toArray();
                result.add(new Native(r[0],r[1]==1,r[2],r[3],r[4],Arrays.copyOfRange(r,5,9),r[9],r[10],r[11],r[12],r[13]==1));
            }
        }
        require(result.size()==256,"all native supported geometry rows");return List.copyOf(result);
    }
    private static List<Case> cases(List<Native> rows){
        var out=new ArrayList<Case>();
        for(int i=0;i<15;i++){
            final int scene=i;
            var changed=rows.stream().filter(r->r.scene()==scene&&r.old()==7&&!r.bottom()).findFirst().orElseThrow();
            var settled=rows.stream().filter(r->r.scene()==scene&&r.writes()==0).findFirst().orElseThrow();
            require(changed.writes()==1&&changed.nextTick()&&!settled.nextTick(),"native changed/stable pair");
            out.add(new Case(at(out.size()),changed,false));
            out.add(new Case(at(out.size()),settled,true));
        }
        return List.copyOf(out);
    }
    private static void compareMatrix(List<Native> rows,StockFluidFacts facts){
        for(var row:rows){
            int next=LiveScaffoldingSupport.supported(row.before(),row.below(),
                    ()->facts.sturdy(row.below(),Direction.UP.ordinal())?1:0,
                    dir->row.sides()[Arrays.asList(SIDES).indexOf(dir)]);
            require(next==row.after()&&row.shapeAttempts()==2
                    &&row.writes()==(next==row.before()?0:1)
                    &&row.flags()==(next==row.before()?0:3)
                    &&row.nextTick()==(next!=row.before()),"native scaffold geometry "+row);
        }
        require(LiveScaffoldingSupport.supported(state(7,false,false),AIR,()->0,d->AIR)==-1,"distance seven refusal");
        require(LiveScaffoldingSupport.supported(state(7,false,false),AIR,()->0,d->-1)==-1,"unknown side refusal");
        require(LiveScaffoldingSupport.supported(state(7,false,false),STONE,()->-1,d->AIR)==-1,"dynamic floor refusal");
        require(LiveScaffoldingSupport.supported(state(0,false,true),STONE,()->1,d->AIR)==-1,"wet target refusal");
        require(LiveScaffoldingSupport.supported(state(0,false,false),state(0,false,true),()->1,d->AIR)==-1,"wet below refusal");
    }
    private static Path regions(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void chain(Map<BlockPos,Integer> cells,BlockPos start,Direction out,int d){
        // A real dry cantilever: root on stone, each span increases one,
        // leaving its underside air unless it is the root.
        var p=start;
        for(int i=d;i>=0;i--){
            cells.put(p,state(i,i>0,false));
            if(i==0)cells.put(p.offset(0,-1,0),STONE);
            p=out.move(p);
        }
    }
    private static Map<BlockPos,Integer> geometry(List<Case> cases){
        var cells=new LinkedHashMap<BlockPos,Integer>();
        for(var c:cases){
            var row=c.row();var p=c.pos();
            if(!c.placement())cells.put(p,row.before());
            if(LiveScaffoldingSupport.handles(row.below()))chain(cells,p.offset(0,-1,0),Direction.NORTH,distance(row.below()));
            else cells.put(p.offset(0,-1,0),row.below());
            for(int i=0;i<4;i++)if(LiveScaffoldingSupport.handles(row.sides()[i]))
                chain(cells,SIDES[i].move(p),SIDES[i],distance(row.sides()[i]));
        }
        cells.put(UNSUPPORTED,state(7,false,false));
        cells.put(WET,state(0,false,true));cells.put(WET.offset(0,-1,0),STONE);
        return Map.copyOf(cells);
    }
    private static void seed(Path root,Map<BlockPos,Integer> cells)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);
            var doc=ChunkNbtDocument.createFull(col,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
            if(col.equals(COL)){
                var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();
                    palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(
                        RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }
            try(var region=AnvilRegionFile.open(regions(root),col.regionX(),col.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(p)){
                level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>end)throw new AssertionError("held scaffold column unavailable "+p);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){
        require(w.state(p).orElseThrow()==s,"actual "+p+" expected "+R.commandText(s)+" found "+R.commandText(w.state(p).orElseThrow()));
    }
    private static void put(LivePlayWorld w,BlockPos p,int s)throws Exception{
        require(w.replace(p,s,3).isPresent(),"held physical edit "+p);
    }
    private static List<Saved> atQueue(List<Saved> rows,BlockPos p){return rows.stream().filter(t->t.position().equals(p)).toList();}
    private static void cold(Path root,List<Case> cases,Map<BlockPos,Integer> geometry,int pass)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(regions(root),COL.regionX(),COL.regionZ())){
            var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
            var q=SavedChunkTicks.stockOwner().read(COL,doc.tag());
            for(var c:cases){
                var r=c.row();var p=c.pos();
                require(saved(doc,p)==(pass==0?r.before():r.after()),"cold scaffold state "+pass+" "+p);
                var want=pass==0||pass==1&&r.nextTick()?List.of(new Saved(KIND,p,1,0)):List.of();
                require(atQueue(q.blocks(),p).equals(want),"cold queue at "+p+" pass="+pass+": "+atQueue(q.blocks(),p)+" expected "+want);
            }
            var targets=new HashSet<BlockPos>();for(var c:cases)targets.add(c.pos());
            for(var e:geometry.entrySet())if(!targets.contains(e.getKey()))
                require(saved(doc,e.getKey())==e.getValue(),"untouched physical static support "+e.getKey());
            require(atQueue(q.blocks(),UNSUPPORTED).isEmpty()&&atQueue(q.blocks(),WET).isEmpty(),"unadmitted block queues unchanged");
            require(atQueue(q.fluids(),WET).size()==1&&atQueue(q.fluids(),WET).getFirst().delay()==5-pass,
                    "preserve existing wet water queue "+atQueue(q.fluids(),WET));
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var nativeRows=nativeRows();compareMatrix(nativeRows,StockFluidFacts.open(assets.resolve("features.gz")));
        var cases=cases(nativeRows);var initial=geometry(cases);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-scaffolding");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,initial);
            for(int pass=0;pass<3;pass++){
                var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
                var running=new AtomicBoolean(false);
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                                var p=BlockPos.unpack(e.block().packedPosition());
                                edits.add(new Notice(p,e.block().stateId(),worldRef.get().updateFlags()));
                            }
                        },(java.util.function.BooleanSupplier)running::get,true);
                try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();worldRef.set(world);
                    try(var hold=level.holdSpawn(COL)){
                        load(level);owner.tick();require(level.blocksTicking(COL),"actual held scheduled body");
                        var items=owner.liveItems(DIM).orElseThrow();
                        if(pass==0){
                            for(var c:cases){
                                var p=c.pos();var row=c.row();
                                expected(world,p.offset(0,-1,0),row.below());
                                for(int d=0;d<4;d++)expected(world,SIDES[d].move(p),row.sides()[d]);
                                if(c.placement())put(world,p,row.before());
                                else{
                                    expected(world,p,row.before());
                                    put(world,p.offset(0,1,0),STONE);put(world,p.offset(0,1,0),AIR);
                                }
                                require(world.hasBlockTick(KIND,p),"native one-tick producer "+p);
                                expected(world,p,row.before());
                            }
                            for(var p:List.of(UNSUPPORTED,WET)){
                                put(world,p.offset(0,1,0),STONE);put(world,p.offset(0,1,0),AIR);
                                require(!world.hasBlockTick(KIND,p),"unadmitted falling/waterlogged block tick");
                            }
                        }else{
                            var want=new ArrayList<Notice>();
                            for(var c:cases){
                                var row=c.row();var p=c.pos();
                                require(world.hasBlockTick(KIND,p)==(pass==1||row.nextTick()),"actual restored queue "+pass+" "+p);
                                if(pass==1&&row.writes()==1)want.add(new Notice(p,row.after(),3));
                            }
                            edits.clear();running.set(true);owner.tick();
                            for(var c:cases){
                                expected(world,c.pos(),c.row().after());
                                require(world.hasBlockTick(KIND,c.pos())==(pass==1&&c.row().nextTick()),"native retimer/stable tick "+pass+" "+c.pos());
                            }
                            // Native stable neighbors may receive a schedule, but
                            // never a different block state in this held geometry.
                            require(edits.size()==want.size()&&new HashSet<>(edits).equals(new HashSet<>(want)),"actual flags-3 writes "+edits+" expected "+want);
                        }
                        expected(world,UNSUPPORTED,state(7,false,false));expected(world,WET,state(0,false,true));
                        require(items.views().isEmpty(),"no falling/drop owner");
                    }
                }
                cold(root,cases,initial,pass);
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("256 exact native dry scaffold rows; 30 physical placement/shape producers, 15 changed flags-3 states, 15 same-type one-tick retimers, two cold timer cuts, stable neighbors and wet/distance-seven refusal");
    }
}
