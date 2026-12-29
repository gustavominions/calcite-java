package calcite.runtime;

import calcite.wire.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.world.StockItemData;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32C;

/** The actual pinned station catalog and menu tick, native first-match/output streams. */
public final class StockStationIndexTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String M="minecraft:";
    private static final List<String> BOTTLES=List.of("potion","splash_potion","lingering_potion","glass_bottle");
    private static final String[] KINDS={"smelting","blasting","smoking","campfire_cooking"};
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String hash(String s)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }
    private static Stack stack(String name,int count){return new Stack(StockItemData.id(name),count,List.of());}
    private static Stack s(String raw,int count){return stack(M+raw,count);}
    private static Stack potion(String name,int count,String potion){
        return potion==null?stack(name,count):new Stack(StockItemData.id(name),count,List.of(
                new Change(Component.POTION_CONTENTS,new PotionValue(potion,List.of()))));
    }
    private static String result(Stack s){
        var component=ITEMS.effective(s,Component.POTION_CONTENTS);
        String potion=component instanceof PotionValue p&&p.potion()!=null?p.potion():"-";
        return StockItemData.name(s.item())+"/"+s.count()+"/"+potion;
    }
    private static String cook(StockStationRecipes db,Heat heat,Stack input){
        var got=db.cooking(heat,input);
        // Stock CAL-711 hint cannot change a return when the key has one match.
        StockStationRecipes.Cook wanted=null;
        if(input!=null&&input.count()>0)for(var r:db.cooks())if(r.heat()==heat&&r.input().matches(input)){
            check(wanted==null,"overlapping stock cook "+r.id());wanted=r;
        }
        check(got==wanted,"first matching cooking recipe "+heat+"/"+input+" expected "+wanted+" got "+got);
        return got==null?"-":got.id()+"/"+got.time()+"/"+result(got.result());
    }
    private static String brew(StockStationRecipes db,Stack bottle,Stack reagent){
        var got=db.brewing(bottle,reagent);
        StockStationRecipes.Brew wanted=null;
        if(bottle!=null&&reagent!=null&&bottle.count()>0&&reagent.count()>0)
            for(var r:db.brews())if(r.matches(bottle,reagent)){
                check(wanted==null,"overlapping stock brew "+r.id());wanted=r;
            }
        check(got==wanted,"first matching brewing recipe "+bottle+"/"+reagent+" expected "+wanted+" got "+got);
        return got==null?"-":got.id()+"/"+result(got.result());
    }
    private static String row(String name,int count,int hits,StringBuilder bytes)throws Exception{
        return name+"\t"+count+"\t"+hits+"\t"+hash(bytes.toString());
    }
    private static void nativeRows(StockStationRecipes db,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var lines=new ArrayList<String>();
        for(Heat heat:Heat.values()){
            var bytes=new StringBuilder();int hits=0;
            for(int id=0;id<ITEMS.itemCount();id++){
                String value=cook(db,heat,new Stack(id,1,List.of()));if(!value.equals("-"))hits++;
                bytes.append(StockItemData.name(id)).append('\t').append(value).append('\n');
            }
            bytes.append("empty\t").append(cook(db,heat,null)).append('\n');
            bytes.append("negative\t").append(cook(db,heat,s("beef",-1))).append('\n');
            lines.add(row("cook/"+KINDS[heat.ordinal()],ITEMS.itemCount()+2,hits,bytes));
        }
        var reagentNames=new ArrayList<String>();var bottleIds=new HashSet<Integer>();
        for(var group:ConfigurationPackets.readTags(registry.tagPacket()))
            if(group.registry().equals("minecraft:item"))for(var tag:group.tags())
                if(tag.name().equals("minecraft:brewing_potion_inputs"))bottleIds.addAll(tag.ids());
        for(int id=0;id<ITEMS.itemCount();id++){
            Stack s=new Stack(id,1,List.of());boolean reagent=false,bottle=bottleIds.contains(id);
            for(var r:db.brews()){
                reagent|=r.reagent().items().matches(s);bottle|=r.input().items().matches(s);
            }
            check(db.acceptsReagent(s)==reagent&&db.acceptsBottle(s)==bottle,"menu holder "+StockItemData.name(id));
            if(reagent)reagentNames.add(StockItemData.name(id));
        }
        lines.add("reagents\t"+reagentNames.size()+"\t"+hash(String.join("\n",reagentNames)));
        reagentNames.add(M+"dirt");reagentNames.add(M+"air");
        int potionCount=0;while(StockPotionContents.name(potionCount)!=null)potionCount++;
        for(String raw:BOTTLES){
            String name=M+raw;var bytes=new StringBuilder();int hits=0;
            for(String reagent:reagentNames){
                for(int p=0;p<potionCount;p++){
                    String potion=StockPotionContents.name(p);
                    String value=brew(db,potion(name,1,potion),stack(reagent,1));if(!value.equals("-"))hits++;
                    bytes.append(reagent).append('\t').append(potion).append('\t').append(value).append('\n');
                }
                bytes.append(reagent).append("\t-\t").append(brew(db,stack(name,1),stack(reagent,1))).append('\n');
            }
            bytes.append("empty\t").append(brew(db,null,s("nether_wart",1))).append('\n');
            bytes.append("negative\t").append(brew(db,potion(name,-1,M+"water"),s("nether_wart",1))).append('\n');
            bytes.append("negative-reagent\t").append(brew(db,potion(name,1,M+"water"),s("nether_wart",-1))).append('\n');
            lines.add(row("brew/"+raw,reagentNames.size()*(potionCount+1)+3,hits,bytes));
        }
        String actual=String.join("\n",lines)+"\n";
        var resource=StockStationIndexTest.class.getResourceAsStream("stock-station-index-native-26.4.1.tsv");
        check(resource!=null,"missing pinned native rows");
        String expected;
        try(resource){expected=new String(resource.readAllBytes(),StandardCharsets.UTF_8);}
        check(actual.equals(expected),"native source rows\n"+actual+"\nexpected\n"+expected);
        check(db.brewing(null,null)==null&&!db.acceptsReagent(null)&&!db.acceptsBottle(null),"absent stack");
        var water=new PotionValue(M+"water",0x123456,List.of(),"presentation");
        var patch=new Stack(StockItemData.id(M+"potion"),1,List.of(new Change(Component.POTION_CONTENTS,water)));
        check(brew(db,patch,s("nether_wart",32)).contains(M+"awkward"),"presentation does not alter named potion");
        var removed=new Stack(patch.item(),1,List.of(new Change(Component.POTION_CONTENTS,water),new Change(Component.POTION_CONTENTS,null)));
        check(brew(db,removed,s("nether_wart",1)).equals("-"),"effective potion removal");
        var replaced=new Stack(patch.item(),1,List.of(new Change(Component.POTION_CONTENTS,water),
                new Change(Component.POTION_CONTENTS,new PotionValue(M+"awkward",List.of()))));
        check(brew(db,replaced,s("sugar",1)).contains(M+"swiftness"),"last effective value");
        var unknown=new Stack(ITEMS.itemCount(),1,List.of());
        check(db.cooking(Heat.SMELTING,unknown)==null&&db.brewing(unknown,s("nether_wart",1))==null
                &&!db.acceptsReagent(unknown)&&!db.acceptsBottle(unknown),"out of registry holder");
        System.out.print(actual);
    }

    private static final String[] REAGENTS={"nether_wart","sugar","redstone","gunpowder","dragon_breath","glowstone_dust","fermented_spider_eye","golden_carrot"};
    private static final String[] POTIONS={"water","awkward","swiftness","poison","night_vision","luck","healing","long_leaping"};
    private static final String[] FOOD={"beef","potato","cod","porkchop"};
    private static final String[] ORE={"raw_iron","raw_gold","raw_copper","deepslate_gold_ore"};
    private static List<StockStationMenu> prepare(StockStationRecipes db){
        var result=new ArrayList<StockStationMenu>();
        for(int n=0;n<16;n++){
            var m=new StockStationMenu(StockStationMenu.Kind.BREWING_STAND,db);
            for(int slot=0;slot<3;slot++)m.setSlot(slot,potion(M+BOTTLES.get(slot),1,M+POTIONS[(n+slot*3)%POTIONS.length]));
            m.setSlot(3,s(REAGENTS[n%REAGENTS.length],3));m.restoreData(new int[]{400,20},1,Map.of());
            result.add(m);
        }
        for(int n=0;n<8;n++){
            var kind=n<4?StockStationMenu.Kind.FURNACE:n<6?StockStationMenu.Kind.BLAST_FURNACE:StockStationMenu.Kind.SMOKER;
            var m=new StockStationMenu(kind,db);m.setSlot(0,s(kind==StockStationMenu.Kind.SMOKER?FOOD[n%4]:ORE[n%4],64));
            m.setSlot(1,s("coal",2));m.restoreData(new int[]{800,800,0,n<4?200:100},n<4?1:2,Map.of());
            result.add(m);
        }
        return result;
    }
    private static void ticks(List<StockStationMenu> menus){
        for(int t=0;t<400;t++)for(var menu:menus)check(menu.tick(StockStationMenu.CONSTANT_FUEL).isEmpty(),"unexpected drop");
    }
    private static void digest(List<StockStationMenu> menus,CRC32C crc){
        for(var menu:menus){
            var b=new StringBuilder(menu.kind().name()).append(Arrays.toString(menu.data())).append(menu.recipesUsed());
            for(int n=0;n<menu.size();n++)b.append('|').append(menu.slot(n));
            crc.update(b.toString().getBytes(StandardCharsets.UTF_8));
        }
    }
    private static void benchmark(StockStationRecipes db){
        var tm=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var pm=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        for(int n=0;n<12;n++)ticks(prepare(db));
        var crc=new CRC32C();
        int batches=8;
        for(int round=0;round<5;round++){
            long wall=0,cpu=0,process=0,allocated=0;
            for(int n=0;n<batches;n++){
                var menus=prepare(db);
                long a=tm.getCurrentThreadAllocatedBytes(),p=pm.getProcessCpuTime(),c=tm.getCurrentThreadCpuTime(),t=System.nanoTime();
                ticks(menus);
                wall+=System.nanoTime()-t;cpu+=tm.getCurrentThreadCpuTime()-c;process+=pm.getProcessCpuTime()-p;
                allocated+=tm.getCurrentThreadAllocatedBytes()-a;
                digest(menus,crc);
            }
            double count=batches*24*400;
            System.out.printf(Locale.ROOT,"round=%d wall_us=%.4f thread_us=%.4f process_us=%.4f alloc_b=%.3f crc=%08x%n",
                    round,wall/count/1000,cpu/count/1000,process/count/1000,allocated/count,crc.getValue());
        }
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var db=StockStationRecipes.load(assets.resolve("server-26.4.1.jar"),registry);
        if(args.length==1&&args[0].equals("--bench")){benchmark(db);return;}
        nativeRows(db,registry);
        System.out.println("stock station catalog: 11,468 native lookup/output cases, all holder inputs, unique stock recipes, effective component controls");
    }
}
