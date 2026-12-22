package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.runtime.LiveResidentMobs.HitKind;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentResistanceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID UUID1=new UUID(2,17);
    private static final Vec3 SRC=new Vec3(3,65,4);
    private static final HitKind[] SOURCES={HitKind.ORDINARY,HitKind.SNOWBALL,HitKind.FIREBALL,HitKind.FALL,HitKind.ON_FIRE};
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static Map<String,Tag> row(String type){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(UUID1));
        f.put("Pos",vec(8.5,65.125,8.5));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));return f;
    }
    private static void vectors(LiveItemPhysics world)throws Exception{
        int count=0;try(var in=Objects.requireNonNull(ResidentResistanceTest.class.getResourceAsStream("resident-resistance-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;var v=line.split(" ");int source=Integer.parseInt(v[1]),amp=Integer.parseInt(v[2]);
                var mob=new LiveResidentMobs(world,()->1,UUID::randomUUID,new HashSet<>());var f=row(v[0]);
                if(amp>=0)f.put("active_effects",new ListTag(10,List.of(new Active(Kind.RESISTANCE,47,amp).saved())));
                eq(mob.load(new CompoundTag(f),COL),true);var t=mob.target(1).orElseThrow();
                if(v[3].equals("1")){mob.damage(mob.planStrike(t,2,HitKind.ORDINARY),SRC);t=mob.target(1).orElseThrow();}
                float amount=switch(source){case 0->10;case 1->v[0].equals("blaze")?3:0;case 2->5;case 3->6;default->1;};
                var hit=mob.planStrike(t,amount,SOURCES[source]);eq(hit!=null,Boolean.parseBoolean(v[7]));
                if(hit!=null)mob.damage(hit,SRC);
                var saved=mob.save(COL).getFirst();
                eq(Float.floatToRawIntBits(mob.views().getFirst().health()),Integer.parseInt(v[4]));
                eq((int)((ShortTag)saved.children().get("HurtTime")).value(),Integer.parseInt(v[5]));
                if(mob.target(1).isPresent()){
                    var probe=mob.planStrike(mob.target(1).orElseThrow(),.125F,HitKind.ORDINARY);
                    boolean noCooldown=Integer.parseInt(v[6])==0;
                    // A prior zero hit permits an excess hit but never a fresh cooldown.
                    eq(probe!=null&&probe.timing().hit()==CombatRules.Hit.FULL,noCooldown);
                }
                count++;
            }
        }eq(count,180);
    }
    private static void actual(Path dir,TicketedStockLevel level,int mode)throws Exception{
        var fs=row("zombie");var effects=new ArrayList<Tag>();var unknown=new Active(Kind.GLOWING,70,0).saved();
        if(mode<3){
            effects.add(new Active(Kind.RESISTANCE,new Details(1,4),List.of(new Details(4,1))).saved());
            if(mode==0)effects.add(unknown); // leave unrelated fields untouched
        }
        if(mode==3)effects.add(new Active(Kind.RESISTANCE,-1,1).saved());
        if(mode==4)effects.add(new Active(Kind.FIRE_RESISTANCE,1,0).saved());
        if(mode==5)effects.add(new Active(Kind.RESISTANCE,new Details(0,4),List.of(new Details(100,3))).saved());
        fs.put("active_effects",new ListTag(10,effects));fs.put("Fire",new ShortTag((short)20));
        boolean fall=mode==1||mode==3;if(fall){fs.remove("NoAI");fs.put("Motion",vec(0,-1,0));fs.put("fall_distance",new DoubleTag(5.875));}
        fs.put("Health",new FloatTag(mode==2?1F:20F));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(fs)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,true);
        owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
        var r=store.read(COL).entities().getFirst().children();var active=MobEffects.readAll(r.get("active_effects"));
        var res=active.stream().filter(e->e.kind()==Kind.RESISTANCE).findFirst().orElse(null);
        if(mode<=2){eq(res.duration(),3);eq(res.amplifier(),1);}
        if(mode==3){eq(res.duration(),-1);eq(res.amplifier(),1);}if(mode>=4)eq(res,null);
        if(mode==0)eq(((ListTag)r.get("active_effects")).elements().contains(unknown),true);
        var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),true);
        // Fire acts before potion expiry, with living timers then aged; the impact follows.
        if(fall){eq(r.get("fall_distance"),new DoubleTag(0));}
        float health=mode==2?1F:mode==3?20F-.6F:20F;
        if(fall)health-=1.2F; // only the excess 2 of the fall's 3, after the fire's raw 1
        eq(reopened.mobViews().getFirst().health(),health);
        eq(r.get("HurtTime"),new ShortTag((short)(mode==4?0:9)));
        if(mode==2){
            var t=reopened.mobTarget(reopened.mobViews().getFirst().entity()).orElseThrow();
            Objects.requireNonNull(reopened.prepareMobStrike(t,4,SRC,new UUID(9,7))).run();reopened.flush(2,()->{});
            var corpse=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),true);
            eq(corpse.mobViews().getFirst().health(),0F);eq(!corpse.orbViews().isEmpty(),true);
            for(int tick=3;tick<=22;tick++)corpse.tick(List.of(COL),tick,2);
            eq(corpse.mobViews().isEmpty(),true);
        }
    }
    private static void lava(Path dir)throws Exception{
        int lava=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:lava"));
        try(var level=ResidentWaterFallTest.level(lava);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var rows=new ArrayList<CompoundTag>();
            // First body overlaps lava across a column of blocks despite dry feet; second is above the liquid surface.
            for(int i=0;i<3;i++){
                var f=row(i==2?"blaze":"zombie");f.put("UUID",LiveItemEntities.uuidTag(new UUID(2,i+1)));
                f.put("Pos",vec(i==0?7.9:8.5,i==1?64.95:64.1,8.5));f.put("Fire",new ShortTag((short)20));
                rows.add(new CompoundTag(f));
            }
            var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,rows,0,()->{});
            var owner=ResidentWaterFallTest.residents(level,store,false);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),false);eq(reopened.mobViews().size(),3);
            for(var mob:store.read(COL).entities()){
                var f=mob.children();int n=(int)EntityUuids.read(f.get("UUID")).getLeastSignificantBits();
                eq(f.get("Health"),new FloatTag(n==2?19:20));eq(f.get("Fire"),new ShortTag((short)(n==3?0:19)));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-resistance");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            vectors(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true));
            for(int mode=0;mode<6;mode++)actual(dir.resolve("case"+mode),level,mode);
            lava(dir.resolve("lava"));
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
