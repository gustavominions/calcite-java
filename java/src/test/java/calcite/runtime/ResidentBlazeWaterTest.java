package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.VanillaWorldRegistries;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native CAL-200 Blaze.isSensitiveToWater: body fluid at entry, rain at end, normal hurt cooldown. */
public final class ResidentBlazeWaterTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static UUID id(int n){return new UUID(65,n);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(int n,String mob,double x,double y,double z,float health,boolean noAi,boolean invulnerable,int resistance,boolean armor){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+mob));f.put("UUID",LiveItemEntities.uuidTag(id(n)));
        f.put("Pos",vec(x,y,z));f.put("Motion",vec(0,0,0));f.put("Health",new FloatTag(health));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(noAi)f.put("NoAI",new ByteTag((byte)1));
        if(invulnerable)f.put("Invulnerable",new ByteTag((byte)1));
        if(resistance>=0)f.put("active_effects",new ListTag(10,List.of(new Active(Kind.RESISTANCE,200,resistance).saved())));
        if(armor)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:armor"),"base",new DoubleTag(20))))));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View view(LiveItemEntities owner,int n){return owner.mobViews().stream().filter(m->m.uuid().equals(id(n))).findFirst().orElseThrow();}
    private static Map<String,Tag> saved(ItemEntityAnvil store,int n)throws Exception{
        return store.read(COL).entities().stream().filter(m->id(n).equals(LiveItemEntities.uuid(m.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static void physical(Path root,boolean behaviorOnly)throws Exception {
        int water=VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                "properties",new CompoundTag(Map.of("level",new StringTag("4"))))));
        var rows=new ArrayList<CompoundTag>();
        // Feet center in water, an AABB touching water with a dry center, and above the flowing surface.
        rows.add(row(1,"blaze",8.5,64.125,8.5,20,true,false,-1,false));
        rows.add(row(2,"blaze",7.9,64.125,8.5,20,true,false,-1,true));
        rows.add(row(3,"blaze",8.5,64.5,8.5,20,true,false,-1,false));
        rows.add(row(4,"zombie",8.5,64.125,8.5,20,true,false,-1,false));
        rows.add(row(5,"blaze",8.5,64.125,8.5,20,true,true,-1,false));
        rows.add(row(6,"blaze",8.5,64.125,8.5,20,true,false,1,false));
        rows.add(row(7,"blaze",8.5,64.125,8.5,1,true,false,-1,false));
        rows.add(row(8,"blaze",10.5,64.125,8.5,20,true,false,-1,false));
        rows.add(row(9,"blaze",11.5,64.125,8.5,20,true,false,-1,false));
        rows.add(row(10,"blaze",12.5,64.125,8.5,20,true,false,-1,false));
        var store=new ItemEntityAnvil(root);
        store.initializeIfAbsent(COL,rows,0,()->{});
        try(var level=ResidentWaterFallTest.level(water);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var owner=ResidentWaterFallTest.residents(level,store,false);
            if(behaviorOnly){owner.tick(List.of(COL),1,2);eq(view(owner,1).health(),19F);return;}
            var queries=new ArrayList<BlockPos>();
            owner.residentRain(at->{
                queries.add(at);
                return at.x()==10&&at.y()==64||at.x()==11&&at.y()==65;
            });
            float[] health={20,20,20,20,20,20,1,20,20,20};
            int[] hits=new int[health.length];
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
            for(int tick=1;tick<=21;tick++){
                queries.clear();
                owner.tick(List.of(COL),tick,2);
                if(tick%10==1)for(int n:new int[]{1,2,6,7,8,9})if(health[n-1]>0){
                    health[n-1]=Math.max(0,health[n-1]-(n==6?.6F:1F));hits[n-1]++;
                }
                eq(queries,List.of(new BlockPos(8,64,8),new BlockPos(8,66,8),
                        new BlockPos(10,64,8), new BlockPos(11,64,8),new BlockPos(11,65,8),
                        new BlockPos(12,64,8),new BlockPos(12,65,8)));
                owner.flush(tick,()->{});
                for(int n=1;n<=10;n++){
                    if(n==7&&tick==21){eq(owner.mobViews().stream().anyMatch(m->m.uuid().equals(id(7))),false);continue;}
                    var got=view(owner,n);eq(got.health(),health[n-1]);eq(got.hurtSequence(),(long)hits[n-1]);
                    eq(got.velocity(),ZERO);
                    eq(saved(store,n).get("Health"),new FloatTag(health[n-1]));
                    int hurt=hits[n-1]==0?0:n==7?Math.max(0,11-tick):10-(tick-1)%10;
                    eq(saved(store,n).get("HurtTime"),new ShortTag((short)hurt));
                    out.writeLong(got.uuid().getLeastSignificantBits());
                    out.writeFloat(got.health());out.writeLong(got.hurtSequence());out.writeShort(hurt);
                }
            }
            var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root),false);
            eq(reopened.mobViews().size(),9);
            for(int n:new int[]{1,2,3,4,5,6,8,9,10})eq(view(reopened,n).health(),health[n-1]);
            reopened.tick(List.of(COL),22,2);eq(view(reopened,1).health(),health[0]-1F);eq(view(reopened,8).health(),health[7]);
            System.out.println("209 physical Anvil state rows; dry/edge/shallow/armor/resistance/invulnerable/feet+top rain, cooldown and death. "+bytes.size()+" bytes sha256 "+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())));
        }
    }
    private static final class Moving implements LiveItemEntities.World,ExperienceOrb.World{
        final List<Aabb> samples=new ArrayList<>();
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(new Vec3(p.x()+1,p.y(),p.z()),ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public boolean residentInWater(Aabb a){samples.add(a);return a.minX()>1.6&&a.maxX()<2.4;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
        public boolean mobDrops(){return false;}
    }
    private static void moving(Path dir)throws Exception {
        var world=new Moving();var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(COL,List.of(row(1,"blaze",1,64,8,20,false,false,-1,false),row(2,"blaze",6,64,8,20,false,false,-1,false)),0,()->{});
        var owner=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);
        var rain=new ArrayList<BlockPos>();owner.residentRain(p->{rain.add(p);return p.x()==7&&p.y()==65;});
        owner.tick(List.of(COL),1,2);
        eq(view(owner,1).position().x(),2.);eq(view(owner,1).health(),20F);
        eq(view(owner,2).position().x(),7.);eq(view(owner,2).health(),19F);
        owner.tick(List.of(COL),2,2);
        eq(view(owner,1).position().x(),3.);eq(view(owner,1).health(),19F);
        eq(view(owner,2).position().x(),8.);eq(view(owner,2).health(),19F);
        eq(world.samples.size(),4);
        eq(rain,List.of(new BlockPos(2,64,8),new BlockPos(2,65,8),new BlockPos(7,64,8),new BlockPos(7,65,8),
                new BlockPos(8,64,8),new BlockPos(8,65,8)));
        System.out.println("actual live active turn: entering water is not hurt until next base observation, rain tested after movement");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-blaze-water");
        try{physical(root.resolve("water"),args.length>0);if(args.length==0)moving(root.resolve("moving"));}
        finally{try(var list=Files.walk(root)){for(var p:list.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
