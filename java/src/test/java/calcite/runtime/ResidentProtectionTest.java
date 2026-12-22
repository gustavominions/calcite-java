package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentProtectionTest {
    private static final UUID MOB=new UUID(1,2);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(.5,65,.5),ZERO=new Vec3(0,0,0);
    private static final LiveResidentMobs.HitKind[] KINDS={LiveResidentMobs.HitKind.ORDINARY,LiveResidentMobs.HitKind.FALL,
            LiveResidentMobs.HitKind.ON_FIRE,LiveResidentMobs.HitKind.MAGIC,LiveResidentMobs.HitKind.WITHER,
            LiveResidentMobs.HitKind.SNOWBALL,LiveResidentMobs.HitKind.FIREBALL};
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static final String[] SLOTS={"mainhand","offhand","feet","legs","chest","head","body","saddle"};
    private static final String[] ENCHANTS={"protection","fire_protection","projectile_protection","feather_falling","blast_protection","sharpness"};
    private static CompoundTag mob(String species,int selected,int kit) {
        var gear=new HashMap<String,Tag>();
        for(int i=0;i<8;i++)if(i==selected||selected==8) {
            var effects=new HashMap<String,Tag>();
            if(kit<6)effects.put("minecraft:"+ENCHANTS[kit],new IntTag(3));
            else if(kit<8)for(int k=0;k<4;k++)effects.put("minecraft:"+ENCHANTS[k],new IntTag(kit==7?255:1+i%3));
            var components=new CompoundTag(Map.of((kit==8?"!":"")+"minecraft:enchantments",new CompoundTag(effects)));
            gear.put(SLOTS[i],new CompoundTag(Map.of("id",new StringTag("minecraft:carved_pumpkin"),"count",new IntTag(1),"components",components)));
        }
        var pos=new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z())));
        return new CompoundTag(Map.of("id",new StringTag(species),"UUID",LiveItemEntities.uuidTag(MOB),"Pos",pos,
                "equipment",new CompoundTag(gear),"OnGround",new ByteTag((byte)1),"NoAI",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1)));
    }
    private static void vectors()throws Exception {
        int n=0;var digest=MessageDigest.getInstance("SHA-256");var w=new World();
        for(String species:List.of("minecraft:zombie","minecraft:cow"))for(int slot=0;slot<9;slot++)for(int kit=0;kit<9;kit++){
            var row=mob(species,slot,kit);
            for(var kind:KINDS){
                var residents=new LiveResidentMobs(w,new AtomicInteger()::incrementAndGet,UUID::randomUUID,new HashSet<>());
                if(!residents.load(row,COL))throw new AssertionError("load "+species);
                for(float amount:new float[]{2.375F,6.75F}){
                    var v=residents.views().getFirst();var strike=residents.planStrike(residents.target(v.entity()).orElseThrow(),amount,kind);
                    if(strike!=null)residents.damage(strike,new Vec3(3.5,65,4.5));
                    String line=n+++" "+Float.floatToIntBits(residents.views().getFirst().health())+"\n";
                    digest.update(line.getBytes(StandardCharsets.US_ASCII));
                }
            }
        }
        String got=HexFormat.of().formatHex(digest.digest());
        if(!got.equals("4107bc0c03d8e850e650b2ccb79d8c3d550af71ac3046563c1bd3230b7b50844"))throw new AssertionError(n+" native enchanted health rows "+got);
    }
    private static void disk(Path dir)throws Exception {
        var w=new World();var store=new ItemEntityAnvil(dir);
        var row=mob("minecraft:cow",6,0);
        store.initializeIfAbsent(COL,List.of(row),0,()->{});
        var o=new LiveItemEntities(w,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COL);
        var t=o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();
        Objects.requireNonNull(o.prepareMobStrike(t,5,new Vec3(3.5,65,4.5),new UUID(3,4))).run();o.flush(1,()->{});
        var re=new LiveItemEntities(w,new ItemEntityAnvil(dir),new AtomicInteger()::incrementAndGet,UUID::randomUUID);re.activate(COL);
        var m=re.mobViews().getFirst();
        if(m.health()!=10-CombatRules.afterProtection(5,3))throw new AssertionError("body protection on first strike/reload "+m.health());
        if(!store.read(COL).entities().getFirst().children().get("equipment").equals(row.children().get("equipment")))throw new AssertionError("saved gear changed");
    }
    public static void main(String[]args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-protection-");
        try{disk(dir);}finally{try(var s=Files.walk(dir)){for(var f:s.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("2268 native enchanted resident damage turns; saved body-slot ward survives reload");
    }
}
