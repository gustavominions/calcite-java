package calcite.runtime;

import calcite.game.PlayerCrafting;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32C;

/** Pinned native positioned-grid witnesses through actual stock menus and receipts.
 * --bench executes the same real owner queries without inspecting the candidate plan. */
public final class StockCraftScanPlanTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Predictions EMPTY=new Predictions(Map.of(),HashedStack.EMPTY);
    private static Stack stack(String id,int count){return new Stack(StockItemData.id("minecraft:"+id),count,List.of());}
    private record Row(String label,int width,int height,List<Stack> slots,String recipe,Stack result){}
    private static void eq(Object actual,Object expected,String what){if(!Objects.equals(actual,expected))throw new AssertionError(what+": "+actual+" != "+expected);}
    private static BufferedReader rows(String name){
        return new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockCraftScanPlanTest.class.getResourceAsStream(name)),StandardCharsets.UTF_8));
    }
    private static List<Row> load()throws IOException{
        var out=new ArrayList<Row>();
        try(var in=rows("stock-crafting-grid-cases.tsv");var expected=rows("stock-crafting-grid-native.tsv")){
            for(String line;(line=in.readLine())!=null;){
                var row=line.split("\t");var nativeRow=expected.readLine().split("\t");
                eq(row[0],nativeRow[0],"native row");
                var cells=new ArrayList<Stack>();
                for(String item:row[3].split(","))cells.add(item.equals("-")?null:stack(item,1));
                var result=nativeRow[2].equals("-")?null:new Stack(StockItemData.id(nativeRow[2]),Integer.parseInt(nativeRow[3]),List.of());
                out.add(new Row(row[0],Integer.parseInt(row[1]),Integer.parseInt(row[2]),Collections.unmodifiableList(cells),nativeRow[1],result));
            }
            eq(expected.readLine(),null,"native rows complete");
        }
        return out;
    }
    private static StockPlayInventoryOwner owner(StockCraftingRecipes catalog)throws Exception{
        var owner=new StockPlayInventoryOwner(null,0,()->true,catalog);
        owner.ingress().attach();return owner;
    }
    private static void grid(StockPlayInventoryOwner owner,Row row,java.util.function.Consumer<byte[]> sink){
        for(int i=0;i<row.slots().size();i++)owner.inventory().setMenuSlot(i+1,row.slots().get(i));
        owner.ingress().commandGridChanged(sink);
        eq(owner.inventory().menuSlot(0),row.result(),row.label());
    }
    private static byte[] click(int container,int state,int slot,int button,Input input)throws Exception{
        return PlayContainerPackets.writeClick(new Header(container,state,(short)slot,(byte)button,input.ordinal()),EMPTY,BOUNDS);
    }
    private static void receipt(Row row,List<StockPlayInventoryOwner.CraftReceipt> receipts){
        eq(receipts.size(),1,row.label()+" receipt count");
        eq(receipts.getFirst().recipe(),row.recipe(),row.label()+" recipe identity");
        eq(receipts.getFirst().grid(),row.slots(),row.label()+" recipe grid");
    }
    private static void physical(Row row,StockCraftingRecipes catalog)throws Exception{
        var owner=owner(catalog);var receipts=new ArrayList<StockPlayInventoryOwner.CraftReceipt>();
        owner.bindCraftReceipts(receipts::add);
        if(row.width()==2){
            grid(owner,row,ignored->{});
            if(row.result()==null){eq(receipts.size(),0,row.label());return;}
            owner.receiveInventory(PlayContainerPackets.CLICK_ID,click(0,owner.initialContent().state(),0,0,Input.QUICK_MOVE),ignored->{});
            receipt(row,receipts);
            eq(owner.inventory().menuSlot(0),null,row.label()+" result consumed");
            for(int slot=1;slot<=4;slot++)eq(owner.inventory().menuSlot(slot),null,row.label()+" consumed grid");
        }else{
            var sent=new ArrayList<byte[]>();
            for(int i=0;i<row.slots().size();i++)owner.inventory().setMenuSlot(36+i,row.slots().get(i));
            if(!owner.openTable(()->true,sent::add))throw new AssertionError("table unavailable");
            var opened=PlayContainerPackets.readContent(sent.getLast(),ITEMS.stockMapCodec());
            int id=opened.container(),state=opened.state();
            Stack[] current=opened.slots().toArray(Stack[]::new);
            for(int i=0;i<row.slots().size();i++){
                if(row.slots().get(i)==null)continue;
                sent.clear();owner.receiveTable(PlayContainerPackets.CLICK_ID,click(id,state,i+1,i,Input.SWAP),sent::add);
                for(byte[] body:sent){
                    var update=PlayContainerPackets.readSlot(body,ITEMS.stockMapCodec());
                    eq(update.container(),id,row.label()+" menu identity");
                    state=update.state();current[update.slot()]=update.stack();
                }
            }
            eq(current[0],row.result(),row.label()+" table preview");
            if(row.result()==null){eq(receipts.size(),0,row.label());return;}
            owner.receiveTable(PlayContainerPackets.CLICK_ID,click(id,state,0,0,Input.QUICK_MOVE),ignored->{});
            receipt(row,receipts);
        }
        var stored=owner.inventory().snapshot(0);
        checkContains(stored.items().stream().map(i->i.stack()).toList(),row.result(),row.label());
        if(row.label().equals("oak-offset")||row.label().equals("campfire")){
            var root=Files.createTempDirectory("stock-craft-scan-save");var id=new UUID(0,1);
            try{
                var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),
                    owner.inventory(),0);
                new PlayerSaveFiles(root,java.time.Clock.systemUTC()).save(id,data);
                var cold=StockPlayerSlots.restore(PlayerSaveFiles.readOnly(root).load(id).orElseThrow().data());
                eq(cold.snapshot(0),stored,row.label()+" cold inventory");
            }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        }
    }
    private static void checkContains(List<Stack> values,Stack wanted,String label){
        if(!values.contains(wanted))throw new AssertionError(label+" result missing in stock");
    }
    /** Native augmentation reduces the Hall-deficient nine-item case to
     * at most 9*9 ingredient tests. Compare representative graph matches
     * against exhaustive assignment, using the same production refresh path. */
    private static void assignment() {
        class World implements calcite.game.InventoryMenu.World<Integer>{
            final Integer[] slots=new Integer[46];
            public boolean ready(){return true;} public void acted(){}
            public Integer slot(int n){return slots[n];}public Integer carried(){return null;}
            public void setSlot(int n,Integer value){slots[n]=value;}public void setCarried(Integer value){}
            public Integer withCount(Integer stack,int count){return stack;}public int count(Integer stack){return 1;}
            public boolean sameStack(Integer a,Integer b){return Objects.equals(a,b);}
            public boolean sameComponents(Integer a,Integer b){return Objects.equals(a,b);}
            public boolean mayPickup(int n){return true;}public boolean mayPlace(int n,Integer stack){return true;}
            public int itemMaximum(Integer stack){return 64;}public int slotMaximum(int n,Integer stack){return 64;}
            public HashedStack hashVisible(Integer stack){return HashedStack.EMPTY;}
            public void sendFull(int state,List<Integer> slots,Integer cursor){}public void sendSlot(int state,int n,Integer stack){}public void sendCursor(Integer cursor){}
        }
        var rng=new Random(0x3059);var stackRules=new PlayerCrafting.Stacks<Integer>(){
            public Integer remainder(Integer held){return null;}
            public boolean enabled(PlayerCrafting.Recipe<Integer> recipe){return true;}
        };
        int verified=0;
        for(int n=1;n<=9;n++)for(int round=0;round<96;round++){
            var world=new World();var masks=new int[n];var rules=new ArrayList<PlayerCrafting.Ingredient<Integer>>();
            for(int i=0;i<n;i++){
                int mask=rng.nextInt(1<<n);masks[i]=mask;
                rules.add(new PlayerCrafting.Ingredient<>(item->(mask&(1<<(item-1)))!=0));
            }
            // Deliberately leave holes in the 3x3 grid where fewer stacks are held.
            var order=new ArrayList<Integer>();for(int i=0;i<9;i++)order.add(i+1);
            Collections.shuffle(order,rng);
            for(int i=0;i<n;i++)world.slots[order.get(i)]=i+1;
            var recipe=new PlayerCrafting.Recipe<>(3,3,rules,true,99);
            var player=new PlayerCrafting<>(world,stackRules,List.of(recipe),PlayerCrafting.Layout.TABLE);
            player.refresh();
            eq(world.slot(0),brute(masks,0,0)?99:null,"augmenting paths "+n+"/"+round);verified++;
        }
        var impossible=new World();var tested=new int[1];var broad=new ArrayList<PlayerCrafting.Ingredient<Integer>>();
        for(int i=1;i<=9;i++){
            impossible.slots[i]=i;
            broad.add(new PlayerCrafting.Ingredient<>(item->{tested[0]++;return item<=8;}));
        }
        new PlayerCrafting<>(impossible,stackRules,List.of(new PlayerCrafting.Recipe<>(3,3,broad,true,99)),
                PlayerCrafting.Layout.TABLE).refresh();
        eq(impossible.slot(0),null,"Hall-deficient grid");
        if(tested[0]>81)throw new AssertionError("factorial ingredient work: "+tested[0]);
        var padded=new World();padded.slots[5]=1;
        var pad=PlayerCrafting.Ingredient.<Integer>empty();var one=new PlayerCrafting.Ingredient<Integer>(item->item==1);
        var recipe=new PlayerCrafting.Recipe<>(3,3,List.of(pad,pad,pad,pad,one,pad,pad,pad,pad),false,99);
        var plan=new PlayerCrafting<>(padded,stackRules,List.of(recipe),PlayerCrafting.Layout.TABLE);
        plan.refresh();eq(padded.slot(0),99,"legacy padded pattern center");
        padded.slots[5]=null;padded.slots[1]=1;plan.refresh();eq(padded.slot(0),null,"legacy padded pattern must fit");
        System.out.println(verified+" exhaustive-reference graph checks, Hall-deficient maximum "+tested[0]+" ingredient tests, padded geometry retained");
    }
    private static boolean brute(int[] masks,int i,int used){
        if(i==masks.length)return true;
        int available=masks[i]&~used;
        while(available!=0){int bit=available&-available;available^=bit;if(brute(masks,i+1,used|bit))return true;}
        return false;
    }
    private static void bench(List<Row> all,StockCraftingRecipes catalog)throws Exception{
        var rows=all.stream().filter(r->r.width()==2).toList();var owner=owner(catalog);
        var crc=new CRC32C();java.util.function.Consumer<byte[]> sink=crc::update;
        for(int i=0;i<8000;i++)grid(owner,rows.get(i%rows.size()),sink);
        crc.reset();
        var memory=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        var os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        int count=4000;var times=new long[5];var cpus=new long[5];var process=new long[5];var bytes=new long[5];
        for(int round=0;round<5;round++){
            long startAlloc=memory.getThreadAllocatedBytes(thread),startCpu=memory.getCurrentThreadCpuTime(),startProcess=os.getProcessCpuTime(),start=System.nanoTime();
            for(int i=0;i<count;i++)grid(owner,rows.get((i+round)%rows.size()),sink);
            times[round]=System.nanoTime()-start;cpus[round]=memory.getCurrentThreadCpuTime()-startCpu;
            process[round]=os.getProcessCpuTime()-startProcess;bytes[round]=memory.getThreadAllocatedBytes(thread)-startAlloc;
        }
        Arrays.sort(times);Arrays.sort(cpus);Arrays.sort(process);Arrays.sort(bytes);
        System.out.printf(Locale.ROOT,"stock-menu-refresh %d rounds %d ops each median %.3f wall-us/op %.3f thread-us/op %.3f process-us/op %.3f bytes/op crc32c %08x%n",
                times.length,count,times[2]/(1000.0*count),cpus[2]/(1000.0*count),process[2]/(1000.0*count),bytes[2]/(double)count,crc.getValue());
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var catalog=StockCraftingRecipes.load(assets.resolve("server-26.4.1.jar"),
                PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
        var rows=load();
        if(args.length==1&&args[0].equals("--bench")){bench(rows,catalog);return;}
        assignment();
        for(var row:rows)physical(row,catalog);
        System.out.println(rows.size()+" native grid outputs, actual player/table menus, exact recipe receipts and two cold inventory images");
    }
}
