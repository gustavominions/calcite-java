package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.runtime.StockOrbLavaOwnerTest.*;
/** Single-column FULL peek against the original exact plan and actual stock item owner. */
public final class StockItemSingleLookTest {
    static CompoundTag row(long id,Vec3 at,Vec3 v){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        f.put("Pos",vec(at));f.put("Motion",vec(v));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));f.put("fall_distance",new DoubleTag(0));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(1))));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    static void writeTerrain(StockOrbLavaOwnerTest.Columns terrain,ChunkPos at,boolean ground)throws Exception{
        var doc=ChunkNbtDocument.createFull(at,-4);
        if(ground){var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,STONE);
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),floor));}
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
    }
    static long receipts(TicketedStockLevel level){
        try{return (long)TicketedStockLevel.class.getDeclaredMethod("nativeItemSingleLookReceipts").invoke(level);}
        catch(NoSuchMethodException absent){return 0;}catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static long key(int x){return new ChunkPos(x,0).pack();}
    private static void readProof(){
        var map=new HashMap<Long,Long>();for(int x=-8;x<=8;x++)map.put(key(x),1L);
        java.util.function.LongUnaryOperator current=k->map.getOrDefault(k,0L);
        var reference=new NativeResidentChunkReads();var direct=new NativeResidentChunkReads();var random=new Random(3053);
        for(int n=1;n<=4096;n++){
            int x=random.nextInt(17)-8;long k=key(x);
            if(n%7==0)map.put(k,(long)n);
            if(n%11==0)map.remove(k);
            if(n%13==0){reference.peekFull(k,current);direct.peekFull(k,current);}
            if(n%17==0||n%19==0){
                var p=new NativeResidentChunkReads.Plan(current);
                if(n%17==0)p.load(new BlockPos(x*16,64,0));else p.biome(new BlockPos(x*16,64,0));
                eq(reference.accept(p,current),direct.accept(p,current));
            }
            if(n%23==0){reference.location(k,true,current);direct.location(k,true,current);}
            var about=new NativeResidentChunkReads.Plan(current);about.peek(new BlockPos(x*16,64,0));
            eq(reference.acceptFlatSlime(about,null,current),direct.acceptSingleFullPeek(k,current));
            eq(reference.statusSlots(),direct.statusSlots());
            if(n%8==0){
                var a=new ArrayList<Long>();var b=new ArrayList<Long>();reference.drain(current,a::add);direct.drain(current,b::add);
                eq(a,b);
            }
        }
        var a=new ArrayList<Long>();var b=new ArrayList<Long>();reference.drain(current,a::add);direct.drain(current,b::add);eq(a,b);
    }
    private static void actualHeldProof()throws Exception{
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            check(level.fullResident(COL),"actual published FULL holder");
            level.clearResidentReadSlots();
            check(level.acceptNativeItemSingleLook(0,0),"positive one-column look");
            eq(level.residentReadSlots(),List.of(COL.pack()));
            check(!level.acceptNativeItemSingleLook(1000,1000),"missing FULL must be refused");
            check(!level.acceptNativeItemSingleLook(Integer.MAX_VALUE,0),"invalid coordinates must be refused");
            eq(level.residentReadSlots(),List.of(COL.pack()));
            var held=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));held.load(new BlockPos(8,64,8));
            check(level.acceptResidentReads(held),"independent load hits prior native peek");
            hold.close();level.settleBetweenTicks();check(!level.fullDemand().contains(COL),"direct peek never grants an UNKNOWN ticket");
        }
    }
    private static Tag sorted(Tag t){
        if(t instanceof CompoundTag c){var fields=new TreeMap<String,Tag>();c.children().forEach((k,v)->fields.put(k,sorted(v)));return new CompoundTag(fields);}
        if(t instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(StockItemSingleLookTest::sorted).toList());
        return t;
    }
    static void bench(boolean ground)throws Exception{
        var dir=Files.createTempDirectory("stock-fused-item-bench");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var active=new ArrayList<ChunkPos>();for(int z=0;z<2;z++)for(int x=0;x<2;x++){var at=new ChunkPos(x,z);active.add(at);writeTerrain(terrain,at,ground);}
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },time::get)){
                level.restoreTickets(active.stream().map(p->new TicketSavedData.Restored(p,new Ticket(Type.FORCED,31))).toList());
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){throw new AssertionError();}
                    public void sound(BlockPos p,String sound){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                var cpu=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
                for(int trial=-12;trial<7;trial++){
                    var disk=new ItemEntityAnvil(dir.resolve("entity"+trial));long id=0;
                    for(var col:active){
                        var rows=new ArrayList<CompoundTag>();
                        for(int x:List.of(4,8,12))for(int z:List.of(4,8,12)){
                            var at=new Vec3(col.x()*16+x+.5,ground?64.06:160,col.z()*16+z+.5);
                            rows.add(row(++id,at,ground?new Vec3(0,-.1,0):new Vec3(.005,-.02,.003)));
                        }
                        disk.initializeIfAbsent(col,rows,Math.toIntExact(time.get()),()->{});
                    }
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    for(var col:active)items.activate(col);
                    long wall=0,spent=0,allocated=0,before=receipts(level);
                    for(int tick=1;tick<=100;tick++){
                        long now=time.incrementAndGet();sim.tickAt(false,now,0);
                        long start=System.nanoTime(),cpu0=cpu.getCurrentThreadCpuTime(),alloc0=cpu.getCurrentThreadAllocatedBytes();
                        items.tick(active,now,2);allocated+=cpu.getCurrentThreadAllocatedBytes()-alloc0;
                        spent+=cpu.getCurrentThreadCpuTime()-cpu0;wall+=System.nanoTime()-start;
                    }
                    eq(items.views().size(),36);items.flush(Math.toIntExact(time.get()),()->{});
                    var hash=java.security.MessageDigest.getInstance("SHA-256");var raw=java.security.MessageDigest.getInstance("SHA-256");
                    for(var col:active){var snapshot=disk.read(col);raw.update(snapshot.digest().orElseThrow().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                        for(var saved:snapshot.entities())hash.update(calcite.wire.NbtCodec.writeNetwork(sorted(saved)));}
                    if(trial>=0)System.out.printf(Locale.ROOT,"%s %d %.3f %.3f %d %d %s %s%n",ground,trial,wall/1e6,spent/1e6,allocated,receipts(level)-before,java.util.HexFormat.of().formatHex(hash.digest()),java.util.HexFormat.of().formatHex(raw.digest()));
                }
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--bench")){bench(Boolean.parseBoolean(args[1]));return;}
        readProof();actualHeldProof();StockItemRainReadOwnerTest.main(new String[0]);
        System.out.println("4096 differential held/missing/versioned/status cache transitions, actual FULL owner no new UNKNOWN, actual native rain/item saves and slot order");
    }
}
