package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.world.ChunkPos;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

public final class ResidentSpawnLightTest {
    private static final class World implements LiveItemEntities.World {
        int sky,block,ground;
        public boolean grassBelow(BlockPos at){return ground==0;}
        public boolean myceliumBelow(BlockPos at){return ground==1;}
        public int light(BlockPos at,boolean skylight){return skylight?sky:block;}
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
    }

    public static void main(String[] args)throws Exception {
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        var world=new World();
        var picker=new LiveNaturalSpawning(world,null,settings);
        var digest=MessageDigest.getInstance("SHA-256");
        var pos=new BlockPos(1,70,1);
        int n=0;
        // Native spawner_rules (non-trial, valid ground); include the next RNG draw as well as the decision.
        for(String kind:List.of("cow","mooshroom","sheep","chicken","pig","zombie","blaze")){
            for(String dim:List.of("overworld","overworld_caves","the_nether","the_end")){
                for(int sky:new int[]{0,8,9,15})for(int block:new int[]{0,1,7,8,15})for(int g=0;g<3;g++){
                    world.sky=sky;world.block=block;world.ground=g;
                    for(int weather=0;weather<3;weather++){
                        boolean storm=weather==2;int darkening=weather==1?11:0;
                        picker.skyDarkening(()->darkening);
                        picker.spawnLight("minecraft:"+dim,()->storm);
                        for(int difficulty:new int[]{0,1}){
                            var rng=new Random(n*1387L+17);
                            boolean result=picker.spawnLightAndGround("minecraft:"+kind,pos,difficulty,picker.monsterDarkening(0),rng);
                            digest.update((n+" "+result+" "+rng.nextInt()+"\n").getBytes(StandardCharsets.US_ASCII));
                            n++;
                        }
                    }
                }
            }
        }
        String actual=HexFormat.of().formatHex(digest.digest());
        if(n!=10080||!actual.equals("5504a4731064c4c4860d2c7f7ad09885285d625278d50c96836a35d25d7af28e"))
            throw new AssertionError(n+" spawn decisions and RNG draws: "+actual);
        world.sky=world.block=0;world.ground=1;
        for(int x:new int[]{-30000001,-30000000,29999999,30000000}){
            boolean bright=picker.spawnLightAndGround("minecraft:mooshroom",new BlockPos(x,70,0),1,0,new Random(1));
            if(bright!=(x < -30000000||x>=30000000))throw new AssertionError("outside brightness "+x);
        }
        System.out.println(n+" resident spawn decisions and next RNG draws match Calx");
    }
}
