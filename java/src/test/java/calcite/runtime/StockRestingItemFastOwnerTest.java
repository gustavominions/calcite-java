package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Actual admitted item owner, ordinary landing precedes the native fast receipt.
 * Native reference uses real Entities.tick_next; baseline/fast read and physical
 * state digests are also compared with this same harness. */
public final class StockRestingItemFastOwnerTest{
    static final List<ChunkPos> ADMITTED=List.of(COL);
    static CompoundTag row(int id,int scene,Vec3 at)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,id)));
        f.put("id",new StringTag("minecraft:item"));
        f.put("Pos",vec(at));f.put("Motion",vec(new Vec3(scene==1?.008:0,-.3,scene==1?-.004:0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Age",new ShortTag((short)20));f.put("Health",new ShortTag((short)5));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    static final class Harness implements AutoCloseable{
        final TicketedStockLevel level;final LiveItemPhysics physics;final LivePlayWorld play;
        final AtomicLong clock=new AtomicLong();final TicketedStockSimulation sim;
        final List<LiveItemPhysics.GroundLanding> posts=new ArrayList<>();
        final Path root;
        Harness(Path root)throws Exception{
            this.root=root;
            var terrain=new Columns(root.resolve("region"),null);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);terrain.load(at);var doc=terrain.read(at).orElseThrow();
                var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var support=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int bx=0;bx<16;bx++)for(int bz=0;bz<16;bz++)support.set(bx,15,bz,STONE);
                terrain.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(air.kind(),R.blockStates(),air))
                        .withSection(ChunkSectionNbt.create(3).withPalette(support.kind(),R.blockStates(),support)));
            }
            level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,clock::get,BOUNDS);
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
            for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();play=new LivePlayWorld(level,false,e->{});
            sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError("block");}
                        public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{play.saveTicks(p,q,t,TICKS);}
                    },clock::get);
            play.bind(sim);
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
            },new Random(0),1,2,false,false,false);
            physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            physics.farmlandDraw(()->{throw new AssertionError("farmland");});
            physics.nativeGroundPosts(posts::add);
            sim.bindRandomTicks(()->0,new Random(0));
        }
        void warmCache(){
            level.clearResidentReadSlots();
            var plan=new NativeResidentChunkReads.Plan(key->level.fullResidencyOrder(ChunkPos.unpack(key)));
            plan.peek(new BlockPos(8,64,8));
            eq(level.acceptResidentReads(plan),true);
        }
        LiveItemEntities admit(ItemEntityAnvil disk,int first,int count)throws IOException{
            var items=new LiveItemEntities(physics,disk,new AtomicInteger(first-1)::incrementAndGet,UUID::randomUUID);
            items.bindBodySeeds(new RegionCounters.Seeds(3051L,0),clock::get);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
            eq(items.views().size(),count);return items;
        }
        long receipts(){
            try{return (long)LiveItemPhysics.class.getDeclaredMethod("nativeRestingItemTurns").invoke(physics);}
            catch(NoSuchMethodException baseline){return 0;}
            catch(ReflectiveOperationException e){throw new AssertionError(e);}
        }
        public void close()throws Exception{sim.close();level.close();}
    }
    static void bitsEqual(double value,String expected){eq(bits(value),Long.parseUnsignedLong(expected));}
    static void live(String[] want,LiveItemEntities.View v,List<LiveItemPhysics.GroundLanding> posts){
        bitsEqual(v.position().x(),want[4]);bitsEqual(v.position().y(),want[5]);bitsEqual(v.position().z(),want[6]);
        bitsEqual(v.velocity().x(),want[7]);bitsEqual(v.velocity().y(),want[8]);bitsEqual(v.velocity().z(),want[9]);
        eq(v.onGround(),Boolean.parseBoolean(want[11]));eq(posts.size(),Integer.parseInt(want[14]));
        eq(v.honeyLandings(),0L);eq(v.stack().count(),1);
    }
    static void saved(String[] want,CompoundTag row){
        var f=row.children();bitsEqual(((DoubleTag)f.get("fall_distance")).value(),want[10]);
        eq(((ShortTag)f.get("Age")).value(),Short.parseShort(want[12]));
        eq(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(want[13]));
        eq(f.get("Health"),new ShortTag((short)5));eq(f.get("Fire"),new ShortTag((short)0));
        var p=LiveItemEntities.savedPosition(f.get("Pos"));var v=LiveItemEntities.savedMotion(f.get("Motion"));
        bitsEqual(p.x(),want[4]);bitsEqual(p.y(),want[5]);bitsEqual(p.z(),want[6]);bitsEqual(v.x(),want[7]);bitsEqual(v.y(),want[8]);bitsEqual(v.z(),want[9]);
        eq(((ByteTag)f.get("OnGround")).value()!=0,Boolean.parseBoolean(want[11]));
    }
    static long run(Harness h,int id,int scene,boolean cold,List<String[]> wanted,MessageDigest digest,boolean mixed,boolean noCache)throws Exception{
        var root=Files.createTempDirectory(h.root,"item");
        var disk=new ItemEntityAnvil(root);double x=scene==2?8.06:8.5;
        disk.initializeIfAbsent(COL,List.of(row(id,scene,new Vec3(x,64.13,8.5))),0,()->{});
        var items=h.admit(disk,id,1);
        long initial=h.receipts();h.warmCache();
        var terrain=h.level.editable(COL).orElseThrow().world();
        if(mixed)terrain.setBlock(0,63,0,0);
        try{
            for(int tick=1;tick<=48;tick++){
                if(cold&&tick==17){items.unload(COL);disk=new ItemEntityAnvil(root);items=h.admit(disk,id,1);}
                if(noCache)h.level.clearResidentReadSlots();
                h.clock.incrementAndGet();items.tick(ADMITTED,h.clock.get(),2);
                var want=wanted.get(tick-1);
                try{live(want,items.views().getFirst(),h.posts);}catch(AssertionError e){throw new AssertionError(String.join(" ",want),e);}
                h.posts.clear();
                eq(items.bodyRandomState(new UUID(1785,id)).orElseThrow().seed(),Long.parseLong(want[17]));
                if(!noCache){
                    digest.update(h.level.pendingResidentReadRows().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    if(tick>=8&&scene!=2)eq(h.level.residentReadHeldSlots().stream().anyMatch(s->s.key()==COL.pack()&&s.held()==1),true);
                }
                digest.update(h.level.residentReadHeldSlots().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                if(tick==1||tick%8==0||tick==17){
                    items.flush(tick,()->{});
                    var physical=new ItemEntityAnvil(root).read(COL).entities();
                    eq(physical.size(),1);saved(want,physical.getFirst());
                    eq(physical,disk.read(COL).entities());
                }
            }
            long used=h.receipts()-initial;
            if(scene==2||mixed||noCache)eq(used,0L);
            return used;
        }finally{if(mixed)terrain.setBlock(0,63,0,STONE);}
    }
    static void bench(Harness h)throws Exception{
        var root=Files.createTempDirectory(h.root,"bench");var disk=new ItemEntityAnvil(root);
        var rows=new ArrayList<CompoundTag>();int id=1;
        for(int z=3;z<=12;z+=3)for(int x=3;x<=12;x+=3)rows.add(row(id++,0,new Vec3(x+.5,64.13,z+.5)));
        disk.initializeIfAbsent(COL,rows,0,()->{});var items=h.admit(disk,1,rows.size());h.warmCache();
        for(int n=0;n<1800;n++)items.tick(ADMITTED,n+1,2);
        var cpu=java.lang.management.ManagementFactory.getThreadMXBean();
        var alloc=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();long thread=Thread.currentThread().threadId();
        var times=new ArrayList<Long>();var cpus=new ArrayList<Long>();var bytes=new ArrayList<Long>();
        long used=h.receipts();
        for(int batch=0;batch<10;batch++){
            long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(thread),t=System.nanoTime();
            for(int n=0;n<200;n++)items.tick(ADMITTED,1801+batch*200+n,2);
            times.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);bytes.add(alloc.getThreadAllocatedBytes(thread)-a);
        }
        items.flush(4000,()->{});var physical=new ItemEntityAnvil(root).read(COL).entities();eq(physical.size(),rows.size());
        var digest=MessageDigest.getInstance("SHA-256");
        digest.update(calcite.wire.NbtCodec.writeNetwork(new ListTag(10,new ArrayList<Tag>(physical))));
        digest.update(h.level.residentReadHeldSlots().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        digest.update(h.level.pendingResidentReadRows().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        System.out.println("bench-state="+HexFormat.of().formatHex(digest.digest()));
        System.out.println("wall="+times+" cpu="+cpus+" bytes="+bytes+" fast="+(h.receipts()-used));
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-resting-item-fast");
        try(var h=new Harness(root)){
            if(args.length>0&&args[0].equals("--bench")){bench(h);return;}
            List<String[]> rows;
            try(var in=Objects.requireNonNull(StockRestingItemFastOwnerTest.class.getResourceAsStream("stock-resting-item-fast.tsv"))){
                rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
            }
            eq(rows.size(),1152);long accepted=0;var digest=MessageDigest.getInstance("SHA-256");
            for(int id=1;id<=4;id++)for(int scene=0;scene<=2;scene++)for(boolean cold:List.of(false,true)){
                final int who=id,kind=scene;
                var wanted=rows.stream().filter(r->Integer.parseInt(r[0])==who&&Integer.parseInt(r[1])==kind&&Boolean.parseBoolean(r[2])==cold).toList();
                accepted+=run(h,id,scene,cold,wanted,digest,false,false);
            }
            var first=rows.subList(0,48);
            run(h,1,0,false,first,digest,true,false);run(h,1,0,false,first,digest,false,true);
            boolean baseline=args.length>0&&args[0].equals("--baseline");
            if(!baseline)eq(accepted,462L);
            String reads=HexFormat.of().formatHex(digest.digest());
            eq(reads,"698324b8ff4b215fda6eedcb0efbca46d2345780dc82f346167570a21389d1e6");
            System.out.println("1152 actual native rows; 24 physical routes, 12 cold resumes; 2 strict refusal routes; fast="+accepted+" reads="+reads);
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
