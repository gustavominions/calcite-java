package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class ResidentHostileQueryTest {
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos chunk){return true;}
        public LiveItemEntities.Move move(Vec3 at,Vec3 by){return new LiveItemEntities.Move(at,by,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag row(UUID id,String type,double x,double y,double z,boolean dying){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(id),
                "Health",new FloatTag(dying?0:4),"DeathTime",new ShortTag((short)(dying?19:0)),
                "NoAI",new ByteTag((byte)1),"Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)))));
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("calcite-bed-query");
        try{
            var store=new ItemEntityAnvil(dir);
            var terrain=new Terrain();
            int id=42;
            var items=new LiveItemEntities(terrain,store,()->id,UUID::randomUUID);
            String[] types={"cow","zombie","blaze","zombie","zombie","zombie","zombie"};
            double[] x={.5,8.75,8.875,.5,.5,.5,.5};
            double[] y={64,64,64,57.5,57,69,64};
            boolean[] shouldBlock={false,true,false,true,false,false,true};
            for(int i=0;i<types.length;i++){
                int origin=i*32;
                var chunk=new ChunkPos(i*2,0);
                var head=new BlockPos(origin,64,0);
                var uuid=new UUID(4,i);
                boolean dying=i==types.length-1;
                store.initializeIfAbsent(chunk,List.of(row(uuid,types[i],origin+x[i],y[i],.5,dying)),1,()->{});
                items.activate(chunk);
                check(items.bedBlocked(head,Mode.SURVIVAL)==shouldBlock[i]);
                check(!items.bedBlocked(head,Mode.CREATIVE));
                check(dying?items.mobTarget(id).isEmpty():items.mobTarget(id).orElseThrow().uuid().equals(uuid));
                if(dying){
                    items.tick(List.of(chunk),1,2);
                    check(!items.bedBlocked(head,Mode.SURVIVAL));
                    items.flush(2,()->{});
                }
                items.unload(chunk);
                check(items.mobTarget(id).isEmpty()&&!items.bedBlocked(head,Mode.SURVIVAL));
            }
            var mobs=new LiveResidentMobs(terrain,()->id,UUID::randomUUID,new HashSet<>());
            var accepted=mobs.reserve("minecraft:cow",new Vec3(1,64,1),0,0);
            var pending=mobs.reserve("minecraft:zombie",new Vec3(1,64,1),0,0);
            check(mobs.spawn(accepted));
            try{mobs.spawn(pending);throw new AssertionError("duplicate id accepted");}
            catch(IllegalStateException expected){check(mobs.target(id).orElseThrow().uuid().equals(accepted.uuid()));}
            mobs.unload(new ChunkPos(0,0));
            check(mobs.spawn(pending)&&mobs.target(id).orElseThrow().uuid().equals(pending.uuid()));
        }finally{
            try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}
        }
    }
}
