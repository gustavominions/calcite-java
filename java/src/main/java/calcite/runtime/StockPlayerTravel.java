package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.util.Objects;
import java.util.function.Consumer;

/** Native ordinary player body_of -> body_back -> moved_from -> inside ->
 * do_tick snap, for a current isolated held standing clear air or
 * ordinary full-cube support path. A due material STEP is a real owner receipt.
 * Player position packets remain the sole client motion authority. */
final class StockPlayerTravel {
    static boolean empty(StockPlayInventoryOwner inventory){
        var inv=inventory.inventory();
        for(int i=0;i<PlayerInventory.MENU_SLOTS;i++)if(inv.menuSlot(i)!=null)return false;
        for(var slot:PlayerInventory.Equipment.values())if(inv.worn(slot)!=null)return false;
        return true;
    }
    // Pinned native MovementStates.friction and LivingFacts.step_sound
    // for ordinary ice-family unit cubes; brick variants do not inherit
    // the raw ice's friction. Every row has speed=1 and bounce=0 and
    // step_on_block_fast STEP_NONE. Brittle/frosted or other shaped ice
    // is not equivalent and must be refused.
    private enum Floor {
        STONE("stone",.6F,"stone"),
        ICE("ice",.98F,"ice"),
        PACKED("packed_ice",.98F,"packed_ice"),
        BLUE("blue_ice",.989F,"blue_ice"),
        BRICKS("packed_ice_bricks",.6F,"packed_ice"),
        CHISELED("chiseled_packed_ice",.6F,"packed_ice");
        final int state;
        final float friction;
        final String sound;
        Floor(String block,float friction,String sound){
            this.state=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates()
                    .decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+block));
            this.friction=friction;this.sound="minecraft:block."+sound+".step";
        }
        private static final Floor[] ROWS=values();
        static Floor of(int state){for(var row:ROWS)if(row.state==state)return row;return null;}
    }
    record Step(Vec3 at,int entity,String sound,float volume,float pitch,boolean includeSelf){
        Step(Vec3 at,int entity,String sound,float volume,float pitch){this(at,entity,sound,volume,pitch,false);}
        Step(Vec3 at,int entity,String sound){this(at,entity,sound,.15F,1F,false);}
    }
    static boolean drawnFloor(int state){return Floor.of(state)!=null||StockPlayerStaticTravel.neutralStone(state);}
    record DrySprint(Turn body,boolean sprint,long sprintRevision,long sprintFlagRevision,boolean wetExit){}
    record Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
                  BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView,Consumer<Step> step,StockPlayerRandom random,LiveFluidCurrents fluids,int drowningType,StockPlayerBubbleColumn.Surface surfaceBubbles){
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView,
               Consumer<Step> step,StockPlayerRandom random,LiveFluidCurrents fluids,int drowningType){
            this(motion,level,items,border,localView,step,random,fluids,drowningType,null);
        }
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,BlockRaycast.Border border,
               Consumer<AuthoritativeMovement.Snapshot> localView,Consumer<Step> step,StockPlayerRandom random,LiveFluidCurrents fluids){
            this(motion,level,items,border,localView,step,random,fluids,-1);
        }
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
               BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView){
            this(motion,level,items,border,localView,null,null,null);
        }
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
               BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView,Consumer<Step> step){
            this(motion,level,items,border,localView,step,null,null);
        }
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
               BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView,Consumer<Step> step,StockPlayerRandom random){
            this(motion,level,items,border,localView,step,random,null);
        }
        StockPlayerWaterTravel.Wet beginWater(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,
                                             boolean priorWet,int air,boolean breathes,int oxygenBonus,float waterEfficiency,boolean dolphinGrace,boolean bubbleResetReady,boolean surfacePresentationReady,java.util.function.IntConsumer baseAir,Runnable afterBase,StockPlayerDrowning drowning)throws java.io.IOException{
            return StockPlayerWaterTravel.begin(this,entity,snapshot,actual,priorWet,air,breathes,oxygenBonus,waterEfficiency,dolphinGrace,bubbleResetReady,surfacePresentationReady,baseAir,afterBase,drowning);
        }
        Source{Objects.requireNonNull(motion);Objects.requireNonNull(level);Objects.requireNonNull(items);
            Objects.requireNonNull(border);Objects.requireNonNull(localView);}
        Turn begin(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual)throws java.io.IOException{
            return beginInitial(entity,snapshot,actual,()->{});
        }
        Turn beginInitial(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,Runnable base)throws java.io.IOException{
            var flat=begin(entity,snapshot,actual,base,null,false,false,false);
            return flat!=null?flat:StockPlayerStaticTravel.begin(this,entity,snapshot,actual,base,null,false,false);
        }
        /** Exact base air recovery of a previously witnessed wet body
         * leaving into this proved dry shell; commit it before body_back
         * and the existing step / temporary view callbacks. */
        Turn begin(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,Runnable dryBase,NativeResidentChunkReads.Plan dryBaseReads)throws java.io.IOException{
            var flat=begin(entity,snapshot,actual,dryBase,dryBaseReads,false,false,false);
            // Recompute the actual base prefix if the flat candidate was
            // refused. Do not inherit any uncommitted flat-body reads.
            if(flat!=null)return flat;
            var reads=StockPlayerWaterTravel.dryExitReads(this,snapshot,actual);
            return reads==null?null:StockPlayerStaticTravel.begin(this,entity,snapshot,actual,dryBase,reads,false,false);
        }
        /** Native accepted command continuation, called only with
         * the actual preceding completed dry/wet source owned by the
         * environment. A wet exit retains the earlier swimming dimensions
         * until update_pose on its real temporary dry body. */
        DrySprint beginDrySprint(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,
                                 Runnable dryBase,boolean priorWet)throws java.io.IOException{
            if(!motion.stockSprintSeen()||random==null||!random.precise()||!motion.knownDryServerEmission()||
                    motion.stockShift()||snapshot.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL)return null;
            var body=begin(entity,snapshot,actual,dryBase,null,true,priorWet,false);
            if(body==null)body=StockPlayerStaticTravel.begin(this,entity,snapshot,actual,dryBase,null,true,priorWet);
            return body==null?null:new DrySprint(body,motion.stockSprintRequested(),motion.stockSprintRevision(),motion.stockSprintFlagRevision(),priorWet);
        }
        /** Only the existing clear-air body; no new collider/landing,
         * water, command, or client movement path. Native fluids/base
         * read the actual held shell before the passive effect settles. */
        Turn beginSlowFall(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,
                           boolean slowFalling,Runnable afterBase)throws java.io.IOException{
            if(!motion.knownDryServerEmission()||motion.stockSprintSeen()||motion.stockShift()||motion.stockSwimPose()
                    ||snapshot.physics().onGround()||snapshot.physics().supportingBlock()!=null
                    ||snapshot.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL)return null;
            var reads=StockPlayerWaterTravel.dryCurrentReads(this,snapshot,actual,null);
            if(reads==null)return null;
            return begin(entity,snapshot,actual,afterBase,reads,false,false,slowFalling);
        }
        /** Known ordinary clear-air after a real lava source. A base
         * fire hurt, where due, has its actual entering event read cut. */
        Turn beginDryFire(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,
                          StockPlayerFireDamage damage,Runnable afterBase)throws java.io.IOException{
            if(!motion.knownDryServerEmission()||motion.stockSprintSeen()||motion.stockShift()||motion.stockSwimPose()
                    ||snapshot.physics().onGround()||snapshot.physics().supportingBlock()!=null
                    ||snapshot.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL)return null;
            var reads=StockPlayerWaterTravel.dryCurrentReads(this,snapshot,actual,null);
            if(reads==null)return null;
            if(damage!=null){
                if(!damage.ready(snapshot.position()))return null;
                damage.appendReads(reads,snapshot.position());
            }
            return begin(entity,snapshot,actual,afterBase,reads,false,false,false);
        }
        private Turn begin(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual,Runnable dryBase,
                           NativeResidentChunkReads.Plan dryBaseReads,boolean sprintSource,boolean wetExit,boolean slowFalling)throws java.io.IOException{
            if(level!=actual||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot))return null;
            var wanted=motion.heldDryServerVector(sprintSource,wetExit);if(wanted==null)return null;
            boolean ground=snapshot.physics().onGround();
            var feet=snapshot.position();
            if(ground&&(feet.y()!=Math.floor(feet.y())||wanted.y()>0))return null;
            // On a genuine wet exit native update_swimming runs first,
            // but update_pose runs after the old body's travel/inside.
            // Prove the full ordinary standing envelope at that dry cut.
            var poseBox=wetExit&&motion.stockSwimPose()?calcite.game.PlayerPose.STANDING.box(feet,1F):snapshot.box();
            var shell=LiveItemEntities.dryCarryShell(poseBox.sweep(wanted.x(),wanted.y(),wanted.z()));
            var column=ChunkPos.containing(snapshot.position().x(),snapshot.position().z());
            if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)
                    ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!border.contains(shell)
                    ||!items.stockPlayerAirTravelEmpty(snapshot.box(),wanted))return null;
            long publication=level.fullResidencyOrder(column);
            var held=level.editable(column).orElse(null);
            if(held==null||publication==0)return null;
            var world=held.world();
            int y0=floor(shell.minY()),y1=floor(shell.maxY());
            if(y0<world.minY()||y1>=world.maxYExclusive())return null;
            // Check all candidate material cells at the same held cut.
            // Mixed ordinary full cubes are allowed: native friction uses
            // the entering support, but the later STEP uses the actual
            // resolved support, not the initial block or the snapped feet.
            int lx=floor(shell.minX()),hx=floor(shell.maxX()),lz=floor(shell.minZ()),hz=floor(shell.maxZ());
            for(int z=lz;z<=hz;z++)for(int y=y0;y<=y1;y++)for(int x=lx;x<=hx;x++){
                int state=world.block(x&15,y,z&15);
                if(ground&&y<feet.y()?Floor.of(state)==null:state!=0)return null;
            }
            var support=snapshot.physics().supportingBlock();
            if(ground&&support!=null&&(support.y()!=feet.y()-1||support.chunk().pack()!=column.pack()
                    ||support.x()<lx||support.x()>hx||support.z()<lz||support.z()>hz))return null;
            Floor entering=ground?Floor.of(world.block((support==null?floor(feet.x()):support.x())&15,
                    floor(feet.y())-1,(support==null?floor(feet.z()):support.z())&15)):Floor.STONE;
            if(entering==null)return null;
            StockPlayerSprintParticle particle=null;
            var reads=dryBaseReads==null?new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k))):dryBaseReads;
            if(sprintSource){
                particle=StockPlayerSprintParticle.plan(this,snapshot,wetExit,reads);
                if(particle==null)return null;
                reads=StockPlayerWaterTravel.dryCurrentReads(this,snapshot,actual,reads);
                if(reads==null)return null;
            }
            var body=motion.prepareHeldDryServerTravel(ground,entering.friction,sprintSource,wetExit,slowFalling);
            if(body==null)return null;
            Floor stepped=null;
            if(body.stepped()){
                if(step==null||!items.stockPlayerStepEmpty(body.end())){body.close();return null;}
                var endSupport=body.endSupport();var end=body.end();
                int bx=endSupport==null?floor(end.x()):endSupport.x(),bz=endSupport==null?floor(end.z()):endSupport.z();
                if(bx<lx||bx>hx||bz<lz||bz>hz||endSupport!=null&&endSupport.y()!=feet.y()-1){body.close();return null;}
                stepped=Floor.of(world.block(bx&15,floor(end.y())-1,bz&15));
                if(stepped==null){body.close();return null;}
            }
            // Friction/climb, actual collision/effect, and standing read
            // precede the native STEP event and subsequent current read.
            var at=new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z()));reads.load(at);
            if(body.stepped()){
                int x=floor(body.end().x()),z=floor(body.end().z());
                for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
                    reads.peek(new BlockPos(cx<<4,0,cz<<4));
                reads.load(at);
            }
            if(level.fullResidencyOrder(column)!=publication||!level.acceptResidentReads(reads)){body.close();return null;}
            Turn turn=null;
            try{
                // Particle draws from the current private owner, not a
                // fresh seed, body copy, or the independent level sound
                // stream. Its body has not yet been lent.
                if(particle!=null)particle.consume(random);
                dryBase.run();
                try(var bodyRandom=random!=null&&random.available()?random.lendBody():null){
                    body.bodyBack();
                    if(bodyRandom!=null)bodyRandom.bodyBack();
                }
                turn=new Turn(this,body,entity);
                if(!snapshot.position().equals(motion.snapshot().position()))turn.publishView();
                if(stepped!=null)step.accept(new Step(body.end(),entity,stepped.sound));
                return turn;
            }catch(RuntimeException failure){
                if(turn!=null)turn.close();else body.close();
                if(sprintSource)random.unproved();
                throw failure;
            }
        }
    }
    static final class Turn implements AutoCloseable{
        private final Source source;
        private final AuthoritativeMovement.DryServerTravel body;
        private final int entity;
        private final Vec3 shapeAsked;
        private final LiveFluidCurrents shapeWater;
        private boolean closed;
        Turn(Source source,AuthoritativeMovement.DryServerTravel body,int entity){this(source,body,entity,null);}
        Turn(Source source,AuthoritativeMovement.DryServerTravel body,int entity,Vec3 shapeAsked){
            this(source,body,entity,shapeAsked,null);
        }
        Turn(Source source,AuthoritativeMovement.DryServerTravel body,int entity,Vec3 shapeAsked,LiveFluidCurrents shapeWater){
            this.source=source;this.body=body;this.entity=entity;this.shapeAsked=shapeAsked;this.shapeWater=shapeWater;
        }
        Vec3 shapeAsked(){return shapeAsked;}
        LiveFluidCurrents shapeWater(){return shapeWater;}
        AuthoritativeMovement.Snapshot snapshot(){return source.motion.snapshot();}
        void publishView(){
            var state=snapshot();source.level.moved(entity,state);source.localView.accept(state);
        }
        void finishWaterPose(){body.finishWaterPose();}
        void finishBubbleContact(StockPlayerBubbleColumn.Contact contact){body.finishBubbleColumnContact(contact.drag(),contact.above());}
        @Override public void close(){
            if(closed)throw new IllegalStateException("player travel already returned");
            closed=true;var was=snapshot().position();body.close();
            if(!was.equals(snapshot().position()))publishView();
        }
    }
    private static int floor(double x){return (int)Math.floor(x);}
}
