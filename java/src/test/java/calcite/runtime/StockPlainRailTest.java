package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Native flat plain-rail local topology, held physical state writes only. */
public final class StockPlainRailTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(119,101);
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final BlockPos CONTROL=root(48);
    private record Relative(int x,int z,int previous,int state,int flags){}
    private record Native(int current,int mask,int scene,int flags,int requested,List<Integer> before,List<Integer> after,List<Relative> notices){}
    private record Case(BlockPos pos,Native row){}
    private record Notice(BlockPos pos,int previous,int state,int flags){}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static BlockPos root(int i){return new BlockPos(COL.x()*16+8,-48+7*i,COL.z()*16+8);}
    private static BlockPos at(BlockPos p,int i){return p.offset(i%5-2,0,i/5-2);}
    private static List<Integer> ints(String s){return Arrays.stream(s.split(",")).map(Integer::parseInt).toList();}
    private static int rail(String type,String shape,boolean wet){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("shape",new StringTag(shape));fields.put("waterlogged",new StringTag(Boolean.toString(wet)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"properties",new CompoundTag(fields))));
    }
    private static List<Native> nativeRows()throws Exception{
        var rows=new ArrayList<Native>();var origin=new BlockPos(8,64,8);
        try(var in=Objects.requireNonNull(StockPlainRailTest.class.getResourceAsStream("stock-plain-rail-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var r=line.split("\t");var notices=new ArrayList<Relative>();
                for(String v:r[7].split(";")){
                    var a=Arrays.stream(v.split(":")).mapToInt(Integer::parseInt).toArray();
                    notices.add(new Relative(a[0],a[1],a[2],a[3],a[4]));
                }
                var n=new Native(Integer.parseInt(r[0]),Integer.parseInt(r[1]),Integer.parseInt(r[2]),Integer.parseInt(r[3]),
                        Integer.parseInt(r[4]),ints(r[5]),ints(r[6]),List.copyOf(notices));
                var plan=LivePlainRail.projection(origin,n.requested(),n.flags(),n.before());
                require(plan!=null&&plan.after().equals(n.after()),"exact native final flat line "+line+" got "+plan);
                var want=n.notices().stream().map(v->new Notice(origin.offset(v.x(),0,v.z()),v.previous(),v.state(),v.flags())).toList();
                var got=plan.writes().stream().map(v->new Notice(v.pos(),v.publicationBefore(),v.after(),v.flags())).toList();
                require(got.equals(want),"native ordered reciprocal publication "+line+" got "+got);
                rows.add(n);
            }
        }
        require(rows.size()==1536,"native six requested shapes, sixteen masks, eight contexts, two flags");
        var n=rows.getFirst();var missing=new ArrayList<>(n.before());missing.set(13,-1);
        require(LivePlainRail.projection(origin,n.requested(),n.flags(),missing)==null,"missing held read refused");
        require(!LivePlainRail.source(0,rail("rail","ascending_east",false),3)&&
                !LivePlainRail.source(0,rail("rail","north_south",true),3)&&
                !LivePlainRail.source(0,rail("powered_rail","north_south",false),3)&&
                !LivePlainRail.source(0,rail("detector_rail","north_south",false),3)&&
                !LivePlainRail.source(0,rail("activator_rail","north_south",false),3),"no slope/wet/other rail type admission");
        return List.copyOf(rows);
    }
    private static List<Case> cases(List<Native> rows){
        var result=new ArrayList<Case>();
        for(int mask=0;mask<16;mask++)for(int i=0;i<3;i++){
            int m=mask,s=(mask+3*i)%8,c=(mask+i)%6,f=(i+mask)%2==0?2:3;
            var n=rows.stream().filter(r->r.mask()==m&&r.scene()==s&&r.current()==c&&r.flags()==f).findFirst().orElseThrow();
            result.add(new Case(root(result.size()),n));
        }
        require(result.size()==48&&result.stream().map(c->c.row().current()).distinct().count()==6&&
                result.stream().map(c->c.row().scene()).distinct().count()==8,"all physical shape/context types");
        return List.copyOf(result);
    }
    private static Path regions(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,Map<BlockPos,Integer> initial)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
            if(col.equals(COL)){
                var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:initial.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }
            try(var file=AnvilRegionFile.open(regions(root),col.regionX(),col.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4);if(section.isEmpty())return 0;
        return section.orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held rail column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static void fixture(BlockPos root,Native row,Map<BlockPos,Integer> initial,Map<BlockPos,Integer> expected,boolean admit){
        for(int i=0;i<25;i++){
            var p=at(root,i);initial.put(p,row.before().get(i));expected.put(p,admit?row.after().get(i):i==12?row.requested():row.before().get(i));
            for(int dy:new int[]{-2,-1,1}){
                var shell=p.offset(0,dy,0);int s=dy<0?STONE:0;initial.put(shell,s);expected.put(shell,s);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var nativeRows=nativeRows();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=cases(nativeRows);var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var initial=new LinkedHashMap<BlockPos,Integer>();var expected=new LinkedHashMap<BlockPos,Integer>();
        for(var c:cases)fixture(c.pos(),c.row(),initial,expected,true);
        // A top-shell obstruction is outside this owner. The original
        // center-only editor remains unchanged and no neighbor is reshaped.
        var control=nativeRows.stream().filter(r->r.current()==0&&r.mask()==8&&r.scene()==2&&r.flags()==3).findFirst().orElseThrow();
        fixture(CONTROL,control,initial,expected,false);
        var obstruction=CONTROL.offset(0,1,0);initial.put(obstruction,STONE);expected.put(obstruction,STONE);
        var temp=Files.createTempDirectory("stock-plain-rail");int count=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,initial);
            var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());
                            edits.add(new Notice(p,worldRef.get().previousState(),e.block().stateId(),worldRef.get().updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->false,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();worldRef.set(world);
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"actual held FULL");
                    var random=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=random.snapshot();
                    for(var c:cases){
                        var p=c.pos();var n=c.row();
                        for(int i=0;i<25;i++)require(world.state(at(p,i)).orElseThrow()==n.before().get(i),"actual original local line");
                        edits.clear();var result=world.replace(p,n.requested(),n.flags()).orElseThrow();
                        var want=n.notices().stream().map(v->new Notice(p.offset(v.x(),0,v.z()),v.previous(),v.state(),v.flags())).toList();
                        require(edits.equals(want)&&result.block().stateId()==n.after().get(12),"actual native ordered geometry "+n+" got "+edits);
                        for(int i=0;i<25;i++)require(world.state(at(p,i)).orElseThrow()==n.after().get(i),"actual reciprocal rail state");
                        count+=edits.size();
                    }
                    edits.clear();world.replace(CONTROL,control.requested(),3).orElseThrow();
                    require(edits.equals(List.of(new Notice(CONTROL,0,control.requested(),3))),"obstructed shell retains existing center-only write");
                    for(int i=0;i<25;i++)require(world.state(at(CONTROL,i)).orElseThrow()==(i==12?control.requested():control.before().get(i)),"obstructed shell untouched");
                    require(random.snapshot().equals(mark)&&owner.liveItems(DIM).orElseThrow().views().isEmpty()&&pubs.drain().isEmpty(),
                            "flat source no added RNG/items/events or power effects");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(regions(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var e:expected.entrySet())require(saved(doc,e.getKey())==e.getValue(),"cold held rail/shell cell "+e.getKey());
                var q=SavedChunkTicks.stockOwner().read(COL,doc.tag());require(q.blocks().isEmpty()&&q.fluids().isEmpty(),"no substitute local schedules");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("1536 exact native flat rail rows; 48 actual local writes, "+count+" exact ordered state publications, 4800 cold rail/shell cells and obstruction control, zero new power/movement/drop effects");
    }
}
