package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class ItemBodyRandomTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final long CLOCK=22177L,BASE=0xa64852583947723L,GOLDEN=0x9e3779b97f4a7c15L;
    private static final Vec3 AT=new Vec3(4.5,64.25,9.5),OVERRIDE=new Vec3(.03,.49,-.17);
    private static final UUID LOADED=new UUID(42,99),PLAYER=new UUID(9,10);
    private static final Stack APPLE=new Stack(StockItemData.id("minecraft:apple"),1,List.of());
    private record Oracle(UUID uuid,float bob,float yaw,Vec3 motion,Random random){}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static Oracle oracle(long seed,boolean motion){
        var r=new Random(seed);var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        float bob=r.nextFloat()*3.1415927F*2F,yaw=r.nextFloat()*360F;
        return new Oracle(uuid,bob,yaw,motion?new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1):new Vec3(0,0,0),r);
    }
    private static void constructors(){
        for(int i=0;i<2048;i++)for(boolean motion:new boolean[]{false,true}){
            long seed=mix((long)i*GOLDEN);var expected=oracle(seed,motion);var actual=ItemBodyRandom.made(seed,motion);
            eq(actual.uuid(),expected.uuid());eq(actual.bob(),expected.bob());eq(actual.yaw(),expected.yaw());eq(actual.motion(),expected.motion());
            eq(actual.random().nextLong(),expected.random().nextLong());
        }
        System.out.println("4096 native constructor vectors: UUID + bob + spin + optional motion + next RNG");
    }
    private static final class Level implements LiveItemEntities.World,calcite.game.ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb a){return List.of();}
    }
    private static CompoundTag loaded()throws Exception{
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",LiveItemEntities.uuidTag(LOADED));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))));
        fields.put("Motion",new ListTag(6,List.of(new DoubleTag(OVERRIDE.x()),new DoubleTag(OVERRIDE.y()),new DoubleTag(OVERRIDE.z()))));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(37),new FloatTag(0))));
        fields.put("Item",StockItemData.toSavedPlay(APPLE));return new CompoundTag(fields);
    }
    private static long seeded(boolean fixed,int id){return fixed?mix(BASE^id):mix(CLOCK+1+GOLDEN*id);}
    private static void body(LiveItemEntities owner,LiveItemEntities.View row,Oracle witness,UUID uuid,Vec3 p,Vec3 v,float yaw){
        eq(row.uuid(),uuid);eq(row.position(),p);eq(row.velocity(),v);eq(row.yaw(),yaw);
        eq(Legacy.fromState(owner.bodyRandomState(uuid).orElseThrow()).nextLong(),witness.random().nextLong());
    }
    private static void stock(Path root,boolean fixed)throws Exception{
        var store=new ItemEntityAnvil(root);store.initializeIfAbsent(CENTER,List.of(loaded()),0,()->{});
        var ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(fixed?BASE:null,0);
        var owner=new LiveItemEntities(new Level(),store,ids,()->{throw new AssertionError("UUID supplier called with native seed source");});
        owner.bindBodySeeds(seeds,()->CLOCK);owner.activate(CENTER);
        var first=owner.views().getFirst();eq(first.entity(),1);body(owner,first,oracle(seeded(fixed,1),false),LOADED,AT,OVERRIDE,37F);
        var random=new Random(42421L);var levelWitness=new Random(42421L);var block=new BlockPos(3,69,7);int id=1;
        for(int i=0;i<96;i++){
            var w=oracle(seeded(fixed,++id),true);Vec3 at=AT,motion=w.motion();
            switch(i&3){
                case 0 -> {
                    at=new Vec3(block.x()+.5+(levelWitness.nextDouble()*.5-.25),block.y()+.5+(levelWitness.nextDouble()*.5-.25)-.125,
                            block.z()+.5+(levelWitness.nextDouble()*.5-.25));
                    var drop=owner.dropBlock(block,APPLE,random).orElseThrow();eq(drop.entity(),id);
                }
                case 1 -> owner.prepareCommandDrops(AT,List.of(APPLE),random).orElseThrow().commit();
                case 2 -> {if(!owner.layEgg(AT,"minecraft:brown_egg"))throw new AssertionError("egg was refused");}
                case 3 -> {owner.drop(PLAYER,APPLE,AT,OVERRIDE,40).orElseThrow();motion=OVERRIDE;}
            }
            var row=owner.views().getLast();eq(row.entity(),id);body(owner,row,w,w.uuid(),at,motion,w.yaw());
        }
        eq(random.nextLong(),levelWitness.nextLong());
        eq(seeds.snapshot().next(),fixed?0L:CLOCK+1+GOLDEN*id);
        owner.flush(1,()->{});var before=store.read(CENTER).entities();eq(before.size(),97);
        for(var row:before)if(row.children().containsKey("BodyRandom")||row.children().containsKey("RandomSeed")||row.children().containsKey("bob"))
            throw new AssertionError("new non-native NBT");
        var bytes=new java.io.ByteArrayOutputStream();for(var row:before)bytes.write(NbtCodec.writeNetwork(row));
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        owner.unload(CENTER);owner.activate(CENTER);
        for(int k=0;k<before.size();k++){
            var row=owner.views().get(k);var saved=before.get(k).children();var w=oracle(seeded(fixed,++id),false);
            eq(row.entity(),id);eq(row.uuid(),LiveItemEntities.uuid(saved.get("UUID")));
            eq(row.yaw(),((FloatTag)((ListTag)saved.get("Rotation")).elements().getFirst()).value());
            eq(Legacy.fromState(owner.bodyRandomState(row.uuid()).orElseThrow()).nextLong(),w.random().nextLong());
        }
        owner.flush(2,()->{});eq(store.read(CENTER).entities(),before);eq(seeds.snapshot().next(),fixed?0L:CLOCK+1+GOLDEN*id);
        System.out.println((fixed?"fixed":"clock")+" 97 owned saved items, 96 live new, 97 loaded constructor states; "+bytes.size()+" NBT bytes SHA-256 "+digest);
    }
    public static void main(String[] args)throws Exception{
        constructors();var root=Files.createTempDirectory("item-body-random");
        try{stock(root.resolve("fixed"),true);stock(root.resolve("clock"),false);}
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
