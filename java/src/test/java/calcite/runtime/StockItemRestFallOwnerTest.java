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
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Native ItemEntity's last self move, reused during actual rest turns.
 * Only exact already-held ordinary support/inside geometry is admitted. */
public final class StockItemRestFallOwnerTest{
    private static final int FARM=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:farmland"),
            "properties",new CompoundTag(Map.of("moisture",new StringTag("0"))))));
    private static final BlockPos SUPPORT=new BlockPos(8,63,8);

    static CompoundTag row(int id,boolean soil,boolean noGravity)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,id)));
        f.put("id",new StringTag("minecraft:item"));
        f.put("Pos",vec(new Vec3(8.5,(soil?63.9375:64.0)+.13,8.5)));
        f.put("Motion",vec(new Vec3(0,-.3,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Age",new ShortTag((short)20));f.put("Health",new ShortTag((short)5));
        f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(2));f.put("Fire",new ShortTag((short)0));
        f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    static void compare(String[] want,ItemEntityAnvil disk,LiveItemEntities owner,WorldgenRandom.Legacy level,
                        List<LiveItemPhysics.GroundLanding> posts,int floor)throws Exception{
        int id=Integer.parseInt(want[0]);var actual=disk.read(COL).entities();eq(actual.size(),1);var f=actual.getFirst().children();
        eq(f.get("UUID"),LiveItemEntities.uuidTag(new UUID(1785,id)));
        eq(posts.size(),Integer.parseInt(want[5]));
        for(var post:posts){eq(post.source(),new UUID(1785,id));eq(post.supportState(),floor);eq(post.feet(),LiveItemEntities.savedPosition(f.get("Pos")));}
        eq(bits(LiveItemEntities.savedPosition(f.get("Pos")).y()),Long.parseUnsignedLong(want[6]));
        eq(bits(LiveItemEntities.savedMotion(f.get("Motion")).y()),Long.parseUnsignedLong(want[7]));
        eq(bits(((DoubleTag)f.get("fall_distance")).value()),Long.parseUnsignedLong(want[8]));
        eq(((ByteTag)f.get("OnGround")).value()!=0,Boolean.parseBoolean(want[9]));
        eq(((ShortTag)f.get("Age")).value(),Short.parseShort(want[10]));
        eq(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(want[11]));
        eq(level.rawSeed(),Long.parseLong(want[12]));
        eq(owner.bodyRandomState(new UUID(1785,id)).orElseThrow().seed(),Long.parseLong(want[13]));
    }
    static LiveItemEntities admit(int id,LiveItemPhysics physics,ItemEntityAnvil disk,AtomicLong time)throws IOException{
        var items=new LiveItemEntities(physics,disk,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
        items.bindBodySeeds(new RegionCounters.Seeds(3051L,0),time::get);
        // Only the existing physical bodies on held FULL chunks, no new actor.
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
        eq(items.views().size(),1);eq(items.views().getFirst().entity(),id);
        return items;
    }
    static void run(int id,boolean soil,boolean cold,boolean noGravity,List<String[]> source,boolean changed)throws Exception{
        var root=Files.createTempDirectory("stock-item-rest-fall");var clock=new AtomicLong();
        try{
            var terrain=new Columns(root.resolve("region"),null);
            int floor=soil?FARM:STONE;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);
                terrain.load(at);
                var doc=terrain.read(at).orElseThrow();
                var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var support=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int bx=0;bx<16;bx++)for(int bz=0;bz<16;bz++)support.set(bx,15,bz,floor);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(air.kind(),R.blockStates(),air))
                        .withSection(ChunkSectionNbt.create(3).withPalette(support.kind(),R.blockStates(),support));
                terrain.write(doc);
            }
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            disk.initializeIfAbsent(COL,List.of(row(id,soil,noGravity)),0,()->{});
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
            var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var rng=new WorldgenRandom.Legacy(3046);var draws=new AtomicInteger();
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},
                    new Immediate(),false,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned tick){bref[0].tick(tick.tick().kind(),tick.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int id,int n){throw new AssertionError("unowned event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                },new Random(0),1,2,false,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                physics.farmlandDraw(()->{rng.nextFloat();draws.incrementAndGet();});
                physics.nativeGroundPosts(posts::add);
                var items=admit(id,physics,disk,clock);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                int expectedDraws=0;
                for(int turn=1;turn<=(changed?3:5);turn++){
                    if(cold&&turn==2){
                        items.unload(COL);
                        disk=new ItemEntityAnvil(root.resolve("entities"));
                        items=admit(id,physics,disk,clock);
                    }
                    if(changed&&turn==2){check(play.directStockReplace(SUPPORT, floor,0,null,true),"physical support removal");play.flush();}
                    if(changed&&turn==3){check(play.directStockReplace(SUPPORT,0,floor,null,true),"physical support return");play.flush();}
                    clock.set(turn);sim.tickAt(false,turn,0);
                    items.tick(List.of(COL),turn,2);
                    items.flush(turn,()->{});
                    if(!changed||turn==1){
                        var record=source.get(turn-1);compare(record,disk,items,rng,posts,floor);
                        if(soil)expectedDraws+=Integer.parseInt(record[5]);
                    }else{
                        // The old movement must not be revived by an
                        // unproved geometry change, even if the support
                        // appears again before the next rest turn.
                        eq(posts,List.of());eq(draws.get(),expectedDraws);
                    }
                    eq(draws.get(),expectedDraws);posts.clear();
                    var reopened=new ItemEntityAnvil(root.resolve("entities"));
                    eq(reopened.read(COL).entities(),disk.read(COL).entities());
                }
            }
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockItemRestFallOwnerTest.class.getResourceAsStream("stock-item-rest-fall-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),80);
        for(int id=1;id<=4;id++)for(boolean soil:List.of(false,true))for(boolean cold:List.of(false,true)){
            final int identity=id;
            var wanted=rows.stream().filter(r->Integer.parseInt(r[0])==identity&&Boolean.parseBoolean(r[1])==soil&&Boolean.parseBoolean(r[2])==cold).toList();
            run(id,soil,cold,id%2==0,wanted,false);
        }
        run(1,false,false,false,rows.stream().filter(r->r[0].equals("1")&&!Boolean.parseBoolean(r[1])&&!Boolean.parseBoolean(r[2])).toList(),true);
        System.out.println("80 actual native rest/replay/cold physical rows: exact item movement, age, pickup, support events and level/body RNG; sixteen cold routes and stale support retirement");
    }
}
