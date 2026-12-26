package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Real held stock passive goal selection/cadence, against extracted native nearest/visibility. */
public final class ResidentTemptGoalTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID MOB=new UUID(158,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static final String[] TYPES={"cow","pig","sheep","mooshroom","chicken","pig"};
    private static final String[] FOOD={"wheat","carrot","wheat","wheat","pitcher_pod","beetroot"};
    private static UUID player(int id){return new UUID(158,id);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(int scenario){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+TYPES[scenario]));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Pos",vec(AT.x(),AT.y(),AT.z()));f.put("Motion",vec(0,0,0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Age",new IntTag(0));
        if(scenario==2)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:tempt_range"),"base",new DoubleTag(4))))));
        if(TYPES[scenario].equals("chicken"))f.put("EggLayTime",new IntTag(6000));
        return new CompoundTag(f);
    }
    private static int bits(String x){return Integer.parseInt(x);}
    private static void observe(LiveItemEntities o,int scenario,int id,String[] input,int at,ResidentHostileSight.Masks masks)throws Exception{
        double x=Double.longBitsToDouble(Long.parseUnsignedLong(input[at]));
        int items=bits(input[at+1]),flags=bits(input[at+2]),armor=bits(input[at+3]);
        var p=new Vec3(x,64,8.5);boolean alive=(flags&2)==0;
        var mode=(flags&1)!=0?Mode.SPECTATOR:(flags&16)!=0?Mode.CREATIVE:Mode.SURVIVAL;
        var b=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,(flags&8)!=0),b);
        var snap=new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),new Angles(0,0),
                profile,p,p,ZERO,0,0,0,false,0,true,false);
        var equipment=new EnumMap<Equipment,Stack>(Equipment.class);
        var armorSlots=List.of(Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD);
        var armorItems=List.of("iron_boots","iron_leggings","iron_chestplate","iron_helmet");
        for(int i=0;i<armor;i++)equipment.put(armorSlots.get(i),new Stack(StockItemData.id("minecraft:"+armorItems.get(i)),1,List.of()));
        if((flags&128)!=0){
            var ref=new StockItemUseData.References(StockItemUseData.Registry.ENTITIES,null,List.of("minecraft:"+TYPES[scenario]));
            var visibility=new StockItemEquipmentData.Visibility(ref,.5F);
            equipment.put(Equipment.HEAD,new Stack(StockItemData.id("minecraft:iron_helmet"),1,
                    List.of(new Change(Component.MOB_VISIBILITY,visibility))));
        }
        var sight=ResidentHostileSight.worn((flags&32)!=0,(flags&64)!=0,equipment,masks);
        int food=(items&1)==0?-1:StockItemData.id("minecraft:"+FOOD[scenario]);
        int stick=(items&2)==0?-1:StockItemData.id("minecraft:carrot_on_a_stick");
        // Alternate main/offhand so both source food observations matter.
        int main=id==100?food:stick,off=id==100?stick:food;
        o.followSnowballs(player(id),id,snap,main,off,sight,null,"observer-"+id,(flags&4)==0);
    }
    private static void body(TicketedStockLevel level,Path dir,int scenario,List<String> rows,ResidentHostileSight.Masks masks,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(scenario)),0,()->{});
        var o=ResidentWaterFallTest.residents(level,disk,true);
        int tick=0;
        for(String line:rows){
            var fields=line.split(":");if(bits(fields[0])!=scenario)continue;
            int t=bits(fields[1]);eq(++tick,t);
            observe(o,scenario,100,fields,2,masks);observe(o,scenario,101,fields,6,masks);
            o.tick(List.of(COL),Map.of(COL,1L),t,2);
            // A held air column provides no standable navigation target.
            // Observe the genuine goal pass, not a synthetic mover or a claim
            // that the wider pathfinder/physical travel implementation is native.
            eq(o.mobViews().getFirst().position(),AT);
            if(old){eq(o.mobViews().getFirst().headYaw(),-90F);return;}
            int wanted=bits(fields[10]);UUID expected=wanted==0?null:player(wanted);
            if(!Objects.equals(o.residentTemptTarget(MOB),expected))throw new AssertionError("scenario "+scenario+" tick "+t+": "+o.residentTemptTarget(MOB)+" != "+expected);
            if(t==1&&(scenario==0||scenario==3||scenario==4||scenario==5))eq(o.mobViews().getFirst().headYaw(),-90F);
        }
        o.flush(tick,()->{});var saved=disk.read(COL).entities().getFirst();
        check(!saved.children().containsKey("TemptGoal")&&!saved.children().containsKey("tempt_calm_down"),"transient goal saved");
        // Reloaded body must begin a fresh selector/timer from its ordinary saved row.
        var again=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),true);
        var first=rows.stream().map(s->s.split(":")).filter(f->bits(f[0])==scenario&&bits(f[1])==1).findFirst().orElseThrow();
        observe(again,scenario,100,first,2,masks);observe(again,scenario,101,first,6,masks);
        again.tick(List.of(COL),Map.of(COL,1L),1,2);
        int wanted=bits(first[10]);eq(again.residentTemptTarget(MOB),wanted==0?null:player(wanted));
    }
    public static void main(String[] args)throws Exception{
        var pinned=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");if(pinned==null)calcite.test.StandaloneSkip.missing("stock registry snapshot");
        var masks=ResidentHostileSight.Masks.read(PinnedVanillaRegistrySnapshot.load(Path.of(pinned)));
        List<String> rows;
        try(var in=Objects.requireNonNull(ResidentTemptGoalTest.class.getResourceAsStream("resident-tempt-goal-0a957126.tsv"));
            var read=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){rows=read.lines().toList();}
        eq(rows.size(),294);Path root=Files.createTempDirectory("resident-tempt-goal");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            boolean old=Arrays.asList(args).contains("--old-owner-probe");
            for(int s=0;s<(old?1:TYPES.length);s++)body(level,root.resolve("case-"+s),s,rows,masks,old);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentTemptGoalTest: 294 native ordinary selector passes (including reduced ticks), six actual physical reopens");
    }
}
