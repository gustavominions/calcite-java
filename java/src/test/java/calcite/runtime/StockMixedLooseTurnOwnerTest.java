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

/** Real native global item/XP/item scheduling, actual ordinary physical
 * landing and section-ordered cold Anvil images. */
public final class StockMixedLooseTurnOwnerTest{
    static CompoundTag row(int mode,int id)throws IOException{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,id)));
        fields.put("id",new StringTag(id==2?"minecraft:experience_orb":"minecraft:item"));
        fields.put("Pos",vec(new Vec3(id*3+.5,mode>=3&&id==1?-31.87:64.13,8.5)));
        fields.put("Motion",vec(new Vec3(0,-.3,0)));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        fields.put("Age",new ShortTag((short)20));fields.put("Health",new ShortTag((short)5));
        if(id==2){fields.put("Value",new ShortTag((short)7));fields.put("Count",new IntTag(2));}
        else{
            fields.put("PickupDelay",new ShortTag((short)8));
            fields.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        }
        fields.put("fall_distance",new DoubleTag(2));fields.put("Fire",new ShortTag((short)0));
        fields.put("Air",new ShortTag((short)300));fields.put("OnGround",new ByteTag((byte)0));
        fields.put("Invulnerable",new ByteTag((byte)0));fields.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(fields);
    }
    static int identity(CompoundTag row){return (int)LiveItemEntities.uuid(row.children().get("UUID")).getLeastSignificantBits();}
    static void compare(List<String[]> nativeRows,List<CompoundTag> actual){
        eq(actual.size(),nativeRows.size());
        for(int i=0;i<actual.size();i++){
            var want=nativeRows.get(i);var f=actual.get(i).children();int id=identity(actual.get(i));
            eq(id,Integer.parseInt(want[2]));
            eq(bits(LiveItemEntities.savedPosition(f.get("Pos")).y()),Long.parseUnsignedLong(want[3]));
            eq(bits(LiveItemEntities.savedMotion(f.get("Motion")).y()),Long.parseUnsignedLong(want[4]));
            eq(bits(((DoubleTag)f.get("fall_distance")).value()),Long.parseUnsignedLong(want[5]));
            eq(((ByteTag)f.get("OnGround")).value()!=0,Boolean.parseBoolean(want[6]));
            eq(((ShortTag)f.get("Age")).value(),Short.parseShort(want[7]));
            if(id==2){eq(((IntTag)f.get("Count")).value(),Integer.parseInt(want[9]));eq(f.get("Value"),new ShortTag((short)7));}
            else{eq(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(want[8]));
                eq(((IntTag)((CompoundTag)f.get("Item")).children().get("count")).value(),Integer.parseInt(want[9]));}
            eq(f.get("Health"),new ShortTag((short)5));
        }
    }
    static void run(int mode,List<Integer> order,List<String[]> rows)throws Exception{
        var root=Files.createTempDirectory("stock-mixed-loose-turn");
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
                if(mode>=3&&at.equals(COL)){
                    var positive=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    var negative=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    for(int bx=0;bx<16;bx++)for(int bz=0;bz<16;bz++){
                        if(bx>=5)positive.set(bx,15,bz,STONE);
                        else negative.set(bx,15,bz,STONE);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(positive.kind(),R.blockStates(),positive));
                    doc=doc.withSection(ChunkSectionNbt.create(-3).withPalette(negative.kind(),R.blockStates(),negative));
                }
                terrain.write(doc);
            }
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var initial=new ArrayList<CompoundTag>();for(int id:order)initial.add(row(mode,id));
            disk.initializeIfAbsent(COL,initial,0,()->{});
            var clock=new AtomicLong();var worldref=new LivePlayWorld[1];
            var landed=new ArrayList<Integer>();
            List<CompoundTag> cold;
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
                items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                eq(items.views().size(),2);eq(items.orbViews().size(),1);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                items.tick(List.of(),Map.of(COL,1L),0,2);
                eq(landed,List.of());
                eq(disk.read(COL).entities(),initial);
                clock.set(1);sim.tickAt(false,1,0);
                items.tick(List.of(COL),Map.of(COL,1L),1,2);
                eq(landed,rows.stream().filter(r->r[0].equals("hit")).map(r->Integer.parseInt(r[2])).toList());
                items.flush(1,()->{});
                cold=disk.read(COL).entities();
                compare(rows.stream().filter(r->r[0].equals("save")).toList(),cold);
            }
            var reopened=new ItemEntityAnvil(root.resolve("entities"));
            eq(reopened.read(COL).entities(),cold);
            compare(rows.stream().filter(r->r[0].equals("save")).toList(),reopened.read(COL).entities());
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> source;
        try(var in=Objects.requireNonNull(StockMixedLooseTurnOwnerTest.class.getResourceAsStream("stock-mixed-loose-turn-source.tsv"))){
            source=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var modes=List.of(List.of(1,2,3),List.of(2,3,1),List.of(3,1,2));
        eq(source.size(),36);
        for(int mode=0;mode<6;mode++){
            final int m=mode;run(mode,modes.get(mode%3),source.stream().filter(r->Integer.parseInt(r[1])==m).toList());
        }
        System.out.println("native global mixed item/orb own turns: 18 ordered real HIT_GROUND posts, 18 exact physical motion/fall/age/count rows and six cold MCA reopens");
    }
}
