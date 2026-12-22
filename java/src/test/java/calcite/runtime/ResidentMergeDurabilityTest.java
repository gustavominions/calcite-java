package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** The target's column isn't ticking; only a successful transfer should request an early save. */
public final class ResidentMergeDurabilityTest {
    private static final ChunkPos TO=new ChunkPos(10,0), FROM=new ChunkPos(11,0);
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return true;}
        public LiveItemEntities.Move move(Vec3 at,Vec3 v){return new LiveItemEntities.Move(at,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static CompoundTag row(int id,double x,int count,int maximum){
        var stack=new CompoundTag(Map.of("id",new StringTag("minecraft:diamond"),"count",new IntTag(count),
                "components",new CompoundTag(Map.of("minecraft:max_stack_size",new IntTag(maximum)))));
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(4,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(8.5))),
                "NoGravity",new ByteTag((byte)1),"Item",stack));
    }
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static void attempt(Path dir,int target,int maximum,int to,int from)throws Exception{
        var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(TO,List.of(row(1,175.8,target,maximum)),1,()->{});
        store.initializeIfAbsent(FROM,List.of(row(2,176.2,4,maximum)),1,()->{});
        var ids=new AtomicInteger();
        var live=new LiveItemEntities(new Level(),store,ids::incrementAndGet,UUID::randomUUID);
        live.activate(TO);
        live.activate(FROM);
        for(int tick=1;tick<=40;tick++)live.tick(List.of(FROM),tick,2);
        check(live.pendingTransfers()==(to>target));
        if(live.pendingTransfers())live.flush(2,()->{});
        check(!live.pendingTransfers());
        var reopened=new LiveItemEntities(new Level(),store,ids::incrementAndGet,UUID::randomUUID);
        reopened.activate(TO);reopened.activate(FROM);
        check(reopened.views().size()==(from==0?1:2));
        check(reopened.views().getFirst().stack().count()==to);
        if(from!=0)check(reopened.views().getLast().stack().count()==from);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("calcite-merge-durability");
        try{
            attempt(dir.resolve("full"),12,64,16,0);
            attempt(dir.resolve("refused"),62,64,62,4);
            attempt(dir.resolve("partial"),62,99,64,2);
            attempt(dir.resolve("at-cap"),64,99,64,4);
        }finally{
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
