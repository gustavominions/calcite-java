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

public final class ResidentDefenseTest {
    private static final String[] KEYS={"armor","armor_toughness","knockback_resistance","max_health"};
    private static final String[] SLOTS={"feet","legs","chest","head"};
    private static final String[] SPECIES={"zombie","blaze","cow","mooshroom","pig","chicken","sheep"};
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
    private static CompoundTag equip(int kit){
        var out=new HashMap<String,Tag>();if(kit==0)return new CompoundTag(out);
        for(int i=0;i<4;i++){
            var t=new HashMap<String,Tag>();
            var tool=kit==1?new String[]{"leather_boots","iron_leggings","diamond_chestplate","netherite_helmet"}[i]:
                    new String[]{"netherite_boots","netherite_leggings","netherite_chestplate","netherite_helmet"}[i];
            t.put("id",new StringTag("minecraft:"+tool));t.put("count",new IntTag(1));
            var patch=new HashMap<String,Tag>();
            if(kit==3||kit==4)patch.put("minecraft:damage",new IntTag(9999));
            if(kit==4)patch.put("minecraft:unbreakable",new CompoundTag(Map.of()));
            if(kit==5)patch.put("!minecraft:attribute_modifiers",new CompoundTag(Map.of()));
            if(kit==6){
                var entries=new ArrayList<Tag>();
                for(int j=0;j<KEYS.length;j++){
                    double value=new double[]{.75,.25,.125,5.5}[j];
                    entries.add(new CompoundTag(Map.of("type",new StringTag("minecraft:"+KEYS[j]),"id",new StringTag("rig:test_"+i),
                            "amount",new DoubleTag(value),"operation",new StringTag("add_value"),"slot",new StringTag("armor"))));
                }
                patch.put("minecraft:attribute_modifiers",new ListTag(10,entries));
            }
            if(!patch.isEmpty())t.put("components",new CompoundTag(patch));out.put(SLOTS[i],new CompoundTag(t));
        }
        return new CompoundTag(out);
    }
    private static CompoundTag mob(String type,int preset,int kit){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag(type));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))));
        f.put("NoAI",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Health",new FloatTag(preset==0?LiveResidentMobs.type(type).health():20));f.put("equipment",equip(kit));
        if(preset!=0){
            var attrs=new ArrayList<Tag>();
            var values=preset==1?new double[]{9.99,2.75,-1.25,32.625}:new double[]{100,100,3,2000};
            for(int i=0;i<KEYS.length;i++)attrs.add(new CompoundTag(Map.of("id",new StringTag("minecraft:"+KEYS[i]),"base",new DoubleTag(values[i]))));
            f.put("attributes",new ListTag(10,attrs));
        }
        return new CompoundTag(f);
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static void vectors(Path dir)throws Exception{
        int n=0;var digest=MessageDigest.getInstance("SHA-256");var w=new World();
        var owner=new LiveItemEntities(w,new ItemEntityAnvil(dir),new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        for(String key:SPECIES)for(int preset=0;preset<3;preset++)for(int kit=0;kit<7;kit++)for(boolean equip:List.of(false,true)){
            String type="minecraft:"+key;var row=mob(type,preset,kit);
            var attrs=ResidentCombatAttributes.read(row,type,LiveResidentMobs.type(type).health());
            int cap=Float.floatToIntBits((float)(equip?attrs.maxHealth():attrs.maxHealthBeforeGear()));
            for(var kind:KINDS){
                var residents=new LiveResidentMobs(w,new AtomicInteger()::incrementAndGet,UUID::randomUUID,new HashSet<>());
                if(!residents.load(row,COL))throw new AssertionError("load "+type);
                if(equip)residents.tick(List.of(COL),List.of(COL),p->{},2,owner);
                var from=kind.thrown()?new Vec3(3,0,4):new Vec3(3.5,65,4.5);
                for(float amount:new float[]{2,7.5F}){
                    var v=residents.views().getFirst();var target=residents.target(v.entity());
                    var plan=target.isEmpty()?null:residents.planStrike(target.get(),amount,kind);
                    if(plan!=null)residents.damage(plan,from);
                    v=residents.views().getFirst();var d=v.velocity();
                    String line=n+++" "+cap+" "+Float.floatToIntBits(v.health())+" "+bits(d.x())+" "+bits(d.y())+" "+bits(d.z())+"\n";
                    digest.update(line.getBytes(StandardCharsets.US_ASCII));
                }
            }
        }
        String got=HexFormat.of().formatHex(digest.digest());
        if(!got.equals("cd8a302c2fd7ea2d2c1eb96a4d06b2702631176870a6d50dc016cae707d794f1"))throw new AssertionError(n+" native health and motion rows "+got);
    }
    private static void disk(Path dir)throws Exception{
        var w=new World();var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(COL,List.of(mob("minecraft:zombie",0,2)),0,()->{});
        var o=new LiveItemEntities(w,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.activate(COL);o.tick(List.of(COL),1,2);
        var t=o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();
        Objects.requireNonNull(o.prepareMobStrike(t,7.5F,new Vec3(3.5,65,4.5),new UUID(3,4))).run();o.flush(1,()->{});
        var re=new LiveItemEntities(w,new ItemEntityAnvil(dir),new AtomicInteger()::incrementAndGet,UUID::randomUUID);re.activate(COL);
        var v=re.mobViews().getFirst();float expected=20-CombatRules.afterArmor(7.5F,22,12);
        if(v.health()!=expected||v.velocity().equals(ZERO)||v.equipment().size()!=4)throw new AssertionError("reload "+v);
    }
    public static void main(String[]args)throws Exception{
        var dir=Files.createTempDirectory("resident-defense-");
        try{vectors(dir);disk(dir.resolve("disk"));}
        finally{try(var s=Files.walk(dir)){for(var f:s.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("4116 native saved/equipped damage and knockback turns; real Anvil reload");
    }
}
