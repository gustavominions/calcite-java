package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentFireballTrajectoryTest {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final double[][] START={{0,1,0},{0,0,1},{.3,-.7,-.2},{.000001,0,0},{0,0,0},{.0000099999999,0,0}};
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        boolean wet;
        public boolean available(ChunkPos column){return CHUNK.equals(column);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 delta){throw new AssertionError("unexpected move");}
        public LiveItemEntities.Fluid fluid(Vec3 at){return wet?LiveItemEntities.Fluid.WATER:LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static ListTag vector(double[] d){
        return new ListTag(6,List.of(new DoubleTag(d[0]),new DoubleTag(d[1]),new DoubleTag(d[2])));
    }
    private static CompoundTag ball(int i){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:small_fireball"),
                "UUID",LiveItemEntities.uuidTag(new UUID(17,i)),"Pos",vector(new double[]{8,65,8}),
                "Motion",vector(START[i]),"acceleration_power",new DoubleTag(.125)));
    }
    private static long bits(double n){return Double.doubleToRawLongBits(n);}
    private static long bits(float n){return Integer.toUnsignedLong(Float.floatToRawIntBits(n));}
    private static void check(List<LiveBlazeFireballs.View> rows,int phase,long[][][] expected){
        if(rows.size()!=START.length)throw new AssertionError("missing projectiles: "+rows);
        for(var row:rows){
            int i=Math.toIntExact(row.uuid().getLeastSignificantBits());var p=row.position();var v=row.velocity();
            long[] actual={bits(p.x()),bits(p.y()),bits(p.z()),bits(v.x()),bits(v.y()),bits(v.z()),bits(row.yaw()),bits(row.pitch())};
            if(!Arrays.equals(actual,expected[i][phase]))
                throw new AssertionError("case "+i+" phase "+phase+": "+Arrays.toString(actual)+" != "+Arrays.toString(expected[i][phase]));
        }
    }
    public static void main(String[] args)throws Exception{
        var expected=new long[START.length][4][];long[] launch=null;
        try(var stream=Objects.requireNonNull(ResidentFireballTrajectoryTest.class.getResourceAsStream("fireball-trajectory.tsv"))){
            for(var line:new String(stream.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#")||line.isBlank())continue;
                var cells=line.split("\\s+");
                if(cells[0].equals("launch"))launch=Arrays.stream(cells,1,4).mapToLong(Long::parseUnsignedLong).toArray();
                else expected[Integer.parseInt(cells[0])][Integer.parseInt(cells[1])]=
                        Arrays.stream(cells,2,10).mapToLong(Long::parseUnsignedLong).toArray();
            }
        }
        var dir=Files.createTempDirectory("resident-fireball-trajectory");
        try{
            var world=new World();var ids=new AtomicInteger();
            var store=new ItemEntityAnvil(dir);
            var initial=new ArrayList<CompoundTag>();for(int i=0;i<START.length;i++)initial.add(ball(i));
            store.initializeIfAbsent(CHUNK,initial,1,()->{});
            var owner=new LiveItemEntities(world,store,ids::incrementAndGet,UUID::randomUUID);
            owner.activate(CHUNK);
            for(int turn=0;turn<3;turn++){
                world.wet=turn!=1;
                owner.tick(List.of(CHUNK),turn+1,2);
                check(owner.blazeFireballViews(),turn,expected);
                if(turn==0){
                    owner.flush(2,()->{});
                    var reopened=new LiveItemEntities(world,store,ids::incrementAndGet,UUID::randomUUID);
                    reopened.activate(CHUNK);reopened.tick(List.of(CHUNK),2,2);
                    check(reopened.blazeFireballViews(),3,expected);
                }
            }
            var shots=new LiveBlazeFireballs(world,ids::incrementAndGet,UUID::randomUUID,new HashSet<>(),null);
            shots.launch(10,new UUID(0,1),new Vec3(8,65,8),new Vec3(.3,-.7,-.2),23,41,false);
            var shot=shots.views().getFirst();var v=shot.velocity();
            if(shot.yaw()!=23||shot.pitch()!=41||!Arrays.equals(launch,new long[]{bits(v.x()),bits(v.y()),bits(v.z())}))
                throw new AssertionError("mob_fired: "+shot);
        }finally{try(var walk=Files.walk(dir)){for(var file:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
}
