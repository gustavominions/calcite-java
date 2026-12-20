package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class ResidentItemRestTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5,64,5);
    private static final Aabb CONTACT=new Aabb(4,63,4,6,65,6);
    private static final UUID PLAYER=new UUID(1,3);
    private record Scenario(int id,boolean contact,double vx){}
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        private final boolean contact;
        int calls;
        Level(boolean contact){this.contact=contact;}
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 velocity){
            calls++;
            return new LiveItemEntities.Move(at,new Vec3(velocity.x(),0,velocity.z()),contact);
        }
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }

    public static void main(String[] args)throws Exception{
        var cases=List.of(new Scenario(1,true,0),new Scenario(2,true,0),
                new Scenario(1,true,.5),new Scenario(1,false,0));
        List<String> nativeMoves;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentItemRestTest.class.getResourceAsStream("/world/resident-item-rest.txt")),StandardCharsets.US_ASCII))){
            nativeMoves=reader.lines().toList();
        }
        var folder=Files.createTempDirectory("calcite-item-rest");
        try{
            for(int i=0;i<cases.size();i++){
                var test=cases.get(i);
                var level=new Level(test.contact());
                var store=new ItemEntityAnvil(Files.createDirectory(folder.resolve(""+i)));
                var world=new LiveItemEntities(level,store,test::id,()->new UUID(2,test.id()));
                var inventory=new PlayerInventory<Stack>();
                world.drop(null,new Stack(StockItemData.id("minecraft:apple"),1,List.of()),
                        AT,new Vec3(test.vx(),0,0),8).orElseThrow();
                var moves=new StringBuilder();
                for(int tick=1;tick<=8;tick++){
                    int before=level.calls;
                    world.tick(List.of(COLUMN),tick,2);
                    moves.append(level.calls==before?'0':'1');
                    if(tick<8)equal(world.pickup(PLAYER,CONTACT,inventory,0),0);
                }
                equal(moves.toString(),nativeMoves.get(i));
                world.flush(1,()->{});
                var saved=store.read(COLUMN).entities().getFirst().children();
                equal(saved.get("Age"),new ShortTag((short)8));
                equal(saved.get("PickupDelay"),new ShortTag((short)0));
                equal(world.pickup(PLAYER,CONTACT,inventory,0),1);
            }
        }finally{
            try(var paths=Files.walk(folder)){
                for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
        System.out.println("Resident item rest: 32 native scheduling decisions; age and pickup advance on every tick");
    }

    private static void equal(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
