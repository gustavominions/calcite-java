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
/** Actual item cactus damage, durable surviving Health and retire-without-resurrection. */
public final class StockItemCactusOwnerTest {
    static final int CACTUS=R.blockStates().decode(new StringTag("minecraft:cactus")),SAND=R.blockStates().decode(new StringTag("minecraft:sand"));
    static CompoundTag row(long id,int axis,int health,boolean nog,boolean hit){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        var pos=new Vec3(axis==0?7.9375:8.5,64.49,axis==1?7.9375:8.5);
        double along=hit?.02:0;var motion=new Vec3(axis==0?along:.03,-.08,axis==1?along:.03);
        f.put("Pos",vec(pos));f.put("Motion",vec(motion));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)health));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)10));f.put("fall_distance",new DoubleTag(4.25));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(1))));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    static List<CompoundTag> run(int axis,int health,boolean nog,boolean cold,boolean hit,List<String[]> rows,String control,boolean seeded)throws Exception{
        var dir=Files.createTempDirectory("stock-item-cactus");var time=new AtomicLong();var id=new UUID(3053,1);
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);
            var low=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var high=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            low.set(8,12,8,SAND);for(int y=13;y<16;y++)low.set(8,y,8,CACTUS);for(int y=0;y<2;y++)high.set(8,y,8,CACTUS);
            if("listener".equals(control))high.set(11,0,8,R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),low)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),high));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
            if("listener".equals(control))tags.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(11),"y",new IntTag(64),"z",new IntTag(8),"listener",new CompoundTag(Map.of()),"last_vibration_frequency",new IntTag(0))))));
            terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var primary=row(1,axis,health,nog,hit);
            var initial="peer".equals(control)?List.of(primary,row(2,axis,health,nog,hit)):List.of(primary);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            for(int pass=0;pass<(cold?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    if(seeded)items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);

                    int first=pass==0?1:3,last=control!=null?1:cold&&pass==0?2:rows.size();
                    int previous=first==1?health:Integer.parseInt(rows.get(first-2)[13]);
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();eq(sounds,List.of());
                        if(control!=null){
                            check(!initial.equals(saved),"ordinary item must keep ticking");eq(items.bodyRandomState(id),Optional.empty());
                            for(var r:saved)eq(r.children().get("Health"),new ShortTag((short)health));return saved;
                        }
                        var ref=rows.get(tick-1);
                        int now=Integer.parseInt(ref[13]);eq(previous-now,Integer.parseInt(ref[19]));previous=now;
                        if(Boolean.parseBoolean(ref[18])){
                            eq(saved,List.of());eq(items.views(),List.of());eq(items.bodyRandomState(id),Optional.empty());
                            break;
                        }
                        eq(saved.size(),1);var f=saved.getFirst().children();var live=items.views().getFirst();
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                        for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[6+i]))throw new AssertionError("cactus "+axis+"/"+health+"/"+nog+"/"+cold+"/"+hit+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[6+i])));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("OnGround"),new ByteTag((byte)0));
                        eq(f.get("Health"),new ShortTag((short)now));eq(f.get("Age"),new ShortTag(Short.parseShort(ref[14])));eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[15])));eq(f.get("Item"),primary.children().get("Item"));
                        eq(items.bodyRandomState(id).orElseThrow().seed(),Long.parseLong(ref[16]));eq(ref[17],"0");
                        var stack=StockItemData.fromSavedPlay((CompoundTag)f.get("Item")).stack();check(StockSavedItemConstructor.cactus(saved.getFirst(),stack),"exact damaged cold image");
                        check(!StockSavedItemConstructor.canonical(saved.getFirst(),stack),"ordinary dry seed gate not widened");
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            eq(disk.read(COL).entities(),List.of());eq(new ItemEntityAnvil(dir.resolve("entity")).read(COL).entities(),List.of());
            return List.of();
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemCactusOwnerTest.class.getResourceAsStream("stock-item-cactus-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),80);
        int routes=0;
        for(int axis:List.of(0,1))for(int health:List.of(1,5))for(boolean nog:List.of(false,true))for(boolean cold:List.of(false,true))for(boolean hit:List.of(false,true)){
            if(cold&&health==1)continue;
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==axis&&Integer.parseInt(r[1])==health&&Boolean.parseBoolean(r[2])==nog&&Boolean.parseBoolean(r[3])==cold&&Boolean.parseBoolean(r[4])==hit).toList();
            check(!own.isEmpty()&&Boolean.parseBoolean(own.getLast()[18]),"native removal");run(axis,health,nog,cold,hit,own,null,true);routes++;
        }
        for(String reason:List.of("listener","peer"))eq(run(0,5,false,false,true,List.of(),reason,true),run(0,5,false,false,true,List.of(),reason,false));
        System.out.println(routes+" actual stock item cactus routes, 80 native health/motion/fall/age/contact rows, eight surviving cold reopens then all 24 durable removals, receiver and peer refusal");
    }
}
