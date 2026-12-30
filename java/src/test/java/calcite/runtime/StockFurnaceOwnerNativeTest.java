package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockFurnaceOwnerNativeTest {
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private record Case(String name,Stack in,Stack fuel,Stack result,int lit,int litTotal,int spent,int total,float speed){
        StockStationMenu.Kind kind(){return switch(name){
            case "blast_furnace"->StockStationMenu.Kind.BLAST_FURNACE;
            case "smoker"->StockStationMenu.Kind.SMOKER;
            default->StockStationMenu.Kind.FURNACE;};}
    }
    private static Stack s(String id,int count){return new Stack(StockItemData.id("minecraft:"+id),count,List.of());}
    private static final List<Case> CASES=List.of(
        new Case("furnace",s("wet_sponge",2),s("bucket",1),null,5,1600,199,200,1),
        new Case("furnace",s("wet_sponge",1),s("lava_bucket",1),null,0,0,199,200,1),
        new Case("blast_furnace",s("raw_iron",2),s("coal",2),null,0,0,30,100,1),
        new Case("smoker",s("beef",2),s("coal",2),null,2,800,99,100,1),
        new Case("furnace",s("raw_iron",2),s("bucket",1),null,0,25,31,80,2.5F),
        new Case("furnace",s("dirt",1),s("coal",2),null,7,10,28,200,1.5F),
        new Case("furnace",s("dirt",1),s("coal",2),null,0,0,28,200,1),
        new Case("furnace",s("raw_iron",1),s("coal",2),s("gold_ingot",1),0,0,28,200,1),
        new Case("furnace",null,null,null,0,0,10,0,1),
        new Case("smoker",s("beef",1),null,null,4,10,0,0,0),
        new Case("furnace",s("raw_iron",1),s("coal",1),s("iron_ingot",64),5,10,32,200,1));
    private static Case input(int i){
        String kind=i<2?"furnace":i<4?"blast_furnace":"smoker";
        String food=i<4?"raw_iron":"beef";
        var old=s(food,1);
        if((i&1)!=0)old=new Stack(old.item(),1,List.of(new Change(Component.REPAIR_COST,new NumberValue(2))));
        return new Case(kind,old,null,null,10,10,37,111,1.5F);
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+2+3*(i%5),-60,COLUMN.z()*16+2+3*(i/5));}
    private static Path terrain(Path world){return world.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root)throws Exception{
        var rows=new ArrayList<Tag>();var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        var all=new ArrayList<>(CASES);for(int i=0;i<6;i++)all.add(input(i));
        for(int i=0;i<all.size();i++){
            var c=all.get(i);var p=at(i);
            var block=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+c.name),
                    "properties",new CompoundTag(Map.of("lit",new StringTag(Boolean.toString(c.lit>0)))))));
            states.set(p.x()&15,p.y()&15,p.z()&15,block);
            var items=new ArrayList<Tag>();Stack[] stacks={c.in,c.fuel,c.result};
            for(int n=0;n<3;n++)if(stacks[n]!=null){
                var row=new LinkedHashMap<>(StockItemData.toSavedPlay(stacks[n]).children());
                row.put("Slot",new ByteTag((byte)n));items.add(new CompoundTag(row));
            }
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("id",new StringTag("minecraft:"+c.name));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
            fields.put("Items",new ListTag(items.isEmpty()?0:10,items));fields.put("cooking_time_spent",new IntTag(c.spent));
            fields.put("cooking_total_time",new IntTag(c.total));fields.put("lit_time_remaining",new IntTag(c.lit));fields.put("lit_total_time",new IntTag(c.litTotal));
            fields.put("speed_multiplier",new FloatTag(c.speed));fields.put("RecipesUsed",new CompoundTag(Map.of()));
            rows.add(new CompoundTag(fields));
        }
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var col=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var rootFields=new LinkedHashMap<>(doc.tag().children());rootFields.put("isLightOn",new ByteTag((byte)1));
            if(col.equals(COLUMN)){rootFields.put("block_entities",new ListTag(10,rows));}
            doc=doc.withTag(new CompoundTag(rootFields));
            if(col.equals(COLUMN))doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),states));
            try(var region=AnvilRegionFile.open(terrain(root),col.regionX(),col.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            while(!level.available(p)){
                level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>stop)throw new AssertionError("held fixture neighborhood unavailable: "+p);Thread.sleep(1);
            }
        }
        level.settleBetweenTicks();level.promoteWaitingBodies();level.settleBetweenTicks();
        check(level.blocksTicking(COLUMN),"ready heater source");
    }
    private static String stack(Stack s){return s==null?"-":StockItemData.name(s.item())+"="+s.count();}
    private static String witness(StockStationMenu m){
        int[] d=m.data();return d[0]+"\t"+d[1]+"\t"+d[2]+"\t"+d[3]+"\t"+Integer.toUnsignedString(Float.floatToRawIntBits(m.speed()))
                +"\t"+stack(m.slot(0))+"\t"+stack(m.slot(1))+"\t"+stack(m.slot(2))+"\t"+m.recipesUsed().values().stream().mapToInt(Integer::intValue).sum();
    }
    private static void compare(Map<String,String> nativeRows,String key,StockStationMenu m){
        check(Objects.equals(nativeRows.get(key),witness(m)),key+" actual "+witness(m)+" expected "+nativeRows.get(key));
    }
    private static void swap(LiveStockStations stations,int i,Map<String,String> nativeRows)throws Exception{
        var c=input(i);var pos=at(11+i);var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
        inv.inventory().setMenuSlot(36,s(c.in==null?"beef":StockItemData.name(c.in.item()).substring(10),2));
        var packets=new ArrayList<byte[]>();check(inv.openStation(stations,pos,c.kind(),()->true,packets::add),"existing station viewer");
        PlayContainerPackets.ContentUpdate<Stack> start=null;
        for(var p:packets){var r=new PacketReader(p);if(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,r.varInt()).equals("container_set_content"))start=PlayContainerPackets.readContent(p,ITEMS.stockMapCodec());}
        check(start!=null&&start.slots().getFirst().equals(c.in),"initial authoritative stock input");
        packets.clear();inv.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(
                new PlayContainerPackets.Header(start.container(),start.state(),(short)0,(byte)0,PlayContainerPackets.Input.SWAP.ordinal()),
                new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),BOUNDS),packets::add);
        compare(nativeRows,"input:"+i,stations.menu(pos).orElseThrow());
        check(inv.inventory().menuSlot(36).equals(c.in),"actual swap returns previous input");
        inv.receiveInventory(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(start.container()),packets::add);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var reference=new LinkedHashMap<String,String>();
        try(var in=Objects.requireNonNull(StockFurnaceOwnerNativeTest.class.getResourceAsStream("stock-furnace-owner-native.tsv"))){
            for(String row:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                int start=row.indexOf('\t'),end=row.lastIndexOf('\t');reference.put(row.substring(0,start),row.substring(start+1,end));
            }
        }
        Path temp=Files.createTempDirectory("stock-native-heat");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var normal=new AtomicBoolean(false);
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                    (java.util.function.BooleanSupplier)normal::get,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    var level=owner.level(DIM);
                    try(var hold=level.holdSpawn(COLUMN)){
                        load(level);owner.tick();
                        var hooks=owner.liveHooks(DIM).orElseThrow();var stations=hooks.stations();
                        for(int i=0;i<6;i++)swap(stations,i,reference);
                        for(int tick=1;tick<=5;tick++){
                            stations.tick(Set.of(at(0).chunk()));
                            for(int i=0;i<CASES.size();i++){
                                var m=stations.menu(at(i)).orElseThrow();
                                compare(reference,"tick:"+i+":"+tick,m);
                                check(R.commandText(hooks.world().state(at(i)).orElseThrow()).contains("lit="+(m.data()[0]>0)),"held heater visual");
                            }
                        }
                    }
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COLUMN).orElseThrow());
                var rows=(ListTag)doc.tag().children().get("block_entities");
                var crafting=StockCraftingRecipes.load(assets.resolve("server-26.4.1.jar"),registry);
                var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                for(int i=0;i<CASES.size();i++){
                    var pos=at(i);var m=new StockStationMenu(CASES.get(i).kind(),crafting.stations());
                    var row=rows.elements().stream().map(CompoundTag.class::cast).filter(e->new IntTag(pos.x()).equals(e.children().get("x"))&&new IntTag(pos.z()).equals(e.children().get("z"))).findFirst().orElseThrow();
                    var fields=row.children();
                    for(var raw:((ListTag)fields.get("Items")).elements()){
                        var item=(CompoundTag)raw;int n=Byte.toUnsignedInt(((ByteTag)item.children().get("Slot")).value());
                        m.setSlot(n,StockItemData.fromOwnedStockPlay(item).stack());
                    }
                    var used=new LinkedHashMap<String,Integer>();((CompoundTag)fields.get("RecipesUsed")).children().forEach((k,v)->used.put(k,((IntTag)v).value()));
                    m.restoreData(new int[]{integer(fields,"lit_time_remaining"),integer(fields,"lit_total_time"),integer(fields,"cooking_time_spent"),integer(fields,"cooking_total_time")},
                            ((FloatTag)fields.get("speed_multiplier")).value(),used);
                    compare(reference,"tick:"+i+":5",m);
                    check(R.commandText(loaded.world().block(pos.x()&15,pos.y(),pos.z()&15)).contains("lit="+(m.data()[0]>0)),"cold heater visual");
                }
            }
            System.out.println("55 native held heater turns, six actual menu swaps and eleven cold FULL heater rows");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static int integer(Map<String,Tag> f,String key){return ((IntTag)f.get(key)).value();}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
