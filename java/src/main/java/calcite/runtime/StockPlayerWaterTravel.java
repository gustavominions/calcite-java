package calcite.runtime;

import calcite.game.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.function.IntConsumer;

/** Native player_fluids -> update_swimming -> player base air -> ordinary
 * Living.travel_in_water -> body_back/STEP/inside/pose/snap, for a continuously
 * witnessed already held on-foot player. Active sprint uses the actual
 * previous dry/wet body and accepted existing commands. No first-tick or
 * prior swim state guess, lateral/ledge contact, or new receiver authority. */
final class StockPlayerWaterTravel {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=REG.blockTypeId("minecraft:water"),
            STONE=REG.blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
    record Wet(StockPlayerTravel.Turn body,boolean sprint,boolean swimming,long sprintRevision,long sprintFlagRevision,StockPlayerBubbleColumn.Cut bubbles,StockPlayerBubbleColumn.Presentation presentation){}
    static boolean water(int state){return state>0&&state<REG.blockStates().size()&&REG.blockType(state)==WATER;}
    private static int floor(double x){return (int)Math.floor(x);}
    private static void eventReads(NativeResidentChunkReads.Plan plan,Vec3 p){
        int x=floor(p.x()),z=floor(p.z());
        for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
            plan.peek(new BlockPos(cx<<4,0,cz<<4));
    }
    private static float speed(Vec3 v){
        return (float)Math.sqrt(v.x()*v.x()*(double).2F+v.y()*v.y()+v.z()*v.z()*(double).2F);
    }
    static Wet begin(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot snapshot,
            TicketedStockLevel level,boolean priorWet,int air,boolean breathes,int oxygenBonus,float waterEfficiency,boolean dolphinGrace,boolean bubbleResetReady,boolean surfacePresentationReady,IntConsumer baseAir,Runnable afterBase,StockPlayerDrowning drowning)throws IOException{
        var ordinary=begin(source,entity,snapshot,level,priorWet,air,breathes,oxygenBonus,waterEfficiency,dolphinGrace,bubbleResetReady,surfacePresentationReady,baseAir,afterBase,drowning,false);
        return ordinary!=null?ordinary:begin(source,entity,snapshot,level,priorWet,air,breathes,oxygenBonus,waterEfficiency,dolphinGrace,bubbleResetReady,surfacePresentationReady,baseAir,afterBase,drowning,true);
    }
    private static Wet begin(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot snapshot,
            TicketedStockLevel level,boolean priorWet,int air,boolean breathes,int oxygenBonus,float waterEfficiency,boolean dolphinGrace,boolean bubbleResetReady,boolean surfacePresentationReady,IntConsumer baseAir,Runnable afterBase,StockPlayerDrowning drowning,boolean shaped)throws IOException{
        var motion=source.motion();var random=source.random();var delegate=source.fluids();
        if(source.level()!=level||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot)
                ||random==null||!random.precise()||delegate==null||!delegate.ownedBy(level)
                ||air< -19||air>300||motion.stockShift()||!priorWet&&motion.stockSwimPose()||motion.stockSprintSeen()&&snapshot.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL
                ||motion.heldWaterServerVector(snapshot.physics().velocity(),false,false)==null)return null;
        var feet=snapshot.position();var column=ChunkPos.containing(feet.x(),feet.z());
        long publication=level.fullResidencyOrder(column);var held=level.editable(column).orElse(null);
        if(held==null||publication==0)return null;
        var world=held.world();var box=snapshot.box();
        var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        // The actual previous dry/wet owner decides whether the particle
        // query happens before this current fluid peek. Its cursor must
        // be consumed before SPLASH and before the body random loan.
        var particle=StockPlayerSprintParticle.plan(source,snapshot,priorWet,plan);
        if(particle==null)return null;
        var reads=new Reads(level,delegate,plan,column,false,shaped,bubbleResetReady&&!shaped);
        var pose=snapshot.profile().body().pose();
        double eye=feet.y()+pose.eyeHeight(snapshot.profile().body().scale());
        var fluid=FluidCurrents.at(reads,box,false,new FluidCurrents.Eyes(floor(feet.x()),eye,floor(feet.z())));
        if(!reads.valid||!(fluid.waterDepth()>0)||fluid.lavaDepth()>0||fluid.lavaEyes()||!fluid.swimmable()
                ||fluid.waterEyes()!=fluid.swimmableEyes())return null;
        var eyeAt=new BlockPos(floor(feet.x()),floor(eye),floor(feet.z()));
        int eyeState=level.block(eyeAt).orElse(-1);
        // Player base air explicitly excludes the actual bubble eye
        // block, independently of the water/swimmable sample.
        boolean breathWater=fluid.waterEyes()&&!StockPlayerBubbleColumn.bubble(delegate,eyeState);
        boolean oxygenDraw=breathWater&&!breathes&&oxygenBonus>0;
        // Only the possible boundary needs a nonmutating look ahead.
        // It must see precisely the sprint particle and splash prefix
        // of the real private cursor; no draw from the live player yet.
        boolean boundary=breathWater&&!breathes&&air==-19;
        if(boundary&&oxygenDraw){
            var probe=calcite.world.WorldgenRandom.Legacy.fromState(random.snapshot());
            particle.consume(probe);
            if(!priorWet){probe.nextFloat();probe.nextFloat();int n=(int)Math.ceil(1F+pose.width(1F)*20F);for(int i=0;i<n*5;i++)probe.nextDouble();}
            boundary=probe.nextDouble()<1.0/(oxygenBonus+1.0);
        }
        if(boundary&&drowning==null)return null;
        // Flag onset uses the entering eye/body, retention uses
        // in_swimmable at the current actual cut.
        boolean sprint=motion.stockSprintRequested();
        boolean swimming=sprint&&(motion.stockSwimPose()?fluid.swimmable():
                fluid.swimmableEyes()&&reads.inWater(reads.state(new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z())))));
        boolean fluidAbove=false;
        if(swimming){
            double look=(double)-AuthoritativeMovement.tableSin((double)(snapshot.facing().pitch()*0.017453292F));
            if(look>0)fluidAbove=reads.inWater(reads.state(new BlockPos(floor(feet.x()),floor(feet.y()+1.0-.1),floor(feet.z()))));
        }
        if(!reads.valid)return null;
        // Native player current is its mean, never the mob normalization.
        var initial=snapshot.physics().velocity();
        var pushed=fluid.waterCurrent().push(.014,true,initial);
        var wanted=motion.heldWaterServerVector(pushed,swimming,fluidAbove);if(wanted==null)return null;
        // Pose changes happen at the final temporary feet. When the old
        // pose is short, prove the ordinary standing box there too; no
        // guessed low-ceiling/crouch fallback or change to collision gates.
        var poseBox=motion.stockSwimPose()?PlayerPose.STANDING.box(feet,1F):box;
        var shell=LiveItemEntities.dryCarryShell(poseBox.sweep(wanted.x(),wanted.y(),wanted.z()));
        if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)
                ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!source.border().contains(shell)
                ||!source.items().stockPlayerAirTravelEmpty(shaped?poseBox:box,wanted))return null;
        int y0=floor(shell.minY()),y1=floor(shell.maxY());
        if(y0<world.minY()||y1>=world.maxYExclusive())return null;
        AuthoritativeMovement.DryServerTravel body;
        boolean possibleBubble=false;
        AuthoritativeMovement.StaticWaterTravel partial=null;
        if(shaped){
            partial=StockPlayerWetGeometry.prepare(motion,delegate,world,column,shell,box,wanted,pushed,swimming,fluidAbove,waterEfficiency,dolphinGrace);
            if(partial==null)return null;
            body=partial.body();
        }else{
            double bottom=Math.min(feet.y(),feet.y()+wanted.y());
            // A single uniform, physical plain stone top under the entire
            // ordered shell is the only newly admitted contact geometry.
            // The existing actual collider must agree with its full-cube clip.
            int top=floor(feet.y());
            int x0=floor(shell.minX()),x1=floor(shell.maxX()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
            boolean floor=top-1>=y0;
            for(int z=z0;floor&&z<=z1;z++)for(int x=x0;floor&&x<=x1;x++)
                floor=world.block(x&15,top-1,z&15)==STONE;
            final Integer supportTop=floor?top:null;
            double safeBottom=floor?Math.max(bottom,top):bottom;
            for(int z=z0;z<=z1;z++)
                for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
                    int state=world.block(x&15,y,z&15);
                    boolean bubble=StockPlayerBubbleColumn.bubble(delegate,state);
                    if(state!=0&&!water(state)&&!(state==STONE&&y+1.0<=safeBottom)&&!(reads.bubbles&&bubble))return null;
                    possibleBubble|=bubble;
                }
            body=motion.prepareHeldWaterServerTravel(pushed,swimming,fluidAbove,waterEfficiency,dolphinGrace,supportTop,p->{
                if(p.chunk().pack()!=column.pack()||p.x()<x0||p.x()>x1||p.y()<y0||p.y()>y1||p.z()<z0||p.z()>z1)
                    return AuthoritativeMovement.WaterStanding.UNPROVED;
                int state=world.block(p.x()&15,p.y(),p.z()&15);
                if(state==0)return AuthoritativeMovement.WaterStanding.AIR;
                if(water(state)||reads.bubbles&&StockPlayerBubbleColumn.bubble(delegate,state))return AuthoritativeMovement.WaterStanding.WATER;
                return state==STONE?AuthoritativeMovement.WaterStanding.STONE:AuthoritativeMovement.WaterStanding.UNPROVED;
            });
        }
        if(body==null)return null;
        boolean splash=!priorWet,swim=body.stepped(),audible=partial==null?swim:partial.audible();
        if(boundary&&!drowning.ready()||splash&&(source.step()==null||!source.items().stockPlayerStepEmpty(feet))||
                swim&&(source.step()==null||!source.items().stockPlayerStepEmpty(body.end()))){
            body.close();return null;
        }
        if(splash)eventReads(plan,feet);
        // player_base_hurts in_wall/actual eye, then travel's collider,
        // standing and optional SWIM post, slow_by_block and inside.
        var at=new BlockPos(floor(feet.x()),floor(eye),floor(feet.z()));plan.load(at);
        if(boundary&&drowning.postsDamage()){eventReads(plan,feet);plan.load(at);}
        if(swim){eventReads(plan,body.end());plan.load(at);}
        StockPlayerBubbleColumn.Cut bubbles=null;
        StockPlayerBubbleColumn.Presentation presentation=null;
        if(possibleBubble){
            // All actual contacts, their order and above fluid are
            // certified before committing base/body or consuming draws.
            // No grounded, partial-collider or observer cut.
            if(!reads.bubbles||snapshot.physics().onGround()||body.endSupport()!=null){body.close();return null;}
            // Keep the earlier unrelated queued effect and drowning
            // boundary outside this exact heard prefix. Its own splash
            // and swim can now be prepared and flushed at their actual
            // native cut, with passive effect notices between them.
            var surface=surfacePresentationReady&&!boundary?source.surfaceBubbles():null;
            bubbles=StockPlayerBubbleColumn.prepare(level,delegate,world,column,feet,body.end(),wanted,pose,plan,surface);
            if(bubbles==null){body.close();return null;}
            if(bubbles.hasSurface()){
                presentation=bubbles.surface().begin(level,splash||audible);
                if(presentation==null){body.close();return null;}
            }
        }
        if(level.fullResidencyOrder(column)!=publication||!level.acceptResidentReads(plan)){body.close();return null;}

        StockPlayerTravel.Turn turn=null;
        try{
            particle.consume(random);
            if(splash){
                float volume=Math.min(1F,speed(initial)*.2F);
                float pitch=1F+(random.nextFloat()-random.nextFloat())*.4F;
                int n=(int)Math.ceil(1F+pose.width(1F)*20F);
                for(int i=0;i<n*5;i++)random.nextDouble();
                var sp=new StockPlayerTravel.Step(feet,entity,
                        volume<.25F?"minecraft:entity.player.splash":"minecraft:entity.player.splash.high_speed",volume,pitch);
                if(presentation!=null)presentation.stage(sp);else source.step().accept(sp);
            }
            int nextAir=breathWater&&!breathes?air-1:Math.min(300,air+4);
            if(oxygenDraw&&random.nextDouble()>=1.0/(oxygenBonus+1.0))nextAir=air;
            if(boundary!=(nextAir<=-20))throw new IllegalStateException("stale stock respiration chance");
            if(boundary)drowning.apply();else baseAir.accept(nextAir);
            afterBase.run();
            StockPlayerTravel.Step sound=null;
            try(var bodyRandom=random.lendBody()){
                if(audible){
                    float volume=Math.min(1F,speed(body.emissionVelocity())*.35F);
                    float pitch=1F+(bodyRandom.nextFloat()-bodyRandom.nextFloat())*.4F;
                    sound=new StockPlayerTravel.Step(body.end(),entity,"minecraft:entity.player.swim",volume,pitch);
                }
                body.bodyBack();
                bodyRandom.bodyBack();
            }
            turn=partial==null?new StockPlayerTravel.Turn(source,body,entity):
                    new StockPlayerTravel.Turn(source,body,entity,partial.asked(),delegate);
            if(!feet.equals(motion.snapshot().position()))turn.publishView();
            if(sound!=null){
                if(presentation!=null)presentation.stage(sound);else source.step().accept(sound);
                // Native Player.playStepSound in water: its swim first,
                // then block's muffled step; only one STEP post after both.
                if(body.wetStoneStep()){
                    var step=new StockPlayerTravel.Step(body.end(),entity,"minecraft:block.stone.step",.05F,.8F);
                    if(presentation!=null)presentation.stage(step);else source.step().accept(step);
                }
            }
            // Native movement/step path calls play_steps and
            // post_player_events, both before the inside surface.
            // A genuinely stayed body waits until its Level.bubbles.
            if(presentation!=null&&(!feet.equals(motion.snapshot().position())||sound!=null))presentation.flush();
            return new Wet(turn,sprint,swimming,motion.stockSprintRevision(),motion.stockSprintFlagRevision(),bubbles,presentation);
        }catch(RuntimeException failure){
            if(turn!=null)turn.close();else body.close();
            random.unproved();throw failure;
        }
    }

    /** Native player_fluids first peeks the actual sections even when
     * the preceding wet body has just left all fluid. Carry that real
     * read prefix into the dry body instead of introducing a FULL load
     * on its first block read. No receipt from an unknown/foreign cut. */
    static NativeResidentChunkReads.Plan dryExitReads(StockPlayerTravel.Source source,
            AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel level){
        return dryCurrentReads(source,snapshot,level,null);
    }
    /** A proved dry sprint's native particle query precedes this base
     * fluid peek. Accept its actual preflight prefix in one read plan. */
    static NativeResidentChunkReads.Plan dryCurrentReads(StockPlayerTravel.Source source,
            AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel level,NativeResidentChunkReads.Plan prefix){
        var motion=source.motion();var delegate=source.fluids();var random=source.random();
        if(source.level()!=level||!motion.snapshot().equals(snapshot)||delegate==null||!delegate.ownedBy(level)
                ||random==null||!random.precise()||!motion.knownDryServerEmission())return null;
        var feet=snapshot.position();var column=ChunkPos.containing(feet.x(),feet.z());
        var plan=prefix==null?new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k))):prefix;
        var reads=new Reads(level,delegate,plan,column,true);
        var pose=snapshot.profile().body().pose();
        double eye=feet.y()+pose.eyeHeight(snapshot.profile().body().scale());
        var fluid=FluidCurrents.at(reads,snapshot.box(),false,new FluidCurrents.Eyes(floor(feet.x()),eye,floor(feet.z())));
        return reads.valid&&!fluid.any()&&!fluid.waterEyes()&&!fluid.lavaEyes()&&!fluid.swimmableEyes()?plan:null;
    }

    /** Source-native ordered fluid facts from exactly the current held
     * column, adjacent geometry and ordinary water states only. */
    private static final class Reads implements FluidCurrents.Blocks{
        final TicketedStockLevel level;final LiveFluidCurrents source;final NativeResidentChunkReads.Plan plan;final ChunkPos column;
        boolean valid=true;
        final boolean dryStatic,wetStatic,bubbles;
        Reads(TicketedStockLevel level,LiveFluidCurrents source,NativeResidentChunkReads.Plan plan,ChunkPos column,boolean dryStatic){
            this(level,source,plan,column,dryStatic,false,false);
        }
        Reads(TicketedStockLevel level,LiveFluidCurrents source,NativeResidentChunkReads.Plan plan,ChunkPos column,boolean dryStatic,boolean wetStatic,boolean bubbles){
            this.level=level;this.source=source;this.plan=plan;this.column=column;this.dryStatic=dryStatic;this.wetStatic=wetStatic;this.bubbles=bubbles;
        }
        boolean inWater(int state){return StockPlayerWaterTravel.water(state)||bubbles&&StockPlayerBubbleColumn.bubble(source,state)||wetStatic&&StockPlayerWetGeometry.wetStone(source,state);}
        @Override public int state(BlockPos p){
            var state=level.block(p);
            if(state.isEmpty()||p.chunk().pack()!=column.pack()){valid=false;return 0;}
            int s=state.getAsInt();if(s!=0&&s!=STONE&&!StockPlayerWaterTravel.water(s)&&
                    !((dryStatic||wetStatic)&&StockPlayerStaticTravel.drawnStone(s))&&
                    !(wetStatic&&StockPlayerWetGeometry.wetStone(source,s))&&!(bubbles&&StockPlayerBubbleColumn.bubble(source,s)))valid=false;
            plan.load(p);return s;
        }
        @Override public boolean loaded(int x,int z,int y){
            boolean ok=column.equals(new ChunkPos(x,z))&&level.fullResidencyOrder(column)!=0&&source.loaded(x,z,y);
            if(ok)plan.peek(new BlockPos(x<<4,y,z<<4));else valid=false;return ok;
        }
        @Override public boolean hasFluidSections(int x,int z,int y0,int y1){return source.hasFluidSections(x,z,y0,y1);}
        @Override public int emptyFluid(){return source.emptyFluid();}
        @Override public FlowingFluid.Liquid fluid(int s){return source.fluid(s);}
        @Override public boolean water(int f){return source.water(f);}
        @Override public boolean lava(int f){return source.lava(f);}
        @Override public boolean swimmable(int f){return source.swimmable(f);}
        @Override public boolean fluidFlowBlocker(int s){return source.fluidFlowBlocker(s);}
        @Override public boolean ice(int s){return source.ice(s);}
        @Override public boolean sturdy(int s,BlockPos p,FlowingFluid.Direction d){return source.sturdy(s,p,d);}
    }
}
