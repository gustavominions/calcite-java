package calcite.runtime;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.world.GeneratedStateCodec;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

public final class PlayerInventoryStorageTest {
    private static final String FIRST="probe:token",SECOND="probe:tool";
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static CompoundTag slotted(int slot,String name,int count){
        return tag(Map.of("Slot",new ByteTag((byte)slot),"id",new StringTag(name),"count",new IntTag(count)));
    }
    private static CompoundTag data(Tag... items){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        fields.put("fixture",new LongTag(71));fields.put("Inventory",new ListTag(10,List.of(items)));
        return tag(fields);
    }
    private static void file(Path path,CompoundTag data)throws Exception{
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){
            out.write(NbtCodec.writeNamed(new Named("held-player",data)));
        }
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void bytes(byte[] actual,byte[] expected){if(!Arrays.equals(actual,expected))throw new AssertionError("physical bytes differ");}
    @FunctionalInterface interface Checked{void run()throws Exception;}
    private static void refuse(Checked action)throws Exception{
        try{action.run();throw new AssertionError("unsupported checkpoint accepted");}catch(IOException expected){}
    }
    private static TypedItemEntityRegistry registry(boolean reversed){
        var first=new TypedItemEntityRegistry.Named(FIRST,tag(Map.of("max_stack",new IntTag(8),"base",new StringTag("paper"))));
        var second=new TypedItemEntityRegistry.Named(SECOND,tag(Map.of("max_stack",new IntTag(1))));
        return new TypedItemEntityRegistry(reversed?List.of(second,first):List.of(first,second),
                List.of(),GeneratedStateCodec.stock(),Map.of(),false);
    }
    public static void main(String[] args)throws Exception{
        var folder=Files.createTempDirectory("inventory-storage");
        try{
            var store=new PlayerSaveFiles(folder,Clock.systemUTC());
            var stock=store.stockInventory();eq(stock,store.stockInventory());
            var stockId=new UUID(4,9);var typedId=new UUID(4,10);var absent=new UUID(4,11);var recovered=new UUID(4,12);
            eq(stock.captureExisting(absent),Optional.empty());
            if(Files.exists(folder.resolve(absent+".dat")))throw new AssertionError("absent capture created file");
            var stockData=data(slotted(7,"minecraft:stone",3),slotted(1,"minecraft:paper",4));
            file(folder.resolve(stockId+".dat"),stockData);
            var stockCapture=stock.captureExisting(stockId).orElseThrow();
            // The new default storage holder prepares precisely the existing
            // stock direct path's compressed checkpoint, including root name.
            var directCapture=store.captureCheckpoint(stockId);
            var directData=StockPlayerSlots.write(stockData,StockPlayerSlots.restore(stockData),0);
            var direct=PlayerSaveFiles.prepareCheckpoint(directCapture.source(),directData);
            bytes(stock.prepare(stockCapture,0).bytes(),direct.bytes());
            var stockBefore=Files.readAllBytes(folder.resolve(stockId+".dat"));
            store.publishCheckpoint(stock.prepare(stockCapture,0),()->{});
            bytes(Files.readAllBytes(folder.resolve(stockId+".dat_old")),stockBefore);
            eq(store.load(stockId).orElseThrow().data(),directData);

            var typedData=data(slotted(4,FIRST,3),slotted(2,"minecraft:stone",2),slotted(9,SECOND,1));
            var typedFile=folder.resolve(typedId+".dat");
            file(typedFile,typedData);byte[] before=Files.readAllBytes(typedFile);
            refuse(()->stock.captureExisting(typedId));bytes(Files.readAllBytes(typedFile),before);
            var bound=registry(false);var typed=store.declaredInventory(bound);
            eq(stock,store.stockInventory()); // choosing detached typed storage never replaces the default.
            var captured=typed.captureExisting(typedId).orElseThrow();
            var stale=typed.captureExisting(typedId).orElseThrow();
            var staleReady=typed.prepare(stale,0);
            eq(captured.inventory().slot(4,0).item(),bound.itemId(FIRST));
            eq(captured.inventory().slot(4,0).stock(),Optional.empty());
            eq(captured.inventory().slot(2,0).name(),"minecraft:stone");
            var token=captured.inventory().slot(4,0);
            captured.inventory().setSlot(4,0,null);
            captured.inventory().setSlot(6,0,token);
            var ready=typed.prepare(captured,0);
            // The encoded replacement is detached from later edits.
            captured.inventory().setSlot(6,0,null);
            var otherHolder=store.declaredInventory(bound);
            refuse(()->otherHolder.prepare(captured,0));
            bytes(Files.readAllBytes(typedFile),before); // prepare did not write.
            store.publishCheckpoint(ready,()->{});
            bytes(Files.readAllBytes(folder.resolve(typedId+".dat_old")),before);
            var current=store.load(typedId).orElseThrow().data();
            eq(current.children().get("fixture"),new LongTag(71));
            eq(typed.captureExisting(typedId).orElseThrow().inventory().slot(6,0).name(),FIRST);
            eq(typed.captureExisting(typedId).orElseThrow().inventory().slot(4,0),null);
            // Existing fingerprint fence rejects stale prepared bytes before
            // publication (and thus before the caller's begin callback).
            var begun=new AtomicBoolean();
            byte[] now=Files.readAllBytes(typedFile);
            refuse(()->store.publishCheckpoint(staleReady,()->begun.set(true)));
            eq(begun.get(),false);bytes(Files.readAllBytes(typedFile),now);
            var reversed=registry(true);var after=store.declaredInventory(reversed);
            var rebound=after.captureExisting(typedId).orElseThrow();
            eq(rebound.inventory().slot(6,0).item(),reversed.itemId(FIRST));
            if(rebound.inventory().slot(6,0).item()==token.item())throw new AssertionError("reorder did not change item ID");
            eq(rebound.inventory().slot(6,0).name(),FIRST);
            eq(after.write(current,rebound.inventory(),0),current);
            refuse(()->after.write(current,stale.inventory(),0)); // old registry stack
            var readOnly=PlayerSaveFiles.readOnly(folder);var inspected=readOnly.declaredInventory(reversed);
            var readOnlyReady=inspected.prepare(inspected.captureExisting(typedId).orElseThrow(),0);
            refuse(()->readOnly.publishCheckpoint(readOnlyReady,()->{}));
            bytes(Files.readAllBytes(typedFile),now);
            file(folder.resolve(recovered+".dat_old"),typedData);
            refuse(()->typed.captureExisting(recovered));
            if(Files.exists(folder.resolve(recovered+".dat")))throw new AssertionError("recovered-only file changed");
        }finally{try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("player inventory holder: exact compressed stock checkpoint, explicit typed current capture/rebind, detached prepare, foreign/stale/read-only/recovered fences");
    }
}
