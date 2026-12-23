package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

/** Actual admitted stock inventory owner: ordinary predicted pickup/return and periodic full content packets. */
public final class StockInventoryBench {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final int PLAYERS=8, SLOTS=36;
    private static final String[] IDS={"stone","cobblestone","dirt","oak_planks","spruce_log","sand","torch","coal",
            "bread","cooked_beef","iron_ingot","gold_ingot","emerald","redstone","ladder","glass","gravel","oak_sapling",
            "apple","potato","egg","arrow","stick","water_bucket","shears","diamond","nether_wart","copper_ingot"};
    private static Stack ordinary(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Stack damaged(String name,int damage){return new Stack(StockItemData.id("minecraft:"+name),1,
            List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static Stack seeded(int player,int slot){
        if(slot<IDS.length)return ordinary(IDS[(slot+player)%IDS.length],slot+player<10&&slot!=23?8+player:1);
        return switch(slot){
            case 28->damaged("iron_pickaxe",7+player);case 29->damaged("diamond_axe",20+player);
            case 30->damaged("iron_sword",3+player);case 31->damaged("iron_shovel",5+player);
            case 32->damaged("iron_helmet",9+player);case 33->damaged("iron_hoe",4+player);
            case 34->new Stack(StockItemData.id("minecraft:potion"),1,List.of(
                    new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:water",null,List.of(),null))));
            default->ordinary("firework_rocket",16);
        };
    }
    private static final class Sink implements Consumer<byte[]> {
        final MessageDigest digest;final java.io.DataOutputStream trace;long packets,bytes;
        Sink(java.io.DataOutputStream trace)throws Exception{digest=MessageDigest.getInstance("SHA-256");this.trace=trace;}
        @Override public void accept(byte[] body){
            int n=body.length;
            for(int bits=24;bits>=0;bits-=8)digest.update((byte)(n>>>bits));
            digest.update(body);packets++;bytes+=n;
            if(trace!=null)try{trace.writeInt(n);trace.write(body);}catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        String hash(){return HexFormat.of().formatHex(digest.digest());}
    }
    private static final class Owner {
        final StockPlayInventoryOwner stock=new StockPlayInventoryOwner(null,0,()->true);
        final byte[][] pickup=new byte[SLOTS][],put=new byte[SLOTS][];
        final Stack[] initial=new Stack[SLOTS];
        final boolean activeGrid;
        Owner(int i,boolean activeGrid)throws Exception{
            this.activeGrid=activeGrid;
            for(int n=0;n<SLOTS;n++){
                var value=seeded(i,n);initial[n]=value;stock.inventory().setMenuSlot(9+n,value);
            }
            if(activeGrid)stock.inventory().setMenuSlot(1,ordinary("oak_log",2));
            stock.ingress().attach();stock.ingress().repair(ignored->{});
            int state=stock.initialContent().state();
            for(int n=0;n<SLOTS;n++){
                var hash=StockItemData.hashVisiblePlay(initial[n]);
                short slot=(short)(9+n);
                var header=new PlayContainerPackets.Header(0,state,slot,(byte)0,PlayContainerPackets.Input.PICKUP.ordinal());
                var empty=PlayContainerPackets.HashedStack.EMPTY;
                pickup[n]=PlayContainerPackets.writeClick(header,new PlayContainerPackets.Predictions(Map.of(slot,empty),hash),BOUNDS);
                put[n]=PlayContainerPackets.writeClick(header,new PlayContainerPackets.Predictions(Map.of(slot,hash),empty),BOUNDS);
            }
        }
        void pair(int n,Sink output)throws Exception{
            stock.ingress().receive(PlayContainerPackets.CLICK_ID,pickup[n],output);
            stock.ingress().receive(PlayContainerPackets.CLICK_ID,put[n],output);
        }
        void verify() {
            for(int n=0;n<SLOTS;n++)if(!initial[n].equals(stock.inventory().menuSlot(9+n)))throw new AssertionError("inventory slot "+n);
            if(stock.initialContent().cursor()!=null)throw new AssertionError("unexpected final cursor");
            if(activeGrid && (!ordinary("oak_log",2).equals(stock.inventory().menuSlot(1))
                    || !ordinary("oak_planks",4).equals(stock.inventory().menuSlot(0))))
                throw new AssertionError("ordinary crafting preview changed");
        }
    }
    private static Sink workload(Owner[] owners,int iterations,java.io.DataOutputStream trace)throws Exception{
        var out=new Sink(trace);
        for(int i=0;i<iterations;i++){
            var owner=owners[i%owners.length];int n=(i/owners.length+i*7)%SLOTS;
            owner.pair(n,out); // correct client predictions: no correction frame expected
            if((i&15)==0)out.accept(owner.stock.contentPacket());
        }
        for(var owner:owners){owner.verify();out.accept(owner.stock.contentPacket());}
        long expected=(iterations+15L)/16+owners.length;
        if(out.packets!=expected)throw new AssertionError("unexpected correction packets "+out.packets+" != "+expected);
        return out;
    }
    public static void main(String[] args)throws Exception{
        var owners=new Owner[PLAYERS];
        boolean activeGrid=args.length>0&&args[0].equals("--active-grid");
        if(activeGrid)args=Arrays.copyOfRange(args,1,args.length);
        for(int i=0;i<owners.length;i++)owners[i]=new Owner(i,activeGrid);
        if(args.length==2&&args[0].equals("--trace")){
            try(var out=new java.io.DataOutputStream(java.nio.file.Files.newOutputStream(java.nio.file.Path.of(args[1])))){
                var result=workload(owners,8192,out);
                System.out.println("trace packets="+result.packets+" bytes="+result.bytes+" SHA-256="+result.hash());
            }
            return;
        }
        int cycles=args.length>0?Integer.parseInt(args[0]):150_000;
        int rounds=args.length>1?Integer.parseInt(args[1]):5;
        // Exercise the actual compiled owner and warm up ordinary and patched stock slots.
        workload(owners,Math.max(40_000,cycles/2),null);
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!mx.isThreadAllocatedMemorySupported())throw new IllegalStateException("allocation tracking unavailable");
        mx.setThreadAllocatedMemoryEnabled(true);
        long id=Thread.currentThread().threadId();
        for(int run=0;run<rounds;run++){
            long before=mx.getThreadAllocatedBytes(id),start=System.nanoTime();
            var output=workload(owners,cycles,null);
            long nanos=System.nanoTime()-start,allocated=mx.getThreadAllocatedBytes(id)-before;
            System.out.printf(Locale.ROOT,"pairs=%d packets=%d bytes=%d sha256=%s ms=%.3f allocB/pair=%.1f%n",
                    cycles,output.packets,output.bytes,output.hash(),nanos/1e6,(double)allocated/cycles);
        }
    }
}
