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

/** Native control/travel rows across each horizontal flat border, consumed
 * by the actual live resident and physical entity Anvil owner. */
public final class StockSlimeSeamOwnerTest {
    private static long bits(double v){return Double.doubleToRawLongBits(v);}
    private static Vec3 start(long seed){
        return switch((int)seed){
            case 155 -> new Vec3(15.875,64,8.5);
            case 901 -> new Vec3(16.125,64,8.5);
            case 1098 -> new Vec3(8.5,64,15.875);
            default -> new Vec3(8.5,64,16.125);
        };
    }
    private static Vec3 initialVelocity(long seed){
        return switch((int)seed){
            case 155 -> new Vec3(.45,0,0);
            case 901 -> new Vec3(-.45,0,0);
            case 1098 -> new Vec3(0,0,.45);
            default -> new Vec3(0,0,-.45);
        };
    }
    private static ChunkPos column(Vec3 p){return ChunkPos.containing(p.x(),p.z());}
    private static int run(Path root,int size,long seed,List<String[]> rows,boolean refuse)throws Exception{
        var start=start(seed);var velocity=initialVelocity(seed);
        var source=column(start);var across=column(new Vec3(start.x()+velocity.x(),start.y(),start.z()+velocity.z()));
        var f=new LinkedHashMap<>(row(size,true,false).children());
        f.remove("NoAI");f.put("wasOnGround",new ByteTag((byte)1));f.put("Pos",vec(start));f.put("Motion",vec(velocity));
        f.put("fall_distance",new DoubleTag(0));f.put("current_impulse_context_reset_grace_time",new IntTag(0));
        f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        var input=new CompoundTag(f);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(source,List.of(input),0,()->{});
        var log=new ArrayList<ResidentIdleAmbient.Sound>();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(
                new TicketSavedData.Restored(source,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)),
                new TicketSavedData.Restored(across,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cols=new ArrayList<ChunkPos>();
            // The fixture's ordinary halo is already granted through both
            // existing ticket owners, not by the slime movement under test.
            for(int z=-2;z<=3;z++)for(int x=-2;x<=3;x++){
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
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            eq(physics.stockSlimeContactListed(source),true);eq(physics.stockSlimeContactListed(across),true);
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
            owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
            owner.bindResidentIdleAmbient(log::add);
            for(var pos:cols)if(!pos.equals(source)&&(!refuse||!pos.equals(across)))owner.activate(pos);
            owner.activate(source);
            eq(owner.mobViews().size(),1);eq(ids.get(),1);
            // Drop an unresolved physical-owner proof before the move. No
            // ticket, construction, transfer or random turn may be fabricated.
            if(refuse){
                owner.tick(List.of(source),1,2);owner.flush(1,()->{});
                eq(owner.mobViews().size(),0);eq(ids.get(),1);
                eq(disk.read(source).entities(),List.of(input));eq(disk.read(across).entities(),List.of());
                eq(log.size(),0);return 0;
            }
            for(var pos:cols)if(pos.equals(across))eq(disk.read(pos).entities(),List.of());
            ChunkPos before=source;int crosses=0;
            for(var r:rows){
                int tick=Integer.parseInt(r[2]);
                owner.tick(List.of(source,across),tick,2);
                try{
                    var v=owner.mobViews().getFirst();var p=v.position();var d=v.velocity();
                    double[] xyz={p.x(),p.y(),p.z(),d.x(),d.y(),d.z()};
                    for(int j=0;j<xyz.length;j++)eq(bits(xyz[j]),Long.parseUnsignedLong(r[3+j]));
                    eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(r[9]));eq(v.ground(),Boolean.valueOf(r[10]));
                    eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(r[12]));eq(ids.get(),1);
                    var now=column(p);
                    if(!now.equals(before)){crosses++;eq(owner.pendingTransfers(),true);}
                    owner.flush(tick,()->{});var cold=new ItemEntityAnvil(root);
                    var saved=cold.read(now).entities();eq(saved.size(),1);
                    var n=saved.getFirst().children();
                    eq(n.get("UUID"),LiveItemEntities.uuidTag(ID));eq(n.get("Pos"),vec(p));eq(n.get("Motion"),vec(d));
                    eq(bits(((DoubleTag)n.get("fall_distance")).value()),Long.parseUnsignedLong(r[11]));
                    eq(cold.read(now.equals(source)?across:source).entities(),List.of());
                    before=now;
                }catch(Throwable ex){throw new AssertionError("size="+size+" seed="+seed+" tick="+tick,ex);}
            }
            if(crosses==0)throw new AssertionError("native fixture stayed on source");
            return crosses;
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-slime-seam-");
        try(var lines=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                StockSlimeSeamOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-seam-source.tsv.gz")))))){
            var all=lines.lines().map(s->s.split(" ")).toList();int turns=0,crosses=0;
            for(int size:List.of(1,2,4))for(long seed:List.of(155L,901L,1098L,1234L)){
                var rows=all.stream().filter(r->Integer.parseInt(r[0])==size&&Long.parseLong(r[1])==seed).toList();
                eq(rows.size(),16);turns+=rows.size();crosses+=run(root.resolve(size+"-"+seed),size,seed,rows,false);
            }
            for(long seed:List.of(155L,901L,1098L,1234L))run(root.resolve("refuse-"+seed),2,seed,List.of(),true);
            System.out.println(turns+" exact native seam travel turns, "+crosses+" real Anvil source/destination transfers, four unresolved physical-owner refusals");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
