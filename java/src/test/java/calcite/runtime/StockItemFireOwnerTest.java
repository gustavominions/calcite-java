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
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Existing canonical loose-item owner: native dry ignition, base burn
 * pulses, inside damage, physical retirement and durable cold images. */
public final class StockItemFireOwnerTest{
    static final UUID ID=new UUID(3053,1);
    static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    static CompoundTag row(long id,int mode,boolean silent){
        var f=new LinkedHashMap<>(StockItemCactusOwnerTest.row(id,0,5,mode==1||mode==3,false).children());
        f.put("Pos",vec(new Vec3(mode==1?9.08:mode==2?8.99:8.5,mode==0||mode==2?64.87:64.5,8.5)));
        f.put("Motion",vec(new Vec3(mode==1?.10:0,0,0)));f.put("fall_distance",new DoubleTag(0));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    static void run(boolean soul,int mode,boolean silent,List<String[]> rows,String control)throws Exception{
        var dir=Files.createTempDirectory("stock-item-fire");var time=new AtomicLong();
        try{
            var terrain=new Columns(dir.resolve("region"),null);var doc=ChunkNbtDocument.createFull(COL,-4);
            var low=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var high=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            int fire=state(soul?"soul_fire":"fire"),support=state(soul?"soul_soil":"netherrack");
            low.set(8,15,8,support);high.set(8,0,8,fire);
            if(mode==2){low.set(9,15,8,support);high.set(9,0,8,fire);}
            if("mixed".equals(control))high.set(9,0,8,state(soul?"fire":"soul_fire"));
            if("listener".equals(control))high.set(11,0,8,state("sculk_sensor"));
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),low))
                    .withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),high));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
            if("listener".equals(control))tags.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(11),"y",new IntTag(64),"z",new IntTag(8),
                    "listener",new CompoundTag(Map.of()),"last_vibration_frequency",new IntTag(0))))));
            terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var primary=row(1,mode,silent);
            if("resistant".equals(control)){
                var f=new LinkedHashMap<>(primary.children());f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:netherite_scrap"),"count",new IntTag(1))));
                primary=new CompoundTag(f);
            }
            var initial="peer".equals(control)?List.of(primary,row(2,mode,silent)):List.of(primary);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,time::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block");}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },time::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int id,int n){throw new AssertionError("unowned event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("unowned sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("unowned fluid");}
                },new Random(0),1,2,false,false,false);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                items.bindResidentIdleAmbient(sounds::add);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                int previous=5;
                for(int tick=1;tick<=(control==null?rows.size():1);tick++){
                    if(mode==3&&tick==2){
                        check(play.replace(new BlockPos(8,64,8),0,2).isPresent(),"actual durable fire removal");
                        play.flush();eq(terrain.read(COL).orElseThrow().section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(8,0,8),0);
                        var prior=disk.read(COL).entities();items.tick(List.of(),tick,2);items.flush(tick,()->{});eq(disk.read(COL).entities(),prior);
                    }
                    time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                    var saved=disk.read(COL).entities();eq(sounds,List.of());
                    if(control!=null){check(!saved.isEmpty(),"ordinary fallback remains");for(var r:saved){eq(r.children().get("Fire"),new ShortTag((short)0));eq(r.children().get("Health"),new ShortTag((short)5));}return;}
                    var ref=rows.get(tick-1);int now=Integer.parseInt(ref[11]);
                    check(previous>=now,"native damage monotonic");previous=now;
                    if(Boolean.parseBoolean(ref[17])){
                        eq(saved,List.of());eq(items.views(),List.of());eq(items.bodyRandomState(ID),Optional.empty());
                        eq(new ItemEntityAnvil(dir.resolve("entity")).read(COL).entities(),List.of());
                        items.tick(List.of(COL),tick+1,2);items.flush(tick+1,()->{});eq(disk.read(COL).entities(),List.of());
                        break;
                    }
                    eq(saved.size(),1);var f=saved.getFirst().children();var live=items.views().getFirst();
                    double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                    for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[4+i]))throw new AssertionError("fire "+soul+"/"+mode+"/"+silent+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[4+i])));
                    eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("OnGround"),new ByteTag((byte)0));
                    eq(f.get("Health"),new ShortTag((short)now));eq(f.get("Fire"),new ShortTag(Short.parseShort(ref[12])));
                    eq(f.get("Age"),new ShortTag(Short.parseShort(ref[13])));eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[14])));eq(f.get("Item"),primary.children().get("Item"));
                    eq(items.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(ref[15]));eq(ref[16],"0");
                    // Physical reopen, not another unsupported burning-root
                    // constructor. Existing canonical admission remains closed.
                    if(tick==1||tick==rows.size()-1){
                        eq(new ItemEntityAnvil(dir.resolve("entity")).read(COL).entities(),saved);
                        var stack=StockItemData.fromSavedPlay((CompoundTag)f.get("Item")).stack();
                        check(!StockSavedItemConstructor.canonical(saved.getFirst(),stack),"no new burning cold constructor");
                    }
                }
            }
            eq(new ItemEntityAnvil(dir.resolve("entity")).read(COL).entities(),List.of());
        }finally{try(var paths=Files.walk(dir)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemFireOwnerTest.class.getResourceAsStream("stock-item-fire-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        for(boolean soul:List.of(false,true))for(int mode=0;mode<4;mode++)for(boolean silent:List.of(false,true)){
            int ownMode=mode;var own=rows.stream().filter(r->Boolean.parseBoolean(r[0])==soul&&Integer.parseInt(r[1])==ownMode&&Boolean.parseBoolean(r[2])==silent).toList();
            check(!own.isEmpty()&&Boolean.parseBoolean(own.getLast()[17]),"native terminal fire");run(soul,mode,silent,own,null);
        }
        for(String reason:List.of("listener","peer","mixed","resistant"))run(false,0,false,List.of(),reason);
        System.out.println("16 actual canonical stock item fire routes, "+rows.size()+" native fire/health/motion/RNG rows, durable source removal, cold surviving images and 16 cold terminal removals; four refused owner controls");
    }
}
