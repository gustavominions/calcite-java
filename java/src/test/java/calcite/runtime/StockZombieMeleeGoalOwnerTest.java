package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native ZombieAttackGoal through the existing stock resident/player/held terrain owners. */
public final class StockZombieMeleeGoalOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,1),PLAYER=new UUID(3171,100);
    private static final Vec3 START=new Vec3(8.5,75,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b,String why){
        if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(20));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("fall_distance",new DoubleTag(0));
        f.put("AbsorptionAmount",new FloatTag(0));f.put("current_impulse_context_reset_grace_time",new IntTag(0));
        f.put("CanPickUpLoot",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("LeftHanded",new ByteTag((byte)0));f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void player(LiveItemEntities owner,Vec3 at){
        var state=new Snapshot(new Physics(at,ZERO,false,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,state);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(calcite.game.BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(calcite.game.BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(calcite.game.BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }
    private static void wall(TicketedStockLevel level,boolean raised)throws Exception{
        var terrain=level.editable(COL).orElseThrow().world();
        int state=raised?VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")):0;
        for(int y=75;y<=77;y++)terrain.setBlock(8,y,10,state);
    }
    private static boolean visible(LiveItemPhysics physics,Vec3 target){
        var hit=physics.traceProjectile(new Vec3(START.x(),START.y()+1.74F,START.z()),
                new Vec3(target.x(),target.y()+1.62F,target.z()));
        return hit==null||hit.missed();
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[0]),startId=Integer.parseInt(first[1]);
        var input=initial();var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var ids=new AtomicInteger(startId-1);var o=owner(level,disk,ids);var ray=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
        var holders=o.loadedColumns();int attacks=0,total=0;boolean previousWall=false;
        for(var s:rows){
            int turn=Integer.parseInt(s[2]),id=Integer.parseInt(s[4]);long time=Long.parseLong(s[3]);String message=mode+"/"+startId+"/"+turn;
            if(id!=ids.get()){
                var previous=disk.read(COL).entities();o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids);attacks=0;
                eq(disk.read(COL).entities(),previous,message+" cold physical input");
            }
            eq(ids.get(),id,message+" constructed identity");
            double range=Double.longBitsToDouble(Long.parseUnsignedLong(s[5]));boolean wall=Boolean.parseBoolean(s[6]);
            if(wall!=previousWall){wall(level,wall);previousWall=wall;}
            var at=new Vec3(8.5,75,8.5+range);eq(visible(ray,at),!wall,message+" actual held ray");
            player(o,at);
            o.tick(List.of(COL),Map.of(COL,1L),time,2);o.flush((int)time,()->{});
            eq(o.mobGoalTarget(ID),Integer.parseInt(s[7])==100?PLAYER:null,message+" actual selected target");
            int struck=Integer.parseInt(s[8]);total+=struck;
            eq(o.mobAttacks().size(),attacks+struck,message+" native strike cadence");
            if(struck!=0){var a=o.mobAttacks().getLast();eq(a.target(),PLAYER,message+" actual peer");eq(a.position(),START,message+" strike source");eq(a.damage(),3F,message+" stock damage");}
            attacks+=struck;
            var goal=o.airborneMeleeView(ID);if(goal==null)throw new AssertionError(message+" missing actual goal owner");
            eq(goal.running(),Boolean.parseBoolean(s[9]),message+" selector running");
            eq(goal.lastCheck(),Long.parseLong(s[10]),message+" world time gate");
            eq(goal.untilAttack(),Integer.parseInt(s[11]),message+" attack cooldown");
            // The broader body's earlier target/idle draws are not a native
            // RNG receipt. The recalc value follows the exact native bound and
            // no-path penalty, but individual random values are not compared.
            if(goal.recalc()!=0&&(goal.recalc()<17||goal.recalc()>25))throw new AssertionError(message+" bad native retry bound "+goal.recalc());
            eq(goal.raiseArm(),Integer.parseInt(s[13]),message+" zombie arm clock");
            eq(goal.aggressive(),Boolean.parseBoolean(s[14]),message+" aggression");
            var live=o.mobViews().getFirst();
            var v=live.velocity();var p=live.position();
            double[] vals={p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(s[15+i]),message+" native feet/delta "+i);
            var saved=new ItemEntityAnvil(root).read(COL).entities().getFirst().children();
            eq(saved.get("Pos"),vec(p),message+" physical position");eq(saved.get("Motion"),vec(v),message+" physical motion");
            eq(saved.get("Health"),new FloatTag(20),message+" no fake damage");
            eq(saved.containsKey("lastCheck")||saved.containsKey("untilAttack"),false,message+" goal stays transient");
            eq(o.loadedColumns(),holders,message+" no new holder");
        }
        eq(previousWall,false,"scenario wall restored");
        var physical=new ItemEntityAnvil(root).read(COL).entities();o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids);
        eq(o.airborneMeleeView(ID),null,"cold transient attack goal resets");
        eq(new ItemEntityAnvil(root).read(COL).entities(),physical,"cold physical body");
        return total;
    }
    private static void control(TicketedStockLevel level,Path root,String kind)throws Exception{
        var f=new LinkedHashMap<String,Tag>(initial().children());
        if(kind.equals("gravity"))f.remove("NoGravity");
        if(kind.equals("moving"))f.put("Motion",vec(new Vec3(.01,0,0)));
        if(kind.equals("attribute"))f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:movement_speed"),"base",new DoubleTag(0))))));
        var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(f));
        if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                "UUID",LiveItemEntities.uuidTag(new UUID(3171,2)),"Pos",vec(new Vec3(10,75,10)))));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,rows,0,()->{});
        var o=owner(level,disk,new AtomicInteger());
        player(o,kind.equals("overlap")?new Vec3(8.5,75,8.7):new Vec3(8.5,75,9.9));
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        eq(o.airborneMeleeView(ID),null,kind+" not admitted to the new path-refusal goal");
        eq(new ItemEntityAnvil(root).read(COL).entities().stream().anyMatch(row->ID.equals(LiveItemEntities.uuid(row.children().get("UUID")))),true,kind+" physical owner stays");
    }
    private static void withdrawal(TicketedStockLevel level,Path root)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial()),0,()->{});
        var o=owner(level,disk,new AtomicInteger());var at=new Vec3(8.5,75,9.9);
        player(o,at);o.tick(List.of(COL),100,2);
        eq(o.mobAttacks().size(),1,"first native strike");
        var terrain=level.editable(COL).orElseThrow().world();
        int web=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:cobweb"));
        terrain.setBlock(8,75,10,web);
        player(o,at);o.tick(List.of(COL),101,2);o.flush(101,()->{});
        eq(o.airborneMeleeView(ID),null,"unproved nearby cell retires exact owner");
        eq(o.mobAttacks().size(),1,"no duplicate strike when falling back");
        terrain.setBlock(8,75,10,0);
        player(o,at);o.tick(List.of(COL),102,2);o.flush(102,()->{});
        eq(o.airborneMeleeView(ID),null,"partially unknown clock never restarts");
        eq(o.mobAttacks().size(),1,"no immediate duplicate after restored geometry");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockZombieMeleeGoalOwnerTest.class.getResourceAsStream("stock-zombie-melee-goal-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,21,"native columns");cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-zombie-melee");int strikes=0,frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                for(var rows:cases.values()){
                    if(args.length>0&&!rows.getFirst()[0].equals(args[0]))continue;
                    strikes+=run(level,root.resolve(rows.getFirst()[0]+"-"+rows.getFirst()[1]),rows);frames+=rows.size();
                }
                if(args.length==0){
                    for(String control:List.of("gravity","moving","attribute","opaque","overlap"))control(level,root.resolve(control),control);
                    withdrawal(level,root.resolve("withdrawal"));
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),10,"native routes");eq(frames,660,"native turns");eq(strikes,32,"native strikes");}
        System.out.println("stock zombie melee goal: "+frames+" physical native frames, "+strikes+" exact real attacks");
    }
}
