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

/** Actual native fire-resistant ordinary loose items, same held lava shell and real save owner. */
public final class StockItemResistantLavaOwnerTest {
    private static final int LOW=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lava"),"properties",new CompoundTag(Map.of("level",new StringTag("4"))))));
    private static final String[] NAMES={"netherite_ingot","netherite_block","ancient_debris","netherite_ingot","netherite_block"};
    private static final UUID ID=new UUID(3053,1);
    private static CompoundTag row(int mode,boolean nog,long uuid,String item){
        double x=mode==1||mode==2?8.65:8.5,y=mode==0?64.75:mode==2?64.82:mode==3?64.62:64.65;
        double vx=mode==1||mode==2?0:.012,vy=mode==0?-.022:mode==3?.028:mode==2?0:.005,vz=mode==1||mode==2?0:.006;
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,uuid)));
        f.put("Pos",vec(new Vec3(x,y,8.5)));f.put("Motion",vec(new Vec3(vx,vy,vz)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)(mode==4?5994:20)));f.put("PickupDelay",new ShortTag((short)10));f.put("fall_distance",new DoubleTag(4.25));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+item),"count",new IntTag(1))));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil disk,AtomicInteger ids,StockConstructorReservations reservations,
                                         List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(reservations!=null)o.bindNativeSavedConstructorReservations(reservations);
        o.bindResidentIdleAmbient(sounds::add);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)o.activate(new ChunkPos(x,z));
        return o;
    }
    private record Result(List<CompoundTag> after,Optional<WorldgenRandom.Legacy.State> seed){}
    private static Result run(int mode,boolean fast,boolean nog,boolean cold,List<String[]> rows,String control,boolean seeded)throws Exception{
        var root=Files.createTempDirectory("stock-item-resistant-lava");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(root.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var lava=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            boolean shallow=mode==2||mode==3,flow=mode==1||mode==2;
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                floor.set(x,15,z,STONE);lava.set(x,0,z,flow&&x>=9?LOW:LAVA);
                if(!shallow)lava.set(x,1,z,flow&&x>=9?LOW:LAVA);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),floor)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),lava));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(root.resolve("entity"));var primary=row(mode,nog,1,"vulnerable".equals(control)?"dirt":NAMES[mode]);
            var stock=StockItemData.fromOwnedStockPlay((CompoundTag)primary.children().get("Item")).stack();
            check(stock!=null,"actual stock stack");eq(StockSavedItemConstructor.plainLavaResistant(stock),!"vulnerable".equals(control),"actual unpatched default resistance");
            var initial="peer".equals(control)?List.of(primary,row(mode,nog,2,NAMES[mode])):List.of(primary);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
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
                    public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("unexpected sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("unexpected fluid");}
                },new Random(0),1,2,fast,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var ids=new AtomicInteger();var reservations=seeded?new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0):null;
                var items=owner(physics,disk,ids,reservations,sounds);var holders=items.loadedColumns();
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                if("changed".equals(control))level.editable(COL).orElseThrow().world().setBlock(8,64,8,0);
                var previous=disk.read(COL).entities();
                for(int tick=1;tick<=(control==null?6:1);tick++){
                    if(cold&&tick==3){
                        items.unload(COL);disk=new ItemEntityAnvil(root.resolve("entity"));eq(disk.read(COL).entities(),previous,"physical cold before image");
                        items=owner(physics,disk,ids,reservations,sounds);eq(items.loadedColumns(),holders,"cold exact holder set");
                    }
                    time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                    var saved=disk.read(COL).entities();eq(sounds,List.of(),"no native sound, damage or ignition");
                    if(control!=null){eq(items.bodyRandomState(ID),Optional.empty(),"new source refused");return new Result(saved,items.bodyRandomState(ID));}
                    var ref=rows.get(tick-1);String note=mode+"/"+fast+"/"+nog+"/"+cold+"/"+tick;
                    eq(ids.get(),Integer.parseInt(ref[5]),note+" constructor ID");
                    eq(ref[18],"0",note+" native sound count");eq(ref[19],"0",note+" native damage count");
                    eq(ref[21],"true",note+" immersed native after-state");eq(items.loadedColumns(),holders,note+" no new holder");
                    if(Boolean.parseBoolean(ref[20])){
                        eq(saved,List.of(),note+" native age expiry");eq(items.views(),List.of(),note+" live expiry");eq(items.bodyRandomState(ID),Optional.empty(),note+" retired constructor stream");continue;
                    }
                    eq(saved.size(),1,note+" native surviving item");var f=saved.getFirst().children();var live=items.views().getFirst();
                    double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                    for(int i=0;i<values.length;i++)eq(bits(values[i]),Long.parseUnsignedLong(ref[6+i]),note+" raw field "+i);
                    eq(f.get("Pos"),vec(live.position()),note+" actual position");eq(f.get("Motion"),vec(live.velocity()),note+" actual velocity");
                    eq(f.get("Air"),new ShortTag((short)300),note+" air");eq(f.get("OnGround"),new ByteTag((byte)0),note+" grounded");
                    eq(f.get("Health"),new ShortTag(Short.parseShort(ref[13])),note+" health");eq(f.get("Fire"),new ShortTag(Short.parseShort(ref[14])),note+" fire");
                    eq(f.get("Age"),new ShortTag(Short.parseShort(ref[15])),note+" age");eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[16])),note+" pickup delay");
                    eq(f.get("Item"),primary.children().get("Item"),note+" unchanged stack");
                    eq(items.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(ref[17]),note+" exact native RNG, no damage draw");previous=saved;
                }
                items.unload(COL);eq(new ItemEntityAnvil(root.resolve("entity")).read(COL).entities(),disk.read(COL).entities(),"physical cold final image");
                return new Result(disk.read(COL).entities(),Optional.empty());
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemResistantLavaOwnerTest.class.getResourceAsStream("stock-item-resistant-lava-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),240,"native rows");int routes=0,colds=0,thin=0,expired=0;
        for(int mode=0;mode<=4;mode++)for(boolean fast:List.of(false,true))for(boolean nog:List.of(false,true))for(boolean cold:List.of(false,true)){
            final int m=mode;String key=mode+"-"+fast+"-"+nog+"-"+cold;if(args.length>0&&!key.startsWith(args[0]))continue;
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==m&&Boolean.parseBoolean(r[1])==fast&&Boolean.parseBoolean(r[2])==nog&&Boolean.parseBoolean(r[3])==cold).toList();
            eq(own.size(),6,"native route");run(mode,fast,nog,cold,own,null,true);routes++;if(cold)colds++;
            thin+=(int)own.stream().filter(r->Double.longBitsToDouble(Long.parseUnsignedLong(r[22]))<=(double).1F).count();
            expired+=(int)own.stream().filter(r->Boolean.parseBoolean(r[20])).count();
        }
        if(args.length==0)for(String reason:List.of("vulnerable","peer","changed"))
            eq(run(1,false,false,false,List.of(),reason,true).after(),run(1,false,false,false,List.of(),reason,false).after(),reason+" unchanged existing generic ordinary owner");
        System.out.println(routes+" actual resistant loose item lava routes, "+routes*6+" native current/drag/fall/age/save/constructor frames, "+thin+" native thin-lava turns, "+expired+" native age expiries, "+colds+" cold Anvil reopens, no damage/ignition/sounds");
    }
}
