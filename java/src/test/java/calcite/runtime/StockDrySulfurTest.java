package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Native dry PotentSulfurBlock projection; actual ordinary state edit,
 * same-kind BE countdown retention and no wet/dynamic side effects. */
public final class StockDrySulfurTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(121,103);
    private static final int AIR=0,STONE=state("stone"),WATER=state("water"),DRY=state("potent_sulfur","potent_sulfur_state","dry"),
            DORMANT=state("potent_sulfur","potent_sulfur_state","dormant");
    private static final BlockPos WET=at(30),OPAQUE=at(31),MISSING=at(32);
    private record Native(int mode,int cover,Direction direction,int before,int top,int after,int countdown,int priorTicker){}
    private record Case(BlockPos pos,Native row){}
    private record Notice(BlockPos pos,int state,int flags){}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static BlockPos at(int i){return new BlockPos(COL.x()*16+8,-48+8*i,COL.z()*16+8);}
    private static int state(String name,String... values){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<values.length;i+=2)fields.put(values[i],new StringTag(values[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static List<Native> reference()throws Exception{
        var rows=new ArrayList<Native>();
        try(var in=Objects.requireNonNull(StockDrySulfurTest.class.getResourceAsStream("stock-dry-sulfur-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                int[] r=Arrays.stream(line.split("\t")).mapToInt(Integer::parseInt).toArray();
                var n=new Native(r[0],r[1],Direction.values()[r[2]],r[3],r[4],r[5],r[6],r[8]);
                require(LiveDrySulfur.next(n.before(),n.top(),true)==n.after()&&n.after()==DRY
                        &&r[6]==r[7]&&r[9]==-1&&n.priorTicker()==(n.mode()==0?-1:20),"actual native dry shape/ticker/countdown "+line);
                rows.add(n);
            }
        }
        require(rows.size()==720,"five modes, twenty-four covers, six native directions");
        require(LiveDrySulfur.next(DORMANT,WATER,false)==-1&&LiveDrySulfur.next(DORMANT,-1,true)==-1
                &&LiveDrySulfur.next(DORMANT,state("moving_piston"),true)==-1,"wet/unknown/dynamic sources remain excluded");
        return List.copyOf(rows);
    }
    private static List<Case> cases(List<Native> rows){
        var out=new ArrayList<Case>();
        for(int i=0;i<5;i++)for(var d:Direction.values()){
            int mode=i,cover=(i*6+d.ordinal())%24;
            var n=rows.stream().filter(r->r.mode()==mode&&r.cover()==cover&&r.direction()==d).findFirst().orElseThrow();
            out.add(new Case(at(out.size()),n));
        }
        require(out.size()==30&&out.stream().filter(c->c.row().before()!=DRY).count()==24,"all modes and directions");
        return List.copyOf(out);
    }
    private static CompoundTag row(BlockPos p,int countdown,boolean opaque){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:potent_sulfur"));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        fields.put("countdown",new IntTag(countdown));if((p.y()&8)!=0)fields.put("keepPacked",new ByteTag((byte)0));
        if(opaque)fields.put("fixture:opaque",new StringTag("unadmitted"));
        return new CompoundTag(fields);
    }
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,Map<BlockPos,Integer> cells,Map<BlockPos,CompoundTag> rows)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(col.equals(COL)){
                fields.put("block_entities",new ListTag(10,new ArrayList<Tag>(rows.values())));
                doc=doc.withTag(new CompoundTag(fields));var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var file=AnvilRegionFile.open(region(root),col.regionX(),col.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int stateAt(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4);if(section.isEmpty())return AIR;
        return section.orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static List<CompoundTag> rowsAt(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(CompoundTag.class::cast)
                .filter(r->new IntTag(p.x()).equals(r.children().get("x"))&&new IntTag(p.y()).equals(r.children().get("y"))
                        &&new IntTag(p.z()).equals(r.children().get("z"))).toList();
    }
    private static void same(CompoundTag a,CompoundTag b)throws Exception{
        require(a.equals(b)&&Arrays.equals(NbtCodec.writeNetwork(a),NbtCodec.writeNetwork(b)),"raw countdown row preserved");
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held sulfur column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    public static void main(String[] args)throws Exception{
        var cases=cases(reference());
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cells=new LinkedHashMap<BlockPos,Integer>();var rows=new LinkedHashMap<BlockPos,CompoundTag>();
        for(var c:cases){
            var n=c.row();var p=c.pos();cells.put(p,n.before());
            cells.put(p.offset(0,1,0),n.direction()==Direction.UP?(n.top()==AIR?STONE:AIR):n.top());
            rows.put(p,row(p,n.countdown(),false));
        }
        cells.put(WET,DRY);cells.put(WET.offset(0,1,0),WATER);rows.put(WET,row(WET,71,false));
        cells.put(OPAQUE,DORMANT);rows.put(OPAQUE,row(OPAQUE,83,true));cells.put(MISSING,DORMANT);
        var targets=new HashSet<BlockPos>();for(var c:cases)targets.add(c.pos());targets.addAll(List.of(WET,OPAQUE,MISSING));
        var temp=Files.createTempDirectory("stock-dry-sulfur");int changed=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,cells,rows);
            var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());if(targets.contains(p)){
                                require(worldRef.get().blockEntity(p).filter(rows.get(p)::equals).isPresent(),"BE retained before ordinary state publication");
                                edits.add(new Notice(p,e.block().stateId(),worldRef.get().updateFlags()));
                            }
                        }
                    },(java.util.function.BooleanSupplier)()->false,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();worldRef.set(world);
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"actual held FULL body");
                    var random=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=random.snapshot();
                    for(var c:cases){
                        var p=c.pos();var n=c.row();require(world.state(p).orElseThrow()==n.before(),"actual saved source mode");
                        same(world.blockEntity(p).orElseThrow(),rows.get(p));
                        edits.clear();
                        var neighbor=n.direction().move(p);int changedNeighbor=n.direction()==Direction.UP?n.top():STONE;
                        require(world.replace(neighbor,changedNeighbor,3).isPresent(),"ordinary neighbor notification");
                        var want=n.before()==DRY?List.<Notice>of():List.of(new Notice(p,DRY,2));
                        require(edits.equals(want)&&world.state(p).orElseThrow()==n.after(),"exact native dry flags/state "+n+" got "+edits);
                        require(world.state(p.offset(0,1,0)).orElseThrow()==n.top(),"dry cover unchanged");
                        same(world.blockEntity(p).orElseThrow(),rows.get(p));changed+=edits.size();
                    }
                    for(var p:List.of(WET,OPAQUE,MISSING)){
                        edits.clear();int before=world.state(p).orElseThrow();
                        world.replace(p.offset(1,0,0),STONE,3).orElseThrow();
                        require(edits.isEmpty()&&world.state(p).orElseThrow()==before,"unadmitted wet or noncanonical/missing row retained");
                    }
                    same(world.blockEntity(WET).orElseThrow(),rows.get(WET));same(world.blockEntity(OPAQUE).orElseThrow(),rows.get(OPAQUE));
                    require(world.blockEntity(MISSING).isEmpty(),"no new block entity");
                    require(random.snapshot().equals(mark)&&owner.liveItems(DIM).orElseThrow().views().isEmpty()&&pubs.drain().isEmpty(),
                            "no added countdown/effects/RNG/items");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(region(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var c:cases){require(stateAt(doc,c.pos())==DRY&&stateAt(doc,c.pos().offset(0,1,0))==c.row().top(),"cold dry state/cover");}
                for(var e:rows.entrySet()){
                    var actual=rowsAt(doc,e.getKey());require(actual.size()==1,"unique cold BE");same(actual.getFirst(),e.getValue());
                }
                require(stateAt(doc,WET)==DRY&&stateAt(doc,WET.offset(0,1,0))==WATER&&
                        stateAt(doc,OPAQUE)==DORMANT&&stateAt(doc,MISSING)==DORMANT&&rowsAt(doc,MISSING).isEmpty(),"cold unadmitted controls");
                require(SavedChunkTicks.stockOwner().read(COL,doc.tag()).blocks().stream().noneMatch(t->targets.contains(t.position())),"no substitute source timer");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        require(changed==24,"twenty-four positive dry projections");
        System.out.println("720 exact native dry sulfur rows; 30 actual local shape notifications, 24 flags-2 dry transitions, 32 unchanged cold countdown rows, three untouched wet/noncanonical/missing controls");
    }
}
