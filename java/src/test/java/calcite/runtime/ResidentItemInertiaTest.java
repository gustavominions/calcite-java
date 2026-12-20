package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.LiveItemEntities.Fluid.*;

public final class ResidentItemInertiaTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private record Scenario(LiveItemEntities.Fluid fluid,boolean onGround,double vy,double friction)
            implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 motion){
            return new LiveItemEntities.Move(new Vec3(at.x()+motion.x(),at.y()+motion.y(),at.z()+motion.z()),motion,onGround);
        }
        public LiveItemEntities.Fluid fluid(Vec3 at){return fluid;}
        public double groundFriction(Vec3 at){return friction;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }

    public static void main(String[] args)throws Exception{
        var cases=List.of(new Scenario(NONE,false,0,.6),new Scenario(WATER,false,0,.6),
                new Scenario(LAVA,false,0,.6),new Scenario(WATER,false,.06F,.6),
                new Scenario(NONE,true,-.05,.989),new Scenario(NONE,true,.08,.8));
        List<String> reference;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentItemInertiaTest.class.getResourceAsStream("/world/resident-item-inertia.txt")),StandardCharsets.US_ASCII))){
            reference=reader.lines().toList();
        }
        if(reference.size()!=cases.size())throw new AssertionError("missing native item cases");
        var id=new AtomicInteger();
        var directory=Files.createTempDirectory("calcite-item-inertia");
        try{
            for(int i=0;i<cases.size();i++){
                var test=cases.get(i);
                var items=new LiveItemEntities(test,new ItemEntityAnvil(directory),id::incrementAndGet,()->new UUID(1,id.get()));
                items.drop(null,new Stack(StockItemData.id("minecraft:apple"),1,List.of()),
                        new Vec3(5,64,5),new Vec3(.25,test.vy(),-.5),10).orElseThrow();
                items.tick(List.of(COLUMN),0,2);
                var moved=items.views().getFirst().velocity();
                String actual=String.join(" ",bits(moved.x()),bits(moved.y()),bits(moved.z()));
                if(!reference.get(i).equals(actual))throw new AssertionError(test+": "+actual+" != "+reference.get(i));
            }
        }finally{Files.delete(directory);}
        System.out.println("Resident item inertia: 6 exact Calx cases, air, water, lava and directional ground bounce");
    }
    private static String bits(double v){return Long.toUnsignedString(Double.doubleToRawLongBits(v));}
}
