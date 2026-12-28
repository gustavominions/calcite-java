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
public final class StockSlimeGroupSeamOwnerTest {
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static UUID uuid(int id){return new UUID(1816,900+id);}
    private static Vec3 start(int id,long seed){
        double corner=seed==155?16:-16;
        return new Vec3(corner+((id==1||id==3)?.2:-.2),64,corner+((id==1||id==2)?.2:-.2));
    }
    private static Vec3 velocity(int id){
        return new Vec3((id==1||id==3)?-.32:.32,0,(id==1||id==2)?-.32:.32);
    }
    private static ChunkPos column(Vec3 at){return ChunkPos.containing(at.x(),at.z());}
    private static int exercise(Path root,int size,long seed,List<String[]> rows,int expectedTransfers)throws Exception{
        var disk=new ItemEntityAnvil(root);var initial=new LinkedHashMap<Integer,ChunkPos>();
        for(int id=1;id<=4;id++){
            var f=new LinkedHashMap<>(row(size,true,false).children());
            f.remove("NoAI");f.remove("Invulnerable");f.put("PersistenceRequired",new ByteTag((byte)1));
            var pos=start(id,seed);var col=column(pos);initial.put(id,col);
            f.put("UUID",LiveItemEntities.uuidTag(uuid(id)));f.put("Pos",vec(pos));
            f.put("Motion",vec(velocity(id)));f.put("wasOnGround",new ByteTag((byte)1));
            disk.initializeIfAbsent(col,List.of(new CompoundTag(f)),0,()->{});
        }
        int low=seed==155?0:-2;
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(initial.get(1))){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(var col:initial.values())tickets.add(new TicketSavedData.Restored(col,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
            level.restoreTickets(tickets);
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cols=new ArrayList<ChunkPos>();
            for(int z=low-2;z<=low+3;z++)for(int x=low-2;x<=low+3;x++){
                var pos=new ChunkPos(x,z);cols.add(pos);StockLocalBlockCommandOwnerTest.load(level,pos);
                var cells=level.editable(pos).orElseThrow().world();
                for(int bx=0;bx<16;bx++)for(int bz=0;bz<16;bz++)cells.setBlock(bx,63,bz,stone);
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
            for(int tick=1;tick<=16;tick++){
                int t=tick;var refs=rows.stream().filter(r->Integer.parseInt(r[3])==t).toList();eq(refs.size(),4);
                owner.tick(initial.values(),tick,2);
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
            eq(transfers,expectedTransfers);return transfers;
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-slime-group-seams-");
        try(var lines=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                StockSlimeGroupSeamOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-group-seam-source.tsv.gz")))))){
            var all=lines.lines().map(s->s.split(" ")).toList();int turns=0,crosses=0,pushes=0;
            for(int size:List.of(2,4))for(long seed:List.of(155L,901L)){
                var group=all.stream().filter(r->Integer.parseInt(r[1])==size&&Long.parseLong(r[2])==seed).toList();
                var rows=group.stream().filter(r->r[0].equals("t")).toList();eq(rows.size(),64);
                var totals=group.stream().filter(r->r[0].equals("n")).findFirst().orElseThrow();
                pushes+=Integer.parseInt(totals[3]);turns+=rows.size();
                crosses+=exercise(root.resolve(size+"-"+seed),size,seed,rows,Integer.parseInt(totals[4]));
            }
            System.out.println(turns+" native ordered grouped body turns, "+pushes+" native push impulses, "+crosses+" exact Anvil transfers at signed chunk corners");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
