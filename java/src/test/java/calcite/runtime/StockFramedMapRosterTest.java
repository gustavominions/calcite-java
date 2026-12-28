package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native settled framed-map roster replay through the actual fixed
 * sidecar → map owner → currently registered player packet sinks. */
public final class StockFramedMapRosterTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final int COUNT=32,TURNS=80;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos ANCHOR=new BlockPos(4,64,4);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static final class Slot {
        long serial=1,time;
        boolean active=true,hidden,dead;
        int realm,kind;
        Slot(int i){kind=i%4;}
    }
    static final class Peer implements AutoCloseable {
        final Slot slot;final int i;
        final StockPlayInventoryOwner inventory=new StockPlayInventoryOwner(null,0,()->true);
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> packets=new ArrayList<>();
        java.util.function.Consumer<byte[]> observer;
        Peer(StockMapScaling maps,Slot slot,int i)throws IOException{this(maps,slot,i,false);}
        Peer(StockMapScaling maps,Slot slot,int i,boolean preparedSink)throws IOException{
            this.slot=slot;this.i=i;
            carrier=maps.carrier(inventory,()->slot.active&&!slot.dead,
                    ()->new StockLockedMapDelivery.Pose("P"+i,slot.realm==0?OVER:END,i*2.0,i%9,i*11F,
                            slot.hidden,OptionalLong.of(slot.time)),null,()->slot.active);
            // Existing ordinary active life registration establishes
            // the real output sink with an empty server inventory.
            // A life may later be inactive before the next frame cut.
            if(preparedSink){
                // The production openPlay registration supplies the
                // actual sink without any ordinary inventory turn.
                carrier.bindFramePublisher(this::publish);
            }else{
                boolean active=slot.active,dead=slot.dead;slot.active=true;slot.dead=false;
                ordinaryTick();eq(packets.size(),0);slot.active=active;slot.dead=dead;
            }
            setKind();
        }
        void setKind(){
            Stack stack=switch(slot.kind){
                case 1->map("minecraft:filled_map",7);
                case 2->map("minecraft:ocean_monument_map",7);
                case 3->map("minecraft:filled_map",8);
                default->null;
            };
            inventory.inventory().setSlot(0,0,stack);
        }
        private static Stack map(String item,int id){
            return new Stack(StockItemData.id(item),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));
        }
        private boolean publish(List<byte[]> g){packets.addAll(g);if(observer!=null)g.forEach(observer);return true;}
        void ordinaryTick()throws IOException{carrier.tick(this::publish);}
        String drain()throws IOException {
            if(packets.isEmpty())return "-";
            eq(packets.size(),1);byte[] packet=packets.removeFirst();
            var update=PlayMapPackets.decode(packet);
            eq(update.mapId(),7);eq(update.locked(),true);eq(update.scale(),(byte)0);
            eq(Arrays.equals(packet,update.encode()),true);
            return HexFormat.of().formatHex(packet);
        }
        @Override public void close(){carrier.close();}
    }
    private static CompoundTag frameRow(int entity,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{4,64,4}),"entity_id",new IntTag(entity),"rotation",new IntTag(rotation)));
    }
    private static StockMapScaling.MapData source(){
        return new StockMapScaling.MapData(OVER,0,0,0,true,false,true,new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),null,new ListTag(10,List.of(frameRow(99,180))),null));
    }
    private static CompoundTag physical(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),
                "UUID",LiveItemEntities.uuidTag(new UUID(4992,1)),"Pos",new ListTag(6,List.of(
                        new DoubleTag(4.5),new DoubleTag(64.5),new DoubleTag(4.5))),
                "block_pos",new IntArrayTag(new int[]{4,64,4}),"Facing",new ByteTag((byte)4),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),
                    "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    private static void seed(Path file,StockMapScaling.MapData map)throws IOException{
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",map.packedData()))))));
    }
    private static final class Trace {
        final boolean emit;
        final MessageDigest digest;
        int observations,packets,bytes,full;
        Trace(boolean emit)throws Exception{this.emit=emit;digest=MessageDigest.getInstance("SHA-256");}
        void row(String prefix,Peer p)throws IOException{
            var found=p.drain();observations++;
            if(!found.equals("-")){
                packets++;bytes+=found.length()/2;
                if(found.length()>32_768)full++;
            }
            String line=prefix+" "+p.i+" "+p.slot.serial+" "+found;
            digest.update((line+"\n").getBytes(StandardCharsets.UTF_8));if(emit)System.out.println(line);
        }
    }
    private static void exercise(Path root,boolean emit,boolean deadRecipients)throws Exception{
        SavedWorldStartTest.setUp(root);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");seed(file,source());
        byte[] original=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-roster-rescue"));
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,List.of(physical()),1,()->{});
        var side=store.read(CENTER);var trace=new Trace(emit);
        int reconnects=0,hidden=0,inactive=0,cross=0,wrong=0,dead=0;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),101);
            var order=new ArrayList<Integer>();var slots=new Slot[COUNT];var peers=new Peer[COUNT];
            for(int i=0;i<COUNT;i++){
                slots[i]=new Slot(i);peers[i]=new Peer(maps,slots[i],i);order.add(i);
            }
            try{
                // Seed ordinary map holder markers using the real
                // current inventory tick before the first frame pass.
                for(int i:order)if(slots[i].kind==1){peers[i].ordinaryTick();trace.row("ordinary",peers[i]);}
                var held=Map.of(CENTER,7L);
                for(int t=0;t<TURNS;t++){
                    if(t>0)for(int n=1;n<=9;n++){
                        owner.tick(List.of(CENTER),held,(t-1L)*10+n,2);
                        for(var p:peers)eq(p.packets.size(),0);
                    }
                    for(var s:slots)s.time=t*10L;
                    if(t>=40){
                        for(int i=0;i<COUNT;i++){
                            var s=slots[i];
                            if((t*7+i*13)%53==0)s.active=!s.active;
                            if(deadRecipients&&(t*19+i*7)%43==0)s.dead=true;
                            if((t*11+i*3)%41==0)s.hidden=!s.hidden;
                            if((t*5+i*7)%37==0)s.kind=(s.kind+1)%4;
                            if((t*3+i*17)%59==0)s.realm=1-s.realm;
                            if((t*17+i*11)%97==0){
                                s.serial++;s.dead=false;reconnects++;peers[i].close();eq(order.remove(Integer.valueOf(i)),true);
                                peers[i]=new Peer(maps,s,i);order.add(i);
                            }else peers[i].setKind();
                        }
                    }
                    owner.tick(t==0?List.of():List.of(CENTER),held,t*10L,2);
                    // A recipient is never inferred from name, inventory
                    // or an old life. Exact connected same-level registrations,
                    // including dead lives outside the roster, are observed.
                    for(int i:order){
                        var s=slots[i];var p=peers[i];
                        if(!s.active){inactive++;eq(p.packets.size(),0);continue;}
                        if(s.realm!=0){cross++;eq(p.packets.size(),0);continue;}
                        if(s.hidden)hidden++;
                        if(s.dead)dead++;
                        if(s.kind==2||s.kind==3)wrong++;
                        trace.row("frame "+t,p);
                    }
                }
                var finalMap=maps.snapshot(7);
                eq(finalMap.contents().frames(),new ListTag(10,List.of(frameRow(101,90))));
                eq(Arrays.equals(finalMap.contents().colors().value(),COLORS),true);
                eq(Arrays.equals(original,Files.readAllBytes(file)),true);
                saved.rescueTick((TURNS-1)*10L);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
                eq(Arrays.equals(original,after),false);
                owner.unload(CENTER);
                owner.tick(List.of(),Map.of(),TURNS*10L,2);
                for(var p:peers)eq(p.packets.size(),0); // retired physical frame cannot relay
            }finally{for(var p:peers)p.close();}
        }
        eq(store.read(CENTER).digest(),side.digest());
        Files.write(file,original);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            eq(saved.stockMapScaling().snapshot(7),source().replaceFrame(ANCHOR,101,90));
        }
        // Native executable fixture generated the entire ordered byte
        // witness. Enforce it in the normal regression as well, not
        // just in the optional direct TSV/native comparison.
        String digest=HexFormat.of().formatHex(trace.digest.digest());
        if(deadRecipients){
            // Exact native level_slots + Carrier fallback comparison.
            // The disconnected and wrong-realm controls remain unchanged.
            eq(digest,"54f5d9ae7e1e5aaceb846d29ebc9206c47fbed1af893bd36ecb3a1ccfb37a7f5");
            eq(dead,211);eq(trace.observations,1851);eq(trace.packets,552);eq(trace.bytes,4052474);eq(trace.full,246);
            eq(reconnects,13);eq(hidden,145);eq(inactive,495);eq(cross,222);eq(wrong,958);
        }else{
            eq(digest,"05523c9d33e9452a6703372172f1776794118bcdb7bc45ebf28fcaa8d547b58e");
            eq(trace.observations,1851);eq(trace.packets,384);eq(trace.bytes,640083);eq(trace.full,38);
            eq(reconnects,13);eq(hidden,145);eq(inactive,495);eq(cross,222);eq(wrong,958);
        }
        if(!emit)System.out.println("native settled physical framed roster: "+trace.observations+" observations, "+
                trace.packets+" exact candidate packets / "+trace.bytes+" bytes, "+trace.full+" full rasters; "+
                reconnects+" actual new lives, "+hidden+" hidden, "+inactive+" inactive and "+cross+" cross-realm omissions, "+
                wrong+" wrong item or ID observations, "+dead+" connected-dead frame turns; physical checkpoint and cold rescue");
    }
    private static void initialAdmission(Path root,boolean emit)throws Exception{
        SavedWorldStartTest.setUp(root);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        seed(file,source());
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,List.of(physical()),1,()->{});
        var side=store.read(CENTER);var trace=new Trace(emit);
        try(var saved=SavedWorldStart.open(root)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),101);
            var slots=new Slot[4];var peers=new Peer[4];var order=new ArrayList<Integer>();
            for(int i=0;i<4;i++){slots[i]=new Slot(i);order.add(i);}
            slots[0].dead=true;slots[0].kind=1; // initial saved-dead
            slots[1].kind=0; // live, first ordinary tick not called
            slots[2].active=false;slots[2].kind=3; // prepared, not yet active
            slots[3].realm=1;slots[3].kind=0; // other dimension
            for(int i=0;i<4;i++)peers[i]=new Peer(maps,slots[i],i,true);
            var held=Map.of(CENTER,7L);
            try{
                for(int t=0;t<5;t++){
                    if(t>0)for(int n=1;n<=9;n++)owner.tick(List.of(CENTER),held,(t-1L)*10+n,2);
                    if(t==1){slots[1].kind=1;peers[1].setKind();}
                    if(t==2)slots[2].active=true;
                    if(t==3)slots[0].active=false;
                    if(t==4){peers[0].close();slots[0].active=true;slots[0].dead=false;slots[0].serial++;
                        peers[0]=new Peer(maps,slots[0],0,true);order.remove(Integer.valueOf(0));order.add(0);}
                    for(var slot:slots)slot.time=t*10L;
                    for(var peer:peers)eq(peer.packets.size(),0);
                    owner.tick(t==0?List.of():List.of(CENTER),held,t*10L,2);
                    for(int i:order){
                        if(!slots[i].active||slots[i].realm!=0)eq(peers[i].packets.size(),0);
                        else trace.row("frame "+t,peers[i]);
                    }
                }
                eq(maps.frameValidationCount(),5L);
                eq(maps.snapshot(7),source().replaceFrame(ANCHOR,101,90));
                owner.unload(CENTER);
                owner.tick(List.of(),Map.of(),51,2);
                for(var peer:peers)eq(peer.packets.size(),0);
            }finally{for(var peer:peers)peer.close();}
            eq(store.read(CENTER).digest(),side.digest());
        }
        String digest=HexFormat.of().formatHex(trace.digest.digest());
        eq(digest,"454bce984e1fbc323d5ad20d571b908d9181cf4acc71afe45fde23e561207d9a");
        eq(trace.observations,12);eq(trace.packets,6);eq(trace.full,6);eq(trace.bytes,98412);
        if(!emit)System.out.println("native initial frame admission: 12 observations, six exact full rasters, initial dead, live before ordinary inventory tick, prepared/other-level omission, active promotion, disconnect and new life");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0&&(args[0].equals("--witness")||args[0].equals("--dead-witness")||args[0].equals("--initial-witness"));
        var root=Files.createTempDirectory("stock-native-framed-roster");var data=root.resolve("world");
        try{
            Files.createDirectories(data);
            if(args.length>0&&args[0].equals("--dead-witness"))exercise(data,true,true);
            else if(args.length>0&&args[0].equals("--initial-witness"))initialAdmission(data,true);
            else {exercise(data,emit,false);if(!emit){
                var deadData=root.resolve("dead-world");Files.createDirectories(deadData);exercise(deadData,false,true);
                var initialData=root.resolve("initial-world");Files.createDirectories(initialData);initialAdmission(initialData,false);
            }}
        }
        finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
