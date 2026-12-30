package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3242 ordinary air movement with the body's center held, but absent
 * neighboring collision/inside rows. Read tickets are real, not eager loads. */
public final class StockItemMissingChunkReadsTest {
    private static final double[][] CASES={
        {79.89,8.5,.015,0,4},{8.5,79.89,0,.015,4},{79.89,79.89,.018,.018,4},
        {-63.89,-63.89,-.018,-.018,4},{79.4,8.5,.51,0,1},
        {79.4,79.4,.51,.51,1},{79.2,8.5,.02,0,4},{79.89,-63.89,.018,-.018,4},
        {-63.89,79.89,-.018,.018,4},{79.64,8.5,.27,0,1},{79.64,79.64,.27,.27,1}
    };
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag item(int i,Vec3 at,Vec3 v)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3242,i)));
        f.put("Pos",vec(at));f.put("Motion",vec(v));f.put("Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:stone"),1,List.of())));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,ChunkPos col)throws IOException{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.activate(col);return owner;
    }
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static String snapshot(TicketedStockLevel level){
        var slots=level.residentReadHeldSlots();
        var raw=new ArrayList<String>();
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Long.toString(slots.get(i).key()):"8053347149716602");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Byte.toString(slots.get(i).status()):"-1");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Integer.toString(slots.get(i).held()):"0");
        var described=new ArrayList<String>();
        for(int i=0;i<4;i++){
            if(i>=slots.size()){described.add("none");continue;}
            var r=slots.get(i);var at=ChunkPos.unpack(r.key());
            described.add(at.x()+":"+at.z()+":"+r.status());
        }
        var pending=level.pendingResidentReadRows().stream().map(row->{
            var at=ChunkPos.unpack(row.key());
            return at.x()+":"+at.z()+"@"+row.level();
        }).toList();
        return "["+String.join(", ",raw)+"]\t"+"slots=["+String.join(",",described)+"] pending=["+String.join(",",pending)+"]";
    }
    private static void exactCacheState(){
        long k=new ChunkPos(2,3).pack();
        var center=new BlockPos(33,80,49);
        var held=new HashMap<Long,Long>();
        java.util.function.LongUnaryOperator read=key->held.getOrDefault(key,0L);
        var c=new NativeResidentChunkReads();
        var strict=new NativeResidentChunkReads.Plan(read);strict.load(center);
        check(!c.accept(strict,read),"generic missing owner accepted");
        var plan=new NativeResidentChunkReads.Plan(read,true);plan.peek(center);plan.load(center);plan.load(center);
        check(c.accept(plan,read),"native moving block ask");
        check(c.heldSlots().equals(List.of(new NativeResidentChunkReads.HeldSlot(k,(byte)0,2),
                new NativeResidentChunkReads.HeldSlot(k,(byte)0,0))),"NONE -> LOADING duplicate");
        check(!c.chunkNow(k,read),"loading is not yet a full holder");
        held.put(k,123L);
        check(c.chunkNow(k,read),"loading follows its newly FULL holder");
        var tickets=new ArrayList<String>();
        c.drainLevels(read,(key,rank)->tickets.add(key+":"+rank));
        check(tickets.equals(List.of(k+":33")),"accepted missing request lost on admission");
        check(c.heldSlots().getFirst().held()==2,"loading receipt promoted");
        var stale=new NativeResidentChunkReads.Plan(read,true);stale.load(center);held.put(k,124L);
        check(!c.accept(stale,read),"stale actual held geometry");
        c.clearSlots();held.clear();c.peekFull(k,read);held.put(k,124L);
        check(!c.acceptSingleFullPeek(k,read)&&!c.chunkNow(k,read),"remembered NONE must survive holder admission");
        var now=new NativeResidentChunkReads.Plan(read);now.load(center);
        check(c.accept(now,read)&&c.chunkNow(k,read),"actual loading read supersedes remembered NONE");
    }
    public static void main(String[] args)throws Exception{
        exactCacheState();var root=Files.createTempDirectory("stock-item-missing-chunk-reads");
        boolean emit=args.length>0&&args[0].equals("--emit");
        List<String> expected;
        if(emit)expected=List.of();
        else if(args.length!=0)expected=Files.readAllLines(Path.of(args[0]));
        else try(var in=Objects.requireNonNull(StockItemMissingChunkReadsTest.class.getResourceAsStream("stock-item-missing-chunk-reads-source.tsv"))){
            expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        }
        int lines=0,loads=0,controls=0;
        try{
            for(int i=0;i<CASES.length;i++){
                var row=CASES[i];var p=new Vec3(row[0],80,row[1]);var v=new Vec3(row[2],0,row[3]);
                var col=ChunkPos.containing(p.x(),p.z());var dir=root.resolve("item-"+i);var disk=new ItemEntityAnvil(dir);
                disk.initializeIfAbsent(col,List.of(item(i,p,v)),0,()->{});
                try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(col)){
                    StockLocalBlockCommandOwnerTest.load(level,col);
                    var owner=owner(level,disk,col);
                    for(int t=1;t<=row[4];t++){
                        owner.tick(List.of(col),t,2);owner.flush(t,()->{});
                        var body=owner.views().getFirst();var saved=new ItemEntityAnvil(dir).read(col).entities().getFirst();
                        check(saved.children().get("Pos").equals(vec(body.position()))&&saved.children().get("Motion").equals(vec(body.velocity())),"physical pose");
                        var fields=saved.children();String actual=i+"\t"+t+"\t"+bits(body.position())+"\t"+bits(body.velocity())+"\t"+
                                bits(((DoubleTag)fields.get("fall_distance")).value())+"\t"+((ShortTag)fields.get("Age")).value()+"\t"+
                                ((ShortTag)fields.get("PickupDelay")).value()+"\t"+snapshot(level);
                        if(emit)System.out.println(actual);
                        else {
                            String want=expected.get(lines);
                            // Non-canonical high initial velocities are existing
                            // body movements but deliberately not this native read owner.
                            if(i==4||i==5){
                                check(actual.substring(0,actual.indexOf("\t[")).equals(want.substring(0,want.indexOf("\t["))),"control physical "+i);
                                check(level.pendingResidentReadRows().isEmpty(),"unsupported constructor acquired source requests");
                                controls++;
                            }else check(actual.equals(want),"native row "+i+"/"+t+"\n"+actual+"\n"+want);
                        }
                        lines++;
                    }
                    var pend=List.copyOf(level.pendingResidentReadRows());if(!pend.isEmpty())loads++;
                    var loading=level.residentReadHeldSlots().stream().filter(slot->slot.held()==2).map(slot->ChunkPos.unpack(slot.key())).distinct().toList();
                    for(var at:loading)check(!level.fullResident(at)&&!level.navigationChunkNow(at),"cache request eagerly admitted missing holder");
                    hold.close();level.settleBetweenTicks();
                    for(var key:pend){
                        var at=ChunkPos.unpack(key.key());
                        check(level.hasReadTicket(at,33),"ordered native pending ticket not transferred "+at);
                        if(!level.fullResident(at))StockLocalBlockCommandOwnerTest.load(level,at);
                    }
                    for(var key:pend){
                        var at=ChunkPos.unpack(key.key());
                        check(level.fullResident(at),"actual queued holder not FULL "+at);
                    }
                    for(var at:loading)check(level.navigationChunkNow(at),"loading slot did not observe actual published FULL");
                    level.ageTickets(true);level.ageTickets(true);
                    for(var key:pend){
                        var at=ChunkPos.unpack(key.key());
                        check(!level.hasReadTicket(at,33),"native UNKNOWN did not expire "+at);
                    }
                }
                try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(col)){
                    StockLocalBlockCommandOwnerTest.load(level,col);
                    var cold=owner(level,new ItemEntityAnvil(dir),col).views().getFirst();
                    var saved=new ItemEntityAnvil(dir).read(col).entities().getFirst().children();
                    check(saved.get("Pos").equals(vec(cold.position()))&&saved.get("Motion").equals(vec(cold.velocity())),"cold physical");
                    check(level.pendingResidentReadRows().isEmpty(),"cold cache is not a source ticket");
                }
            }
            if(!emit)check(lines==expected.size()&&loads==8&&controls==2,"native positive/negative counts "+lines+"/"+loads+"/"+controls);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(!emit)System.out.println(lines+" actual physical frames, "+loads+" real UNKNOWN cohorts, "+controls+" refused constructors, 11 cold reopens");
    }
}
