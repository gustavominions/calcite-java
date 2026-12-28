package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

/** Native cube travel and ordered pair push on actual held flat chunk corners.
 * The entity admission order deliberately opposes the native section order. */
public final class StockSlimeFlatReadOwnerTest {
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    static UUID uuid(int id){return new UUID(1816,900+id);}
    static Vec3 start(int id,long seed,int surface){
        double corner=seed==155?16:-16;
        return new Vec3(corner+((id==1||id==3)?.2:-.2),surface,corner+((id==1||id==2)?.2:-.2));
    }
    static Vec3 velocity(int id){
        return new Vec3((id==1||id==3)?-.32:.32,0,(id==1||id==2)?-.32:.32);
    }
    private static ChunkPos column(Vec3 at){return ChunkPos.containing(at.x(),at.z());}
    private static StockWorldGeneration generator(long seed,int surface,String biome)throws Exception{
        var dim="minecraft:overworld";
        var layers=new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(surface+63),"block",new StringTag("minecraft:air"))),
                new CompoundTag(Map.of("height",new IntTag(1),"block",new StringTag("minecraft:stone")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(seed),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,new CompoundTag(Map.of("type",new StringTag(dim),"generator",
                        new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                                new CompoundTag(Map.of("layers",layers,"biome",new StringTag(biome)))))))))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable work){work.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long timeout,java.util.concurrent.TimeUnit unit){return false;}
    }
    private static TicketedStockLevel level(long seed,int surface)throws Exception{return level(seed,surface,"minecraft:plains");}
    static TicketedStockLevel level(long seed,int surface,String biome)throws Exception{
        var source=generator(seed,surface,biome);var names=SavedChunkTicks.stockOwner();
        var bounds=new SavedChunkFeed.Dimension(-64,24,true);
        return new TicketedStockLevel(4,1,new TicketedStockChunks.Storage(){
            private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
                var doc=docs.get(p);
                if(doc==null){
                    var cohort=source.begin(p);while(cohort.advance()){}
                    var fresh=FreshStockLighting.finish(p,cohort.take().orElseThrow(),true,names,0);
                    doc=fresh.document();docs.put(p,doc);return Optional.of(fresh.full());
                }
                return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(doc,bounds).packet(),
                        new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public void save(ChunkPos p,ChunkNbtDocument old,ChunkNbtDocument next,java.util.concurrent.atomic.AtomicBoolean permit){
                if(!permit.get()||!docs.replace(p,old,next))throw new AssertionError("stale fixture");
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,java.util.concurrent.atomic.AtomicBoolean permit){
                throw new AssertionError("unexpected independent generation");
            }
        },source,new Immediate(),true,names,()->0L,bounds);
    }
    private static int exercise(Path root,int size,long seed,List<String[]> rows,int expectedTransfers,int surface)throws Exception{
        var disk=new ItemEntityAnvil(root);var initial=new LinkedHashMap<Integer,ChunkPos>();
        for(int id=1;id<=4;id++){
            var f=new LinkedHashMap<>(row(size,true,false).children());
            f.remove("NoAI");f.remove("Invulnerable");f.put("PersistenceRequired",new ByteTag((byte)1));
            var pos=start(id,seed,surface);var col=column(pos);initial.put(id,col);
            f.put("UUID",LiveItemEntities.uuidTag(uuid(id)));f.put("Pos",vec(pos));
            f.put("Motion",vec(velocity(id)));f.put("wasOnGround",new ByteTag((byte)1));
            disk.initializeIfAbsent(col,List.of(new CompoundTag(f)),0,()->{});
        }
        int low=seed==155?0:-2;
        try(var level=level(seed,surface);var held=level.holdSpawn(initial.get(1))){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(var col:initial.values())tickets.add(new TicketSavedData.Restored(col,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
            level.restoreTickets(tickets);
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cols=new ArrayList<ChunkPos>();
            for(int z=low-2;z<=low+3;z++)for(int x=low-2;x<=low+3;x++){
                var pos=new ChunkPos(x,z);cols.add(pos);StockLocalBlockCommandOwnerTest.load(level,pos);
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
            owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
            owner.bindResidentIdleAmbient(sound->{});
            for(var pos:cols)if(!initial.containsValue(pos))owner.activate(pos);
            for(var pos:initial.values()){eq(physics.stockSlimeContactListed(pos),true);owner.activate(pos);}
            eq(owner.mobViews().size(),4);eq(ids.get(),4);
            int transfers=0;
            var before=new HashMap<>(initial);
            for(var pos:initial.values())eq(level.dryFlatAround(pos),true);
            int reads=0;
            for(int tick=1;tick<=16;tick++){
                int t=tick;var refs=rows.stream().filter(r->Integer.parseInt(r[3])==t).toList();eq(refs.size(),4);
                level.clearResidentReadSlots();
                var edited=level.editable(new ChunkPos(low,low)).orElseThrow().world();
                if(tick==4)edited.setBlock(0,200,0,stone); // far above actual travel: invalid native template only
                if(tick==5)edited.setBlock(0,200,0,VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")));
                if(tick==3){
                    var prior=new NativeResidentChunkReads.Plan(key->level.fullResidencyOrder(ChunkPos.unpack(key)));
                    for(int z=low+1;z>=low;z--)for(int x=low+1;x>=low;x--)prior.peek(new BlockPos(x*16,surface,z*16));
                    eq(level.acceptResidentReads(prior),true);
                }
                long fastBefore=level.nativeFlatSlimeReceipts();
                owner.tick(initial.values(),tick,2);
                long fast=level.nativeFlatSlimeReceipts()-fastBefore;
                var slots=level.residentReadSlots();
                if(tick==4||tick==5){
                    eq(fast,0L);
                    // Template is no longer exact: ordinary accepted body
                    // owns the reads, not the configured-flat shortcut.
                    var expected=new ArrayList<Long>();
                    for(int z=low+1;z>=low;z--)for(int x=low+1;x>=low;x--)expected.add(new ChunkPos(x,z).pack());
                    eq(slots,expected);reads++;
                    edited.setBlock(0,200,0,0);
                }
                if(tick==3){
                    eq(fast,4L);
                    // About sees all four resident cache slots; it must not
                    // reorder them. The cache has no stale foreign generations.
                    var expected=new ArrayList<Long>();
                    for(int z=low;z<=low+1;z++)for(int x=low;x<=low+1;x++)expected.add(new ChunkPos(x,z).pack());
                    eq(slots,expected);reads++;
                }
                if(tick==2){
                    eq(fast,surface==288?3L:4L);

                    var expected=new ArrayList<Long>();
                    for(int z=low+1;z>=low;z--)for(int x=low+1;x>=low;x--)expected.add(new ChunkPos(x,z).pack());
                    eq(slots,expected);reads++;
                }
                if(tick!=2&&tick!=3&&tick!=4&&tick!=5&&!slots.isEmpty())reads++;

                try{
                    eq(owner.mobViews().size(),4);eq(ids.get(),4);
                    var expected=new LinkedHashMap<UUID,LiveResidentMobs.View>();
                    for(var r:refs){
                        int id=Integer.parseInt(r[4]);var v=owner.mobViews().stream().filter(m->m.entity()==id).findFirst().orElseThrow();
                        eq(v.uuid(),uuid(id));expected.put(v.uuid(),v);
                        var p=v.position();var d=v.velocity();
                        double[] xyz={p.x(),p.y(),p.z(),d.x(),d.y(),d.z()};
                        for(int j=0;j<xyz.length;j++)eq(bits(xyz[j]),Long.parseUnsignedLong(r[5+j]));
                        eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(r[11]));
                        eq(v.ground(),Boolean.valueOf(r[12]));eq(owner.bodyRandomState(v.uuid()).orElseThrow().seed(),Long.parseLong(r[14]));
                        var now=column(p);if(!now.equals(before.put(id,now))){transfers++;eq(owner.pendingTransfers(),true);}
                    }
                    owner.flush(tick,()->{});
                    var cold=new ItemEntityAnvil(root);
                    for(var pos:initial.values())for(var saved:cold.read(pos).entities()){
                        var n=saved.children();var id=calcite.game.EntityUuids.read(n.get("UUID"));
                        var v=expected.remove(id);if(v==null)throw new AssertionError("duplicate or unexpected physical root "+id);
                        eq(pos,column(v.position()));eq(n.get("Pos"),vec(v.position()));eq(n.get("Motion"),vec(v.velocity()));
                    }
                    eq(expected.size(),0);
                }catch(Throwable ex){throw new AssertionError("size="+size+" seed="+seed+" tick="+t,ex);}
            }
            eq(transfers,expectedTransfers);if(reads<3)throw new AssertionError("only "+reads+" native cache turns");
            var at=initial.get(1);var chunk=level.editable(at).orElseThrow().world();
            chunk.setBlock(0,surface-1,0,0);eq(level.dryFlatAround(at),false);
            chunk.setBlock(0,surface-1,0,stone);eq(level.dryFlatAround(at),false); // native CF_LIVE survives restoration
            System.out.println("size "+size+" seed "+seed+": "+reads+" actual cache turns");
            return transfers;
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-slime-group-seams-");
        try{
            int turns=0,crosses=0,pushes=0;
            for(int surface:List.of(64,288)){
            String fixture=surface==64?"stock-slime-group-seam-source.tsv.gz":"stock-slime-group-high-source.tsv.gz";
            List<String[]> all;
            try(var lines=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                StockSlimeGroupSeamOwnerTest.class.getResourceAsStream("/calcite/runtime/"+fixture)))))){
                all=lines.lines().map(s->s.split(" ")).toList();
            }
            for(int size:List.of(4))for(long seed:List.of(155L,901L)){
                var group=all.stream().filter(r->Integer.parseInt(r[1])==size&&Long.parseLong(r[2])==seed).toList();
                var rows=group.stream().filter(r->r[0].equals("t")).toList();eq(rows.size(),64);
                var totals=group.stream().filter(r->r[0].equals("n")).findFirst().orElseThrow();
                pushes+=Integer.parseInt(totals[3]);turns+=rows.size();
                crosses+=exercise(root.resolve(surface+"-"+size+"-"+seed),size,seed,rows,Integer.parseInt(totals[4]),surface);
            }
            }
            System.out.println(turns+" native ordered grouped body turns, "+pushes+" native push impulses, "+crosses+" exact Anvil transfers at signed chunk corners");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
