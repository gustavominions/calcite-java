package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Held same-kind shelf metadata writes, no actual power or item use. */
public final class StockShelfChainTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(117,99);
    private static final Direction[] LEFT={Direction.EAST,Direction.SOUTH,Direction.WEST,Direction.NORTH};
    private static final BlockPos CONTROL=at(52);
    private record Native(int wood,int facing,int scene,int flags,int requested,List<Integer> before,List<Integer> after,List<Relative> notices){}
    private record Relative(int offset,int previous,int state,int flags){}
    private record Case(BlockPos pos,Native row){}
    private record Notice(BlockPos pos,int previous,int state,int flags){}
    private static void require(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static BlockPos at(int n){return new BlockPos(COL.x()*16+8,-48+6*n,COL.z()*16+8);}
    private static BlockPos offset(BlockPos p,Direction left,int n){
        for(int i=0;i<Math.abs(n);i++)p=(n<0?left.opposite():left).move(p);
        return p;
    }
    private static List<Integer> ints(String s){return Arrays.stream(s.split(",")).map(Integer::parseInt).toList();}
    private static List<Native> reference()throws Exception{
        var rows=new ArrayList<Native>();var root=new BlockPos(8,64,8);
        try(var in=Objects.requireNonNull(StockShelfChainTest.class.getResourceAsStream("stock-shelf-chain-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var row=line.split("\t");var notices=new ArrayList<Relative>();
                for(String v:row[7].split(";")){
                    var a=Arrays.stream(v.split(":")).mapToInt(Integer::parseInt).toArray();
                    notices.add(new Relative(a[0],a[1],a[2],a[3]));
                }
                var c=new Native(Integer.parseInt(row[0]),Integer.parseInt(row[1]),Integer.parseInt(row[2]),Integer.parseInt(row[3]),
                        Integer.parseInt(row[4]),ints(row[5]),ints(row[6]),List.copyOf(notices));
                var plan=LiveShelfChain.projection(root,c.before().get(3),c.requested(),c.flags(),c.before());
                require(plan!=null&&plan.after().equals(c.after()),"native shelf chain geometry "+line);
                var want=c.notices().stream().map(n->new Notice(offset(root,LEFT[c.facing()],n.offset()),n.previous(),n.state(),n.flags())).toList();
                var got=plan.writes().stream().map(n->new Notice(n.pos(),n.publicationBefore(),n.after(),n.flags())).toList();
                require(got.equals(want),"exact native ordered chain publication "+line+" got "+got);
                rows.add(c);
            }
        }
        require(rows.size()==1352,"all thirteen wood families, four facings, 13 scenes and two flag profiles");
        var c=rows.getFirst();var wrong=new ArrayList<>(c.before());wrong.set(4,-1);
        require(LiveShelfChain.projection(root,c.before().get(3),c.requested(),3,wrong)==null,"unknown held state");
        require(LiveShelfChain.projection(root,c.before().get(3),c.requested(),11,c.before())==null,"unadmitted flag");
        require(!LiveShelfChain.source(c.before().get(3),c.before().get(3),3),"unchanged source");
        return List.copyOf(rows);
    }
    private static List<Case> cases(List<Native> rows){
        var cases=new ArrayList<Case>();
        for(var n:rows)if(n.scene()==(n.wood()*4+n.facing())%13&&n.flags()==(n.facing()%2==0?2:3))
            cases.add(new Case(at(cases.size()),n));
        require(cases.size()==52&&cases.stream().mapToInt(c->c.row().notices().size()).sum()==104,"52 real local chain edits and 104 expected publications");
        return List.copyOf(cases);
    }
    private static CompoundTag shelfRow(BlockPos p,boolean nonempty)throws Exception{
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:shelf"));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        if(nonempty){
            var item=new LinkedHashMap<String,Tag>(StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:stone"),1,List.of())).children());
            item.put("Slot",new ByteTag((byte)0));fields.put("Items",new ListTag(10,List.of(new CompoundTag(item))));
        }else fields.put("Items",new ListTag(0,List.of()));
        fields.put("align_items_to_bottom",new ByteTag((byte)((p.x()+p.y()+p.z())&1)));
        if((p.x()&1)==0)fields.put("keepPacked",new ByteTag((byte)0));
        return new CompoundTag(fields);
    }
    private static Path regions(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,Map<BlockPos,Integer> cells,Map<BlockPos,CompoundTag> saved)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(col.equals(COL)){
                fields.put("block_entities",new ListTag(10,new ArrayList<Tag>(saved.values())));
                doc=doc.withTag(new CompoundTag(fields));var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var file=AnvilRegionFile.open(regions(root),col.regionX(),col.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4);
        if(section.isEmpty())return 0;
        return section.orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static CompoundTag savedRow(ChunkNbtDocument doc,BlockPos p){
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(CompoundTag.class::cast)
                .filter(row->new IntTag(p.x()).equals(row.children().get("x"))&&new IntTag(p.y()).equals(row.children().get("y"))
                        &&new IntTag(p.z()).equals(row.children().get("z"))).toList();
        require(rows.size()==1,"unchanged physical shelf identity "+p);return rows.getFirst();
    }
    private static void same(CompoundTag a,CompoundTag b)throws Exception{
        require(a.equals(b)&&Arrays.equals(NbtCodec.writeNetwork(a),NbtCodec.writeNetwork(b)),"unchanged raw shelf row");
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held shelf column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    public static void main(String[] args)throws Exception{
        var nativeRows=reference();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=cases(nativeRows);var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var initial=new LinkedHashMap<BlockPos,Integer>();var expected=new LinkedHashMap<BlockPos,Integer>();var rows=new LinkedHashMap<BlockPos,CompoundTag>();
        for(var c:cases)for(int i=0;i<7;i++){
            var p=offset(c.pos(),LEFT[c.row().facing()],i-3);int before=c.row().before().get(i),after=c.row().after().get(i);
            initial.put(p,before);expected.put(p,after);
            if(before!=0)rows.put(p,shelfRow(p,false));
        }
        // Existing nonempty shelf remains entirely outside this new owner's
        // scope. Its original same-kind center write is still allowed by
        // the existing editor, but there is no new chain/slot side effect.
        var control=nativeRows.stream().filter(n->n.wood()==0&&n.facing()==0&&n.scene()==1&&n.flags()==3).findFirst().orElseThrow();
        var beside=offset(CONTROL,LEFT[0],1);
        initial.put(CONTROL,control.before().get(3));initial.put(beside,control.before().get(4));
        expected.put(CONTROL,control.requested());expected.put(beside,control.before().get(4));
        rows.put(CONTROL,shelfRow(CONTROL,false));rows.put(beside,shelfRow(beside,true));
        require(rows.size()==158,"156 ordinary dry physical shelf rows plus two refusal-control rows");
        var temp=Files.createTempDirectory("stock-shelf-chain");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,initial,rows);
            var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());
                            require(worldRef.get().blockEntity(p).orElseThrow().equals(rows.get(p)),"BE preserved at actual outward state");
                            edits.add(new Notice(p,worldRef.get().previousState(),e.block().stateId(),worldRef.get().updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->false,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();worldRef.set(world);
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"actual held FULL");
                    var rand=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=rand.snapshot();
                    for(var c:cases){
                        var n=c.row();var p=c.pos();var left=LEFT[n.facing()];
                        for(int i=0;i<7;i++)require(world.state(offset(p,left,i-3)).orElseThrow()==n.before().get(i),"actual original held line");
                        edits.clear();var actual=world.replace(p,n.requested(),n.flags()).orElseThrow();
                        var want=n.notices().stream().map(v->new Notice(offset(p,left,v.offset()),v.previous(),v.state(),v.flags())).toList();
                        require(edits.equals(want)&&actual.block().stateId()==n.after().get(3),"native ordered physical nested writes "+n+" actual "+edits);
                        for(int i=0;i<7;i++){
                            var member=offset(p,left,i-3);int out=n.after().get(i);
                            require(world.state(member).orElseThrow()==out,"actual final supported chain");
                            if(out!=0)same(world.blockEntity(member).orElseThrow(),rows.get(member));
                        }
                    }
                    edits.clear();world.replace(CONTROL,control.requested(),3).orElseThrow();
                    require(edits.equals(List.of(new Notice(CONTROL,control.before().get(3),control.requested(),3)))&&
                            world.state(beside).orElseThrow()==control.before().get(4),"nonempty checked row refused new local chain");
                    same(world.blockEntity(CONTROL).orElseThrow(),rows.get(CONTROL));same(world.blockEntity(beside).orElseThrow(),rows.get(beside));
                    require(rand.snapshot().equals(mark)&&owner.liveItems(DIM).orElseThrow().views().isEmpty()&&pubs.drain().isEmpty(),
                            "no new RNG, items, events or sound");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(regions(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var e:expected.entrySet())require(saved(doc,e.getKey())==e.getValue(),"cold chain state "+e.getKey());
                for(var e:rows.entrySet())same(savedRow(doc,e.getKey()),e.getValue());
                require(((ListTag)doc.tag().children().get("block_entities")).elements().size()==rows.size(),"cold all and only existing rows");
                require(SavedChunkTicks.stockOwner().read(COL,doc.tag()).blocks().isEmpty(),"no substitute block timers");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("1352 exact native wooden shelf metadata rows; 52 actual same-kind writes, 104 ordered native publications, 156 cold empty rows, two nonempty control rows untouched and no inventory/power interaction");
    }
}
