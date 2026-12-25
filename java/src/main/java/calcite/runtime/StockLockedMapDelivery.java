package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.SharedPlayPackets;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * A bounded stock subset of MapItemSavedData holding. A non-tracking, locked
 * raster without any decorations cannot grow dirty after the initial packet.
 * State is shared by the actual world owner, not by world coordinates or
 * unrelated connection IDs; one Carrier represents one live player life.
 */
final class StockLockedMapDelivery {
    private static final int FILLED_MAP=StockItemData.id("minecraft:filled_map");
    private static final Equipment[] TICK={Equipment.OFFHAND,Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD,Equipment.BODY,Equipment.SADDLE};
    private static final Equipment[] SEND={Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD,Equipment.OFFHAND,Equipment.BODY,Equipment.SADDLE};
    private record MapStack(int id,boolean named){}
    private final Thread owner=Thread.currentThread();
    private final StockMapScaling maps;
    private final Map<Integer,MapState> state=new HashMap<>();
    private final Set<Integer> named=new HashSet<>(),unreadable=new HashSet<>();

    StockLockedMapDelivery(StockMapScaling maps){this.maps=Objects.requireNonNull(maps);}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("map recipient owner thread");}
    Carrier open(StockPlayInventoryOwner inventory,BooleanSupplier inPlay){
        check();return new Carrier(Objects.requireNonNull(inventory),Objects.requireNonNull(inPlay));
    }

    private static MapStack map(Stack stack){
        if(stack==null||stack.item()!=FILLED_MAP)return null;
        Integer id=null;boolean named=false;
        for(var change:stack.patch()){
            if(change.component()==Component.MAP_ID&&change.value() instanceof NumberValue n)id=n.value();
            if(change.component()==Component.MAP_DECORATIONS&&change.value()!=null&&
                    !(change.value() instanceof MapMarks marks&&marks.marks().isEmpty()))named=true;
        }
        return id==null||id<0?null:new MapStack(id,named);
    }
    private static List<MapStack> ordinary(PlayerInventory<Stack> inventory,Equipment[] equipment){
        ArrayList<MapStack> list=null;
        for(int i=0;i<PlayerInventory.SLOTS;i++){
            var row=map(inventory.slot(i,0));if(row!=null){if(list==null)list=new ArrayList<>();list.add(row);}
        }
        for(var eq:equipment){
            var row=map(inventory.worn(eq));if(row!=null){if(list==null)list=new ArrayList<>();list.add(row);}
        }
        return list==null?List.of():list;
    }

    private static boolean none(calcite.wire.NbtCodec.Tag tag){
        return tag==null||tag instanceof calcite.wire.NbtCodec.ListTag list&&list.elements().isEmpty();
    }
    private static boolean supported(StockMapScaling.MapData d){
        return d!=null&&d.locked()&&!d.tracking()&&none(d.contents().banners())&&none(d.contents().frames())&&d.contents().marks()==null;
    }
    private StockMapScaling.MapData read(int id){
        if(unreadable.contains(id))return null;
        try{return maps.snapshot(id);}
        catch(java.io.UncheckedIOException failed){unreadable.add(id);return null;}
    }
    private MapState get(int id)throws IOException {
        if(named.contains(id))return null;
        var current=read(id);if(!supported(current)){state.remove(id);return null;}
        var old=state.get(id);
        if(old!=null){if(old.data==current)return old;state.remove(id);return null;}
        var created=new MapState(id,current);state.put(id,created);return created;
    }
    private static final class Holding {
        final Carrier player;
        boolean sent;
        Holding(Carrier player){this.player=player;}
    }
    private static final class MapState {
        final StockMapScaling.MapData data;
        final ArrayList<Holding> holders=new ArrayList<>();
        final List<byte[]> packet;
        MapState(int id,StockMapScaling.MapData data)throws IOException{
            this.data=data;
            // Keep pre-encoded immutable bytes; transport frames remain connection-specific
            // where codecs differ, exactly as ordinary shared packet groups.
            var pixels=new PlayMapPackets.ColorPatch(0,0,128,128,data.contents().colors().value());
            var body=new PlayMapPackets.Update(id,(byte)data.scale(),true,Optional.of(List.of()),Optional.of(pixels)).encode();
            packet=SharedPlayPackets.forRecipients(List.of(body),2);
        }
        Holding find(Carrier carrier){for(var h:holders)if(h.player==carrier)return h;return null;}
        void tick(Carrier carrier,int id){
            if(find(carrier)==null)holders.add(new Holding(carrier));
            // Native tickCarriedBy removes a departed holder, and then advances
            // the index, skipping the holder shifted into the removed slot.
            for(int i=0;i<holders.size();i++) {
                var h=holders.get(i);
                if(h.player!=carrier&&!h.player.has(id))holders.remove(i);
            }
        }
    }

    final class Carrier implements AutoCloseable {
        private StockPlayInventoryOwner inventory;
        private BooleanSupplier inPlay;
        private Carrier(StockPlayInventoryOwner inventory,BooleanSupplier inPlay){
            this.inventory=inventory;this.inPlay=inPlay;
        }
        private boolean has(int id){
            if(inventory==null||!inPlay.getAsBoolean())return false;
            var inv=inventory.inventory();
            for(int i=0;i<PlayerInventory.SLOTS;i++){
                var row=map(inv.slot(i,0));if(row!=null&&row.id()==id)return true;
            }
            for(var eq:SEND){
                var row=map(inv.worn(eq));if(row!=null&&row.id()==id)return true;
            }
            return false;
        }
        /** One ordinary inventory tick and its own successful packet publications. */
        void tick(Predicate<List<byte[]>> output)throws IOException{
            check();Objects.requireNonNull(output);
            if(inventory==null||!inPlay.getAsBoolean())return;
            var inv=inventory.inventory();
            var order=ordinary(inv,TICK);
            // A separate saved mainhand equipment row isn't part of this subset.
            var keptMain=map(inv.worn(Equipment.MAINHAND));
            if(keptMain!=null&&read(keptMain.id())!=null){named.add(keptMain.id());state.remove(keptMain.id());}
            if(order.isEmpty())return;
            for(var row:order){
                if(row.named()){
                    // Named decorations accumulate in native map state, so a later
                    // bare stack may not make this map decoration-free again.
                    if(read(row.id())!=null){named.add(row.id());state.remove(row.id());}
                }
                if(keptMain!=null&&row.id()==keptMain.id())continue;
                var held=get(row.id());if(held!=null)held.tick(this,row.id());
            }
            for(var row:ordinary(inv,SEND)){
                if(keptMain!=null&&row.id()==keptMain.id())continue;
                var held=state.get(row.id());
                if(held==null)continue;
                var h=held.find(this);
                // Mark the receipt only after the live owner's ordinary send accepts it.
                if(h!=null&&!h.sent){
                    if(!output.test(held.packet))return;
                    h.sent=true;
                }
            }
        }
        @Override public void close(){check();inventory=null;inPlay=null;}
    }
}
