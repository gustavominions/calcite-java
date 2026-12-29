package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Native commonTick + baseTick timers of existing nonliving bodies, actual
 * held world and physical saved entity rows. Travel remains unsupported. */
public final class StockResidentBodyTimersTest {
    private static final List<String> TYPES=List.of("minecraft:snowball","minecraft:small_fireball","minecraft:firework_rocket","minecraft:experience_orb");
    private static CompoundTag saved(int kind,int mode)throws IOException{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(TYPES.get(kind)));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,kind+1)));
        double horizontal=2.5+3.*kind;
        f.put("Pos",vec(new Vec3(horizontal,64.2,horizontal)));f.put("Motion",vec(new Vec3(.02,.01,.03)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Fire",new ShortTag((short)(kind==1?20:0)));f.put("Air",new ShortTag((short)300));
        f.put("fall_distance",new DoubleTag(0));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)(mode==5?1:0)));f.put("PortalCooldown",new IntTag(0));
        if(kind==3){
            f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("Value",new ShortTag((short)7));f.put("Count",new IntTag(2));
        }else{
            f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
            if(kind==0)f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id(TYPES.get(kind)),1,List.of())));
            if(kind==1)f.put("acceleration_power",new DoubleTag(.1));
            if(kind==2){
                f.put("Life",new IntTag(1));f.put("LifeTime",new IntTag(80));
                f.put("FireworksItem",StockItemData.toSavedPlay(new Stack(StockItemData.id(TYPES.get(kind)),1,List.of())));
            }
        }
        switch(mode){
            case 1->{f.put("PortalCooldown",new IntTag(2));f.put("invulnerable_time",new IntTag(1));}
            case 2->{f.put("PortalCooldown",new IntTag(7));f.put("invulnerable_time",new IntTag(6));}
            case 3->{f.put("PortalCooldown",new IntTag(-7));f.put("invulnerable_time",new IntTag(-5));}
            case 4->{f.put("PortalCooldown",new ShortTag((short)7));f.put("invulnerable_time",new FloatTag(4.75F));}
            case 5->{f.put("PortalCooldown",new IntTag(Integer.MAX_VALUE));f.put("invulnerable_time",new IntTag(Integer.MAX_VALUE));}
            default->{}
        }
        return new CompoundTag(f);
    }
    private static void verify(int mode,boolean cold,int turn,Map<String,String[]> reference,List<CompoundTag> rows)throws IOException{
        eq(rows.size(),4);
        for(var row:rows){
            var f=row.children();int kind=TYPES.indexOf(((StringTag)f.get("id")).value());
            check(kind>=0,"unrecognized saved body");eq(f.get("UUID"),LiveItemEntities.uuidTag(new UUID(3053,kind+1)));
            var ref=Objects.requireNonNull(reference.get(kind+" "+mode+" "+cold+" "+turn));
            eq(f.get("PortalCooldown"),new IntTag(Integer.parseInt(ref[4])));
            int unhurt=Integer.parseInt(ref[5]);eq(f.get("invulnerable_time"),unhurt==0?null:new IntTag(unhurt));
            eq(f.get("Invulnerable"),new ByteTag((byte)(mode==5?1:0)));
            for(int axis=0;axis<6;axis++){
                var values=((ListTag)f.get(axis<3?"Pos":"Motion")).elements();
                double actual=((DoubleTag)values.get(axis%3)).value();
                if(bits(actual)!=Long.parseUnsignedLong(ref[axis+6]))
                    throw new AssertionError("body "+kind+" mode="+mode+" cold="+cold+" own turn="+turn+" axis="+axis+" actual="+actual+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[axis+6])));
            }
        }
    }
    private static void run(int mode,boolean cold,Map<String,String[]> reference)throws Exception{
        var dir=Files.createTempDirectory("stock-body-timers");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var tags=new LinkedHashMap<>(doc.tag().children());
            tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var originals=new ArrayList<CompoundTag>();
            for(int k=0;k<4;k++)originals.add(saved(k,mode));
            disk.initializeIfAbsent(COL,originals,0,()->{});
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            for(int pass=0;pass<(cold?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid change");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    int first=pass==0?1:4,last=cold&&pass==0?3:7;
                    for(int turn=first;turn<=last;turn++){
                        time.set(turn*2L);sim.tickAt(false,time.get(),0);
                        items.tick(List.of(COL),time.get(),2);items.flush((int)time.get(),()->{});
                        var rows=disk.read(COL).entities();verify(mode,cold,turn,reference,rows);
                        // One elapsed world tick without our column must not
                        // consume any resident timers or move its physical row.
                        time.incrementAndGet();sim.tickAt(false,time.get(),0);items.tick(List.of(),time.get(),2);items.flush((int)time.get(),()->{});
                        eq(disk.read(COL).entities(),rows);eq(items.fireworkEvents(),List.of());
                    }
                    eq(sounds,List.of());
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String...args)throws Exception{
        var reference=new HashMap<String,String[]>();
        try(var in=Objects.requireNonNull(StockResidentBodyTimersTest.class.getResourceAsStream("stock-resident-body-timers-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var a=line.split(" ");eq(a.length,12);eq(reference.put(String.join(" ",Arrays.copyOf(a,4)),a),null);
            }
        }
        eq(reference.size(),336);
        for(int mode=0;mode<6;mode++)for(boolean cold:List.of(false,true))run(mode,cold,reference);
        System.out.println("336 native nonliving body timer and motion frames, 336 unticked controls, six cold MCA reopens; explicit expiry, negative, typed, maximum and permanent flags exact");
    }
}
