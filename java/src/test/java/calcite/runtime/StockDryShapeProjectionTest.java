package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Pinned native state IDs and original NBT projection agree exhaustively.
 * Existing held shape owners and their wet fallback remain separate. */
public final class StockDryShapeProjectionTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final GeneratedStateCodec C=GeneratedStateCodec.stock();
    private static final int SNOWY=3,MUSHROOM=9,STAIR=24,PANE=25,FENCE=31;
    private static final Direction[] D=Direction.values();
    private static final int AIR=0,STONE=state("stone"),OAK=state("oak_stairs");
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(123,104);
    private record Op(int state,int kind,Direction face,String key,String value,int expected){}
    private record Description(String name,Map<String,String> properties){}
    private static final Description[] LEGACY=new Description[R.blockStates().size()];
    private static volatile long sink;
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String name,String... values){
        var props=new HashMap<String,Tag>();for(int i=0;i<values.length;i+=2)props.put(values[i],new StringTag(values[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static Description description(int state){
        var d=LEGACY[state];if(d!=null)return d;
        String text=R.commandText(state);int start=text.indexOf('[');
        String name=text.substring(0,start<0?text.length():start);
        var p=new HashMap<String,String>();
        if(start>=0)for(String part:text.substring(start+1,text.length()-1).split(",")){
            int i=part.indexOf('=');p.put(part.substring(0,i),part.substring(i+1));
        }
        return LEGACY[state]=new Description(name,Map.copyOf(p));
    }
    // The old LiveBlockUpdates.prop check + with method, including NBT fallback.
    private static int legacy(Op op){
        var d=description(op.state());if(op.value().equals(d.properties().get(op.key())))return op.state();
        var p=new HashMap<>(d.properties());if(!p.containsKey(op.key()))return op.state();
        p.put(op.key(),op.value());var tags=new HashMap<String,Tag>();
        p.forEach((k,v)->tags.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(d.name()),"properties",new CompoundTag(tags))));
    }
    private static int typed(Op op){
        return switch(op.kind()){
            case STAIR -> LiveDryShapeProjection.stairs(op.state(),op.value());
            case SNOWY -> LiveDryShapeProjection.snowy(op.state(),op.value().equals("true"));
            case PANE,FENCE,MUSHROOM -> LiveDryShapeProjection.face(op.state(),op.face(),op.value().equals("true"));
            default -> throw new AssertionError("wrong family");
        };
    }
    private static void append(StringBuilder out,int state,int kind,int d,int scene,int neighbor,int next){
        out.append(state).append('\t').append(kind).append('\t').append(d).append('\t').append(scene).append('\t')
                .append(neighbor).append('\t').append(next).append('\n');
    }
    private static int op(List<Op> ops,int state,int kind,Direction face,String key,String value){
        var input=new Op(state,kind,face,key,value,-1);int next=typed(input);
        require(next>=0&&next==legacy(input)&&R.blockType(state)==R.blockType(next),"native mixed-radix/old codec "+input);
        ops.add(new Op(state,kind,face,key,value,next));return next;
    }
    private static Direction clockwise(Direction d){
        return switch(d){case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;
            default->throw new AssertionError("vertical stair");};
    }
    private static boolean snowy(int s){
        return switch(R.blockName(R.blockType(s))){case "minecraft:grass_block","minecraft:podzol","minecraft:mycelium"->true;default->false;};
    }
    private static boolean mushroom(int s){
        return switch(R.blockName(R.blockType(s))){case "minecraft:brown_mushroom_block","minecraft:red_mushroom_block","minecraft:mushroom_stem"->true;default->false;};
    }
    private static List<Op> matrix()throws Exception{
        var out=new StringBuilder();var ops=new ArrayList<Op>();int states=0,rows=0;
        int[] snow={AIR,state("snow"),state("snow_block"),state("powder_snow")};
        for(int s=0;s<R.blockStates().size();s++){
            int kind=LiveStairShape.handles(s)?STAIR:LiveFencePaneSupport.fence(s)?FENCE:LiveFencePaneSupport.pane(s)?PANE:
                    mushroom(s)?MUSHROOM:snowy(s)?SNOWY:0;
            if(kind==0||"true".equals(C.propertyValue(s,"waterlogged")))continue;
            states++;
            if(kind==STAIR){
                var facing=Direction.valueOf(C.propertyValue(s,"facing").toUpperCase(Locale.ROOT));
                int base=C.withProperty(OAK,"half",C.propertyValue(s,"half"));
                for(int i=0;i<5;i++){
                    int[] neighbors={AIR,AIR,AIR,AIR};
                    if(i!=0){
                        var at=i<=2?facing:facing.opposite();
                        var across=i==1||i==3?clockwise(facing).opposite():clockwise(facing);
                        neighbors[at.ordinal()-2]=C.withProperty(base,"facing",LiveDryShapeProjection.face(across));
                    }
                    var d=D[2+i%4];String shape=LiveStairShape.updated(s,b->neighbors[b.ordinal()-2]);
                    int next=op(ops,s,kind,d,"shape",shape);
                    append(out,s,kind,d.ordinal(),i,neighbors[d.ordinal()-2],next);rows++;
                }
                for(int d=0;d<2;d++){append(out,s,kind,d,0,AIR,s);rows++;}
            }else{
                int[] neighbors=kind==SNOWY?snow:kind==MUSHROOM?new int[]{AIR,s}:new int[]{AIR,STONE};
                for(var d:D)for(int i=0;i<neighbors.length;i++){
                    int n=neighbors[i],next=s;
                    if(kind==SNOWY&&d==Direction.UP)next=op(ops,s,kind,d,"snowy",Boolean.toString(i!=0));
                    else if(kind==MUSHROOM&&i==1)next=op(ops,s,kind,d,LiveDryShapeProjection.face(d),"false");
                    else if((kind==FENCE||kind==PANE)&&d.ordinal()>=2)
                        next=op(ops,s,kind,d,LiveDryShapeProjection.face(d),Boolean.toString(i==1));
                    append(out,s,kind,d.ordinal(),i,n,next);rows++;
                }
            }
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(StandardCharsets.US_ASCII)));
        require(rows==38688&&states==4918&&hash.equals("0992911d68a2bd6f34602e558179cb9fa320cde2021b2aa61307ee984a52438c"),
                "actual native row/state count/digest "+rows+" "+states+" "+hash);
        long changed=ops.stream().filter(o->o.state()!=o.expected()).count();
        require(changed==19468,"native changed projections "+changed);
        System.out.println("38,688 exact native rows, 4,918 dry states, 19,468 state changes; original NBT projection matches");
        return List.copyOf(ops);
    }

    private record Sample(long wall,long cpu,long bytes,long hash){}
    private static Sample run(Op[] ops,boolean fast,int sweeps,com.sun.management.ThreadMXBean bean){
        long thread=Thread.currentThread().threadId();
        long startBytes=bean.getThreadAllocatedBytes(thread),startCpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime(),sum=0;
        for(int k=0;k<sweeps;k++)for(Op o:ops)sum=sum*31+(fast?typed(o):legacy(o));
        long wall=System.nanoTime()-start,cpu=bean.getCurrentThreadCpuTime()-startCpu,bytes=bean.getThreadAllocatedBytes(thread)-startBytes;
        sink=sum;return new Sample(wall,cpu,bytes,sum);
    }
    private static void benchmark(List<Op> ops){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        require(bean.isThreadAllocatedMemorySupported()&&bean.isCurrentThreadCpuTimeSupported(),"measurement counters");
        bean.setThreadAllocatedMemoryEnabled(true);bean.setThreadCpuTimeEnabled(true);
        Op[] inputs=ops.toArray(Op[]::new);long want=0;for(int k=0;k<8;k++)for(Op op:inputs)want=want*31+op.expected();
        for(int i=0;i<4;i++){run(inputs,false,4,bean);run(inputs,true,4,bean);}
        for(int i=0;i<8;i++){
            boolean fast=i%4==1||i%4==2;var sample=run(inputs,fast,8,bean);
            require(sample.hash()==want,"same exact digest in each measured sweep");
            System.out.printf(Locale.ROOT,"%s\t%d\t%.3f\t%.3f\t%d\t%d%n",fast?"typed":"old",inputs.length*8,
                    sample.wall()/1e6,sample.cpu()/1e6,sample.bytes(),sample.hash());
        }
    }
    private record Case(BlockPos pos,Direction direction,int before,int trigger,int after,boolean snow){}
    private record Notice(BlockPos pos,int state,int flags){}
    private static BlockPos at(int i){return new BlockPos(COL.x()*16+8,-44+8*i,COL.z()*16+8);}
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,Map<BlockPos,Integer> cells)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
            if(col.equals(COL)){
                var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }
            try(var file=AnvilRegionFile.open(region(root),col.regionX(),col.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4);if(section.isEmpty())return AIR;
        return section.orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held shape column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static void physical(Path assets)throws Exception{
        var cases=new ArrayList<Case>();var cells=new LinkedHashMap<BlockPos,Integer>();
        int snowBlock=state("snow_block");
        for(String name:List.of("grass_block","podzol","mycelium")){
            for(boolean covered:new boolean[]{false,true}){
                var p=at(cases.size());int before=state(name,"snowy",Boolean.toString(covered));
                cases.add(new Case(p,Direction.UP,before,covered?STONE:snowBlock,state(name,"snowy",Boolean.toString(!covered)),true));
                cells.put(p,before);cells.put(p.offset(0,-1,0),STONE);if(covered)cells.put(p.offset(0,1,0),snowBlock);
            }
        }
        for(String name:List.of("brown_mushroom_block","red_mushroom_block","mushroom_stem"))for(var d:D){
            var p=at(cases.size());int before=state(name,"down","true","up","true","north","true","south","true","west","true","east","true");
            int after=LiveDryShapeProjection.face(before,d,false);
            cases.add(new Case(p,d,before,before,after,false));cells.put(p,before);
        }
        var targets=new HashSet<BlockPos>();for(var c:cases)targets.add(c.pos());
        var temp=Files.createTempDirectory("stock-dry-shape-projection");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,cells);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var edits=new ArrayList<Notice>();var ref=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&ref.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());
                            if(targets.contains(p))edits.add(new Notice(p,e.block().stateId(),ref.get().updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->false,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();ref.set(world);
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"actual held FULL body");
                    var random=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=random.snapshot();
                    for(var c:cases){
                        var p=c.pos();var neighbor=c.direction().move(p);
                        require(world.state(p).orElseThrow()==c.before(),"saved source "+c);
                        edits.clear();world.replace(neighbor,c.trigger(),3).orElseThrow();
                        require(edits.equals(List.of(new Notice(p,c.after(),2)))&&world.state(p).orElseThrow()==c.after(),"native one flags2 state "+c+" "+edits);
                        if(!c.snow()){
                            edits.clear();world.replace(neighbor,AIR,3).orElseThrow();
                            require(edits.isEmpty()&&world.state(p).orElseThrow()==c.after(),"native mushroom face remains hidden after neighbor removal");
                        }
                    }
                    require(random.snapshot().equals(mark)&&owner.liveItems(DIM).orElseThrow().views().isEmpty()&&pubs.drain().isEmpty(),
                            "no additional RNG, items or effects");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(region(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var c:cases)require(saved(doc,c.pos())==c.after()&&saved(doc,c.direction().move(c.pos()))==(c.snow()?c.trigger():AIR),
                        "cold exact local state "+c);
                var ticks=SavedChunkTicks.stockOwner().read(COL,doc.tag());
                require(ticks.blocks().stream().noneMatch(t->targets.contains(t.position()))&&ticks.fluids().stream().noneMatch(t->targets.contains(t.position())),
                        "no timers on dry changed targets");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        require(cases.size()==24,"all mushroom faces and snowy families");
        System.out.println("24 actual cold snowy/mushroom flags2 shape changes and 18 mushroom no-op removals");
    }
    public static void main(String[] args)throws Exception{
        var ops=matrix();
        if(args.length==1&&args[0].equals("--bench")){benchmark(ops);return;}
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        physical(Path.of(config));
    }
}
