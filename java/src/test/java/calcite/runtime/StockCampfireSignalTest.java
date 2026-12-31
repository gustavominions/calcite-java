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

/** Native dry campfire shape, actual holder state and same-kind ticker/row. */
public final class StockCampfireSignalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(115,97);
    private static final int STONE=state("stone"),DIRT=state("dirt"),
            HAY=state("hay_block","axis","y"),HAY_X=state("hay_block","axis","x"),
            WET_STATE=state("campfire","lit","false","signal_fire","false","waterlogged","true");
    private static final BlockPos WET=at(32);
    private static final String COD_HINT="minecraft:cooked_cod_from_campfire_cooking";
    private record Key(int before,Direction notified,int neighbor){}
    private record Native(int after, boolean retireHint){}
    private record Case(BlockPos pos,int before,int after,int below,int replacement,boolean warm){}
    private record Notice(BlockPos pos,int state,int flags){}
    private static void require(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static int state(String name,String... values){
        var p=new LinkedHashMap<String,Tag>();
        for(int i=0;i<values.length;i+=2)p.put(values[i],new StringTag(values[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int i){return new BlockPos(COL.x()*16+8,-48+8*i,COL.z()*16+8);}
    private static Map<Key,Native> reference()throws Exception{
        var out=new LinkedHashMap<Key,Native>();
        try(var in=Objects.requireNonNull(StockCampfireSignalTest.class.getResourceAsStream("stock-campfire-signal-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                int[] a=Arrays.stream(line.split("\t")).mapToInt(Integer::parseInt).toArray();
                var key=new Key(a[0],Direction.values()[a[1]],a[2]);var next=new Native(a[3],a[4]==1);
                require(out.put(key,next)==null,"unique native rows");
                require(LiveCampfireSignal.next(key.before(),key.notified(),key.neighbor())==next.after()
                        &&next.retireHint()==(next.after()!=key.before()),"native dry projection "+line);
            }
        }
        require(out.size()==960,"all 32 dry states, six directions, five neighbors");
        require(!LiveCampfireSignal.dry(WET_STATE)&&LiveCampfireSignal.next(WET_STATE,Direction.DOWN,HAY)==-1,"wet source remains unadmitted");
        return out;
    }
    private static List<Case> cases(Map<Key,Native> nativeRows){
        var out=new ArrayList<Case>();var all=new LinkedHashSet<Integer>();
        for(var k:nativeRows.keySet())all.add(k.before());
        for(int s:all){
            String text=R.commandText(s);
            boolean signal=text.contains("signal_fire=true"),warm=text.contains("lit=true")&&text.contains("facing=north");
            int from=signal?HAY:STONE,to=signal?STONE:HAY;
            var next=nativeRows.get(new Key(s,Direction.DOWN,to));require(next.retireHint(),"actual signal toggle");
            out.add(new Case(at(out.size()),s,next.after(),from,to,warm));
        }
        require(out.size()==32&&out.stream().filter(Case::warm).count()==4,"all dry states and four actual warmed tickers");
        return List.copyOf(out);
    }
    private static CompoundTag item(int slot,String name)throws Exception{
        var fields=new LinkedHashMap<String,Tag>(StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:"+name),1,List.of())).children());
        fields.put("Slot",new ByteTag((byte)slot));return new CompoundTag(fields);
    }
    private static CompoundTag row(BlockPos p,boolean warm)throws Exception{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:campfire"));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        fields.put("Items",new ListTag(10,List.of(item(0,"cod"),item(2,"beef"))));
        fields.put("CookingTimes",new IntArrayTag(new int[]{warm?599:27,0,31,0}));
        fields.put("CookingTotalTimes",new IntArrayTag(new int[]{600,0,600,0}));
        fields.put("keepPacked",new ByteTag((byte)0));fields.put("fixture:opaque",new StringTag("preserve actual row"));
        return new CompoundTag(fields);
    }
    private static Path regions(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,List<Case> cases)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var c=new ChunkPos(COL.x()+dx,COL.z()+dz);
            var doc=ChunkNbtDocument.createFull(c,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));
            if(c.equals(COL)){
                var cells=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
                for(var fire:cases){cells.put(fire.pos(),fire.before());cells.put(fire.pos().offset(0,-1,0),fire.below());rows.add(row(fire.pos(),fire.warm()));}
                cells.put(WET,WET_STATE);cells.put(WET.offset(0,-1,0),STONE);rows.add(row(WET,false));
                fields.put("block_entities",new ListTag(10,rows));doc=doc.withTag(new CompoundTag(fields));
                var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var file=AnvilRegionFile.open(regions(root),c.regionX(),c.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static CompoundTag savedRow(ChunkNbtDocument doc,BlockPos p){
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(CompoundTag.class::cast)
                .filter(row->new IntTag(p.x()).equals(row.children().get("x"))&&new IntTag(p.y()).equals(row.children().get("y"))
                        &&new IntTag(p.z()).equals(row.children().get("z"))).toList();
        require(rows.size()==1,"actual sole campfire row "+p);return rows.getFirst();
    }
    private static void same(CompoundTag a,CompoundTag b)throws Exception{
        require(a.equals(b)&&Arrays.equals(NbtCodec.writeNetwork(a),NbtCodec.writeNetwork(b)),"byte-preserved cooking row");
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held campfire column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static void put(LivePlayWorld w,BlockPos p,int s)throws Exception{
        require(w.replace(p,s,3).isPresent(),"actual support changed "+p);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=cases(reference());var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-campfire-signal");var retained=new LinkedHashMap<BlockPos,CompoundTag>();
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,cases);
            var targets=new HashSet<BlockPos>();for(var c:cases)targets.add(c.pos());
            var edits=new ArrayList<Notice>();var worldRef=new AtomicReference<LivePlayWorld>();var stationsRef=new AtomicReference<LiveStockStations>();
            var pubs=new LiveBlockPublications();var normal=new AtomicBoolean(false);
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&worldRef.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());
                            if(targets.contains(p)){
                                require(stationsRef.get().campfireHint(p)==null,"native hint retired before physical outward state");
                                require(worldRef.get().blockEntity(p).orElseThrow().equals(retained.get(p)),"unchanged row at actual publication");
                                edits.add(new Notice(p,e.block().stateId(),worldRef.get().updateFlags()));
                            }
                        }
                    },(java.util.function.BooleanSupplier)normal::get,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new StockEntityIds(),12345L);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();var stations=live.stations();
                worldRef.set(world);stationsRef.set(stations);
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"held actual stock ticker");
                    normal.set(true);owner.tick();normal.set(false);
                    var items=owner.liveItems(DIM).orElseThrow();
                    require(items.views().size()==4,"four existing native cooked stacks used solely to warm the real hint");
                    for(var c:cases){
                        var row=world.blockEntity(c.pos()).orElseThrow();require(LiveStockStations.ordinaryNativeCampfireRow(row),"ordinary saved row");
                        retained.put(c.pos(),row);
                        require(Objects.equals(stations.campfireHint(c.pos()),c.warm()?COD_HINT:null),"real native cooking hint "+c+" got "+stations.campfireHint(c.pos()));
                    }
                    retained.put(WET,world.blockEntity(WET).orElseThrow());
                    var random=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=random.snapshot();
                    pubs.drain();
                    for(var c:cases){
                        var p=c.pos();var originalHint=stations.campfireHint(p);var before=retained.get(p);
                        require(world.state(p).orElseThrow()==c.before(),"held old dry source");
                        edits.clear();
                        put(world,p.offset(0,1,0),HAY);put(world,p.offset(0,1,0),0);
                        // A bottom notification that keeps the same signal is
                        // also a no-op (hay axis or a different nonhay block).
                        put(world,p.offset(0,-1,0),c.below()==HAY?HAY_X:DIRT);
                        require(edits.isEmpty()&&world.state(p).orElseThrow()==c.before()
                                &&Objects.equals(stations.campfireHint(p),originalHint),"non-DOWN and same-signal state/hint retained");
                        same(world.blockEntity(p).orElseThrow(),before);
                        put(world,p.offset(0,-1,0),c.replacement());
                        require(edits.equals(List.of(new Notice(p,c.after(),2)))&&world.state(p).orElseThrow()==c.after()
                                &&stations.campfireHint(p)==null,"actual native signal projection and one flags-2 edit");
                        same(world.blockEntity(p).orElseThrow(),before);
                    }
                    edits.clear();put(world,WET.offset(0,-1,0),HAY);
                    require(edits.isEmpty()&&world.state(WET).orElseThrow()==WET_STATE,"wet path unchanged");
                    same(world.blockEntity(WET).orElseThrow(),retained.get(WET));
                    require(items.views().size()==4&&random.snapshot().equals(mark)&&pubs.drain().isEmpty(),"shape does not cook/spill/draw/add effects");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(regions(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var c:cases){
                    require(saved(doc,c.pos())==c.after(),"cold actual signal "+c);same(savedRow(doc,c.pos()),retained.get(c.pos()));
                }
                require(saved(doc,WET)==WET_STATE,"cold wet retention");same(savedRow(doc,WET),retained.get(WET));
                var q=SavedChunkTicks.stockOwner().read(COL,doc.tag());
                var wet=q.fluids().stream().filter(t->t.position().equals(WET)).toList();
                require(wet.size()==1&&wet.getFirst().kind()==1&&wet.getFirst().delay()==5,"original wet water queue preserved "+wet);
                require(q.blocks().stream().noneMatch(t->targets.contains(t.position())),"no substitute block tick");
            }
            // Cold ordinary FULL reopen does not re-create or clear the
            // physical cooking rows; the warm recipe cache is transient.
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new StockEntityIds(),12346L);owner.bindFunctionRunner(ignored->{});
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();
                worldRef.set(live.world());stationsRef.set(live.stations());
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();
                    for(var c:cases){require(live.world().state(c.pos()).orElseThrow()==c.after()&&live.stations().campfireHint(c.pos())==null,"cold exact state/ticker");same(live.world().blockEntity(c.pos()).orElseThrow(),retained.get(c.pos()));}
                }
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("960 exact native campfire signal rows; 32 real normal/soul dry shape transitions, four actual warmed cache retirements, byte-preserved 33 cold cooking rows, original wet queue and no extra shape effects");
    }
}
