package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Current native plain station codecs before the actual FULL/save/menu owner. */
public final class StockStationsLoadedFieldsTest {
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final String DIM="minecraft:overworld";
    private static final int Y=72,SY=4;
    private static final IntTag MARKER=new IntTag(443);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static final CompoundTag NO_RECIPES=new CompoundTag(Map.of());
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static final List<String> HEAT=List.of("cooking_time_spent","cooking_total_time","lit_time_remaining","lit_total_time");
    private static final List<String> BREW=List.of("BrewTime","total_brew_time","Fuel","total_fuel");
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int station(String name){
        var props=name.equals("brewing_stand")?Map.<String,Tag>of():Map.<String,Tag>of("lit",new StringTag("false"));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag f(float v){return new FloatTag(v);}
    private static CompoundTag stack(Tag slot,String id,Tag count){
        var map=new LinkedHashMap<String,Tag>();if(slot!=null)map.put("Slot",slot);
        if(count!=null)map.put("count",count);map.put("id",new StringTag(id));return new CompoundTag(map);
    }
    private static CompoundTag canonical(int slot,String id,int count){return stack(new ByteTag((byte)slot),"minecraft:"+id,i(count));}
    private static ListTag items(CompoundTag...stacks){return new ListTag(stacks.length==0?0:10,List.of(stacks));}
    private static final ListTag HEAT_ALIASES=items(stack(new LongTag(0),"raw_iron",i(2)),
            stack(new FloatTag(1.9f),"coal",i(2)),stack(null,"raw_gold",null),
            stack(new ByteTag((byte)3),"stone",i(5)),stack(new ByteTag((byte)-1),"copper_ingot",null));
    private static final ListTag HEAT_ITEMS=items(canonical(0,"raw_gold",1),canonical(1,"coal",2));
    private static final ListTag BREW_ALIASES=items(stack(new LongTag(4),"blaze_powder",i(2)),
            stack(new FloatTag(3.9f),"nether_wart",i(2)),stack(new ByteTag((byte)3),"redstone",i(1)),
            stack(null,"glass_bottle",null),stack(new ByteTag((byte)5),"glass_bottle",i(5)));
    private static final ListTag BREW_ITEMS=items(canonical(0,"glass_bottle",1),canonical(3,"redstone",1),canonical(4,"blaze_powder",2));
    private static final CompoundTag RECIPE_ALIASES=new CompoundTag(fields("iron_ingot",new LongTag(4294967298L),
            "minecraft:gold_ingot",new FloatTag(3.9f)));
    private static final CompoundTag RECIPE_CANONICAL=new CompoundTag(fields("minecraft:iron_ingot",i(2),"minecraft:gold_ingot",i(3)));
    private static Map<String,Tag> heat(ListTag items,int spent,int total,int lit,int litTotal,float speed,CompoundTag recipes){
        return fields("Items",items,"cooking_time_spent",i(spent),"cooking_total_time",i(total),
                "lit_time_remaining",i(lit),"lit_total_time",i(litTotal),"speed_multiplier",f(speed),"RecipesUsed",recipes);
    }
    private static Map<String,Tag> brew(ListTag items,int progress,int total,int fuel,int fuelTotal,float speed){
        return fields("Items",items,"BrewTime",i(progress),"total_brew_time",i(total),"Fuel",i(fuel),"total_fuel",i(fuelTotal),"speed_multiplier",f(speed));
    }
    private record Case(String kind,Map<String,Tag> input,Map<String,Tag> expected){}
    private static final List<Case> CASES=List.of(
            new Case("furnace",fields("Items",HEAT_ALIASES,"cooking_time_spent",new FloatTag(-1.25f),"cooking_total_time",new LongTag(4294967496L),
                    "lit_time_remaining",new ByteTag((byte)17),"lit_total_time",new ShortTag((short)1600),"speed_multiplier",new DoubleTag(1.5),
                    "RecipesUsed",RECIPE_ALIASES),heat(HEAT_ITEMS,-2,200,17,1600,1.5f,RECIPE_CANONICAL)),
            new Case("furnace",Map.of(),heat(EMPTY,0,0,0,0,1,NO_RECIPES)),
            new Case("blast_furnace",fields("Items",items(stack(new LongTag(2),"iron_ingot",i(1))),"cooking_time_spent",new LongTag(4294967297L),
                    "lit_total_time",new DoubleTag(99.75),"speed_multiplier",new ShortTag((short)2),
                    "RecipesUsed",new CompoundTag(fields("gold_ingot",new DoubleTag(-1.9)))),
                    heat(items(canonical(2,"iron_ingot",1)),1,0,0,99,2,new CompoundTag(fields("minecraft:gold_ingot",i(-1))))),
            new Case("smoker",heat(items(canonical(0,"beef",1)),7,100,2,200,2,NO_RECIPES),
                    heat(items(canonical(0,"beef",1)),7,100,2,200,2,NO_RECIPES)),
            new Case("smoker",fields("Items",EMPTY,"speed_multiplier",f(-0.0f)),heat(EMPTY,0,0,0,0,0,NO_RECIPES)),
            new Case("brewing_stand",Map.of(),brew(EMPTY,0,400,0,20,1)),
            new Case("brewing_stand",fields("Items",BREW_ALIASES,"BrewTime",new FloatTag(77.9f),"total_brew_time",new LongTag(4294967696L),
                    "Fuel",new ShortTag((short)8),"total_fuel",new ByteTag((byte)20),"speed_multiplier",new DoubleTag(1.25)),
                    brew(BREW_ITEMS,77,400,8,20,1.25f)),
            new Case("brewing_stand",fields("Items",EMPTY,"Fuel",new LongTag(4294967297L),"speed_multiplier",i(3)),
                    brew(EMPTY,0,400,1,20,3)));
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,String kind,int x,int z,Map<String,Tag> data){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+kind));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",new ByteTag((byte)0));
        f.put("fixture:row",MARKER);f.putAll(data);return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);int x=1+2*n;palette.set(x,8,1,station(c.kind()));rows.add(row(at,c.kind(),x,1,c.input()));
        }
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,station("furnace"));palette.set(x,8,3,station("brewing_stand"));}
        palette.set(1,8,1,block("minecraft:stone"));
        var rows=new ArrayList<Tag>();var source=CASES.getFirst().input();
        rows.add(row(B,"furnace",1,1,source)); // wrong block owner
        rows.add(row(B,"furnace",3,1,source));rows.add(row(B,"furnace",3,1,Map.of())); // duplicate
        rows.add(set(row(B,"furnace",5,1,source),"keepPacked",new ByteTag((byte)1)));
        rows.add(set(row(B,"furnace",7,1,source),"LootTable",new StringTag("qa:container")));
        rows.add(set(row(B,"furnace",9,1,source),"cooking_time_spent",new StringTag("wrong")));
        rows.add(set(row(B,"furnace",11,1,source),"speed_multiplier",new DoubleTag(Double.MAX_VALUE)));
        rows.add(set(row(B,"furnace",13,1,source),"RecipesUsed",new StringTag("wrong")));
        rows.add(set(row(B,"furnace",15,1,source),"RecipesUsed",new CompoundTag(fields("iron_ingot",i(1),"minecraft:iron_ingot",i(2)))));
        source=CASES.get(6).input();
        rows.add(set(row(B,"brewing_stand",1,3,source),"BrewTime",new FloatTag(Float.NaN)));
        rows.add(set(row(B,"brewing_stand",3,3,source),"Items",items(stack(new ByteTag((byte)3),"fixture:unknown",i(1)))));
        rows.add(set(row(B,"brewing_stand",5,3,source),"Items",items(set(canonical(3,"redstone",1),"components",new CompoundTag(Map.of("fixture:item",MARKER))))));
        rows.add(set(row(B,"brewing_stand",7,3,source),"x",new LongTag(B.x()*16+7)));
        rows.add(set(row(B,"brewing_stand",9,3,source),"CustomName",new StringTag("opaque")));
        rows.add(set(row(B,"brewing_stand",11,3,source),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        rows.add(set(row(B,"brewing_stand",13,3,source),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(row(B,"smoker",15,3,CASES.getFirst().input())); // station type mismatch
        return body(B,palette,rows);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void verify(ChunkNbtDocument doc,String edit){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);int x=1+2*n;var actual=(CompoundTag)rows.get(n);
            var want=row(A,c.kind(),x,1,c.expected());assert actual.equals(want):"station "+n+": "+actual;
            var order=new ArrayList<>(row(A,c.kind(),x,1,c.input()).children().keySet());
            for(String key:c.expected().keySet())if(!order.contains(key))order.add(key);
            assert new ArrayList<>(actual.children().keySet()).equals(order):actual;
            if(c.expected().get("RecipesUsed") instanceof CompoundTag recipes)
                assert new ArrayList<>(((CompoundTag)actual.children().get("RecipesUsed")).children().keySet()).equals(new ArrayList<>(recipes.children().keySet()));
            assert palette.get(x,8,1)==station(c.kind());
        }
        assert palette.get(1,8,7)==block(edit);
    }
    private static int numeric(Map<String,Tag> fields,String key){return ((IntTag)fields.get(key)).value();}
    private static void menus(LivePlayWorld world,TicketedStockLevel level,StockStationRecipes recipes){
        var stations=new LiveStockStations(world,level,null,recipes);
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var expected=c.expected();var p=new BlockPos(A.x()*16+1+2*n,Y,A.z()*16+1);
            var menu=stations.menu(p).orElseThrow();
            boolean brew=c.kind().equals("brewing_stand");
            var data=brew?new int[]{numeric(expected,"BrewTime"),numeric(expected,"Fuel")}:
                    new int[]{numeric(expected,"lit_time_remaining"),numeric(expected,"lit_total_time"),numeric(expected,"cooking_time_spent"),numeric(expected,"cooking_total_time")};
            assert Arrays.equals(menu.data(),data):"owner clocks "+n+": "+Arrays.toString(menu.data());
            float speed=((FloatTag)expected.get("speed_multiplier")).value();
            // Native furnace_tick retains the saved speed word, including zero;
            // total_cook_time chooses the nominal recipe where speed <= 0.
            // The existing stock brewing hydration profile is unchanged.
            assert Float.floatToRawIntBits(menu.speed())==Float.floatToRawIntBits(brew?(speed>0?speed:1):speed);
            if(brew)assert menu.totalBrew()==numeric(expected,"total_brew_time")&&menu.totalFuel()==numeric(expected,"total_fuel");
            else{
                var used=new LinkedHashMap<String,Integer>();((CompoundTag)expected.get("RecipesUsed")).children().forEach((k,v)->used.put(k,((IntTag)v).value()));
                assert menu.recipesUsed().equals(used);
            }
            var slots=new calcite.wire.ScalarItemStacks.Stack[menu.size()];
            for(var item:((ListTag)expected.get("Items")).elements()){
                var stack=(CompoundTag)item;int slot=Byte.toUnsignedInt(((ByteTag)stack.children().get("Slot")).value());
                slots[slot]=StockItemData.fromSavedPlay(stack).stack();
            }
            for(int j=0;j<slots.length;j++)assert Objects.equals(slots[j],menu.slot(j)):"owner slot "+n+" "+j;
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_SERVER_JAR");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(bundle==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR and CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var recipes=StockStationRecipes.load(Path.of(bundle),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var tmp=Files.createTempDirectory("stock-stations-loaded-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(log);
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.normalizeActive(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1290L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();
                    graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale station plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1290);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1290);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1290));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});menus(live,level,recipes);
                    assert Arrays.equals(committed.bytes(),raw(folder,A)); // menu hydration is read-only
                    time.set(1291);owner.rescueTick(1291);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,"minecraft:glass");
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(A).orElseThrow().document(),"minecraft:glass");var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1292L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    menus(new LivePlayWorld(level,true,published->{}),level,recipes);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock station loaded fields: 8 native furnace/blast/smoker/brew cases, 17 untouched controls, real menu fields/slots, stable public packet, stale/withdrawal/physical journal/cold re-admission; no ticking");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
