package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class OrbBodyRandomTest {
    private static final ChunkPos COL=new ChunkPos(0,0),NEXT=new ChunkPos(1,0);
    private static final Vec3 AT=new Vec3(4.5,65.5,8.5);
    private static final long BASE=0x48192465aab5L,NOW=3457,GOLDEN=0x9e3779b97f4a7c15L;
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long seed(boolean fixed,int id){return fixed?mix(BASE^id):mix(NOW+1+GOLDEN*id);}
    private static UUID uuid(Random r){return new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);}
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(COL)||c.equals(NEXT);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static void stock(Path root,boolean fixed)throws Exception {
        var storage=new ItemEntityAnvil(root);var seeds=new RegionCounters.Seeds(fixed?BASE:null,0);
        var owner=new LiveItemEntities(new Level(),storage,new StockEntityIds(),()->{throw new AssertionError("UUID supplier called with native seeds");});
        owner.bindBodySeeds(seeds,()->NOW);owner.activate(COL);
        int id=0;for(int i=0;i<64;i++){
            int amount=1+i*11;int before=id;
            owner.prepareExperience(AT,amount).run();
            int sum=0;for(var view:owner.orbViews())if(view.entity()>before){
                var r=new Random(seed(fixed,++id));var u=uuid(r);eq(view.entity(),id);eq(view.uuid(),u);eq(view.position(),AT);
                eq(view.yaw(),r.nextFloat()*360F);eq(view.velocity(),new Vec3((r.nextDouble()*.2-.1)*2,r.nextDouble()*.2*2,(r.nextDouble()*.2-.1)*2));
                eq(Legacy.fromState(owner.bodyRandomState(u).orElseThrow()).nextLong(),r.nextLong());sum+=view.value();
            }
            eq(sum,amount);
        }
        eq(seeds.snapshot().next(),fixed?0L:NOW+1+GOLDEN*id);
        owner.flush(1,()->{});var rows=storage.read(COL).entities();eq(rows.size(),id);
        var bytes=new java.io.ByteArrayOutputStream();for(var row:rows){
            if(row.children().containsKey("RandomSeed")||row.children().containsKey("BodyRandom"))throw new AssertionError("non-native NBT");
            bytes.write(NbtCodec.writeNetwork(row));
        }
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        owner.unload(COL);owner.activate(COL);int total=id;
        for(int k=0;k<total;k++){
            var view=owner.orbViews().get(k);var r=new Random(seed(fixed,++id));uuid(r); // load does not draw spin and motion
            eq(view.uuid(),LiveItemEntities.uuid(rows.get(k).children().get("UUID")));eq(view.entity(),id);
            eq(Legacy.fromState(owner.bodyRandomState(view.uuid()).orElseThrow()).nextLong(),r.nextLong());
        }
        owner.flush(2,()->{});eq(storage.read(COL).entities(),rows);eq(seeds.snapshot().next(),fixed?0L:NOW+1+GOLDEN*id);
        System.out.println((fixed?"fixed":"clock")+" "+total+" owned constructor states + "+total+" reload states; "+bytes.size()+" NBT bytes SHA-256 "+digest);
    }
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag saved(int id,double x,double z,double vx){return new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),
            "UUID",LiveItemEntities.uuidTag(new UUID(10,id)),"Pos",vec(x,64,z),"Motion",vec(vx,0,0),"NoGravity",new ByteTag((byte)1),
            "Value",new ShortTag((short)3),"Age",new ShortTag((short)10),"Count",new IntTag(1)));}
    private static void crossColumn(Path root)throws Exception{
        var storage=new ItemEntityAnvil(root);var left=new ArrayList<CompoundTag>();left.add(saved(1,15.85,8.5,.4));
        for(int i=2;i<=40;i++)left.add(saved(i,4,2,0)); // ID difference is 40 only for the edge pair
        storage.initializeIfAbsent(COL,left,0,()->{});storage.initializeIfAbsent(NEXT,List.of(saved(41,16.15,8.5,0)),0,()->{});
        var owner=new LiveItemEntities(new Level(),storage,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);owner.activate(NEXT);
        owner.tick(List.of(COL,NEXT),1,2);owner.flush(1,()->{});
        eq(owner.orbViews().size(),40);eq(storage.read(NEXT).entities().size(),1);
        var moved=storage.read(NEXT).entities().getFirst();eq(LiveItemEntities.uuid(moved.children().get("UUID")),new UUID(10,1));eq(moved.children().get("Count"),new IntTag(2));
        owner.unload(NEXT);eq(owner.orbViews().size(),39);owner.activate(NEXT);eq(owner.orbViews().size(),40);
        System.out.println("cross-column actual merge, movement, save and reload retain survivor and Count=2");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("orb-body-random");
        try{stock(root.resolve("fixed"),true);stock(root.resolve("clock"),false);crossColumn(root.resolve("cross"));}
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
