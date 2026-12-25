package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.FlowingFluid.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** CAL-3051 player_alive: the block walk must not start after a lethal vitals effect. */
public final class DeadPlayerInsideGateTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),FROM=new Vec3(8.5,66,8.5);
    private static final int WATER=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static AuthoritativeMovement movement(){
        var owner=new AuthoritativeMovement(new AuthoritativeMovement.World(){
            public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot m,Vec3 d,boolean ground){throw new AssertionError();}
            public boolean boxFree(AuthoritativeMovement.Snapshot m,Aabb b){throw new AssertionError();}
            public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot m,Aabb b,Vec3 v){throw new AssertionError();}
            public boolean noBlocksAround(AuthoritativeMovement.Snapshot m){throw new AssertionError();}
        },AT,new AuthoritativeMovement.Angles(0,0));
        owner.markLoaded();return owner;
    }
    private static final class Cells implements FluidCurrents.Blocks {
        final TicketedStockLevel level;
        int reads;
        Cells(TicketedStockLevel level){this.level=level;}
        public int emptyFluid(){return 0;}
        public int state(BlockPos p){reads++;return level.block(p).orElse(0);}
        public Liquid fluid(int s){return new Liquid(s==WATER?1:0,s==WATER?8:0,false);}
        public boolean loaded(int x,int z,int y){reads++;return level.loadedColumn(x,z);}
        public boolean hasFluidSections(int x,int z,int from,int to){throw new AssertionError("not used in fall_on_way");}
        public boolean water(int f){return f==1;}
        public boolean lava(int f){return false;}
        public boolean swimmable(int f){return f==1;}
        public boolean fluidFlowBlocker(int s){return false;}
        public boolean ice(int s){return false;}
        public boolean sturdy(int s,BlockPos p,Direction face){return false;}
    }
    private static CompoundTag saved(boolean lethal){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Health",new FloatTag(lethal?1:20));
        fields.put("Air",new ShortTag((short)200));
        fields.put("Fire",new ShortTag((short)3));
        fields.put("fall_distance",new DoubleTag(4.25));
        if(lethal)fields.put("active_effects",new ListTag(10,List.of(new MobEffects.Active(MobEffects.Kind.WITHER,40,0).saved())));
        return new CompoundTag(fields);
    }
    public static void main(String[] args)throws Exception{
        var movement=movement();
        var inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.ingress().attach();
        var vitals=new StockPlayVitals(saved(true));
        // This is the real vitals turn, which may kill before PreparedWorldPlay
        // has settled the movement profile's alive flag.
        vitals.tick(2,false);
        eq(vitals.health(),0F);
        var stale=movement.snapshot();
        if(!stale.loaded()||stale.awaitingTeleport()||!stale.profile().body().alive())
            throw new AssertionError("fixture did not retain the pre-death movement snapshot");
        try(var level=ResidentWaterFallTest.level(WATER);var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            var cells=new Cells(level);
            var before=vitals.snapshot().children();
            // Optional directed baseline probe isolates the tick gate from the move gate.
            if(args.length==0||!args[0].equals("tick-only")){
                eq(vitals.environmentMove(1,stale,FROM,level,cells,inventory),List.of());
                eq(cells.reads,0);eq(vitals.snapshot().children().get("fall_distance"),before.get("fall_distance"));
            }
            var emitted=vitals.environmentTick(1,stale,level,inventory,p->{throw new AssertionError("dead tracking packet");});
            var after=vitals.snapshot().children();
            eq(after.get("Air"),before.get("Air"));eq(after.get("Fire"),before.get("Fire"));
            eq(emitted,List.of());eq(after.get("fall_distance"),new DoubleTag(0));
            // A withheld level is a sentinel proving that the block sampler
            // is never reached, even though the movement body is still alive.
            eq(vitals.environmentTick(1,stale,null,inventory,p->{throw new AssertionError();}),List.of());

            // The same loaded live player still samples the descent and actual
            // water endpoint; do not remove the living path to fix its death gate.
            var living=new StockPlayVitals(saved(false));
            living.environmentMove(1,stale,FROM,level,cells,inventory);
            if(cells.reads==0)throw new AssertionError("living movement did not sample its way");
            living.environmentTick(1,stale,level,inventory,p->{});
            eq(living.status().air(),204);
            eq(living.snapshot().children().get("Fire"),new ShortTag((short)0));

            // The already-settled movement flag remains a second independent gate.
            movement.die();var settled=movement.snapshot();int last=cells.reads;
            eq(living.environmentMove(1,settled,FROM,level,cells,inventory),List.of());
            eq(cells.reads,last);
            eq(living.environmentTick(1,settled,null,inventory,p->{throw new AssertionError();}),List.of());
        }
        System.out.println("CAL-3051: lethal Wither in actual vitals turn, stale loaded movement snapshot, zero dead block reads/air/fire changes; living control and settled movement flag retained");
    }
}
