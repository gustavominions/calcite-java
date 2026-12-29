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

/** The existing stationary no-target small fireball joins the native
 * shared own-turn order. Both complete mixed turns and cold physical
 * rows are verified; only the item replays its prior descending move
 * on the second native rest turn. */
public final class StockMixedFireballTurnOwnerTest{
    static CompoundTag row(int id)throws IOException{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,id)));
        String kind=switch(id){case 1->"item";case 2->"experience_orb";case 3->"snowball";case 4->"firework_rocket";case 5->"small_fireball";default->throw new AssertionError();};
        fields.put("id",new StringTag("minecraft:"+kind));
        fields.put("Pos",vec(new Vec3(id*3-.5,id==3||id==5?64.0:64.13,8.5)));
        fields.put("Motion",vec(new Vec3(0,id==3||id==5?0:-.3,0)));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(id<=2){
            fields.put("Age",new ShortTag((short)20));fields.put("Health",new ShortTag((short)5));
            if(id==2){fields.put("Value",new ShortTag((short)7));fields.put("Count",new IntTag(2));}
            else{
                fields.put("PickupDelay",new ShortTag((short)8));
                fields.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
            }
        }else{
            fields.put("HasBeenShot",new ByteTag((byte)1));
            if(id==3){
                fields.put("LeftOwner",new ByteTag((byte)1));
                fields.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
            }else if(id==4){
                fields.put("Life",new IntTag(1));fields.put("LifeTime",new IntTag(30));
                fields.put("FireworksItem",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of())));
            }else{
                fields.put("LeftOwner",new ByteTag((byte)1));fields.put("acceleration_power",new DoubleTag(.1));
            }
        }
        fields.put("fall_distance",new DoubleTag(2));fields.put("Fire",new ShortTag((short)(id==5?20:0)));
        fields.put("Air",new ShortTag((short)300));fields.put("OnGround",new ByteTag((byte)(id==3||id==5?1:0)));
        fields.put("Invulnerable",new ByteTag((byte)0));fields.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(fields);
    }
    static int identity(CompoundTag row){return (int)LiveItemEntities.uuid(row.children().get("UUID")).getLeastSignificantBits();}
    static void compare(List<String[]> nativeRows,List<CompoundTag> actual)throws IOException{
        eq(actual.size(),nativeRows.size());
        for(int i=0;i<actual.size();i++){
            var want=nativeRows.get(i);var f=actual.get(i).children();int id=identity(actual.get(i));
            eq(id,Integer.parseInt(want[3]));
            eq(bits(LiveItemEntities.savedPosition(f.get("Pos")).y()),Long.parseUnsignedLong(want[4]));
            eq(bits(LiveItemEntities.savedMotion(f.get("Motion")).y()),Long.parseUnsignedLong(want[5]));
            eq(bits(((DoubleTag)f.get("fall_distance")).value()),Long.parseUnsignedLong(want[6]));
            eq(((ByteTag)f.get("OnGround")).value()!=0,Boolean.parseBoolean(want[7]));
            if(id<=2){
                eq(((ShortTag)f.get("Age")).value(),Short.parseShort(want[8]));
                if(id==2){eq(((IntTag)f.get("Count")).value(),Integer.parseInt(want[10]));eq(f.get("Value"),new ShortTag((short)7));}
                else{eq(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(want[9]));
                    eq(((IntTag)((CompoundTag)f.get("Item")).children().get("count")).value(),Integer.parseInt(want[10]));}
                eq(f.get("Health"),new ShortTag((short)5));
            }else if(id==4){
                eq(f.get("Life"),new IntTag(Integer.parseInt(want[8])));
                eq(f.get("LifeTime"),new IntTag(30));
                eq(f.get("FireworksItem"),row(4).children().get("FireworksItem"));
            }else{
                eq(f.get("Fire"),new ShortTag(Short.parseShort(want[8])));
                eq(f.get("acceleration_power"),new DoubleTag(.1));
                eq(f.get("HasBeenShot"),new ByteTag((byte)1));eq(f.get("LeftOwner"),new ByteTag((byte)1));
            }
            var rot=(ListTag)f.get("Rotation");
            eq(Float.floatToRawIntBits(((FloatTag)rot.elements().get(0)).value()),Integer.parseUnsignedInt(want[11]));
            eq(Float.floatToRawIntBits(((FloatTag)rot.elements().get(1)).value()),Integer.parseUnsignedInt(want[12]));
        }
    }
    static void run(int mode,List<Integer> order,List<String[]> rows,boolean allBody)throws Exception{
        var root=Files.createTempDirectory("stock-mixed-fireball-turn");
        try{
            var terrain=new Columns(root.resolve("region"),null);
            // Same exact FULL neutral floor as the native kernel. Do not
            // mutate any neighboring physical body or generate terrain.
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);
                terrain.load(at);
                var doc=terrain.read(at).orElseThrow();
                var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(air.kind(),R.blockStates(),air));
                terrain.write(doc);
            }
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var initial=new ArrayList<CompoundTag>();for(int id:order)initial.add(row(id));
            disk.initializeIfAbsent(COL,initial,0,()->{});
            var clock=new AtomicLong();var worldref=new LivePlayWorld[1];
            var landed=new ArrayList<Integer>();
            List<CompoundTag> cold=List.of();
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},
                    new Immediate(),false,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError("unscheduled block");}
                        public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{worldref[0].saveTicks(p,q,t,TICKS);}
                    },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});worldref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int id,int n){throw new AssertionError("unowned event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                },new Random(0),1,2,false,false,false);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                physics.nativeGroundPosts(event->landed.add((int)event.source().getLeastSignificantBits()));
                var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                // This is the existing native constructor owner. No seed
                // receipt or body is introduced by the mixed scheduler.
                if(allBody)items.bindBodySeeds(new RegionCounters.Seeds(3051L,0),clock::get);
                else items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                eq(items.views().size(),1);eq(items.orbViews().size(),1);
                eq(items.snowballViews().size(),1);eq(items.fireworkViews().size(),1);eq(items.blazeFireballViews().size(),1);
                for(var r:rows)if(r[0].equals("pre")){
                    var seed=items.bodyRandomState(new UUID(1785,Integer.parseInt(r[2])));
                    if(allBody||seed.isPresent())eq(seed.orElseThrow().seed(),Long.parseLong(r[3]));
                }
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                eq(disk.read(COL).entities(),initial);
                for(int now=1;now<=2;now++){
                    final int turn=now;
                    clock.set(now);sim.tickAt(false,now,0);
                    items.tick(List.of(COL),Map.of(COL,1L),now,2);
                    eq(landed,rows.stream().filter(r->r[0].equals("hit")&&Integer.parseInt(r[2])==turn).map(r->Integer.parseInt(r[3])).toList());
                    landed.clear();eq(items.snowballViews(),List.of());eq(items.blazeFireballViews().size(),1);
                    for(var r:rows)if(r[0].equals("save")&&Integer.parseInt(r[2])==turn){
                        var seed=items.bodyRandomState(new UUID(1785,Integer.parseInt(r[3])));
                        if(allBody||seed.isPresent())eq(seed.orElseThrow().seed(),Long.parseLong(r[13]));
                    }
                    items.flush(now,()->{});
                    cold=disk.read(COL).entities();
                    var wanted=rows.stream().filter(r->r[0].equals("save")&&Integer.parseInt(r[2])==turn).toList();
                    compare(wanted,cold);
                    var reopened=new ItemEntityAnvil(root.resolve("entities"));
                    eq(reopened.read(COL).entities(),cold);
                    compare(wanted,reopened.read(COL).entities());
                }
            }
            var reopened=new ItemEntityAnvil(root.resolve("entities"));
            eq(reopened.read(COL).entities(),cold);
            compare(rows.stream().filter(r->r[0].equals("save")&&Integer.parseInt(r[2])==2).toList(),reopened.read(COL).entities());
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> source;
        try(var in=Objects.requireNonNull(StockMixedFireballTurnOwnerTest.class.getResourceAsStream("stock-mixed-fireball-turn-source.tsv"))){
            source=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var modes=List.of(List.of(5,4,3,2,1),List.of(3,5,1,4,2),List.of(1,4,2,5,3));
        eq(source.size(),57);
        for(int mode=0;mode<3;mode++){
            final int m=mode;for(boolean allBody:List.of(false,true))run(mode,modes.get(mode),source.stream().filter(r->Integer.parseInt(r[1])==m).toList(),allBody);
        }
        System.out.println("native shared stationary small fireball own turn: 36 ordered physical HIT_GROUND posts, 48 exact two-turn survivor rows, 6 snowball retirements, native private RNG and twelve cold MCA reopens");
    }
}
