package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual held saved frame admission and full native passive pairing receipts. */
public final class StockFixedFrameTrackerTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 VIEW=new Vec3(6,64,6);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static BlockPos at(int i){return new BlockPos(2+(i%3)*4,64,2+(i/3)*4);}
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(int i){
        var p=at(i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(i%2==0?"minecraft:item_frame":"minecraft:glow_item_frame"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,100+i)));
        f.put("block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}));
        f.put("Pos",i==4?pos(p.x()+1.25,p.y()+1.5,p.z()-.5):pos(p.x()+.5,p.y()+.5,p.z()+.5));
        f.put("Motion",pos(0,0,0));f.put("Fixed",new ByteTag((byte)1));f.put("Facing",new ByteTag((byte)i));
        f.put("ItemRotation",new ByteTag((byte)new int[]{2,0,5,0,1,7}[i]));
        if(i==0||i==2||i==4)f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(3))));
        if(i==0||i==4)f.put("Invisible",new ByteTag((byte)1));
        if(i==1||i==5)f.put("Glowing",new ByteTag((byte)1));
        if(i==4)f.put("CustomNameVisible",new ByteTag((byte)1));
        if(i==1){f.put("NoGravity",new ByteTag((byte)1));f.put("Silent",new ByteTag((byte)1));}
        return new CompoundTag(f);
    }
    private static CompoundTag reject(int id,Map<String,Tag> patch){
        var f=new LinkedHashMap<>(row(3).children());
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(2027,id)));f.putAll(patch);return new CompoundTag(f);
    }
    private static Map<Integer,List<byte[]>> witness()throws IOException{
        var out=new LinkedHashMap<Integer,List<byte[]>>();
        var stream=Objects.requireNonNull(StockFixedFrameTrackerTest.class.getResourceAsStream("stock-fixed-frame-pairs.tsv"));
        try(var reader=new BufferedReader(new InputStreamReader(stream,java.nio.charset.StandardCharsets.US_ASCII))){
            List<byte[]> body=null;
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split(" ");
                switch(p[0]){
                    case "entity_types","apple" -> {}
                    case "pair" -> {int base=Integer.parseInt(p[1]);body=out.computeIfAbsent(base,x->new ArrayList<>());}
                    case "packet" -> body.add(HexFormat.of().parseHex(p[1]));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(out.size()==2&&out.values().stream().allMatch(rows->rows.size()==23),"native pairing golden count");
        return out;
    }
    private static void bytes(List<byte[]> actual,List<byte[]> expected,String stage){
        check(actual.size()==expected.size(),stage+" packet count "+actual.size()+" expected "+expected.size());
        for(int i=0;i<actual.size();i++)check(Arrays.equals(actual.get(i),expected.get(i)),
                stage+" full packet body "+i+" actual "+HexFormat.of().formatHex(actual.get(i)));
    }
    private static byte[] removal(int base){
        byte[] packet=new byte[8];packet[0]=79;packet[1]=6;for(int i=0;i<6;i++)packet[2+i]=(byte)(base+i+1);return packet;
    }
    public static void main(String[] args)throws Exception{
        var witness=witness();var dir=Files.createTempDirectory("fixed-frame-tracker");
        try{
            var rows=new ArrayList<CompoundTag>();for(int i=0;i<6;i++)rows.add(row(i));
            rows.add(reject(1,Map.of("Fixed",new ByteTag((byte)0))));
            rows.add(reject(2,Map.of("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                    "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(5))))))));
            rows.add(reject(3,Map.of("Facing",new ByteTag((byte)7))));
            rows.add(reject(4,Map.of("Motion",pos(.1,0,0))));
            rows.add(reject(5,Map.of("CustomName",new StringTag("custom"))));
            rows.add(reject(6,Map.of("Passengers",new ListTag(0,List.of()))));
            rows.add(reject(7,Map.of("Pos",pos(2,-66,2),"block_pos",new IntArrayTag(new int[]{2,-66,2}))));
            rows.add(reject(8,Map.of()));rows.add(reject(8,Map.of("Facing",new ByteTag((byte)4))));
            var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(CENTER,rows,1,()->{});var before=store.read(CENTER);
            var allocator=new AtomicInteger(100);var seedSource=new RegionCounters.Seeds(null,1);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,()->{throw new AssertionError("saved UUID must be used");});
            var seedCalls=new AtomicInteger();owner.bindBodySeeds(seedSource,()->{seedCalls.incrementAndGet();return 0L;});
            owner.bindFixedFrameTracking();
            try(var level=new TicketedStockLevel(2,1,new LiveFixedFrameSignalsTest.Storage(),p->{throw new AssertionError("generation");},
                    new LiveFixedFrameSignalsTest.Immediate(),false,SavedChunkTicks.stockOwner(),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                var pearl=new TicketSavedData.Restored(CENTER,new Ticket(ChunkTickets.Type.ENDER_PEARL,31));
                var retained=new ArrayList<TicketSavedData.Restored>();
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
                    retained.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(ChunkTickets.Type.PREGEN,33)));
                retained.add(pearl);level.restoreTickets(retained);
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                    var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);
                }
                level.promoteWaitingBodies();level.settleBetweenTicks();check(level.entitiesListed(CENTER),"entity listing");
                owner.activate(CENTER);
                check(allocator.get()==106&&seedCalls.get()==6&&seedSource.snapshot().next()==1+6*RegionCounters.GOLDEN,"canonical IDs and seed reservations in input order");
                for(int i=101;i<=106;i++)check(owner.entityState(i).isEmpty(),"passive tracker grants no damage/plugin entity authority");
                var tracker=new FixedFrameTracker();
                bytes(tracker.refresh(owner,VIEW,2,p->false,level::entitiesListed),List.of(),"not sent");
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),witness.get(100),"real paired");
                long scans=tracker.scans();
                for(int tick=0;tick<100;tick++)
                    bytes(tracker.refresh(owner,new Vec3(6,64+tick,6),2,CENTER::equals,level::entitiesListed),List.of(),"unchanged idle frames");
                check(tracker.scans()==scans,"no per-frame rescan for 100 unchanged horizontal/view/listed turns");
                tracker.reset();
                bytes(tracker.refresh(owner,new Vec3(6,10000,6),2,CENTER::equals,level::entitiesListed),witness.get(100),"horizontal native range");
                bytes(tracker.refresh(owner,new Vec3(100,64,6),2,CENTER::equals,level::entitiesListed),List.of(removal(100)),"outside view range");
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),witness.get(100),"reenter range");
                bytes(tracker.refresh(owner,VIEW,2,p->false,level::entitiesListed),List.of(removal(100)),"sent visibility retired");
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),witness.get(100),"sent view regained");
                owner.flush(2,()->{throw new AssertionError("passive frames do not dirty NBT");});
                for(int i=0;i<=ChunkTickets.Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
                check(!level.entitiesListed(CENTER)&&level.fullResident(CENTER),"FULL retained but entity listing withdrawn");
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),List.of(removal(100)),"actual listing withdrawal");
                level.restoreTickets(List.of(pearl));level.promoteWaitingBodies();level.settleBetweenTicks();
                check(level.entitiesListed(CENTER),"relisted");
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),witness.get(100),"same held identities relisted");
                owner.unload(CENTER);owner.activate(CENTER);
                check(allocator.get()==112&&seedCalls.get()==12&&seedSource.snapshot().next()==1+12*RegionCounters.GOLDEN,"fresh identities on reactivation");
                var replacement=new ArrayList<byte[]>();replacement.add(removal(100));replacement.addAll(witness.get(106));
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),replacement,"reloaded identities replace old");
                owner.unload(CENTER);
                bytes(tracker.refresh(owner,VIEW,2,CENTER::equals,level::entitiesListed),List.of(removal(106)),"physical owner retired");
            }
            var after=store.read(CENTER);check(after.digest().equals(before.digest())&&after.entities().equals(before.entities()),"physical original frame rows and items untouched");
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("fixed frame tracker: six native directions/types, 46 independent full pairing packet bodies, 12 shared identities and seed reservations; sent/listed/range and Anvil reload exact, 100 idle scans skipped, 9 unsupported rows retained");
    }
}
