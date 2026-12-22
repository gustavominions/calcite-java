package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.world.ChunkPos;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

public final class ResidentSpawnOriginTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static class Level implements LiveItemEntities.World {
        boolean open;int queries;BlockPos origin;
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError();}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(10);}
        public boolean spawnOriginOpen(BlockPos p){origin=p;return open;}
        public Optional<String> biome(BlockPos p){queries++;return Optional.of("minecraft:plains");}
    }
    public static void main(String[] args)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");byte[] states=new byte[4730];int count=0,delta=0;
        for(int id=0;id<37840;id++){
            var closed=ResidentSpawnPosition.conductor(id,0);
            if(closed){count++;states[id/8]|=(byte)(1<<(id%8));}
            if(closed!=ResidentSpawnPosition.conductor(id,.5F))delta++;
        }
        check(count==2974&&delta==102,"native conductive and dynamic states");
        check(HexFormat.of().formatHex(digest.digest(states)).equals("aae81f813b63694d24abc3563f2d37f8e34c75cb330feaa4858edaeb6d07085d"),"all static predicates");
        var choices=List.of(new StockSpawnSettings.Entry("z",1,4,4),new StockSpawnSettings.Entry("z",1,4,4,true),
                new StockSpawnSettings.Entry("z",1,2,3),new StockSpawnSettings.Entry("z",1,1,6));
        for(int run=0;run<256;run++){
            var r=new Random((long)run*93811+1295);int x=r.nextInt(16),z=r.nextInt(16),y=r.nextInt(75)-64;
            for(int i=0;i<4;i++){
                var entry=choices.get(i);var different=choices.get((i+1)%4);
                var same=new StockSpawnSettings.Entry("z",9,entry.min(),entry.max(),entry.uniform());
                String row=run+" "+x+" "+y+" "+z+" "+i+" "+entry.sample(r)+" "+entry.same(different)+" "+entry.same(same)+" "+r.nextInt()+"\n";
                digest.update(row.getBytes(StandardCharsets.US_ASCII));
            }
        }
        check(HexFormat.of().formatHex(digest.digest()).equals("13524b6e3c1218f1c31fec41d1287e8767cecc22d981b7802403c0e6981d99c7"),"1024 native count/provider rolls");
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var level=new Level();var chunks=new HashSet<ChunkPos>();for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)chunks.add(new ChunkPos(x,z));
        var mobs=new LiveResidentMobs(level,()->1,UUID::randomUUID,new HashSet<>());
        var spawner=new LiveNaturalSpawning(level,mobs,StockSpawnSettings.load(Path.of(bundle)));
        var players=List.of(new Vec3(30,0,30));var rng=new Random(777);var here=new ChunkPos(0,0);
        spawner.attempt(here,"monster",players,chunks,0,1,rng,c->{},new int[1]);
        check(level.origin!=null&&level.queries==0&&rng.nextInt()==-444918832,"closed CAL-1475 origin/next RNG");
        level.open=true;rng=new Random(777);spawner.attempt(here,"monster",players,chunks,0,1,rng,c->{},new int[1]);
        check(level.queries>0&&rng.nextInt()!=-444918832,"open origin must enter pack loop");
        System.out.println("37840 stock conductor states, 102 moving lids, 1024 native pack samples and live origin gate");
    }
}
