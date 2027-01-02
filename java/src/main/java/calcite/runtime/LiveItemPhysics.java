package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.BodyKinematics;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ShapeCollision;
import calcite.game.SheepGrazing;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Loose-item collision and fluid observations from the ticketed dimension. */
public final class LiveItemPhysics implements LiveItemEntities.World, calcite.game.ExperienceOrb.World {
    private final TicketedStockLevel level;
    private final MovementShapeCatalog shapes;
    private final int minY,maxY;
    private calcite.game.FluidCurrents.Blocks residentFluids;
    private final LivePlayWorld grazingEdits;
    private final java.util.function.BooleanSupplier mobGriefing,mobDrops;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    public LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY){
        this(level,shapes,minY,maxY,null,false,true);
    }
    LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY,
                    LivePlayWorld grazingEdits,boolean mobGriefing,boolean mobDrops){
        this(level,shapes,minY,maxY,grazingEdits,()->mobGriefing,()->mobDrops);
    }
    LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY,
                    LivePlayWorld grazingEdits,java.util.function.BooleanSupplier mobGriefing,
                    java.util.function.BooleanSupplier mobDrops){
        this.level=Objects.requireNonNull(level);this.shapes=Objects.requireNonNull(shapes);
        if(minY>=maxY)throw new IllegalArgumentException("invalid dimension bounds");
        this.minY=minY;this.maxY=maxY;
        if(grazingEdits!=null)grazingEdits.lids.clearance(this::clearSpawnBox);
        this.grazingEdits=grazingEdits;this.mobGriefing=Objects.requireNonNull(mobGriefing);
        this.mobDrops=Objects.requireNonNull(mobDrops);
    }
    @Override public long itemSourceGameTime(){return level.itemSourceGameTime();}
    @Override public int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier){
        return landingDamage(body,feet,moved,distance,safe,multiplier,java.util.function.DoubleUnaryOperator.identity());
    }
    @Override public int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier,
                                       java.util.function.DoubleUnaryOperator effective){
        var here=ChunkPos.containing(feet.x(),feet.z());
        var before=ChunkPos.containing(feet.x()-moved.x(),feet.z()-moved.z());
        boolean missingSolid=!here.equals(before)||!available(here);
        var support=calcite.game.BodyKinematics.support(probe->blocks(probe,missingSolid),body,feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        return StockLanding.damage(level.block(on).orElse(0),shapes,distance,safe,multiplier,effective);
    }
    private static final int HONEY=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:honey_block"));
    private static final int FARMLAND=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:farmland");
    private sealed interface BodyPost permits GroundLanding,ProjectileShoot,ItemBounce,ResidentDamagePost,OreStepPost {}
    record GroundLanding(java.util.UUID source,Vec3 feet,int supportState,float height,String event) implements BodyPost {
        GroundLanding(java.util.UUID source,Vec3 feet,int supportState,float height){this(source,feet,supportState,height,"minecraft:hit_ground");}
    }
    record ProjectileShoot(java.util.UUID owner,Vec3 feet) implements BodyPost {}
    record ResidentDamagePost(java.util.UUID source,Vec3 feet) implements BodyPost {}
    private record OreStepPost(java.util.UUID source,BlockPos ore) implements BodyPost {}
    private java.util.function.Consumer<ResidentDamagePost> residentDamagePost;
    void nativeResidentDamagePosts(java.util.function.Consumer<ResidentDamagePost> sink){residentDamagePost=Objects.requireNonNull(sink);}
    record ItemBounce(java.util.UUID source,Vec3 feet) implements BodyPost {}
    private java.util.function.Consumer<GroundLanding> groundPost;
    private java.util.function.Consumer<ResidentIdleAmbient.Sound> projectileSplashSound;
    void nativeProjectileSplashSound(java.util.function.Consumer<ResidentIdleAmbient.Sound> sink){projectileSplashSound=Objects.requireNonNull(sink);}
    private java.util.function.Predicate<Vec3> slimeEventReceiver;
    void nativeSlimeReceiver(java.util.function.Predicate<Vec3> witness){slimeEventReceiver=Objects.requireNonNull(witness);}
    private java.util.function.Consumer<ProjectileShoot> projectilePost;
    private java.util.function.Consumer<ItemBounce> bouncePost;
    // Only the exact actual small-item Move can consume this contact.
    // It is never a persistent position or support cache.
    private record ItemSlimeContact(LiveItemEntities.Move move,Vec3 from,Vec3 wanted,BlockPos effect,boolean bounced){}
    private ItemSlimeContact itemSlimeContact;
    private boolean itemBounceIssued;
    private java.util.UUID itemSlimeGroundSource;
    private Vec3 itemSlimeGroundFeet;
    private record ItemShelfContact(LiveItemEntities.Move move,Vec3 from,Vec3 wanted,BlockPos effect,int state,boolean bounced){}
    private ItemShelfContact itemShelfContact;
    private java.util.UUID itemShelfGroundSource;
    private Vec3 itemShelfGroundFeet;
    private final java.util.ArrayDeque<BodyPost> bodyReceipts=new java.util.ArrayDeque<>();
    void nativeGroundPosts(java.util.function.Consumer<GroundLanding> sink){groundPost=Objects.requireNonNull(sink);}
    void nativeProjectilePosts(java.util.function.Consumer<ProjectileShoot> sink){projectilePost=Objects.requireNonNull(sink);}
    void nativeBouncePosts(java.util.function.Consumer<ItemBounce> sink){bouncePost=Objects.requireNonNull(sink);}
    private void eventNowReads(NativeResidentChunkReads.Plan plan,Vec3 feet){
        int x=floor(feet.x()),z=floor(feet.z());
        // Native post_chunk_reads x then z, getChunkNow: a missing FULL
        // neither occupies a cache slot nor acquires a ticket.
        for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++){
            if(level.fullResidencyOrder(new ChunkPos(cx,cz))!=0)plan.peek(new BlockPos(cx*16,0,cz*16));
        }
    }
    @Override public void askNativeProjectileShoot(java.util.UUID owner,Vec3 feet,float width,float height){
        // The existing headless dry projectile owner is sufficient to
        // observe Projectile.tick's first event and its following base
        // fluid observation. Unproved player spectator/sneaking or wet
        // source state is not fabricated.
        if(projectilePost==null||!headlessFrameAudienceFree()||!(residentFluids instanceof LiveFluidCurrents)
                ||!available(ChunkPos.containing(feet.x(),feet.z())))return;
        var plan=residentReadPlan();
        eventNowReads(plan,feet);
        var fluids=residentReadPlan();
        if(!baseBodyReads(fluids,feet,width,height,0,false))return;
        plan.append(fluids);
        if(level.acceptResidentReads(plan))bodyReceipts.addLast(new ProjectileShoot(owner,feet));
    }
    /** Source-native ordinary projectile base fluid query on a canonical
     * seeded ownerless saved projectile. The same live fluid owner resolves
     * actual immersion and current; its real ordered reads are captured
     * before the splash dispatcher asks the surrounding FULL chunks. */
    @Override public LiveItemEntities.NativeProjectileFluid nativeProjectileFluid(java.util.UUID source,Vec3 at,Vec3 velocity,float width,float height,float eyes,boolean wasWet,
            boolean first,boolean silent,calcite.world.WorldgenRandom.Legacy random){
        return ordinaryStockFluid(source,at,velocity,width,height,eyes,wasWet,first,silent,random,false,true,false,0,false);
    }
    @Override public LiveItemEntities.NativeProjectileFluid nativeNoAiBreathingFluid(java.util.UUID source,Vec3 at,Vec3 velocity,
            float width,float height,float eyes,boolean wasWet,boolean first,boolean silent,calcite.world.WorldgenRandom.Legacy random,boolean mayDrown,boolean grounded,double fall){
        return ordinaryStockFluid(source,at,velocity,width,height,eyes,wasWet,first,silent,random,true,mayDrown,grounded,fall,false);
    }
    @Override public LiveItemEntities.NativeProjectileFluid nativeNoAiWaterEntry(java.util.UUID source,Vec3 at,Vec3 velocity,
            float width,float height,float eyes,boolean first,boolean silent,calcite.world.WorldgenRandom.Legacy random,boolean mayDrown,double fall){
        return ordinaryStockFluid(source,at,velocity,width,height,eyes,false,first,silent,random,true,mayDrown,false,fall,true);
    }
    private LiveItemEntities.NativeProjectileFluid ordinaryStockFluid(java.util.UUID source,Vec3 at,Vec3 velocity,float width,float height,float eyes,
            boolean wasWet,boolean first,boolean silent,calcite.world.WorldgenRandom.Legacy random,boolean living,boolean mayDrown,boolean grounded,double fall,boolean wetOnly){
        if(random==null||groundPost==null||projectileSplashSound==null||!headlessFrameAudienceFree()
                ||!(residentFluids instanceof LiveFluidCurrents delegate))return null;
        var half=width/2F;var body=new Aabb(at.x()-half,at.y(),at.z()-half,at.x()+half,at.y()+height,at.z()+half);
        // A dry→wet handoff has no read/clock side effects on ordinary
        // dry ticks. The source palette occupancy check is not a load.
        if(wetOnly){
            boolean any=false;
            for(int z=floor(body.minZ())>>4;z<=floor(body.maxZ())>>4&&!any;z++)
                for(int x=floor(body.minX())>>4;x<=floor(body.maxX())>>4&&!any;x++)
                    any=delegate.hasFluidSections(x,z,floor(body.minY()),floor(body.maxY()));
            if(!any)return null;
        }
        var plan=residentReadPlan();
        var reads=new OrdinaryStockFluidReads(delegate,plan,false,living);
        var fluid=calcite.game.FluidCurrents.at(reads,body,false,new calcite.game.FluidCurrents.Eyes(floor(at.x()),at.y()+(double)eyes,floor(at.z())));
        if(!reads.valid||fluid.lavaDepth()>0||wetOnly&&!(fluid.waterDepth()>0))return null;
        boolean waterAir=fluid.waterEyes(),submergedBubble=false;
        if(living){
            // Living.breathe reads the actual eye block even when eyes
            // are in water: a bubble column replenishes ordinary air.
            if(waterAir){
                int eye=level.block(new BlockPos(floor(at.x()),floor(at.y()+(double)eyes),floor(at.z()))).orElse(-1);
                if(eye<0)return null;
                if(stockBubble(eye))waterAir=false;
            }
            if(waterAir&&!mayDrown||!Double.isFinite(fall)||fall<0||grounded&&fluid.waterDepth()<=0&&fall>0)return null;
            var shell=LiveItemEntities.dryCarryShell(body);
            if((floor(shell.minX())>>4)!=(floor(shell.maxX())>>4)||(floor(shell.minZ())>>4)!=(floor(shell.maxZ())>>4)
                    ||shell.minY()<minY||shell.maxY()>=maxY)return null;
            int x0=floor(shell.minX()),x1=floor(shell.maxX()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
            try(var terrain=new HeldCollisionReads(level)){
                boolean possibleBubble=false;
                for(int y=floor(shell.minY());y<=floor(shell.maxY());y++){
                    int uniform=terrain.uniformPlane(x0,z0,x1,z1,y);
                    if(uniform>=0){
                        if(!shallowWaterCell(uniform,y,at.y())){
                            if(!stockBubble(uniform))return null;
                            possibleBubble=true;
                        }
                    }else for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++){
                        int id=terrain.state(new BlockPos(x,y,z)).orElse(-1);
                        if(!shallowWaterCell(id,y,at.y())){
                            if(!stockBubble(id))return null;
                            possibleBubble=true;
                        }
                    }
                }
                if(possibleBubble){
                    var bubbles=submergedBubbleContacts(terrain,body);
                    if(bubbles==null)return null; // Surface bubble particles and level draws remain unowned.
                    submergedBubble=!bubbles.isEmpty();
                    if(submergedBubble&&(grounded||!level.blocksTicking(ChunkPos.containing(at.x(),at.z()))))return null;
                }
                if(grounded){
                    // Saved OnGround is not support authority. NoAI still
                    // performs stepOn/checkFall; certify a neutral whole
                    // support layer directly beneath the true foot box.
                    if(at.y()!=Math.floor(at.y())||at.y()<=minY)return null;
                    int y=floor(at.y())-1;
                    for(int z=floor(body.minZ()+.001);z<=floor(body.maxZ()-.001);z++)
                        for(int x=floor(body.minX()+.001);x<=floor(body.maxX()-.001);x++)
                            if(!inertEscapeCube(terrain.state(new BlockPos(x,y,z)).orElse(-1)))return null;
                }
            }
        }
        boolean wet=fluid.waterDepth()>0,splash=wet&&!wasWet&&!first;
        if(splash){
            if(!noSlimeReceivers(at)&&(slimeEventReceiver==null||!slimeEventReceiver.test(at)))return null;
            eventNowReads(plan,at);
        }
        // Living.in_wall and Living.breathe's eye block, followed by
        // the stationary inside walk, read the already checked same key;
        // these are after the splash, unlike free projectile baseTick.
        if(living){
            plan.load(new BlockPos(floor(at.x()),floor(at.y()+(double)eyes),floor(at.z())));
            if(grounded)plan.load(StockLanding.onBlock(level,at,null));
        }
        if(!level.acceptResidentReads(plan))return null;
        if(splash){
            // Body.splash_draws_by: the pitch and client-local splash/bubble
            // draws run even when the ordinary saved body is Silent.
            float volume=Math.min(1F,(float)Math.sqrt(velocity.x()*velocity.x()*(double).2F+
                    velocity.y()*velocity.y()+velocity.z()*velocity.z()*(double).2F)*.2F);
            float pitch=1F+(random.nextFloat()-random.nextFloat())*.4F;
            int count=(int)Math.ceil((double)(1F+width*20F));
            for(int i=0;i<count*5;i++)random.nextDouble();
            if(!silent)projectileSplashSound.accept(new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                    "minecraft:entity.generic.splash",calcite.wire.PlaySoundPackets.Source.NEUTRAL,volume,0),at,pitch));
            bodyReceipts.addLast(new GroundLanding(source,at,-1,height,"minecraft:splash"));
        }
        // Body.update_fluids_pushed sums its actual water impulse after
        // the splash; the projectile owner applies it in its source tick order.
        var pushed=wet?fluid.waterCurrent().push(.014,false,velocity):velocity;
        return new LiveItemEntities.NativeProjectileFluid(wet,waterAir,pushed,submergedBubble);
    }
    private boolean stockBubble(int state){
        return state>0&&state<shapes.stateCount()&&registry.blockType(state)==BUBBLE_TYPE&&shapes.byState(state).boxes().isEmpty();
    }
    /** Native stationary intersected enumerates the deflated full-cell
     * inside boxes in z/y/x order. Bubble columns use their whole inside
     * cell; never infer a push from the eye or center fluid alone. */
    private List<BlockPos> submergedBubbleContacts(HeldCollisionReads terrain,Aabb body){
        var box=body.deflate((double)1.0e-5F);var contacts=new ArrayList<BlockPos>();
        for(int z=floor(box.minZ());z<=floor(box.maxZ());z++)for(int y=floor(box.minY());y<=floor(box.maxY());y++)
            for(int x=floor(box.minX());x<=floor(box.maxX());x++){
                var at=new BlockPos(x,y,z);int state=terrain.state(at).orElse(-1);
                if(state<0)return null;
                if(!stockBubble(state))continue;
                int above=terrain.state(at.offset(0,1,0)).orElse(-1);
                if(above!=SOURCE_WATER&&!stockBubble(above))return null;
                contacts.add(at);
            }
        return contacts;
    }
    @Override public Vec3 nativeNoAiBubble(Vec3 feet,float width,float height,Vec3 velocity){
        if(!headlessFrameAudienceFree()||!level.blocksTicking(ChunkPos.containing(feet.x(),feet.z())))return null;
        var half=width/2F;var body=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half);
        var plan=residentReadPlan();double y=velocity.y();
        try(var terrain=new HeldCollisionReads(level)){
            var contacts=submergedBubbleContacts(terrain,body);
            if(contacts==null||contacts.isEmpty())return null;
            for(var at:contacts){
                int state=terrain.state(at).orElse(-1);
                if(!stockBubble(state))return null;
                // Body.bubble_column's ordinary simulated living result:
                // upward .06 capped .7, downward -.03 capped -.3.
                y=BodyKinematics.bubble(y,registry.commandText(state).contains("drag=true"),false,false,false).verticalVelocity();
                plan.load(at);plan.load(at.offset(0,1,0));
            }
        }
        plan.load(StockLanding.onBlock(level,feet,null));
        return level.acceptResidentReads(plan)?new Vec3(velocity.x(),y,velocity.z()):null;
    }
    /** Complete native already-shot small fireball dry body owner:
     * clip, direct inside walk, rain and tick_end dry base peeks.
     * Only the same physical FULL air shell, no impact/receiver authority. */
    @Override public java.util.Optional<Boolean> nativeSmallFireballDryTick(Vec3 from,Vec3 end,calcite.game.BlockRaycast.Hit ray){
        if(!headlessFrameAudienceFree()||nativeRainClimate==null||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||!(residentFluids instanceof LiveFluidCurrents)||ray==null||!ray.missed()||ray.border()||!ray.point().equals(end))
            return java.util.Optional.empty();
        var wanted=new Vec3(end.x()-from.x(),end.y()-from.y(),end.z()-from.z());
        var b=simpleDryCover(from,.3125,.3125,wanted);
        if(b==null||!heldAirRows(b))return java.util.Optional.empty();
        var plan=residentReadPlan();
        var checked=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public java.util.List<Aabb> boxes(BlockPos p,calcite.game.BlockRaycast.ShapeKind kind){
                plan.load(p);return java.util.List.of();
            }
        },from,end,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
        if(!checked.equals(ray))return java.util.Optional.empty();
        var fallback=residentReadPlan();
        NativeInsideReads.direct(fallback,from,end,.3125F,.3125F,minY,maxY);
        NativeInsideReads.append(level,plan,fallback,from,end,.3125F,.3125F,minY,maxY);
        var block=readBlock(end,0);var top=new BlockPos(block.x(),floor(end.y()+.3125),block.z());
        boolean rained=nativeRainActive.getAsBoolean()&&(slimeRainsOn(block,plan)||slimeRainsOn(top,plan));
        // Body.land for this airborne dry body changes the accumulator,
        // without a support query or landing event.
        if(!baseBodyReads(plan,end,.3125F,.3125F,0,false))return java.util.Optional.empty();
        return level.acceptResidentReads(plan)?java.util.Optional.of(rained):java.util.Optional.empty();
    }
    /** Native rocket_move reads its effect/standing and speed after the
     * entry base event. In the unimpeded one-column shell all these real
     * source FULL reads share that one key (no repeated event scan). */
    @Override public boolean finishNativeRocketTravel(Vec3 from,Vec3 wanted,LiveItemEntities.Move moved){
        if(!headlessFrameAudienceFree()||moved.onGround()||!moved.position().equals(new Vec3(
                from.x()+wanted.x(),from.y()+wanted.y(),from.z()+wanted.z())))return false;
        var shell=box(from).sweep(wanted.x(),wanted.y(),wanted.z()).inflate(2.001,3.001,2.001);
        if((floor(shell.minX())>>4)!=(floor(shell.maxX())>>4)||(floor(shell.minZ())>>4)!=(floor(shell.maxZ())>>4)
                ||shell.minY()<minY||shell.maxY()>=maxY)return false;
        var at=StockLanding.onBlock(level,moved.position(),null);
        int state=level.block(at).orElse(-1);
        if(state!=0&&state!=SOURCE_WATER&&!inertEscapeCube(state))return false;
        var plan=residentReadPlan();plan.load(at);return level.acceptResidentReads(plan);
    }
    private static final int SOURCE_WATER=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
    private final class OrdinaryStockFluidReads implements calcite.game.FluidCurrents.Blocks{
        final LiveFluidCurrents delegate;final NativeResidentChunkReads.Plan plan;boolean valid=true;
        final boolean allowFlowingWater,allowBubbles,allowLava;
        OrdinaryStockFluidReads(LiveFluidCurrents delegate,NativeResidentChunkReads.Plan plan){this(delegate,plan,false,false);}
        OrdinaryStockFluidReads(LiveFluidCurrents delegate,NativeResidentChunkReads.Plan plan,boolean flowing){this(delegate,plan,flowing,false);}
        OrdinaryStockFluidReads(LiveFluidCurrents delegate,NativeResidentChunkReads.Plan plan,boolean flowing,boolean bubbles){
            this(delegate,plan,flowing,bubbles,false);
        }
        OrdinaryStockFluidReads(LiveFluidCurrents delegate,NativeResidentChunkReads.Plan plan,boolean flowing,boolean bubbles,boolean lava){
            this.delegate=delegate;this.plan=plan;allowFlowingWater=flowing;allowBubbles=bubbles;allowLava=lava;
        }
        public int state(BlockPos pos){
            var state=level.block(pos);
            if(state.isEmpty()){valid=false;return 0;}
            int value=state.getAsInt();
            if(value!=0&&value!=SOURCE_WATER&&!(allowFlowingWater&&registry.blockType(value)==WATER_TYPE)&&!(allowBubbles&&stockBubble(value))&&!(allowLava&&registry.blockType(value)==LAVA_TYPE)&&!inertEscapeCube(value))valid=false;
            plan.load(pos);return value;
        }
        public boolean loaded(int x,int z,int y){
            boolean there=level.fullResidencyOrder(new ChunkPos(x,z))!=0&&delegate.loaded(x,z,y);
            if(there)plan.peek(new BlockPos(x<<4,y,z<<4));else valid=false;
            return there;
        }
        public boolean hasFluidSections(int x,int z,int y0,int y1){return delegate.hasFluidSections(x,z,y0,y1);}
        public int emptyFluid(){return delegate.emptyFluid();}
        public calcite.game.FlowingFluid.Liquid fluid(int state){return delegate.fluid(state);}
        public boolean water(int fluid){return delegate.water(fluid);}
        public boolean lava(int fluid){return delegate.lava(fluid);}
        public boolean swimmable(int fluid){return delegate.swimmable(fluid);}
        public boolean fluidFlowBlocker(int state){return delegate.fluidFlowBlocker(state);}
        public boolean ice(int state){return delegate.ice(state);}
        public boolean sturdy(int state,BlockPos pos,calcite.game.FlowingFluid.Direction face){return delegate.sturdy(state,pos,face);}
    }
    /** Living.travel_in_water, the already owned four adult neutral
     * bodies' zero-input case: the real current precedes ai_start_as and
     * the native shallow FloatGoal guard. No eyes submerged, climb,
     * step/swim emission, collision or future re-entry is guessed. */
    @Override public LiveItemEntities.NativeLivingWater nativeShallowWaterTravel(Vec3 feet,float width,float height,float eyes,
            Vec3 velocity,boolean noGravity,float movedDistance,java.util.function.Predicate<Vec3> isolated){
        return nativeStockWaterTravel(feet,width,height,eyes,velocity,noGravity,false,false,movedDistance,isolated,null,null);
    }
    @Override public LiveItemEntities.NativeFloatTravel nativeFloatGoalTravel(Vec3 feet,float width,float height,float eyes,
            Vec3 velocity,boolean noGravity,float movedDistance,java.util.function.Predicate<Vec3> isolated,
            java.util.function.BiFunction<Double,StockFloatGoal.Search,StockFloatGoal.Turn> goals){
        var selected=new StockFloatGoal.Turn[1];
        var water=nativeStockWaterTravel(feet,width,height,eyes,velocity,noGravity,false,false,movedDistance,isolated,goals,selected);
        return water==null?null:new LiveItemEntities.NativeFloatTravel(water,selected[0]);
    }
    // The native level raw PathTypeCache is initially empty in the
    // existing new Entities owner. Track only the continuous exact
    // Float selector prefix until an unowned path/cache operation.
    // An unproved source never gets a fresh guessed empty cache.
    private boolean floatRawKnown=true,floatRawBodyTurn;
    private long floatRawSentVersion;
    private calcite.game.VanillaPathTerrain.RawCache floatRaw;
    private java.util.Map<ChunkPos,StockGroundFollow.Column> floatRawColumns=java.util.Map.of();
    @Override public boolean nativeFloatPathCacheKnown(){return floatRawKnown;}
    @Override public void nativeFloatPathCacheUnproved(){
        floatRawKnown=false;floatRaw=null;floatRawColumns=java.util.Map.of();
    }
    @Override public void beginNativeFloatPathCacheTurn(){
        floatRawBodyTurn=floatRawKnown&&shapes.pinnedStock()&&grazingEdits!=null&&grazingEdits.stablePassiveSupport();
    }
    @Override public void endNativeFloatPathCacheTurn(){floatRawBodyTurn=false;}
    private final class FloatRawTurn {
        private boolean known=floatRawKnown&&floatRawBodyTurn,prepared;
        private calcite.game.VanillaPathTerrain.RawCache raw;
        private java.util.HashMap<ChunkPos,StockGroundFollow.Column> columns;
        boolean prepare(){
            if(!prepared){
                prepared=true;
                // A real sent-block publication may invalidate a
                // raw slot even where its type would stay the same.
                // Unknown sends or changed holder/version retire this
                // optional prefix; they never initialize it anew.
                if(known&&floatRaw!=null&&(grazingEdits.stockBlockPublicationVersion()!=floatRawSentVersion
                        ||!nativeGroundFollowCurrent(new StockGroundFollow.Fence(List.copyOf(floatRawColumns.values()),false))))known=false;
                if(known){
                    raw=floatRaw==null?new calcite.game.VanillaPathTerrain.RawCache():floatRaw.copy();
                    columns=new java.util.HashMap<>(floatRawColumns);
                }
            }
            return known;
        }
        void unproved(){known=false;prepared=true;raw=null;columns=null;}
        void commit(){
            if(!known){nativeFloatPathCacheUnproved();return;}
            if(prepared){floatRaw=raw;floatRawColumns=java.util.Map.copyOf(columns);floatRawSentVersion=grazingEdits.stockBlockPublicationVersion();}
        }
        calcite.game.VanillaPathTerrain terrain(HeldCollisionReads reads,NativeResidentChunkReads.Plan plan){
            if(!prepare())return null;
            return StockGroundPath.rawTerrain(at->{
                int cell=reads.state(at).orElse(-1);
                if(!farmPathCell(cell))throw StockGroundPath.Unproved.INSTANCE;
                var pos=new ChunkPos(at.x()>>4,at.z()>>4);
                if(!columns.containsKey(pos)){
                    long residency=level.fullResidencyOrder(pos);
                    if(residency==0||columns.size()>=81)throw StockGroundPath.Unproved.INSTANCE;
                    try{
                        var body=level.editable(pos).map(calcite.world.SavedChunkFeed.LoadedChunk::world).orElse(null);
                        if(body==null)throw StockGroundPath.Unproved.INSTANCE;
                        columns.put(pos,new StockGroundFollow.Column(pos,residency,new java.lang.ref.WeakReference<>(body),body.blockVersion()));
                    }catch(IOException invalid){throw new IllegalStateException("could not prove held raw path cache source",invalid);}
                }
                // The raw direct-mapped cache invokes this reader only
                // on the same native miss. A positive existing FULL
                // owner is required; no speculative or absent load.
                plan.load(at);return cell;
            },minY,shapes,raw);
        }
    }
    // One actual ordinary farm FluidInteraction/Float/Stroll
    // continuation, with the same already owned body stream and retained
    // canFloat Navigation across base wet/dry transitions and its
    // actual safe dry-bank support. Never publish a partial candidate's RNG, sounds,
    // chunk reads or event if its geometry/selector continuation refuses.
    @Override public LiveItemEntities.NativeFarmFluidTravel nativeFarmFluidTravel(java.util.UUID source,Vec3 feet,float width,float height,float eyes,
            Vec3 velocity,boolean noGravity,boolean first,boolean wasWet,boolean silent,int air,double fall,float distance,float nextStep,
            StockFloatGoal.State before,int entity,int tick,int noAction,ResidentIdleAmbient.Kind voice,
            float yaw,double speed,long time,String species,java.util.function.ToDoubleFunction<BlockPos> light,
            boolean entryGround,BlockPos entrySupport,Vec3 supportAnchor,java.util.function.Function<Vec3,ResidentIdleAmbient.Sound> stepVoice,
            java.util.function.Predicate<Vec3> isolated){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||groundPost==null||voice==null
                ||!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents delegate)||eyes<.4F
                ||!LiveItemEntities.boundedDryCarry(velocity)||!Double.isFinite(fall)||fall<0
                ||air<0||air>300||!Float.isFinite(distance)||distance<0||!Float.isFinite(nextStep)||nextStep<1)return null;
        var priorNav=before.navigation();
        if(priorNav!=null&&(priorNav.follow().waiting()&&priorNav.fence()==null
                ||priorNav.fence()!=null&&!nativeGroundFollowCurrent(priorNav.fence())))return null;
        double half=width/2F;
        var body=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half);
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan,true);
        var seen=calcite.game.FluidCurrents.at(reads,body,false,new calcite.game.FluidCurrents.Eyes(floor(feet.x()),feet.y()+(double)eyes,floor(feet.z())));
        if(!reads.valid||seen.lavaDepth()>0||seen.lavaEyes()||seen.waterEyes()&&air<=0)return null;
        boolean wet=seen.waterDepth()>0,splash=wet&&!wasWet&&!first;
        if(entryGround){
            // Previously accepted actual bank support, possibly next
            // to the center cell over water. Never infer bare OnGround
            // from a saved or projected foot height.
            if(priorNav==null||wet||entrySupport==null||feet.y()!=entrySupport.y()+1d
                    ||!inertEscapeCube(level.block(entrySupport).orElse(-1)))return null;
            if(body.minX()>=entrySupport.x()+1d||body.maxX()<=entrySupport.x()
                    ||body.minZ()>=entrySupport.z()+1d||body.maxZ()<=entrySupport.z()){
                // BodyKinematics.support retries at the old horizontal
                // footprint after a vertical clip followed by stepping off.
                // Retain that actual preceding accepted anchor, never
                // infer a supporting block from a saved OnGround bit.
                if(supportAnchor==null||!ChunkPos.containing(feet.x(),feet.z()).equals(ChunkPos.containing(supportAnchor.x(),supportAnchor.z()))
                        ||!LiveItemEntities.boundedDryCarry(new Vec3(feet.x()-supportAnchor.x(),0,feet.z()-supportAnchor.z()))
                        ||supportAnchor.x()-half>=entrySupport.x()+1d||supportAnchor.x()+half<=entrySupport.x()
                        ||supportAnchor.z()-half>=entrySupport.z()+1d||supportAnchor.z()+half<=entrySupport.z())return null;
            }
        }
        // No oxygen attributes or water breathing are admitted. Refilling
        // and decrement belong to this actual base observation, not the end.
        int nextAir=seen.waterEyes()?air-1:Math.min(300,air+4);
        var next=before;
        ResidentIdleAmbient.Sound splashSound=null;
        if(splash){
            if(!noSlimeReceivers(feet))return null;
            var rng=calcite.world.WorldgenRandom.Legacy.fromState(before.random());
            float volume=Math.min(1F,(float)Math.sqrt(velocity.x()*velocity.x()*(double).2F+
                    velocity.y()*velocity.y()+velocity.z()*velocity.z()*(double).2F)*.2F);
            float pitch=1F+(rng.nextFloat()-rng.nextFloat())*.4F;
            int count=(int)Math.ceil((double)(1F+width*20F));
            for(int i=0;i<count*5;i++)rng.nextDouble();
            if(!silent)splashSound=new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                    "minecraft:entity.generic.splash",calcite.wire.PlaySoundPackets.Source.NEUTRAL,volume,0),feet,pitch);
            next=before.withRandom(rng.snapshot());
            // Native body splash post precedes the ambient/goal source.
            eventNowReads(plan,feet);
        }
        // Native in_wall, breathe, and the ordinary first held body reads.
        plan.load(new BlockPos(floor(feet.x()),floor(feet.y()+(double)eyes),floor(feet.z())));
        var rawTurn=new FloatRawTurn();
        var goal=StockFloatGoal.navigate(next,entity,tick,noAction,seen.waterDepth(),voice,feet,silent,new StockFloatGoal.Paths(){
            public StockDryStroll.Selection pick(java.util.function.Supplier<BlockPos> attempts,boolean land){
                return farmFluidStroll(attempts,land,plan,species,light,rawTurn);
            }
            public StockFloatGoal.Start start(BlockPos target,StockGroundFollow follow){
                if(entryGround&&!wet)return null;
                // The Java A* owner proves the path itself, not every
                // final raw slot of the native aside search. Retire
                // this exact prefix only when it really makes a search.
                if(wet)rawTurn.unproved();
                return farmFluidStart(feet,width,height,wet,target,follow,plan);
            }
        });
        if(goal==null)return null;
        var pushed=wet?seen.waterCurrent().push(.014,false,velocity):velocity;
        var navState=goal.next().navigation();
        StockGroundMotion.Move control;
        if(navState!=null){
            var nav=navState.follow();
            var fence=navState.fence();
            // Navigation.tick's postponed recompute follows the goal
            // pass, using the actual new base liquid/ground observation.
            // Airborne dry retains the pending request and old cursor.
            if(nav.waiting()&&nav.recomputeDue(time,wet||entryGround)){
                rawTurn.unproved();
                var found=farmFloatRecompute(feet,nav.target(),width,height,wet,plan);
                if(found==null)return null;
                fence=found.fence();nav.recomputed(found.path(),time);
            }
            var temp=nav.done()?feet:farmFluidTemp(feet,wet,plan);if(temp==null)return null;
            var waypoint=nav.tickAt(feet,width,wet||entryGround,time,temp);
            if(waypoint!=null){
                var below=readBlock(waypoint,1F);
                int st=level.block(below).orElse(-1);
                if(!farmPathCell(st))return null;
                plan.load(below);
                // Native ground_y returns own y for air below, otherwise
                // the collision top (0 for water) of the block below.
                double y=climbExitAir(st)?waypoint.y():below.y()+(farmFluidWater(st)?0:1);
                nav.groundedWanted(y);
            }
            nav.controls(feet,speed);
            var current=readBlock(feet,0);int cell=level.block(current).orElse(-1);
            if(!climbExitAir(cell)&&!farmFluidWater(cell))return null;
            if(nav.wanted()!=null)plan.load(current);
            if(entryGround){
                // Actual support friction is neutral, not a center
                // block guess while the body balances on the bank.
                plan.load(StockLanding.onBlock(level,feet,entrySupport,.500001F));
            }
            control=StockGroundMotion.control(feet,pushed,yaw,entryGround,nav.wanted(),nav.moveSpeed(),navState.jump(),false,wet,goal.jump());
            goal=new StockFloatGoal.Turn(goal.next().withNavigation(new StockFloatGoal.Navigation(nav,fence,
                    navState.strolling(),navState.target(),control.jump())),goal.jump(),goal.ambient());
        }else{
            control=StockGroundMotion.control(feet,pushed,yaw,false,null,0,StockGroundMotion.Jump.REST,false,wet,goal.jump());
        }
        var wanted=control.wanted();
        if(!LiveItemEntities.boundedDryCarry(wanted)||!isolated.test(wanted))return null;
        var end=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());
        var shell=LiveItemEntities.dryCarryShell(swept);
        boolean sameShell=(floor(shell.minX())>>4)==(floor(shell.maxX())>>4)
                &&(floor(shell.minZ())>>4)==(floor(shell.maxZ())>>4);
        if(!sameShell){
            // A retained dry bank continuation (grounded or its
            // actual next jump/fall) can prove the conservative shell
            // in another already held owner. Its actual native
            // collision/read footprint must still stay in one key.
            var actualShell=swept.inflate(1,1,1);
            if(navState==null||wet||simpleDryCover(feet,width,height,wanted)==null
                    ||(floor(actualShell.minX())>>4)!=(floor(actualShell.maxX())>>4)
                    ||(floor(actualShell.minZ())>>4)!=(floor(actualShell.maxZ())>>4))return null;
        }
        if(shell.minY()<minY||shell.maxY()>=maxY)return null;
        // In the actual water navigation cut the bank can be in the
        // held collider shell beside an unimpeded body. Prove every
        // cell's static ordinary shape, then require the real body's
        // collision-free entry and full requested displacement. A
        // bank in the conservative shell is not itself a collision.
        var entry=body.deflate(ShapeCollision.EPSILON);
        int x0=floor(shell.minX()),x1=floor(shell.maxX()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
        try(var terrain=new HeldCollisionReads(level)){
            for(int y=floor(shell.minY());y<=floor(shell.maxY());y++){
                int uniform=terrain.uniformPlane(x0,z0,x1,z1,y);
                if(uniform>=0){
                    if(!farmPathCell(uniform)||navState==null&&inertEscapeCube(uniform)&&y+1d>Math.min(feet.y(),end.y())||inertEscapeCube(uniform)&&entry.intersects(new Aabb(x0,y,z0,x1+1d,y+1d,z1+1d)))return null;
                }else for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++){
                    int state=terrain.state(new BlockPos(x,y,z)).orElse(-1);
                    if(!farmPathCell(state)||navState==null&&inertEscapeCube(state)&&y+1d>Math.min(feet.y(),end.y())||inertEscapeCube(state)&&entry.intersects(new Aabb(x,y,z,x+1d,y+1d,z+1d)))return null;
                }
            }
        }
        var move=moveBody(feet,wanted,width,height);
        Vec3 resolved=wanted,emitted=wanted;
        boolean groundCandidate=entryGround||move.onGround();
        if(groundCandidate&&sameShell&&simpleDryCover(feet,width,height,wanted)==null)return null;
        if(groundCandidate||!move.position().equals(end)||!move.velocity().equals(wanted)){
            // Same owned ordinary stock bank body. Actual raw resolved
            // displacement and support come from native-style step
            // solver, not endpoint rounding or legacy projected ground.
            // The grounded immersion owner and arbitrary clipping
            // remain distinct. A retained source may also meet a
            // whole-cube bank side during its dry jump after a real
            // path replan. Its actual horizontal-only clip uses the
            // identical held source (no roof or unproved contact).
            if(navState==null||groundCandidate&&wet)return null;
            calcite.game.BodyKinematics.Move hit;
            try(var terrain=new HeldCollisionReads(level)){
                hit=calcite.game.BodyKinematics.resolve(area->blocks(area,true,terrain),List.of(),body,feet,wanted,
                        .6F,entryGround,true,false,false,false,false,entrySupport);
            }
            // At an exact bank edge the raw requested and resolved
            // horizontal displacement may differ while native's
            // collision epsilon reports neither hit. Use the actual
            // resolution/position update, not the projected flag.
            if(!groundCandidate&&(hit.onGround()||hit.verticalCollision()))return null;
            if(groundCandidate&&hit.onGround()&&(hit.support()==null||!inertEscapeCube(level.block(hit.support()).orElse(-1))))return null;
            resolved=hit.displacement();
            end=hit.updatePosition()?new Vec3(feet.x()+resolved.x(),feet.y()+resolved.y(),feet.z()+resolved.z()):feet;
            double vy=hit.verticalCollision()&&(wanted.y()!=0||hit.hitX()||hit.hitZ())?(0.0-wanted.y())*1.0*0.0:wanted.y();
            emitted=new Vec3(hit.hitX()?-wanted.x()*0.0:wanted.x(),vy,hit.hitZ()?-wanted.z()*0.0:wanted.z());
            move=new LiveItemEntities.Move(end,emitted,hit.onGround(),hit.support(),true,hit.hitX()||hit.hitZ());
        }
        var actual=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        // Actual native old support/effect and standing are all in the
        // proved held shell. No clipped contacts/unknown block effects.
        var support=move.supportKnown()?move.support():null;
        var effect=StockLanding.onBlock(level,end,support);
        var standing=StockLanding.onBlock(level,end,support,1.0e-5F);
        plan.load(effect);plan.load(standing);
        int stand=level.block(standing).orElse(-1);
        if(stand<0)return null;
        distance+=(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.z()*resolved.z())*(double).6F);
        boolean step=move.onGround()&&distance>nextStep&&!climbExitAir(stand);
        boolean swim=!step&&wet&&distance>nextStep&&!climbExitAir(stand);
        var movementSound=(ResidentIdleAmbient.Sound)null;
        int effectState=level.block(effect).orElse(-1);
        if(step){
            if(!inertEscapeCube(effectState)||!effect.equals(standing)||!noSlimeReceivers(end))return null;
            var sound=stepVoice.apply(end);if(sound==null)return null;
            if(!silent)movementSound=sound;
            nextStep=(float)((int)distance+1L);eventNowReads(plan,end);
        }
        if(swim){
            if(!noSlimeReceivers(end))return null;
            var rng=calcite.world.WorldgenRandom.Legacy.fromState(goal.next().random());
            float fast=(float)Math.sqrt(emitted.x()*emitted.x()*(double).2F+emitted.y()*emitted.y()+
                    emitted.z()*emitted.z()*(double).2F)*.35F;
            float pitch=1F+(rng.nextFloat()-rng.nextFloat())*.4F;
            if(!silent)movementSound=new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:entity.generic.swim",
                    calcite.wire.PlaySoundPackets.Source.NEUTRAL,Math.min(1F,fast),0),end,pitch);
            var state=goal.next();
            goal=new StockFloatGoal.Turn(state.withRandom(rng.snapshot()),goal.jump(),goal.ambient());
            nextStep=(float)((int)distance+1L);
            eventNowReads(plan,end);
        }
        // Deferred inside contact uses the native axis walk/real fluid
        // heights, including a dry entry which crossed water or a wet
        // entry ending above water. Preserve the source fall multiplier.
        var contact=residentLivingEffects(body,feet,width,height,wanted,actual,fall,move.onGround());
        if(contact.stuck()!=LiveItemEntities.ResidentStuck.NONE)return null;
        boolean landed=contact.fall().landedDistance().isPresent();
        // Ordinary safe falls only; no new damage, special landing or
        // soil/block-state effect has been admitted with this bank.
        if(landed&&(contact.fall().landedDistance().getAsDouble()>3||!inertEscapeCube(effectState)||!noSlimeReceivers(end)))return null;
        plan.load(effect);
        if(landed)eventNowReads(plan,end);
        Vec3 carried;
        if(wet){
            double y=emitted.y()*(double).8F,gravity=noGravity?0:.08;
            if(gravity!=0)y=wanted.y()<=0&&Math.abs(y-.005)>=.003&&Math.abs(y-gravity/16)<.003?-.003:y-gravity/16;
            carried=new Vec3(emitted.x()*(double).8F,y,emitted.z()*(double).8F);
            if(move.horizontalCollision()&&control.askedJump()){
                double up=carried.y()+(double).6F-end.y()+feet.y();
                var probe=new Vec3(carried.x(),up,carried.z());
                if(!isolated.test(new Vec3(end.x()-feet.x()+probe.x(),end.y()-feet.y()+probe.y(),end.z()-feet.z()+probe.z())))return null;
                var endpoint=new Aabb(end.x()-half,end.y(),end.z()-half,end.x()+half,end.y()+height,end.z()+half);
                Boolean clear=farmFluidJumpRoom(endpoint.move(probe.x(),probe.y(),probe.z()),plan);
                if(clear==null)return null;
                if(clear)carried=new Vec3(carried.x(),(double).3F,carried.z());
            }
        }else carried=StockGroundMotion.velocity(emitted,entryGround,noGravity);
        if(!level.acceptResidentReads(plan))return null;
        rawTurn.commit();
        if(splash)bodyReceipts.addLast(new GroundLanding(source,feet,-1,height,"minecraft:splash"));
        if(step)bodyReceipts.addLast(new GroundLanding(source,end,effectState,height,"minecraft:step"));
        if(swim)bodyReceipts.addLast(new GroundLanding(source,end,-1,height,"minecraft:swim"));
        if(landed)bodyReceipts.addLast(new GroundLanding(source,end,effectState,height));
        return new LiveItemEntities.NativeFarmFluidTravel(move,carried,contact.fall().pendingDistance(),wet,nextAir,distance,nextStep,control.yaw(),
                goal,splashSound,movementSound);
    }
    /** Native jump_out_of_fluid: no collider and no liquid in the
     * actual moved box, including fluid cells on exact integer edges.
     * No receiver/terrain query outside the current held column. */
    private Boolean farmFluidJumpRoom(Aabb box,NativeResidentChunkReads.Plan plan){
        if((floor(box.minX()-1)>>4)!=(floor(box.maxX()+1)>>4)||(floor(box.minZ()-1)>>4)!=(floor(box.maxZ()+1)>>4)
                ||box.minY()<minY||box.maxY()>=maxY)return null;
        try(var terrain=new HeldCollisionReads(level)){
            for(int y=floor(box.minY())-1;y<=floor(box.maxY())+1;y++)
                for(int z=floor(box.minZ())-1;z<=floor(box.maxZ())+1;z++)
                    for(int x=floor(box.minX())-1;x<=floor(box.maxX())+1;x++){
                        var at=new BlockPos(x,y,z);int state=terrain.state(at).orElse(-1);
                        if(!farmPathCell(state))return null;
                        if(inertEscapeCube(state)&&ShapeCollision.meets(box,new Aabb(x,y,z,x+1d,y+1d,z+1d))){
                            plan.load(at);return false;
                        }
                    }
            for(int x=floor(box.minX());x<=floor(box.maxX());x++)
                for(int y=floor(box.minY());y<=floor(box.maxY());y++)
                    for(int z=floor(box.minZ());z<=floor(box.maxZ());z++){
                        var at=new BlockPos(x,y,z);int state=terrain.state(at).orElse(-1);plan.load(at);
                        if(!farmPathCell(state))return null;if(farmFluidWater(state))return false;
                    }
        }
        return true;
    }
    // Full stock air/water/neutral stone/dirt/grass path source.
    // Flowing water remains one of the vanilla floatable liquid states;
    // no unknown waterlogged collider or dynamic path type is guessed.
    private boolean farmPathCell(int state){
        return climbExitAir(state)||farmFluidWater(state)||inertEscapeCube(state);
    }
    private StockDryStroll.Selection farmFluidStroll(java.util.function.Supplier<BlockPos> next,boolean land,
            NativeResidentChunkReads.Plan plan,String species,java.util.function.ToDoubleFunction<BlockPos> light,FloatRawTurn rawTurn){
        var choices=new ArrayList<BlockPos>();
        try(var reads=new HeldCollisionReads(level)){
            var exact=rawTurn.terrain(reads,plan);
            var terrain=exact!=null?exact:StockGroundPath.rawTerrain(at->{
                int st=reads.state(at).orElse(-1);if(!farmPathCell(st))throw StockGroundPath.Unproved.INSTANCE;return st;
            },minY,shapes);
            for(int i=0;i<10;i++){
                var p=next.get();if(p.y()<=minY||p.y()>=maxY-1)return null;
                var below=p.offset(0,-1,0);int support=reads.state(below).orElse(-1);
                if(!farmPathCell(support))return null;
                plan.load(below);
                if(!StockOreStep.solidRender(support))continue;
                int cell=reads.state(p).orElse(-1);
                if(!farmPathCell(cell))return null;
                if(land){
                    plan.load(p);
                    while(inertEscapeCube(cell)){
                        p=p.offset(0,1,0);if(p.y()>=maxY-1)return null;
                        cell=reads.state(p).orElse(-1);if(!farmPathCell(cell))return null;plan.load(p);
                    }
                    if(farmFluidWater(cell))continue;
                }else if(!climbExitAir(cell)){
                    // DefaultRandomPos still calls has_malus for
                    // raw water or a whole cube, unlike LandRandomPos.
                    if(exact!=null&&exact.at(p).defaultMalus()==0)return null;
                    continue;
                }
                if(!climbExitAir(cell))return null;
                // A cache hit may suppress the raw neighbor probes.
                // At a seam the source order is only proved when all
                // possible current FULL probes are already held hits.
                if(exact==null&&((p.x()&15)==0||(p.x()&15)==15||(p.z()&15)==0||(p.z()&15)==15)){
                    int x0=(p.x()-1)>>4,x1=(p.x()+1)>>4,z0=(p.z()-1)>>4,z1=(p.z()+1)>>4;
                    long[] keys=new long[(x1-x0+1)*(z1-z0+1)];int k=0;
                    for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)keys[k++]=new ChunkPos(x,z).pack();
                    if(!level.allNativeResidentFullAfter(plan,keys))return null;
                }
                if(terrain.at(p).defaultMalus()==0)choices.add(p);
            }
            BlockPos target=null;float best=Float.NEGATIVE_INFINITY;
            for(var p:choices){
                var below=p.offset(0,-1,0);plan.load(below);
                int support=reads.state(below).orElse(-1);if(!inertEscapeCube(support))return null;
                boolean grass=!"minecraft:mooshroom".equals(species)&&support==STROLL_GRASS;
                float score=grass?10F:(float)light.applyAsDouble(p)-.5F;
                if(!Float.isFinite(score)||!grass&&(score<-.5F||score>.5F))return null;
                if(score>best){best=score;target=p;}
            }
            return new StockDryStroll.Selection(true,target);
        }catch(StockGroundPath.Unproved refused){return null;}
    }
    private Vec3 farmFluidTemp(Vec3 feet,boolean wet,NativeResidentChunkReads.Plan plan){
        if(!wet)return new Vec3(feet.x(),floor(feet.y()+.5),feet.z());
        int x=floor(feet.x()),y=floor(feet.y()),z=floor(feet.z()),bottom=y;
        try(var reads=new HeldCollisionReads(level)){
            for(int steps=0;;steps++){
                if(y<minY||y>=maxY)return null;
                var at=new BlockPos(x,y,z);int state=reads.state(at).orElse(-1);
                if(!farmPathCell(state))return null;
                plan.load(at);
                if(!farmFluidWater(state))return new Vec3(feet.x(),y,feet.z());
                y++;if(steps==16)return new Vec3(feet.x(),bottom,feet.z());
            }
        }
    }
    private StockFloatGoal.Start farmFluidStart(Vec3 feet,float width,float height,boolean wet,BlockPos target,
            StockGroundFollow follow,NativeResidentChunkReads.Plan plan){
        var chunk=new ChunkPos(target.x()>>4,target.z()>>4);
        if(!level.nativeResidentNowAfter(plan,chunk.pack()))return null;
        plan.now(chunk.x(),chunk.z());
        // The selected static WALKABLE destination is already the native
        // surface projection: air directly over a proved whole cube.
        var below=target.offset(0,-1,0);
        if(!climbExitAir(level.block(target).orElse(-1))||!inertEscapeCube(level.block(below).orElse(-1)))return null;
        plan.load(target);plan.load(below);
        if(!wet){follow.stop();return new StockFloatGoal.Start(null);}
        int bx=floor(feet.x()),bz=floor(feet.z());
        for(int x=(bx-24)>>4;x<=(bx+24)>>4;x++)
            for(int z=(bz-24)>>4;z<=(bz+24)>>4;z++)plan.now(x,z);
        // Native path search sets aside the shared FULL cache; only the
        // actual region opening and the normal path trim are replayed.
        var fence=nativeGroundFollowFence(feet);if(fence==null)return null;
        calcite.game.MobPathSearch.Path found;
        try(var reads=new HeldCollisionReads(level)){
            if(farmPathScratch==null)farmPathScratch=new calcite.game.MobPathSearch.FarmScratch();
            found=StockGroundPath.findFloating(feet,target,width,height,minY,shapes,at->{
                int state=at.y()<minY||at.y()>=maxY?-1:reads.state(at).orElse(-1);
                if(!farmPathCell(state))throw StockGroundPath.Unproved.INSTANCE;
                return state;
            },this::farmFluidWater,farmPathScratch);
        }catch(StockGroundPath.Unproved refused){return null;}
        if(found==null){follow.stop();return new StockFloatGoal.Start(null);}
        for(var node:found.nodes()){
            if(!farmPathCell(level.block(node.pos()).orElse(-1)))return null;
            plan.load(node.pos());
        }
        var temp=farmFluidTemp(feet,true,plan);if(temp==null)return null;
        follow.requestAt(found,temp,1.0);
        return new StockFloatGoal.Start(fence);
    }
    @Override public LiveItemEntities.FloatRepath nativeFloatRepath(Vec3 feet,BlockPos target,float width,float height,boolean wet){
        if(passiveFarmDispatchReads==null)return null;
        nativeFloatPathCacheUnproved();
        return farmFloatRecompute(feet,target,width,height,wet,passiveFarmDispatchReads);
    }
    /** Recompute's create_path with the old path taken out. Unlike
     * move_along, it does not trim the path or reset its movement
     * modifier and last-stuck anchor, even for identical node lists. */
    private LiveItemEntities.FloatRepath farmFloatRecompute(Vec3 feet,BlockPos target,float width,float height,boolean wet,
            NativeResidentChunkReads.Plan plan){
        if(target==null||!headlessFrameAudienceFree()||!stockGroundNavigation()
                ||width<=0||width>=1||height<=0||height>2||feet.y()<minY+4||feet.y()>=maxY-4
                ||target.y()<minY+4||target.y()>=maxY-4)return null;
        var chunk=new ChunkPos(target.x()>>4,target.z()>>4);
        if(!level.nativeResidentNowAfter(plan,chunk.pack()))return null;
        plan.now(chunk.x(),chunk.z());
        // Native surface_of re-normalizes the actual retained target.
        // Every probe is in the same proved FULL column. Only the
        // known stock air, liquid and neutral whole cubes are read.
        try(var reads=new HeldCollisionReads(level)){
            int y=target.y();
            java.util.function.IntUnaryOperator state=at->{
                if(at<minY||at>=maxY)throw StockGroundPath.Unproved.INSTANCE;
                var p=new BlockPos(target.x(),at,target.z());int st=reads.state(p).orElse(-1);
                if(!farmPathCell(st))throw StockGroundPath.Unproved.INSTANCE;
                plan.load(p);return st;
            };
            int st=state.applyAsInt(y);
            if(climbExitAir(st)){
                int down=y-1;
                while(down>=minY&&climbExitAir(state.applyAsInt(down)))down--;
                if(down>=minY)y=down+1;
                else{
                    do{y++;st=state.applyAsInt(y);}while(climbExitAir(st));
                    while(inertEscapeCube(st)){y++;st=state.applyAsInt(y);}
                }
            }else while(inertEscapeCube(st)){y++;st=state.applyAsInt(y);}
            var goal=new BlockPos(target.x(),y,target.z());
            int bx=floor(feet.x()),bz=floor(feet.z());
            // The cache is put aside during actual A* search. The
            // ordinary same held source and real region opening only.
            for(int x=(bx-24)>>4;x<=(bx+24)>>4;x++)for(int z=(bz-24)>>4;z<=(bz+24)>>4;z++)plan.now(x,z);
            var fence=nativeGroundFollowFence(feet);if(fence==null)return null;
            if(farmPathScratch==null)farmPathScratch=new calcite.game.MobPathSearch.FarmScratch();
            var found=StockGroundPath.findWaterGeometry(feet,goal,width,height,minY,shapes,at->{
                int cell=reads.state(at).orElse(-1);
                if(!farmPathCell(cell))throw StockGroundPath.Unproved.INSTANCE;
                return cell;
            },this::farmFluidWater,farmPathScratch,wet);
            return new LiveItemEntities.FloatRepath(fence,found);
        }catch(StockGroundPath.Unproved refused){return null;}
    }
    private boolean farmFluidWater(int state){return state>0&&state<shapes.stateCount()&&registry.blockType(state)==WATER_TYPE;}
    /** Exact active dry selector with the native path refusal, not a
     * pretend stroll that moved through an unproved path. Every candidate
     * can observe only held air or neutral full grass under a safe interior
     * cell. The native grass score is exactly 10, first highest wins. */
    @Override public LiveItemEntities.NativeDryStroll nativeDryStroll(Vec3 feet,float width,float height,float eyes,
            Vec3 snapped,double fall,java.util.function.Function<StockDryStroll.Search,StockDryStroll.Turn> selector){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||snapped.x()!=0||snapped.z()!=0
                ||!Double.isFinite(fall)||fall<0)return null;
        beginNativeResidentReads(feet,width,height,eyes,true,false,true);
        try{
            if(!captureResidentReads)return null;
            var turn=selector.apply(this::searchDryStroll);
            if(turn==null)return null;
            var move=simpleDryAir(feet,width,height,snapped);
            if(move==null||move.onGround())return null;
            var actual=new Vec3(move.position().x()-feet.x(),move.position().y()-feet.y(),move.position().z()-feet.z());
            if(!acceptNativeResidentReads(move,feet,width,height,snapped,actual))return null;
            var velocity=new Vec3(0,snapped.y()*(double)(1F-(1F-.98F)*1F),0);
            return new LiveItemEntities.NativeDryStroll(move,velocity,actual.y()<0?fall-actual.y():fall,turn);
        }finally{discardNativeResidentReads();}
    }
    private static final int STROLL_GRASS=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
    private static final int STROLL_DIRT=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:dirt"));
    @Override public StockDryStroll.Selection nativeDryFarmStrollSelect(List<BlockPos> attempts,boolean land,String species,
            java.util.function.ToDoubleFunction<BlockPos> light){
        if(!captureResidentReads||!headlessFrameAudienceFree()||light==null)return null;
        return searchDryStroll(attempts,land,true,species,light);
    }
    @Override public StockDryStroll.Selection nativeFarmTerraceStrollSelect(List<BlockPos> attempts,boolean land,String species,
            java.util.function.ToDoubleFunction<BlockPos> light){
        if(!captureResidentReads||!headlessFrameAudienceFree()||light==null)return null;
        if(!species.equals("minecraft:pig")&&!species.equals("minecraft:cow")&&!species.equals("minecraft:mooshroom")
                &&!species.equals("minecraft:sheep")&&!species.equals("minecraft:chicken"))return null;
        return searchDryStroll(attempts,land,true,species,light,true);
    }
    @Override public StockDryStroll.Selection nativeGroundStrollSelect(List<BlockPos> attempts,boolean land){
        // Same native ten held neutral grass/air choices as the existing
        // airborne selector, now followed by the actual grounded path
        // owner. Neither an absent holder nor an unknown path is failure.
        if(!captureResidentReads||!readEntryGround||!headlessFrameAudienceFree())return null;
        return searchDryStroll(attempts,land,true);
    }
    private StockDryStroll.Selection searchDryStroll(List<BlockPos> attempts,boolean land){
        return searchDryStroll(attempts,land,false);
    }
    private StockDryStroll.Selection searchDryStroll(List<BlockPos> attempts,boolean land,boolean cachedSeam){
        return searchDryStroll(attempts,land,cachedSeam,null,null);
    }
    private boolean strollSupport(int state,boolean sheep){return strollSupport(state,sheep,false);}
    private boolean strollSupport(int state,boolean sheep,boolean blaze){
        return (state==STROLL_GRASS||(sheep||blaze)&&state==STROLL_DIRT||blaze&&state==EMBEDDED_STONE)
                &&ResidentSpawnPosition.fullCollision(state);
    }
    private StockDryStroll.Selection searchDryStroll(List<BlockPos> attempts,boolean land,boolean cachedSeam,String species,
            java.util.function.ToDoubleFunction<BlockPos> light){
        return searchDryStroll(attempts,land,cachedSeam,species,light,false);
    }
    private boolean terraceCell(int state){
        return climbExitAir(state)||state==STROLL_GRASS||state==STROLL_DIRT||state==EMBEDDED_STONE||farmStaticShape(state);
    }
    // Lazy per-owner stock state decisions. Neutral cube/air hot paths
    // never allocate this lookup; only the actual static slab/stair
    // states that a held shaped search encounters are cached.
    private byte[] farmShapeStates;
    private boolean farmStaticShape(int state){
        if(state==0||state==STROLL_GRASS||state==STROLL_DIRT||state==EMBEDDED_STONE
                ||!shapes.pinnedStock()||state<0||state>=shapes.stateCount())return false;
        if(farmShapeStates!=null&&farmShapeStates[state]!=0)return farmShapeStates[state]==2;
        var name=registry.blockName(registry.blockType(state));
        if(!name.endsWith("_slab")&&!name.endsWith("_stairs"))return false;
        if(farmShapeStates==null)farmShapeStates=new byte[shapes.stateCount()];
        boolean yes=StockGenerationFarm.CellShapes.shape(state)>0
                &&StockGroundPath.rawType(state)==calcite.game.WalkNodeEvaluator.Type.BLOCKED
                &&ResidentGroundNavigation.legacySolid(state)
                &&shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)
                &&staticDryCushionOutline(shapes,registry,state)!=null;
        if(yes){
            var boxes=shapes.byState(state).boxes();
            yes=!boxes.isEmpty()&&boxes.size()<=8;
            for(var box:boxes)if(!halfGrid(box.minX())||!halfGrid(box.minY())||!halfGrid(box.minZ())
                    ||!halfGrid(box.maxX())||!halfGrid(box.maxY())||!halfGrid(box.maxZ())){yes=false;break;}
        }
        farmShapeStates[state]=(byte)(yes?2:1);return yes;
    }
    private StockDryStroll.Selection searchDryStroll(List<BlockPos> attempts,boolean land,boolean cachedSeam,String species,
            java.util.function.ToDoubleFunction<BlockPos> light,boolean terrace){
        if(attempts.size()!=10||baseResidentReads==null)return null;
        nativeFloatPathCacheUnproved();
        boolean sheep="minecraft:sheep".equals(species),mooshroom="minecraft:mooshroom".equals(species),blaze="minecraft:blaze".equals(species);
        var choices=new ArrayList<BlockPos>();
        try(var reads=new HeldCollisionReads(level)){
            for(var attempt:attempts){
                var p=attempt;
                if(p.y()<=minY||p.y()>=maxY-1)return null;
                var below=p.offset(0,-1,0);var state=reads.state(below);
                if(state.isEmpty()){
                    // The actual airborne Stroll support test reads FULL
                    // even where no holder exists. paths.state_at returns
                    // AIR_STATE, hence stable_within rejects before malus;
                    // no invented path or success at an unloaded candidate.
                    if(!readMissingBlocks||level.fullResident(new ChunkPos(below.x()>>4,below.z()>>4)))return null;
                    baseResidentReads.load(below);continue;
                }
                baseResidentReads.load(below);
                int s=state.getAsInt();
                // stable_within's solid-render test precedes path type,
                // and an air support rejects before any other block read.
                if(climbExitAir(s))continue;
                if(terrace){
                    if(!terraceCell(s))return null;
                    // Solid-render stability is not physical collision:
                    // partial slab/stair support rejects here even
                    // though Navigation may later walk over its shape.
                    if(!StockOreStep.solidRender(s))continue;
                    // All admitted non-air cells have actual native
                    // legacy-solid and BLOCKED facts; land moves up out
                    // of those cells, default does not.
                    int cell=reads.state(p).orElse(-1);
                    if(!terraceCell(cell))return null;
                    if(land){
                        baseResidentReads.load(p);
                        while(!climbExitAir(cell)){
                            p=p.offset(0,1,0);
                            if(p.y()>=maxY-1)return null;
                            cell=reads.state(p).orElse(-1);
                            if(!terraceCell(cell))return null;
                            baseResidentReads.load(p);
                        }
                    }else if(!climbExitAir(cell))continue; // native BLOCKED: malus -1
                }else if(!strollSupport(s,sheep,blaze))return null;
                // The three-by-three native PathTypeStatic neighborhood
                // is all one FULL column here, so cache hit/miss changes no
                // source chunk keys. Any seam malus probe stays unproved.
                if((p.x()&15)==0||(p.x()&15)==15||(p.z()&15)==0||(p.z()&15)==15){
                    if(!cachedSeam)return null;
                    int x0=(p.x()-1)>>4,x1=(p.x()+1)>>4,z0=(p.z()-1)>>4,z1=(p.z()+1)>>4;
                    long[] keys=new long[(x1-x0+1)*(z1-z0+1)];int k=0;
                    for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)keys[k++]=new ChunkPos(x,z).pack();
                    // Whether the retained raw path-type cache misses
                    // is irrelevant only if every possible FULL probe
                    // is a hit after this actual already-known prefix.
                    if(!level.allNativeResidentFullAfter(baseResidentReads,keys))return null;
                }
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++){
                    int sample=reads.state(p.offset(dx,dy,dz)).orElse(-1);
                    // For a neutral terrace the native around scan
                    // sees only OPEN/BLOCKED, neither is a special
                    // neighboring malus. The center air over the last
                    // actual solid cube is therefore WALKABLE.
                    if(terrace?!terraceCell(sample):(dy==-1?!strollSupport(sample,sheep,blaze):!climbExitAir(sample)))return null;
                }
                // Both LandRandomPos (after its proved solid rise)
                // and DefaultRandomPos have native WALKABLE, malus zero.
                choices.add(p);
            }
        }
        // Native best_place visits every accepted attempt in order.
        // Grass is preferred by ordinary farm animals, but NOT by
        // mooshrooms (their mycelium geometry remains outside this cut).
        // Nonpreferred actual support uses the real level magic-light cost,
        // inverted for monsters, not an invented equal score. Ties retain
        // the earliest attempt.
        BlockPos target=null;float best=Float.NEGATIVE_INFINITY;
        for(var p:choices){
            var below=p.offset(0,-1,0);
            baseResidentReads.load(below);
            int state=level.block(below).orElse(-1);
            if(terrace?!terraceCell(state)||climbExitAir(state):!strollSupport(state,sheep,blaze))return null;
            float score;
            if(!mooshroom&&!blaze&&state==STROLL_GRASS)score=10F;
            else{
                if(light==null)return null;
                score=(float)light.applyAsDouble(p)-.5F;
                if(blaze)score=-score;
                if(!Float.isFinite(score)||score<-.5F||score>.5F)return null;
            }
            if(score>best){best=score;target=p;}
        }
        if(target==null)return new StockDryStroll.Selection(true,null);
        // GroundPathNavigation.createPath asks now_at and normalizes the
        // grass surface. The airborne owner rejects before a path
        // search; the grounded owner must supply its actual held path.
        baseResidentReads.peek(target);baseResidentReads.load(target);
        return new StockDryStroll.Selection(true,target);
    }
    @Override public LiveItemEntities.NativeLivingWater nativeCorpseWaterTravel(Vec3 feet,float width,float height,float eyes,
            Vec3 velocity,boolean noGravity,boolean noAi,float movedDistance,java.util.function.Predicate<Vec3> isolated){
        return nativeStockWaterTravel(feet,width,height,eyes,velocity,noGravity,true,noAi,movedDistance,isolated,null,null);
    }
    private LiveItemEntities.NativeLivingWater nativeStockWaterTravel(Vec3 feet,float width,float height,float eyes,
            Vec3 velocity,boolean noGravity,boolean corpse,boolean still,float movedDistance,java.util.function.Predicate<Vec3> isolated,
            java.util.function.BiFunction<Double,StockFloatGoal.Search,StockFloatGoal.Turn> goals,StockFloatGoal.Turn[] selected){
        if(!headlessFrameAudienceFree()||!(residentFluids instanceof LiveFluidCurrents delegate)||eyes<.4F
                ||!LiveItemEntities.boundedDryCarry(velocity)||!Float.isFinite(movedDistance)||movedDistance<0||movedDistance>1)return null;
        var body=new Aabb(feet.x()-width/2F,feet.y(),feet.z()-width/2F,feet.x()+width/2F,feet.y()+height,feet.z()+width/2F);
        // Almost every newly loaded farm body is dry. Reject a dry actual
        // section cut before allocating any native fluid receipt; this is
        // a proof-only test, not a cache access or a center-fluid heuristic.
        boolean any=false;
        for(int z=(floor(body.minZ())-1)>>4;z<=(floor(body.maxZ())+1)>>4&&!any;z++)
            for(int x=(floor(body.minX())-1)>>4;x<=(floor(body.maxX())+1)>>4&&!any;x++)
                any=delegate.hasFluidSections(x,z,floor(body.minY()),floor(body.maxY()));
        if(!any)return null;
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan);
        var fluid=calcite.game.FluidCurrents.at(reads,body,false,new calcite.game.FluidCurrents.Eyes(floor(feet.x()),feet.y()+(double)eyes,floor(feet.z())));
        if(!reads.valid||!(fluid.waterDepth()>0)||fluid.lavaDepth()>0||fluid.lavaEyes()
                ||!corpse&&(goals==null&&fluid.waterDepth()>.4||fluid.waterEyes()))return null;
        var pushed=fluid.waterCurrent().push(.014,false,velocity);
        var snapped=new Vec3(cutLivingTiny(pushed.x())+0.0,cutLivingTiny(pushed.y())+0.0,cutLivingTiny(pushed.z())+0.0);
        var rawTurn=goals==null?null:new FloatRawTurn();
        if(goals!=null){
            // Native ai_start_as has snapped the post-current velocity.
            // JumpControl now requests Living.jump_in_liquid, a promoted
            // f32 .04 (not the old Java double .04 or a gravity-before move).
            if(snapped.x()!=0||snapped.z()!=0)return null; // no unproved swim yaw/step or horizontal current
            var turn=goals.apply(fluid.waterDepth(),(attempts,land)->wetStrollRejected(attempts,land,plan,rawTurn));
            if(turn==null)return null;
            if(turn.jump())snapped=new Vec3(snapped.x()+0.0,snapped.y()+(double).04F,snapped.z()+0.0);
            // Continuously immersed feet, dry eyes: no unproved splash,
            // breathing, fluid exit/return or first-tick transition.
            double depthAfter=fluid.waterDepth()-snapped.y();
            if(depthAfter<=.01||depthAfter>=eyes-.01)return null;
            selected[0]=turn;
        }
        var wanted=still?new Vec3(0,0,0):snapped;
        if(!LiveItemEntities.boundedDryCarry(snapped)||!isolated.test(wanted))return null;
        var end=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        var shell=LiveItemEntities.dryCarryShell(body.sweep(wanted.x(),wanted.y(),wanted.z()));
        // All source base/geometry/standing/speed/inside reads share one
        // held FULL key. This is a positive terrain proof, not a center-cell
        // fluid guess. Ordinary source water and air, neutral floor below
        // both feet only, no special projecting geometry or swept contact.
        if((floor(shell.minX())>>4)!=(floor(shell.maxX())>>4)||(floor(shell.minZ())>>4)!=(floor(shell.maxZ())>>4)
                ||shell.minY()<minY||shell.maxY()>=maxY)return null;
        double bottom=Math.min(feet.y(),end.y());
        int x0=floor(shell.minX()),x1=floor(shell.maxX()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
        try(var terrain=new HeldCollisionReads(level)){
            for(int y=floor(shell.minY());y<=floor(shell.maxY());y++){
                int uniform=terrain.uniformPlane(x0,z0,x1,z1,y);
                if(uniform>=0){
                    if(!shallowWaterCell(uniform,y,bottom))return null;
                }else for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++){
                    if(!shallowWaterCell(terrain.state(new BlockPos(x,y,z)).orElse(-1),y,bottom))return null;
                }
            }
        }
        float distance=movedDistance+(float)(Math.sqrt(wanted.x()*wanted.x()+wanted.z()*wanted.z())*(double).6F);
        if(distance>1F)return null; // Living.emit may then swim and draw body RNG.
        var move=still?new LiveItemEntities.Move(feet,wanted,false):moveBody(feet,wanted,width,height);
        if(move.onGround()||!move.position().equals(end)||!move.velocity().equals(wanted))return null;
        // Source Body.collide_move/emit/slow_by_block and inside_walk read
        // ordinary feet/standing and the effect block in this same owner.
        plan.load(StockLanding.onBlock(level,end,null));
        if(!level.acceptResidentReads(plan))return null;
        if(rawTurn!=null)rawTurn.commit();
        // Native NoAI still has Entity.updateFluidInteraction and ai_start_as
        // but skips travel: no gravity or drag of the snapped current.
        if(still)return new LiveItemEntities.NativeLivingWater(move,wanted,snapped,distance);
        double y=wanted.y()*(double).8F,gravity=noGravity?0:.08;
        if(gravity!=0)y=wanted.y()<=0&&Math.abs(y-.005)>=.003&&Math.abs(y-gravity/16)<.003?-.003:y-gravity/16;
        var carried=new Vec3(wanted.x()*(double).8F,y,wanted.z()*(double).8F);
        return new LiveItemEntities.NativeLivingWater(move,wanted,carried,distance);
    }
    /** Source stable_within then land_place/default_tries on pinned
     * stone, ordinary source water and air. Each obligatory block
     * read is recorded in its actual choice order. Default raw path
     * types BLOCKED and WATER have nonzero ordinary malus; their
     * cached/uncached probe is already a same-column load after the
     * compulsory support read. A dry possible destination, unknown
     * state or unheld column refuses the entire candidate. */
    private boolean wetStrollRejected(java.util.function.Supplier<BlockPos> next,boolean land,NativeResidentChunkReads.Plan plan,FloatRawTurn rawTurn){
        if(next==null||plan==null)return false;
        try(var reads=new HeldCollisionReads(level)){
            var exact=rawTurn.terrain(reads,plan);
            // Native draws then inspects each choice, not all 10 first.
            for(int i=0;i<10;i++){
                var p=next.get();
                if(p.y()<=minY||p.y()>=maxY-1)return false;
                var below=p.offset(0,-1,0);int floor=reads.state(below).orElse(-1);
                if(floor<0)return false;plan.load(below);
                if(floor==0||floor==SOURCE_WATER)continue; // not solid-render support
                if(floor!=EMBEDDED_STONE)return false;
                int y=p.y();var at=p;int state=reads.state(at).orElse(-1);
                if(state<0)return false;
                if(land){
                    plan.load(at);
                    while(state==EMBEDDED_STONE){
                        if(++y>=maxY)return false;
                        at=new BlockPos(p.x(),y,p.z());state=reads.state(at).orElse(-1);
                        if(state<0)return false;plan.load(at);
                    }
                    // LandRandomPos rejects water before PathTypeCache.
                    if(state!=SOURCE_WATER)return false;
                }else{
                    // The obligatory support lookup established the
                    // positive FULL key. PATH_BLOCKED/PATH_WATER return
                    // their raw type before neighbors, so cache hits
                    // and misses cannot change the read-slot sequence.
                    if(state!=EMBEDDED_STONE&&state!=SOURCE_WATER)return false;
                    if(exact!=null&&exact.at(at).defaultMalus()==0)return false;
                }
            }
        }catch(StockGroundPath.Unproved refused){return false;}
        return true;
    }
    private boolean shallowWaterCell(int state,int y,double bottom){return state==0||state==SOURCE_WATER||inertEscapeCube(state)&&y+1.0<=bottom;}
    private static double cutLivingTiny(double n){return Math.abs(n)<.003?0:n;}
    /** Use the genuine clipped collision result, including a zero Y
     * displacement, not endpoint subtraction or a later upward delta. */
    @Override public void askNativeItemBounce(java.util.UUID source,Vec3 old,Vec3 asked,LiveItemEntities.Move moved,boolean noGravity){
        if(asked.x()!=0||asked.z()!=0||moved.position().y()>=old.y())return; // existing legacy event lane
        publishItemSlimeBounce(source,old,asked,moved);
    }
    private boolean publishItemSlimeBounce(java.util.UUID source,Vec3 old,Vec3 asked,LiveItemEntities.Move moved){
        var contact=itemSlimeContact;
        if(bouncePost==null||source==null||!headlessFrameAudienceFree()||residentFluids==null
                ||contact==null||contact.move()!=moved||!contact.from().equals(old)||!contact.wanted().equals(asked)
                ||!contact.bounced()||level.block(contact.effect()).orElse(-1)!=SLIME_FLOOR)return false;
        if(itemBounceIssued)return true;
        var feet=moved.position();var plan=residentReadPlan();plan.load(contact.effect());eventNowReads(plan,feet);
        if(!level.acceptResidentReads(plan))return false;
        itemBounceIssued=true;bodyReceipts.addLast(new ItemBounce(source,feet));
        // Native speed read follows BOUNCE, before the stepOn/land turns.
        var speed=residentReadPlan();speed.load(readBlock(feet,0));
        speed.load(StockLanding.onBlock(level,feet,moved.support(),SMALL_BODY_BELOW));level.acceptResidentReads(speed);
        return true;
    }
    private boolean itemSlimeShell(Vec3 from,Vec3 wanted,int layer){
        if(!shapes.pinnedStock()||!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()
                ||grazingEdits==null||!grazingEdits.stablePassiveSupport()||!LiveItemEntities.boundedDryCarry(wanted))return false;
        var col=ChunkPos.containing(from.x(),from.z());var cover=simpleDryCover(from,.25,.25,wanted);
        if(cover==null||!level.blocksTicking(col)||layer<cover.y0||layer>cover.y1
                ||(cover.x0>>4)!=col.x()||(cover.x1>>4)!=col.x()||(cover.z0>>4)!=col.z()||(cover.z1>>4)!=col.z())return false;
        // The entire currently-held dry ordinary shell has a single full
        // slime floor, plain inert obstacles and air. No loading or dynamic
        // shape/receiver admission is needed for this narrow body contact.
        var entry=box(from).deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(y==layer){if(state!=SLIME_FLOOR)return false;}
                else if(!climbExitAir(state)&&!inertEscapeCube(state))return false;
                if(!climbExitAir(state)&&entry.intersects(new Aabb(x,y,z,x+1d,y+1d,z+1d)))return false;
            }
        }
        return shapes.byState(SLIME_FLOOR).boxes().equals(List.of(NEUTRAL_FULL));
    }
    @Override public boolean nativeItemSlimeCold(Vec3 feet,Vec3 velocity,boolean grounded){
        int layer=floor(feet.y())-1;
        return (!grounded||feet.y()==layer+1d)&&itemSlimeShell(feet,velocity,layer)&&noSlimeReceivers(feet);
    }
    /** Native blocks_act_last: stepOn slime scales horizontal motion at
     * |vy|<.1 AFTER restitution/speed factor, BEFORE the item drag. Rest
     * calls the same step hook without moving or applying air drag. */
    @Override public Vec3 nativeItemSlimeStep(java.util.UUID source,Vec3 old,Vec3 asked,LiveItemEntities.Move moved,java.util.function.BooleanSupplier isolated){
        if(source==null)return null;
        var feet=moved==null?old:moved.position();var velocity=moved==null?asked:moved.velocity();
        var contact=itemSlimeContact;BlockPos effect;
        if(moved!=null){
            if(contact==null||contact.move()!=moved||!contact.from().equals(old)||!contact.wanted().equals(asked)
                    ||!moved.onGround()||moved.support()==null)return null;
            effect=contact.effect();
        }else effect=readBlock(feet,.2F);
        if(level.block(effect).orElse(-1)!=SLIME_FLOOR||feet.y()!=effect.y()+1d
                ||!isolated.getAsBoolean()||!noSlimeReceivers(feet)||!itemSlimeShell(old,asked,effect.y()))return null;
        boolean newBounce=moved!=null&&contact.bounced()&&!itemBounceIssued;
        var plan=residentReadPlan();
        if(newBounce){
            if(bouncePost==null)return null;
            plan.load(effect);eventNowReads(plan,feet);
            plan.load(readBlock(feet,0));plan.load(StockLanding.onBlock(level,feet,moved.support(),SMALL_BODY_BELOW));
        }
        plan.load(effect);
        // A new event and its later step read enter the real cache together,
        // or neither is published. The already accepted legacy event remains.
        if(!level.acceptResidentReads(plan))return null;
        if(newBounce){itemBounceIssued=true;bodyReceipts.addLast(new ItemBounce(source,feet));}
        itemSlimeGroundSource=source;itemSlimeGroundFeet=feet;
        double up=Math.abs(velocity.y());
        if(up>=.1)return velocity;
        double scale=.4+up*.2;
        return new Vec3(velocity.x()*scale,velocity.y(),velocity.z()*scale);
    }
    @Override public boolean nativeItemSlimeRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){
        if(support==null||from.y()<=to.y()||to.y()-from.y()<asked.y()||to.y()!=support.y()+1d
                ||!ChunkPos.containing(from.x(),from.z()).equals(ChunkPos.containing(to.x(),to.z()))
                ||!itemSlimeShell(from,asked,support.y()))return false;
        var delta=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
        var actual=box(from).sweep(delta.x(),delta.y(),delta.z()).deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            var now=BodyKinematics.support(probe->blocks(probe,false,reads),box(to),to,0,0,false).orElse(null);
            if(!support.equals(now))return false;
            for(int z=floor(actual.minZ());z<=floor(actual.maxZ());z++)for(int y=floor(actual.minY());y<=floor(actual.maxY());y++)for(int x=floor(actual.minX());x<=floor(actual.maxX());x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(!climbExitAir(state))return false;
            }
        }
        return true;
    }
    // Eight dry static shelf states in the pinned movement table all have
    // top 11/16 and native .75 block restitution (nonliving factor .8).
    private static final int SHELF_TYPE=VanillaWorldRegistries.v26_4_1().blockType(VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:shelf_mushroom")));
    private boolean itemShelfState(int state){
        return shapes.pinnedStock()&&state>=0&&state<shapes.stateCount()&&registry.blockType(state)==SHELF_TYPE
                &&shapes.factors(SHELF_TYPE).equals(new MovementShapeCatalog.BlockFactors(.6F,1F,1F,.75F,.5F));
    }
    private BlockPos itemShelfBacking(BlockPos pos,int state){
        String text=registry.commandText(state);
        if(text.endsWith("facing=north]"))return pos.offset(0,0,1);
        if(text.endsWith("facing=south]"))return pos.offset(0,0,-1);
        if(text.endsWith("facing=west]"))return pos.offset(1,0,0);
        if(text.endsWith("facing=east]"))return pos.offset(-1,0,0);
        return null;
    }
    /** The ordinary partial shelf and its actual inert attachment are
     * the only new geometry; do not treat its whole block as a collider. */
    private boolean itemShelfShell(Vec3 from,Vec3 wanted,BlockPos shelf){
        if(!shapes.pinnedStock()||!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()
                ||grazingEdits==null||!grazingEdits.stablePassiveSupport()||!LiveItemEntities.boundedDryCarry(wanted))return false;
        var col=ChunkPos.containing(from.x(),from.z());var cover=simpleDryCover(from,.25,.25,wanted);
        if(cover==null||!level.blocksTicking(col)||!ChunkPos.containing(shelf.x(),shelf.z()).equals(col)
                ||(cover.x0>>4)!=col.x()||(cover.x1>>4)!=col.x()||(cover.z0>>4)!=col.z()||(cover.z1>>4)!=col.z()
                ||shelf.x()<cover.x0||shelf.x()>cover.x1||shelf.y()<cover.y0||shelf.y()>cover.y1||shelf.z()<cover.z0||shelf.z()>cover.z1)return false;
        var entry=box(from).deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            int state=reads.state(shelf).orElse(-1);if(!itemShelfState(state))return false;
            var back=itemShelfBacking(shelf,state);
            if(back==null||!ChunkPos.containing(back.x(),back.z()).equals(col)||!inertEscapeCube(reads.state(back).orElse(-1)))return false;
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                var pos=new BlockPos(x,y,z);int s=reads.state(pos).orElse(-1);
                if(pos.equals(shelf)){
                    if(s!=state||residentFluids.fluid(s).id()!=residentFluids.emptyFluid())return false;
                    for(var shape:shapes.byState(s).boxes())if(entry.intersects(shape.move(x,y,z)))return false;
                }else if(!climbExitAir(s)){if(!inertEscapeCube(s)||entry.intersects(new Aabb(x,y,z,x+1d,y+1d,z+1d)))return false;}
            }
        }
        return true;
    }
    private BlockPos itemShelfSupport(Vec3 feet){
        // A shelf is an in-cell partial shape. Inspect only actual
        // incident footprint cells before any support geometry search;
        // ordinary resting items on other blocks pay no new sweep.
        int y=floor(feet.y()-.2F),x0=floor(feet.x()-.125),x1=floor(feet.x()+.125),z0=floor(feet.z()-.125),z1=floor(feet.z()+.125);
        var col=ChunkPos.containing(feet.x(),feet.z());
        if(!level.blocksTicking(col)||(x0>>4)!=col.x()||(x1>>4)!=col.x()||(z0>>4)!=col.z()||(z1>>4)!=col.z())return null;
        boolean seen=false;
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)if(itemShelfState(level.block(new BlockPos(x,y,z)).orElse(-1)))seen=true;
        if(!seen)return null;
        try(var reads=new HeldCollisionReads(level)){
            var support=BodyKinematics.support(probe->blocks(probe,false,reads),box(feet),feet,0,0,false).orElse(null);
            if(support!=null)return feet.y()==support.y()+.6875d&&itemShelfState(reads.state(support).orElse(-1))?support:null;
            // Body.collide_move keeps on_ground even if a clipped move
            // did not update position (resolved squared <= 1e-7). A
            // real cold/standing image may therefore be a tiny distance
            // above this actual shape; require its exact lower support.
            var effect=readBlock(feet,.2F);double top=effect.y()+.6875d,gap=feet.y()-top;
            if(gap<0||gap*gap>1.0e-7||!itemShelfState(reads.state(effect).orElse(-1)))return null;
            var at=new Vec3(feet.x(),top,feet.z());
            return effect.equals(BodyKinematics.support(probe->blocks(probe,false,reads),box(at),at,0,0,false).orElse(null))?effect:null;
        }
    }
    @Override public boolean nativeItemShelfCold(Vec3 feet,Vec3 velocity,boolean grounded){
        if(!shapes.pinnedStock()||!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()
                ||grazingEdits==null||!grazingEdits.stablePassiveSupport()||!LiveItemEntities.boundedDryCarry(velocity))return false;
        if(grounded){var shelf=itemShelfSupport(feet);return shelf!=null&&itemShelfShell(feet,velocity,shelf)&&noSlimeReceivers(feet);}
        var cover=simpleDryCover(feet,.25,.25,velocity);var col=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||!level.blocksTicking(col)||(cover.x0>>4)!=col.x()||(cover.x1>>4)!=col.x()
                ||(cover.z0>>4)!=col.z()||(cover.z1>>4)!=col.z())return false;
        BlockPos shelf=null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                var at=new BlockPos(x,y,z);
                if(itemShelfState(reads.state(at).orElse(-1))){if(shelf!=null)return false;shelf=at;}
            }
        }
        return shelf!=null&&itemShelfShell(feet,velocity,shelf)&&noSlimeReceivers(feet);
    }
    @Override public boolean nativeItemShelfContact(java.util.UUID source,Vec3 old,Vec3 asked,LiveItemEntities.Move moved,java.util.function.BooleanSupplier isolated){
        if(source==null||groundPost==null)return false;
        var feet=moved==null?old:moved.position();var contact=itemShelfContact;BlockPos effect;
        boolean bounced=false;
        if(moved==null)effect=itemShelfSupport(feet);
        else{
            if(contact==null||contact.move()!=moved||!contact.from().equals(old)||!contact.wanted().equals(asked)
                    ||!moved.onGround()||moved.support()!=null&&!contact.effect().equals(moved.support())||level.block(contact.effect()).orElse(-1)!=contact.state())return false;
            effect=contact.effect();bounced=contact.bounced();
        }
        if(effect==null||!effect.equals(itemShelfSupport(feet))||!itemShelfState(level.block(effect).orElse(-1))
                ||!isolated.getAsBoolean()||!noSlimeReceivers(feet)||!itemShelfShell(old,asked,effect))return false;
        var plan=residentReadPlan();
        if(bounced){
            // ItemEntity calls moved_acts with plays=false: BOUNCE
            // is real, but never the living shelf_mushroom sound.
            if(bouncePost==null)return false;
            plan.load(effect);eventNowReads(plan,feet);plan.load(readBlock(feet,0));
            plan.load(StockLanding.onBlock(level,feet,moved.support(),SMALL_BODY_BELOW));
        }
        plan.load(effect); // Body.step_on_block; no shelf motion multiplier
        if(!level.acceptResidentReads(plan))return false;
        if(bounced)bodyReceipts.addLast(new ItemBounce(source,feet));
        itemShelfGroundSource=source;itemShelfGroundFeet=feet;
        return true;
    }
    @Override public boolean nativeItemShelfRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){
        if(support==null||from.y()<=to.y()||to.y()-from.y()<asked.y()||to.y()!=support.y()+.6875d
                ||!ChunkPos.containing(from.x(),from.z()).equals(ChunkPos.containing(to.x(),to.z()))
                ||!itemShelfShell(from,asked,support)||!support.equals(itemShelfSupport(to)))return false;
        var actual=box(from).sweep(to.x()-from.x(),to.y()-from.y(),to.z()-from.z()).deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            for(int z=floor(actual.minZ());z<=floor(actual.maxZ());z++)for(int y=floor(actual.minY());y<=floor(actual.maxY());y++)for(int x=floor(actual.minX());x<=floor(actual.maxX());x++){
                var pos=new BlockPos(x,y,z);int state=reads.state(pos).orElse(-1);
                if(pos.equals(support)){
                    if(!itemShelfState(state))return false;
                    for(var shape:shapes.byState(state).boxes())if(actual.intersects(shape.move(x,y,z)))return false;
                }else if(!climbExitAir(state))return false;
            }
        }
        return true;
    }
    @Override public void askNativeResidentDamage(java.util.UUID source,Vec3 feet){
        if(residentDamagePost==null||source==null||!headlessFrameAudienceFree()||!available(ChunkPos.containing(feet.x(),feet.z())))return;
        var plan=residentReadPlan();eventNowReads(plan,feet);
        if(level.acceptResidentReads(plan))bodyReceipts.addLast(new ResidentDamagePost(source,feet));
    }
    @Override public void askNativeHitGround(java.util.UUID source,Aabb body,Vec3 feet,Vec3 moved,float height,boolean rainAfter){
        if(groundPost==null||source==null||!shapes.pinnedStock()||grazingEdits==null||!grazingEdits.stablePassiveSupport())return;
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(!available(column))return;
        var support=calcite.game.BodyKinematics.support(probe->blocks(probe,false),body,feet,moved.x(),moved.z(),false).orElse(null);
        var effect=StockLanding.onBlock(level,feet,support);
        var landedOn=support==null?effect:support;
        int state=level.block(landedOn).orElse(-1);
        // Current source-backed ordinary dry non-dampening support only.
        boolean pairedBounce=bodyReceipts.peekLast() instanceof ItemBounce bounce
                &&bounce.source().equals(source)&&bounce.feet().equals(feet)
                &&state==SLIME_FLOOR;
        boolean slimeStep=state==SLIME_FLOOR&&source.equals(itemSlimeGroundSource)&&feet.equals(itemSlimeGroundFeet);
        boolean shelf=itemShelfState(state)&&source.equals(itemShelfGroundSource)&&feet.equals(itemShelfGroundFeet);
        if(state<0||!inertEscapeCube(state)&&registry.blockType(state)!=FARMLAND&&state!=HONEY&&!pairedBounce&&!slimeStep&&!shelf)return;
        var plan=residentReadPlan();
        plan.load(effect);
        if(support!=null)plan.load(support);
        eventNowReads(plan,feet);
        if(!level.acceptResidentReads(plan))return;
        bodyReceipts.addLast(new GroundLanding(source,feet,state,height));
        if(rainAfter)acceptNativeSlimeRain(feet,height,true);
    }
    private void afterGroundFriction(Vec3 feet,float height,BlockPos below){
        if(!(bodyReceipts.peekLast() instanceof GroundLanding receipt)||receipt.height()!=height||!receipt.feet().equals(feet))return;
        var plan=residentReadPlan();plan.load(below);level.acceptResidentReads(plan);
    }
    /** Native Network applies the already-asked post, not a second dispatcher cache walk. */
    @Override public void finishNativeHitGround(){finishNativeGround(null,null);}
    @Override public void finishNativeItemGround(java.util.UUID source,calcite.wire.NbtCodec.CompoundTag stack){finishNativeGround(source,stack);}
    private void finishNativeGround(java.util.UUID item,calcite.wire.NbtCodec.CompoundTag stack){
        if(item!=null){itemSlimeContact=null;itemBounceIssued=false;itemSlimeGroundSource=null;itemSlimeGroundFeet=null;itemShelfContact=null;itemShelfGroundSource=null;itemShelfGroundFeet=null;}
        // Native ItemEntity computes its current stack's vibration tag
        // before movement. Even a dampened post has already paid the
        // native cache/physics reads; only vibration acceptance is silent.
        while(!bodyReceipts.isEmpty()){
            var post=bodyReceipts.removeFirst();
            if(post instanceof GroundLanding ground){
                if(!ground.source().equals(item)||!StockSavedItemConstructor.dampens(stack))groundPost.accept(ground);
            }else if(post instanceof ItemBounce bounce){
                if(!bounce.source().equals(item)||!StockSavedItemConstructor.dampens(stack))bouncePost.accept(bounce);
            }else if(post instanceof ResidentDamagePost damage)residentDamagePost.accept(damage);
            else if(post instanceof OreStepPost ore){
                try{finishOreStep(ore);}catch(IOException failed){throw new java.io.UncheckedIOException(failed);}
            }else projectilePost.accept((ProjectileShoot)post);
        }
    }
    private java.util.function.IntSupplier livingHoneyDraws;
    void livingHoneyDraws(java.util.function.IntSupplier draws){livingHoneyDraws=Objects.requireNonNull(draws);}
    @Override public int drawLivingHoney(){
        if(livingHoneyDraws==null||!headlessFrameAudienceFree())throw new IllegalStateException("lost living honey draw owner");
        return livingHoneyDraws.getAsInt();
    }
    private Runnable farmlandDraw=()->{};
    private java.util.function.DoublePredicate mobFarmlandDraw=distance->false;
    private java.util.function.Predicate<BlockPos> residentSoilPushUp;
    void mobFarmlandDraw(java.util.function.DoublePredicate draw){mobFarmlandDraw=Objects.requireNonNull(draw);}
    void residentSoilPushUp(java.util.function.Predicate<BlockPos> pushUp){residentSoilPushUp=Objects.requireNonNull(pushUp);}
    @Override public void mobFarmlandLanded(Aabb body,Vec3 feet,Vec3 moved,double distance,float width,float height)throws IOException{
        // Use the same actual support as living fall damage, not the center's
        // arbitrary block or an unloaded neighboring column.
        var here=ChunkPos.containing(feet.x(),feet.z());
        var before=ChunkPos.containing(feet.x()-moved.x(),feet.z()-moved.z());
        boolean missingSolid=!here.equals(before)||!available(here);
        var support=calcite.game.BodyKinematics.support(probe->blocks(probe,missingSolid),body,feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        int state=level.block(on).orElse(0);
        if(registry.blockType(state)!=FARMLAND)return;
        // Native fallOn draws even where this body is too small, or mob griefing is off.
        boolean trampled=mobFarmlandDraw.test(distance);
        if(!trampled||!(width*width*height>0.512F)||!mobGriefing()||grazingEdits==null||residentSoilPushUp==null)return;
        // Use the standing-soil owner path (including its registered players and
        // supported residents/items), before the dirt shape grows by 1/16.
        if(!residentSoilPushUp.test(on))return;
        grazingEdits.replace(on,LiveSoilCover.DIRT,3);
    }
    void farmlandDraw(Runnable draw){farmlandDraw=Objects.requireNonNull(draw);}
    private java.util.function.Consumer<Vec3> honeySound=at->{};
    void honeySound(java.util.function.Consumer<Vec3> sink){honeySound=Objects.requireNonNull(sink);}
    @Override public boolean itemLanded(Vec3 feet,Vec3 moved,boolean silent){
        var here=ChunkPos.containing(feet.x(),feet.z());
        var before=ChunkPos.containing(feet.x()-moved.x(),feet.z()-moved.z());
        boolean missingSolid=!here.equals(before)||!available(here);
        var support=calcite.game.BodyKinematics.support(probe->blocks(probe,missingSolid),box(feet),feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        int state=level.block(on).orElse(0);
        // Nonliving fallOn draws once from the level stream, but never tramples
        // farmland. Keep the draw even for a small positive fall (CAL-3046).
        if(registry.blockType(state)==FARMLAND){farmlandDraw.run();return false;}
        if(state!=HONEY)return false;
        if(!silent)honeySound.accept(feet);
        return true;
    }
    /** Native blocks_act_last replays the actual vertical movement path
     * even where the item did not move this turn. Read only already-held
     * terrain and keep the same ordinary neutral landing owner. */
    @Override public boolean nativeItemRestFall(Vec3 from,Vec3 to,Vec3 asked,BlockPos support){
        if(!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()||support==null
                ||from.x()!=to.x()||from.z()!=to.z()||!(from.y()>to.y())||asked.x()!=0||asked.z()!=0||asked.y()>=0
                ||to.y()-from.y()<asked.y()||!ChunkPos.containing(from.x(),from.z()).equals(ChunkPos.containing(to.x(),to.z())))return false;
        var cover=simpleDryCover(from,.25,.25,asked);if(cover==null)return false;
        var actual=box(from).sweep(0,to.y()-from.y(),0).deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            int state=reads.state(support).orElse(-1);
            double top=restFloorHeight(state);
            if(!(top>0)||to.y()!=support.y()+top)return false;
            var now=BodyKinematics.support(area->blocks(area,false,reads),box(to),to,0,0,false).orElse(null);
            if(!support.equals(now))return false;
            for(int y=cover.y0;y<=cover.y1;y++){
                // The common ordinary flat floor/air proof is one
                // exact uniform plane, not a scan of every block.
                int plane=reads.uniformPlane(cover.x0,cover.z0,cover.x1,cover.z1,y);
                if(plane>=0){
                    double h=restFloorHeight(plane);
                    if(Double.isNaN(h)||h>0&&y+h>actual.minY()&&y<actual.maxY())return false;
                    continue;
                }
                for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                    double h=restFloorHeight(reads.state(new BlockPos(x,y,z)).orElse(-1));
                    if(Double.isNaN(h)||h>0&&actual.minX()<x+1&&actual.maxX()>x&&actual.minY()<y+h
                            &&actual.maxY()>y&&actual.minZ()<z+1&&actual.maxZ()>z)return false;
                }
            }
        }
        return true;
    }
    private static final Aabb REST_FARMLAND_SHAPE=new Aabb(0,0,0,1,.9375,1);
    private double restFloorHeight(int state){
        if(state==0)return 0;
        if(state<0||state>=shapes.stateCount()||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                ||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return Double.NaN;
        var boxes=shapes.byState(state).boxes();
        if(boxes.size()!=1)return Double.NaN;
        if(inertEscapeCube(state)&&boxes.getFirst().equals(NEUTRAL_FULL))return 1;
        if(registry.blockType(state)==FARMLAND&&boxes.getFirst().equals(REST_FARMLAND_SHAPE))return .9375;
        return Double.NaN;
    }
    @Override public boolean nativeSnowballGroundImpact(Vec3 feet,Vec3 wanted,calcite.game.BlockRaycast.Hit hit){
        if(!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()||wanted.x()!=0||wanted.z()!=0||wanted.y()>=0
                ||hit==null||hit.missed()||hit.border()||hit.face()!=Direction.UP)return false;
        // The stock clip begins on the ground surface, hence the 0.001
        // inside-ray point is a real additional tiny downward move. Native
        // Thrown.go can land again here after a piston has already reset
        // fall to zero; do not collapse it into the original push.
        double down=(feet.y()+wanted.y()-feet.y())*.001;
        if(hit.point().x()!=feet.x()||hit.point().z()!=feet.z()||hit.point().y()!=feet.y()+down)return false;
        var support=calcite.game.BodyKinematics.support(this::blocks,box(feet),feet,0,0,false).orElse(null);
        if(support==null||!support.equals(hit.block()))return false;
        int state=level.block(support).orElse(-1);
        if(!inertEscapeCube(state)&&!(state>=0&&registry.blockType(state)==FARMLAND))return false;
        // The tiny-displacement projectile go still visits its current
        // dry volume. Refuse any nonneutral fluid or inside effect; the
        // actual supporting shape and block ray prove the landing.
        var body=box(feet).sweep(0,down,0).deflate((double)1e-5F);
        try(var reads=new HeldCollisionReads(level)){
            for(int z=floor(body.minZ());z<=floor(body.maxZ());z++)for(int y=floor(body.minY());y<=floor(body.maxY());y++)for(int x=floor(body.minX());x<=floor(body.maxX());x++){
                var at=new BlockPos(x,y,z);int s=reads.state(at).orElse(-1);
                if(ResidentPistonShape.moving(s)){
                    // The actual downward stock source may still have its
                    // progress=1 moving row until the next block tick.
                    var motion=piston(at);
                    if(motion!=null&&motion.progress()==1F&&motion.extending()&&motion.facing()==0
                            &&!motion.source()&&motion.whole()&&inertEscapeCube(motion.moved()))continue;
                    return false;
                }
                if(s!=0&&!inertEscapeCube(s)&&!(s>=0&&registry.blockType(s)==FARMLAND))return false;
            }
        }
        return true;
    }
    @Override public boolean nativeSmallFireballGrounded(Vec3 feet,BlockPos pushing){
        if(!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean())return false;
        var body=new Aabb(feet.x()-.15625,feet.y(),feet.z()-.15625,feet.x()+.15625,feet.y()+.3125,feet.z()+.15625);
        var support=BodyKinematics.support(this::blocks,body,feet,0,0,false).orElse(null);
        if(support==null)return false;
        int state=level.block(support).orElse(-1);
        if(!inertEscapeCube(state)&&!(state>=0&&registry.blockType(state)==FARMLAND))return false;
        double top=registry.blockType(state)==FARMLAND?.9375:1;
        if(feet.y()!=support.y()+top)return false;
        // Only neutral stock full support and the actual held dry body
        // volume; a matched piston source is already checked by the mover.
        var cut=body.deflate((double)1e-5F);
        try(var reads=new HeldCollisionReads(level)){
            for(int z=floor(cut.minZ());z<=floor(cut.maxZ());z++)for(int y=floor(cut.minY());y<=floor(cut.maxY());y++)for(int x=floor(cut.minX());x<=floor(cut.maxX());x++){
                var at=new BlockPos(x,y,z);int cell=reads.state(at).orElse(-1);
                if(ResidentPistonShape.moving(cell)){
                    var m=piston(at);
                    if(m!=null&&!m.source()&&m.extending()&&m.facing()==0&&inertEscapeCube(m.moved())
                            &&(at.equals(pushing)||m.whole()))continue;
                    return false;
                }
                if(cell!=0&&!inertEscapeCube(cell)&&!(at.equals(support)&&cell>=0&&registry.blockType(cell)==FARMLAND))return false;
            }
        }
        return true;
    }
    @Override public void smallFireballLanded(Aabb body,Vec3 feet,Vec3 moved){
        // The actual .3125 body support, not the .25 loose-item box.
        var support=BodyKinematics.support(this::blocks,body,feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        int state=level.block(on).orElse(-1);
        if(state>=0&&registry.blockType(state)==FARMLAND)farmlandDraw.run();
    }
    private java.util.function.Consumer<Vec3> rocketHoneySound=at->{};
    void rocketHoneySound(java.util.function.Consumer<Vec3> sink){rocketHoneySound=Objects.requireNonNull(sink);}
    @Override public boolean rocketLanded(Vec3 feet,Vec3 moved,boolean silent){
        // move(Vec3,Vec3) uses the conservative collision fence and the same
        // 0.25 body as the free native rocket. Resolve its actual support with
        // that same geometry; do not invent a draw from a merely nearby block.
        var support=calcite.game.BodyKinematics.support(this::blocks,box(feet),feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        int state=level.block(on).orElse(0);
        if(registry.blockType(state)==FARMLAND){farmlandDraw.run();return false;}
        if(state!=HONEY)return false;
        if(!silent)rocketHoneySound.accept(feet);
        return true;
    }
    @Override public boolean landed(calcite.game.ExperienceOrb orb,boolean silent){
        // Native keep_acted consumes the same dimension float for an orb on farmland.
        // The actual orb support, not the narrower loose-item body, selects the effect.
        var on=StockLanding.onBlock(level,orb.position(),orb.support());
        int state=level.block(on).orElse(0);
        if(registry.blockType(state)==FARMLAND){farmlandDraw.run();return false;}
        // Like loose items, an XP orb uses AMBIENT. Silent suppresses sound,
        // not the EntityEvent 54 that the already-paired viewers receive.
        if(state!=HONEY)return false;
        if(!silent)honeySound.accept(orb.position());
        return true;
    }
    @Override public boolean available(ChunkPos column){return level.full(column).isPresent();}
    @Override public boolean residentSearchAccessible(ChunkPos column){return level.entityAccessibleFull(column);}
    @Override public boolean residentSearchKnownClosed(ChunkPos column){return level.fullResidencyOrder(column)==0;}
    private static final int EMBEDDED_STONE=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private static final int EMBEDDED_TARGET=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:target");
    private boolean targetState(int state){return state>=0&&registry.blockType(state)==EMBEDDED_TARGET;}
    private java.util.function.BiConsumer<Vec3,Float> ordinaryArrowSound;
    void ordinaryArrowSound(java.util.function.BiConsumer<Vec3,Float> sound){ordinaryArrowSound=Objects.requireNonNull(sound);}
    @FunctionalInterface interface ArrowLandPrepare {
        LiveSavedVibrations.Candidate prepare(BlockPos hit,java.util.UUID source,java.util.UUID owner,long time);
    }
    @FunctionalInterface interface ArrowLandCommit {
        boolean commit(LiveSavedVibrations.Candidate candidate)throws IOException;
    }
    @FunctionalInterface interface EntityLandPrepare {
        LiveSavedVibrations.Candidate prepare(Vec3 hit,java.util.UUID source,java.util.UUID owner,long time);
    }
    @FunctionalInterface interface DamagingLandPrepare {
        LiveItemEntities.OrderedProjectileLand prepare(Vec3 hit,Vec3 victim,java.util.UUID source,java.util.UUID owner,java.util.UUID damaged,long time);
    }
    private DamagingLandPrepare damagingLandPrepare;
    void ordinaryDamagingProjectileLand(DamagingLandPrepare prepare){damagingLandPrepare=Objects.requireNonNull(prepare);}
    private EntityLandPrepare entityLandPrepare;
    void ordinaryEntityLand(EntityLandPrepare prepare){entityLandPrepare=Objects.requireNonNull(prepare);}
    private ArrowLandPrepare arrowLandPrepare;
    private ArrowLandCommit arrowLandCommit;
    void ordinaryArrowLand(ArrowLandPrepare prepare,ArrowLandCommit commit){
        arrowLandPrepare=Objects.requireNonNull(prepare);arrowLandCommit=Objects.requireNonNull(commit);
    }
    @Override public LiveItemEntities.ArrowLandPost prepareEntityProjectileLand(ResidentProjectileRay.Hit hit,Vec3 from,
            java.util.UUID source,java.util.UUID owner,long time){
        if(entityLandPrepare==null||source==null||!knownEntityLandPrefix(hit,from))return null;
        var candidate=entityLandPrepare.prepare(hit.point(),source,owner,time);
        return candidate==null?null:new LiveItemEntities.ArrowLandPost(candidate);
    }
    @Override public LiveItemEntities.OrderedProjectileLand prepareDamagingFireballLand(ResidentProjectileRay.Hit hit,Vec3 from,Vec3 victim,
            java.util.UUID source,java.util.UUID owner,java.util.UUID damaged,long time){
        if(damagingLandPrepare==null||source==null||damaged==null||!knownEntityLandPrefix(hit,from)||!damaged.equals(hit.uuid()))return null;
        return damagingLandPrepare.prepare(hit.point(),victim,source,owner,damaged,time);
    }
    private boolean knownEntityLandPrefix(ResidentProjectileRay.Hit hit,Vec3 from){
        if(hit==null||hit.player()||!headlessFrameAudienceFree())return false;
        var point=hit.point();double length=Math.abs(point.x()-from.x())+Math.abs(point.y()-from.y())+Math.abs(point.z()-from.z());
        var col=ChunkPos.containing(from.x(),from.z());
        if(!Double.isFinite(length)||length<=0||length>4||!col.equals(ChunkPos.containing(point.x(),point.z()))
                ||!level.fullResident(col)||!level.blocksTicking(col))return false;
        // Prefix of the actual accepted resident ray, through known ordinary
        // air. Unlike a block landing, the Native Landing carries no state.
        var known=new boolean[]{true};
        var checked=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public List<Aabb> boxes(BlockPos p,calcite.game.BlockRaycast.ShapeKind kind){
                if(level.block(p).orElse(-1)!=0)known[0]=false;
                return List.of();
            }
        },from,point,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
        if(!known[0]||!checked.missed())return false;
        return true;
    }
    /** Real accepted same-column stock block ray, after the existing
     * projectile's block effects. No new owner/ticket or fabricated impact. */
    @Override public LiveItemEntities.ArrowLandPost prepareStoneProjectileLand(calcite.game.BlockRaycast.Hit hit,Vec3 from,Vec3 to,
            java.util.UUID source,java.util.UUID owner,long time){
        if(arrowLandPrepare==null||source==null||hit==null||hit.missed()||hit.border()
                ||!shapes.pinnedStock()||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||level.block(hit.block()).orElse(-1)!=EMBEDDED_STONE)return null;
        double length=Math.abs(to.x()-from.x())+Math.abs(to.y()-from.y())+Math.abs(to.z()-from.z());
        if(!Double.isFinite(length)||length>4||length<=0)return null;
        var col=ChunkPos.containing(from.x(),from.z());
        if(!col.equals(ChunkPos.containing(to.x(),to.z()))||!col.equals(ChunkPos.containing(hit.block().x(),hit.block().z()))||
                !level.fullResident(col)||!level.blocksTicking(col))return null;
        // The real accepted first-face ray is independently confirmed over
        // only held ordinary air/stone. A fire-making or dynamic/unknown
        // path is outside this restricted land-post witness.
        var known=new boolean[]{true};
        var checked=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public List<Aabb> boxes(BlockPos p,calcite.game.BlockRaycast.ShapeKind kind){
                int at=level.block(p).orElse(-1);
                if(at==0)return List.of();
                if(at==EMBEDDED_STONE)return List.of(new Aabb(0,0,0,1,1,1));
                known[0]=false;return List.of();
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
        if(!known[0]||!hit.equals(checked))return null;
        var candidate=arrowLandPrepare.prepare(hit.block(),source,owner,time);
        return candidate==null?null:new LiveItemEntities.ArrowLandPost(candidate);
    }
    @Override public java.util.Optional<LiveItemEntities.ArrowLandPost> prepareArrowLand(BlockPos hit,
            java.util.UUID source,java.util.UUID owner,long time){
        int sensors=arrowLandSensors(hit);
        if(sensors<0)return java.util.Optional.empty();
        if(sensors==0)return java.util.Optional.of(new LiveItemEntities.ArrowLandPost(null));
        if(arrowLandPrepare==null)return java.util.Optional.empty();
        var candidate=arrowLandPrepare.prepare(hit,source,owner,time);
        return candidate==null?java.util.Optional.empty():java.util.Optional.of(new LiveItemEntities.ArrowLandPost(candidate));
    }
    @Override public java.util.Optional<LiveItemEntities.ArrowLandPost> prepareArrowLand(calcite.game.BlockRaycast.Hit hit,
            java.util.UUID source,java.util.UUID owner,long time){
        if(!targetState(level.block(hit.block()).orElse(-1)))return prepareArrowLand(hit.block(),source,owner,time);
        if(owner!=null||blockImpacts==null||arrowLandSensors(hit.block())!=0)return java.util.Optional.empty();
        var target=blockImpacts.prepareArrowTarget(hit,time);
        return target==null?java.util.Optional.empty():java.util.Optional.of(new LiveItemEntities.ArrowLandPost(null,target));
    }
    @Override public boolean commitArrowLand(LiveItemEntities.ArrowLandPost post)throws IOException{
        if(post.target()!=null)return blockImpacts!=null&&blockImpacts.commitArrowTarget(post.target());
        return post.candidate()==null||arrowLandCommit!=null&&arrowLandCommit.commit(post.candidate());
    }
    @Override public void ordinaryArrowHitSound(Vec3 at,float pitch){
        if(ordinaryArrowSound==null)throw new IllegalStateException("arrow sound source unavailable");
        ordinaryArrowSound.accept(at,pitch);
    }
    @Override public calcite.game.BlockRaycast.Hit firstArrowStoneHit(Vec3 p,Vec3 motion){
        return firstArrowBlockHit(p,motion,false);
    }
    @Override public calcite.game.BlockRaycast.Hit firstArrowBlockHit(Vec3 p,Vec3 motion,boolean ownerless){
        double length=Math.abs(motion.x())+Math.abs(motion.y())+Math.abs(motion.z());
        if(ordinaryArrowSound==null||!Double.isFinite(length)||length<.25||length>4.)return null;
        boolean spatial=motion.y()!=0.||motion.x()!=0.&&motion.z()!=0.;
        var to=new Vec3(p.x()+motion.x(),p.y()+motion.y(),p.z()+motion.z());
        var body=new Aabb(p.x()-.25,p.y(),p.z()-.25,p.x()+.25,p.y()+.5,p.z()+.25);
        var sweep=body.sweep(motion.x(),motion.y(),motion.z()).inflate(1.,1.,1.);
        var border=growthBorder.get();
        if(border==null||!border.contains(sweep)||border.close(p.x(),p.z(),sweep))return null;
        var column=ChunkPos.containing(p.x(),p.z());
        if(!column.equals(ChunkPos.containing(sweep.minX(),sweep.minZ()))||
                !column.equals(ChunkPos.containing(sweep.maxX(),sweep.maxZ())))return null;
        // Actual swept stock air/stone, or exactly one ownerless target
        // first hit, with enough shell for ordinary block-effects traversal.
        if(sweep.minY()<minY||sweep.maxY()>=maxY||!level.fullResident(column))return null;
        BlockPos target=null;int solids=0;
        for(int x=(int)Math.floor(sweep.minX());x<=Math.floor(sweep.maxX());x++)
            for(int y=(int)Math.floor(sweep.minY());y<=Math.floor(sweep.maxY());y++)
                for(int z=(int)Math.floor(sweep.minZ());z<=Math.floor(sweep.maxZ());z++){
                    var at=new BlockPos(x,y,z);int s=level.block(at).orElse(-1);
                    if(s==0)continue;
                    // New vertical/oblique paths admit just one full cube
                    // in the entire shell: no DDA edge/corner competitor.
                    if(spatial&&++solids>1)return null;
                    if(s==EMBEDDED_STONE)continue;
                    if(!ownerless||blockImpacts==null||!targetState(s)||target!=null)return null;
                    target=at;
                }
        if(level.block(new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()))).orElse(-1)!=0)return null;
        var hit=traceProjectile(p,to);
        if(hit==null||hit.missed()||hit.border())return null;
        int struck=level.block(hit.block()).orElse(-1);
        if(target==null?struck!=EMBEDDED_STONE:!hit.block().equals(target)||!targetState(struck))return null;
        // Native ray face must oppose the corresponding incoming component.
        // Spatial admissions prove the hit strictly inside that full-cube face,
        // far enough from its edges for the native signum backoff and probe.
        boolean approaches=switch(hit.face()){
            case WEST->motion.x()>0.;case EAST->motion.x()<0.;
            case DOWN->motion.y()>0.;case UP->motion.y()<0.;
            case NORTH->motion.z()>0.;case SOUTH->motion.z()<0.;
        };
        if(!approaches||spatial&&!interiorArrowFace(hit))return null;
        int sensors=arrowLandSensors(hit.block());
        return sensors<0||sensors>0&&(target!=null||arrowLandPrepare==null)?null:hit;
    }
    private static boolean interiorArrowFace(calcite.game.BlockRaycast.Hit hit){
        var p=hit.point();var b=hit.block();
        double x=p.x()-b.x(),y=p.y()-b.y(),z=p.z()-b.z();
        return switch(hit.face()){
            case WEST,EAST->interior(y)&&interior(z);
            case DOWN,UP->interior(x)&&interior(z);
            case NORTH,SOUTH->interior(x)&&interior(y);
        };
    }
    private static boolean interior(double coordinate){return coordinate>.125&&coordinate<.875;}
    @Override public boolean noSlimeReceivers(Vec3 at){
        return arrowLandSensors(new BlockPos(floor(at.x()),floor(at.y()),floor(at.z())))==0;
    }
    @Override public String stockSlimeStep(Vec3 at){
        int state=level.block(new BlockPos(floor(at.x()),floor(at.y()-1.0e-5F),floor(at.z()))).orElse(-1);
        if(state<0)return null;
        return switch(registry.commandText(state)){
            case "minecraft:stone","minecraft:bedrock" -> "block.stone.step";
            case "minecraft:dirt" -> "block.gravel.step";
            case "minecraft:grass_block[snowy=false]" -> "block.grass.step";
            default -> null;
        };
    }
    private int arrowLandSensors(BlockPos at){
        // Native PROJECTILE_LAND radius16. Admit no block entity or a unique
        // ordinary saved sensor in this hit column; no generic receivers.
        int count=0;
        for(int x=(at.x()-16)>>4;x<=(at.x()+16)>>4;x++)for(int z=(at.z()-16)>>4;z<=(at.z()+16)>>4;z++){
            var col=new ChunkPos(x,z);var full=level.full(col);
            if(!level.fullResident(col)||full.isEmpty()||full.get().document()==null)return -1;
            var be=full.get().document().tag().children().get("block_entities");
            if(be==null)continue;
            if(!(be instanceof calcite.wire.NbtCodec.ListTag rows))return -1;
            for(var raw:rows.elements()){
                if(!(raw instanceof calcite.wire.NbtCodec.CompoundTag row)||++count!=1||
                        !new StringTag("minecraft:sculk_sensor").equals(row.children().get("id"))||
                        !col.equals(ChunkPos.containing(at.x(),at.z())))return -1;
            }
        }
        return count;
    }
    /** The release lane retains the exact offline projectile UUID and its
     * saved owner, not a new responsible player. It can accept one ordinary
     * sensor or the existing complete headless sensor/shrieker structure;
     * other callers retain their original listener count/authority gates. */
    private int releasedArrowReceivers(BlockPos hit){
        int sensors=arrowLandSensors(hit);
        if(sensors==0)return 0;
        if(arrowLandPrepare==null)return -1;
        if(sensors==1)return 1;
        var center=new Vec3(hit.x()+.5,hit.y()+.5,hit.z()+.5);
        return slimeEventReceiver!=null&&slimeEventReceiver.test(center)?1:-1;
    }
    @Override public java.util.Optional<LiveItemEntities.ArrowLandPost> prepareReleasedArrowLand(calcite.game.BlockRaycast.Hit hit,
            java.util.UUID source,java.util.UUID owner,long time){
        if(hit==null||hit.missed()||hit.border()||!headlessFrameAudienceFree()||hit.face()!=calcite.game.FlowingFluid.Direction.UP
                ||level.block(hit.block()).orElse(-1)!=EMBEDDED_STONE)return java.util.Optional.empty();
        int listeners=releasedArrowReceivers(hit.block());
        if(listeners<0)return java.util.Optional.empty();
        if(listeners==0)return java.util.Optional.of(new LiveItemEntities.ArrowLandPost(null));
        var candidate=arrowLandPrepare.prepare(hit.block(),source,owner,time);
        return candidate==null?java.util.Optional.empty():java.util.Optional.of(new LiveItemEntities.ArrowLandPost(candidate));
    }
    /** Native shouldFall/startFalling and ordinary dry gravity after a
     * retained stone arrow loses its support. Prove the whole short shaft,
     * not only the endpoint ray; the existing resident roster gates still
     * own all possible entity hits and notifications. */
    @Override public boolean releasedArrowAdmission(Vec3 p,Vec3 motion,boolean release){
        // An airborne native saved root remains nonpresenting until the
        // complete roster and neighboring listener owner have arrived.
        // Admission needs the real local shaft but must not require a
        // future block-ticking/listener cut before this column may load.
        return releasedArrowStep(p,motion,release,true)!=null;
    }
    @Override public calcite.game.BlockRaycast.Hit releasedArrowStep(Vec3 p,Vec3 motion,boolean release){
        return releasedArrowStep(p,motion,release,false);
    }
    private calcite.game.BlockRaycast.Hit releasedArrowStep(Vec3 p,Vec3 motion,boolean release,boolean admission){
        if(!headlessFrameAudienceFree()||ordinaryArrowSound==null||motion.x()!=0||motion.z()!=0
                ||!Double.isFinite(motion.y())||motion.y()>0||motion.y()<-4
                ||!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())
                ||p.y()<minY||p.y()>=maxY-2)return null;
        var col=ChunkPos.containing(p.x(),p.z());
        if(!level.fullResident(col)||!admission&&!level.blocksTicking(col))return null;
        int x=floor(p.x()),z=floor(p.z()),by=floor(p.y());
        if(!interior(p.x()-x)||!interior(p.z()-z)||level.block(new BlockPos(x,by,z)).orElse(-1)!=0)return null;
        var shell=new Aabb(p.x()-1.25,p.y()-12,p.z()-1.25,p.x()+1.25,p.y()+1.5,p.z()+1.25);
        if(!col.equals(ChunkPos.containing(shell.minX(),shell.minZ()))||!col.equals(ChunkPos.containing(shell.maxX(),shell.maxZ())))return null;
        var border=growthBorder.get();
        if(border==null||!border.contains(shell)||border.close(p.x(),p.z(),shell))return null;
        int floorY=by-1;
        while(floorY>=minY&&floorY>=by-12){
            int state=level.block(new BlockPos(x,floorY,z)).orElse(-1);
            if(state==EMBEDDED_STONE)break;
            if(state!=0)return null;
            floorY--;
        }
        if(floorY<minY||floorY<by-12||release&&p.y()-(floorY+1.)<=.06)return null;
        // Exactly air above a stock stone base, no side protrusions, fluids,
        // trigger blocks or missing terrain for the actual falling body.
        int x0=floor(shell.minX()),x1=floor(shell.maxX()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
        try(var terrain=new HeldCollisionReads(level)){
            for(int y=floorY;y<=floor(shell.maxY());y++)for(int zz=z0;zz<=z1;zz++)for(int xx=x0;xx<=x1;xx++){
                int state=terrain.state(new BlockPos(xx,y,zz)).orElse(-1);
                if(y==floorY?state!=EMBEDDED_STONE&&state!=0:state!=0)return null;
            }
        }
        var floorPos=new BlockPos(x,floorY,z);
        if(!admission&&releasedArrowReceivers(floorPos)<0)return null;
        var to=new Vec3(p.x(),p.y()+motion.y(),p.z());
        var hit=traceProjectile(p,to);
        if(hit==null||hit.border()||!hit.missed()&&(!hit.block().equals(floorPos)||hit.face()!=calcite.game.FlowingFluid.Direction.UP))return null;
        return hit;
    }
    /** CAL-3051/CAL-3053: actual retained stone arrow tick_start,
     * step_acts before backoff, tick_end fluid peeks and delayed land
     * dispatcher cache. No receiver is committed by the read receipt. */
    @Override public boolean acceptNativeArrowBodyReads(Vec3 before,Vec3 motion,calcite.game.BlockRaycast.Hit ray,
            Vec3 after,boolean embeddedEntry,boolean removed){
        if(!headlessFrameAudienceFree()||nativeRainClimate==null||!(residentFluids instanceof LiveFluidCurrents)
                ||embeddedEntry!=(ray==null)||!LiveItemEntities.boundedDryCarry(motion))return false;
        var moved=embeddedEntry?SavedBodyMotion.REST:motion;
        var bounds=simpleDryCover(before,.5,.5,moved);if(bounds==null)return false;
        // Only actual stock stone or air throughout this accepted dry shaft.
        if(!heldAirRows(bounds))try(var reads=new HeldCollisionReads(level)){
            for(int y=bounds.y0;y<=bounds.y1;y++)for(int z=bounds.z0;z<=bounds.z1;z++)for(int x=bounds.x0;x<=bounds.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state!=0&&state!=EMBEDDED_STONE)return false;
            }
        }
        var prefix=residentReadPlan();prefix.load(readBlock(before,0));
        var body=residentReadPlan();var suffix=residentReadPlan();
        Vec3 stepEnd=before;
        if(embeddedEntry){
            // Native shouldFall probes the tiny point box only where the
            // stored stone differs from the current block. This exact
            // same-column short query cannot reorder a second column.
            if(level.block(readBlock(before,0)).orElse(-1)!=EMBEDDED_STONE){
                int x=floor(before.x()-.0600001)-1,z=floor(before.z()-.0600001)-1;
                int x1=floor(before.x()+.0600001)+1,z1=floor(before.z()+.0600001)+1;
                if((x>>4)!=(x1>>4)||(z>>4)!=(z1>>4))return false;
                body.peek(new BlockPos(x,floor(before.y()),z));
            }
        }else{
            if(ray.border()||motion.x()!=0||motion.z()!=0||motion.y()>0||motion.y()< -4)return false;
            var end=new Vec3(before.x(),before.y()+motion.y(),before.z());
            var checked=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
                public List<Aabb> boxes(BlockPos p,calcite.game.BlockRaycast.ShapeKind kind){
                    body.load(p);
                    return level.block(p).orElse(-1)==EMBEDDED_STONE?List.of(NEUTRAL_FULL):List.of();
                }
            },before,end,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
            if(!checked.equals(ray))return false;
            stepEnd=ray.point();
            var back=ray.missed()?stepEnd:new Vec3(stepEnd.x(),stepEnd.y()-Math.signum(motion.y())*(double).05F,stepEnd.z());
            if(!after.equals(back))return false;
            if(!baseBodyReads(suffix,after,.5F,.5F,0,false))return false;
            if(!ray.missed())eventNowReads(suffix,new Vec3(ray.block().x()+.5,ray.block().y()+.5,ray.block().z()+.5));
        }
        if(!removed){
            var fallback=residentReadPlan();
            NativeInsideReads.direct(fallback,before,stepEnd,.5F,.5F,minY,maxY);
            NativeInsideReads.append(level,body,fallback,before,stepEnd,.5F,.5F,minY,maxY);
        }
        // Actual source order: current block, rain, (shouldFall / ray),
        // inside, rain again, then the baseTick fluid / delayed impact reads.
        if(!level.acceptResidentReads(prefix))return false;
        acceptNativeSlimeRain(before,.5F,false);
        if(!level.acceptResidentReads(body))return false;
        if(!removed)acceptNativeSlimeRain(stepEnd,.5F,false);
        return embeddedEntry||level.acceptResidentReads(suffix);
    }
    @Override public boolean embeddedArrowContact(Vec3 p){
        return embeddedArrowContact(p,false);
    }
    @Override public boolean embeddedArrowContact(Vec3 p,calcite.wire.NbtCodec.Tag state){
        if(LiveEmbeddedArrows.stoneState(state))return embeddedArrowContact(p);
        try{
            int saved=registry.blockStates().decode(state);
            return targetState(saved)&&registry.blockStates().encode(saved).equals(state)&&embeddedArrowContact(p,true);
        }catch(IllegalArgumentException invalid){return false;}
    }
    private boolean embeddedArrowContact(Vec3 p,boolean target){
        if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())||
                Math.abs(p.x())>30_000_000||Math.abs(p.z())>30_000_000||p.y()<minY||p.y()>=maxY)return false;
        // Arrow width/height 0.5f; shouldFall probes a separate ±0.06 cube.
        // A full stone face may be 0.05f behind the saved point. No arbitrary
        // dynamic shape, fluid, rail, cactus, sensor or unloaded terrain here.
        int x0=(int)Math.floor(p.x()-.25),x1=(int)Math.floor(p.x()+.25);
        int y0=(int)Math.floor(p.y()-.06),y1=(int)Math.floor(p.y()+.5);
        int z0=(int)Math.floor(p.z()-.25),z1=(int)Math.floor(p.z()+.25);
        boolean touches=false;int targets=0;
        for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++){
            if(!level.fullResident(new ChunkPos(x>>4,z>>4)))return false;
            int s=level.block(new BlockPos(x,y,z)).orElse(-1);
            boolean isTarget=target&&targetState(s);
            if(s!=0&&s!=EMBEDDED_STONE&&!isTarget)return false;
            if(isTarget&&++targets>1)return false;
            if((target?isTarget:s==EMBEDDED_STONE)&&p.x()+.06>x&&p.x()-.06<x+1.&&p.y()+.06>y&&p.y()-.06<y+1.
                    &&p.z()+.06>z&&p.z()-.06<z+1.)touches=true;
        }
        return touches;
    }
    @Override public int minY(){return minY;}
    private java.util.function.Supplier<calcite.game.BlockRaycast.Border> growthBorder=calcite.game.BlockRaycast.Border::widest;
    void growthBorder(java.util.function.Supplier<calcite.game.BlockRaycast.Border> source){growthBorder=Objects.requireNonNull(source);}
    @Override public Vec3 residentGrowth(Vec3 feet,float oldW,float oldH,float w,float h){
        return ResidentGrowthRoom.settle(feet,oldW,oldH,w,h,growthBorder.get(),area->{
            // Growth must not invent free space where the level's neighboring body is not held.
            for(int x=floor(area.minX()-1e-7)>>4;x<=floor(area.maxX()+1e-7)>>4;x++)
                for(int z=floor(area.minZ()-1e-7)>>4;z<=floor(area.maxZ()+1e-7)>>4;z++)
                    if(!available(new ChunkPos(x,z)))return null;
            return blocks(area);
        });
    }
    @Override public boolean residentInLava(calcite.game.Aabb body){
        return residentFluids!=null&&calcite.game.FluidCurrents.at(residentFluids,body,true,null).lavaDepth()>0;
    }
    @Override public boolean residentInWater(calcite.game.Aabb body){
        return residentFluids!=null&&calcite.game.FluidCurrents.at(residentFluids,body,true,null).waterDepth()>0;
    }
    private static final int POWDER_SNOW=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:powder_snow");
    /** Endpoint portion of the powder-snow inside check; ordinary residents do not yet own the full swept freeze state. */
    @Override public boolean residentPowderEndpoint(Aabb body,double fall){
        var inner=body.deflate((double)1.0e-5F);
        for(int x=floor(inner.minX());x<=floor(inner.maxX());x++)
            for(int y=Math.max(minY,floor(inner.minY()));y<=Math.min(maxY-1,floor(inner.maxY()));y++)
                for(int z=floor(inner.minZ());z<=floor(inner.maxZ());z++){
                    var state=level.block(new BlockPos(x,y,z));
                    if(state.isPresent()&&registry.blockType(state.getAsInt())==POWDER_SNOW
                            &&(fall<=2.5||body.minY()<y+(double).9F))return true;
                }
        return false;
    }
    void residentFluids(calcite.game.FluidCurrents.Blocks cells){residentFluids=Objects.requireNonNull(cells);}
    @Override public calcite.game.BodyKinematics.Fall residentFall(Aabb box,Vec3 ask,Vec3 moved,double prior,boolean land){
        return residentFluids==null?LiveItemEntities.World.super.residentFall(box,ask,moved,prior,land)
                :ResidentFallContact.after(residentFluids,box,ask,moved,prior,land);
    }
    @Override public calcite.game.BodyKinematics.Fall residentLivingFall(Aabb box,Vec3 feet,float width,float height,
                                                                          Vec3 ask,Vec3 moved,double prior,boolean land){
        return residentFluids==null?LiveItemEntities.World.super.residentLivingFall(box,feet,width,height,ask,moved,prior,land)
                :ResidentFallContact.afterLiving(residentFluids,box,feet,width,height,ask,moved,prior,land);
    }
    // Native inside_walk's inclusive enclosing span, before visiting any
    // cell. The f32 width/2 and exact-bound guard belong to the body owner.
    private static ColliderBounds nativeInsideBounds(Vec3 feet,float width,float height,Vec3 moved){
        double half=width/2F,eps2=2*(double)1.0e-5F;
        var end=new Vec3(feet.x()+moved.x(),feet.y()+moved.y(),feet.z()+moved.z());
        double x0=Math.min(feet.x(),end.x())-half,y0=Math.min(feet.y(),end.y()),z0=Math.min(feet.z(),end.z())-half;
        double x1=Math.max(feet.x(),end.x())+half,y1=Math.max(feet.y(),end.y())+height,z1=Math.max(feet.z(),end.z())+half;
        boolean exact=x0>-16_000_000&&x1<16_000_000&&y0>-16_000_000&&y1<16_000_000&&z0>-16_000_000&&z1<16_000_000
                &&width>=eps2&&height>=eps2;
        double pad=exact?0:1e-3;
        return new ColliderBounds(floor(x0-pad),floor(y0-pad),floor(z0-pad),floor(x1+pad),floor(y1+pad),floor(z1+pad));
    }
    // Source InsideFacts marks dry no-kind stock blocks without BLOCK_INSIDE
    // callbacks plain. This conservative stock subset includes all established
    // neutral support and air states. Unknown, custom, sticky and fluid cells
    // retain the full inside walk, including its first nonplain contact.
    private static final boolean[] NATIVE_PLAIN_STOCK=plainStockStates();
    private static boolean[] plainStockStates(){
        var reg=VanillaWorldRegistries.v26_4_1();var result=new boolean[reg.blockStates().size()];
        for(int s=0;s<result.length;s++){
            String key=reg.commandText(s);
            result[s]=switch(key){case "minecraft:air","minecraft:cave_air","minecraft:void_air","minecraft:stone",
                    "minecraft:dirt","minecraft:bedrock","minecraft:grass_block[snowy=false]"->true;default->false;};
        }
        return result;
    }
    private static boolean nativePlainCell(int state){return state>=0&&state<NATIVE_PLAIN_STOCK.length&&NATIVE_PLAIN_STOCK[state];}
    private boolean nativePlainInside(ColliderBounds b){return nativeInsideSpan(b,false);}
    private boolean nativeInsideSpan(ColliderBounds b,boolean airOnly){
        if(!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents)||grazingEdits==null
                ||!grazingEdits.stablePassiveSupport()||b.y0<minY||b.y1>=maxY||b.y0>b.y1
                ||b.x0>b.x1||b.z0>b.z1||(b.x0>>4)!=(b.x1>>4)||(b.z0>>4)!=(b.z1>>4))return false;
        try{
            var held=level.editable(new ChunkPos(b.x0>>4,b.z0>>4));if(held.isEmpty())return false;
            var column=held.orElseThrow().world();
            if(column.stockAirRows(b.y0,b.y1))return true;
            // Native Level.read_plain is scoped to a FULL column; no other
            // holder is requested or touched while establishing this proof.
            for(int y=b.y0;y<=b.y1;y++)for(int z=b.z0;z<=b.z1;z++)for(int x=b.x0;x<=b.x1;x++)
                {int state=column.block(x&15,y,z&15);if(airOnly?!climbExitAir(state):!nativePlainCell(state))return false;}
            return true;
        }catch(IOException ex){return false;}
    }
    boolean nativePlainInside(Vec3 feet,float width,float height,Vec3 moved){
        return nativePlainInside(nativeInsideBounds(feet,width,height,moved));
    }
    @Override public LiveItemEntities.LivingFall residentLivingEffects(Aabb box,Vec3 feet,float width,float height,
                                                                       Vec3 ask,Vec3 moved,double prior,boolean land){
        if(residentFluids==null)return LiveItemEntities.World.super.residentLivingEffects(box,feet,width,height,ask,moved,prior,land);
        // The existing pure held-row proof covers the enclosing inside span.
        // No fluid or sticky candidate lives in these certified empty rows.
        // Include arithmetic rounding from the source's rebuilt endpoint
        // boxes, including exact integer bounds in either axial direction.
        var raw=box.sweep(moved.x(),moved.y(),moved.z());
        var enclosing=nativeInsideBounds(feet,width,height,moved);
        var outcome=new ColliderBounds(Math.min(enclosing.x0,floor(raw.minX())),
                Math.min(enclosing.y0,floor(raw.minY())),
                Math.min(enclosing.z0,floor(raw.minZ())),
                Math.max(enclosing.x1,floor(raw.maxX())),
                Math.max(enclosing.y1,floor(raw.maxY())),
                Math.max(enclosing.z1,floor(raw.maxZ())));
        if(nativePlainInside(outcome))return new LiveItemEntities.LivingFall(
                BodyKinematics.fall(prior,moved.y(),false,false,land),LiveItemEntities.ResidentStuck.NONE);
        var sweep=raw.inflate(.001,.001,.001);
        var bounds=new ColliderBounds(floor(sweep.minX()),floor(sweep.minY()),floor(sweep.minZ()),
                floor(sweep.maxX()),floor(sweep.maxY()),floor(sweep.maxZ()));
        if(heldAirRows(bounds))return new LiveItemEntities.LivingFall(ResidentFallContact.after(residentFluids,box,ask,moved,prior,land),
                LiveItemEntities.ResidentStuck.NONE);
        return ResidentFallContact.afterLivingEffects(residentFluids,box,feet,width,height,ask,moved,prior,land);
    }
    @Override public LiveItemEntities.LivingFall residentLivingEffectsWithLid(Aabb box,Vec3 feet,float width,float height,
            Vec3 ask,Vec3 moved,double prior,boolean land,double precedingDy){
        return residentFluids==null?LiveItemEntities.World.super.residentLivingEffectsWithLid(box,feet,width,height,ask,moved,prior,land,precedingDy):
                ResidentFallContact.afterLivingEffectsWithLid(residentFluids,box,feet,width,height,ask,moved,prior,land,precedingDy);
    }
    @Override public boolean dryHeadlessCreakingStill(Vec3 feet,boolean grounded){
        if(feet==null||level.hasRegisteredPlayers()||grazingEdits==null||!grazingEdits.stablePassiveSupport())return false;
        // Native stock creaking is .9F wide and 2.7F high. NoAI
        // skips travel even with a retained nonzero delta; stepOn and
        // finish_moves still run. Require a whole neutral dry support
        // layer with exact feet height when the saved OnGround is true,
        // otherwise the original complete held-air proof. No hazards or
        // positive fall are admitted, and no support is synthesized.
        var still=new Vec3(0,0,0);
        return grounded?simpleDryFloor(feet,(double).9F,(double)2.7F,still,true)!=null:
                simpleDryAir(feet,(double).9F,(double)2.7F,still)!=null;
    }
    @Override public Boolean savedCreakingHeartMatch(BlockPos home,java.util.UUID uuid){
        // Native heart_protects compares the actual block type then its
        // saved UUID. This is only the known held relation, not setting
        // a live protector flag or asking for a neighboring chunk.
        if(!shapes.pinnedStock()||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||home.y()<minY||home.y()>=maxY||!residentSearchAccessible(new ChunkPos(home.x()>>4,home.z()>>4)))return null;
        var state=level.block(home);
        if(state.isEmpty()||state.getAsInt()<0||state.getAsInt()>=shapes.stateCount())return null;
        if(registry.blockType(state.getAsInt())!=registry.blockTypeId("minecraft:creaking_heart"))return false;
        var tag=grazingEdits.blockEntity(home);
        if(tag.isEmpty())return false;
        var data=tag.orElseThrow();
        if(!grazingEdits.uniqueBlockEntity(home,data)
                ||!new StringTag("minecraft:creaking_heart").equals(data.children().get("id")))return null;
        return uuid.equals(calcite.game.EntityUuids.read(data.children().get("creaking")));
    }
    /** Existing passive stock world, no new ticket or audience. */
    @Override public boolean headlessFrameAudienceFree(){
        return !level.hasRegisteredPlayers()&&shapes.pinnedStock()&&grazingEdits!=null&&grazingEdits.stablePassiveSupport();
    }
    private boolean ordinaryFrameCube(int state){
        if(state<0||state>=shapes.stateCount())return false;
        String key=registry.commandText(state);
        return (key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")||
                key.equals("minecraft:grass_block[snowy=false]"))&&ResidentSpawnPosition.fullCollision(state)&&
                shapes.byState(state).boxes().equals(java.util.List.of(new Aabb(0,0,0,1,1,1)));
    }
    @Override public Boolean headlessPaintingSupport(StockHeadlessPainting.Body painting){
        if(!headlessFrameAudienceFree())return null;
        var box=painting.popBox();var back=painting.supportBox();var at=painting.anchor();
        if(box.minY()<minY+1.0||box.maxY()>=maxY-1.0||
                !available(new ChunkPos(at.x()>>4,at.z()>>4)))return null;
        boolean colliding=false,supported=true;
        // Native pop collision and support-box inclusive cell loop.
        // Only held air/known full stock cubes: no projecting or
        // context-sensitive shape, custom callback or diode admission.
        int x0=floor(Math.min(box.minX(),back.minX()))-1,x1=floor(Math.max(box.maxX(),back.maxX()))+1;
        int y0=floor(Math.min(box.minY(),back.minY()))-1,y1=floor(Math.max(box.maxY(),back.maxY()))+1;
        int z0=floor(Math.min(box.minZ(),back.minZ()))-1,z1=floor(Math.max(box.maxZ(),back.maxZ()))+1;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                var state=reads.state(new BlockPos(x,y,z));if(state.isEmpty())return null;
                boolean air=climbExitAir(state.getAsInt()),cube=ordinaryFrameCube(state.getAsInt());
                if(!air&&!cube)return null;
                if(cube&&box.intersects(new Aabb(x,y,z,x+1,y+1,z+1)))colliding=true;
                if(x>=floor(back.minX())&&x<=floor(back.maxX())&&y>=floor(back.minY())&&y<=floor(back.maxY())&&
                        z>=floor(back.minZ())&&z<=floor(back.maxZ())&&!cube)supported=false;
            }
        }
        var border=growthBorder.get();if(border==null)return null;
        return !colliding&&supported&&border.contains(box.minX(),box.minZ())&&border.contains(box.maxX(),box.maxZ());
    }
    @Override public Boolean headlessFrameSupport(StockHeadlessFrame.Body frame){
        if(!headlessFrameAudienceFree())return null;
        var at=frame.anchor();
        if(at.y()<minY+1||at.y()>=maxY-1||!available(new ChunkPos(at.x()>>4,at.z()>>4)))return null;
        // Native pop box is wholly within the anchor cell. The conservative
        // surrounding shell rules out every extending/contextual collider.
        // Known full cubes touching its outer face do not meet the box.
        int here=-1,support=-1;var back=frame.support();
        try(var reads=new HeldCollisionReads(level)){
            for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=at.offset(x,y,z);var st=reads.state(p);
                if(st.isEmpty())return null;
                int state=st.getAsInt();
                if(!climbExitAir(state)&&!ordinaryFrameCube(state))return null;
                if(p.equals(at))here=state;
                if(p.equals(back))support=state;
            }
        }
        var border=growthBorder.get();var box=frame.popBox();
        if(border==null||here<0||support<0)return null;
        return climbExitAir(here)&&ordinaryFrameCube(support)&&
                border.contains(box.minX(),box.minZ())&&border.contains(box.maxX(),box.maxZ());
    }
    @Override public boolean headlessFrameBreakClear(StockHeadlessFrame.Body frame){
        if(!headlessFrameAudienceFree()||arrowLandSensors(frame.anchor())!=0)return false;
        // BLOCK_CHANGE and PROJECTILE_LAND have the same native radius16.
        // This zero-receiver proof rejects every held block-entity row.
        // The actual resident owner independently proves no entity listener.
        // Native hanging_signal uses the air source, adjacent comparator
        // or one after a conductor. The admitted ring has none or custom callbacks.
        var at=frame.anchor();
        try(var reads=new HeldCollisionReads(level)){
            for(var d:java.util.List.of(Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST)){
                var adjacent=reads.state(d.move(at));var beyond=reads.state(d.move(d.move(at)));
                if(adjacent.isEmpty()||beyond.isEmpty())return false;
                if(!climbExitAir(adjacent.getAsInt())&&!ordinaryFrameCube(adjacent.getAsInt()))return false;
                if(!climbExitAir(beyond.getAsInt())&&!ordinaryFrameCube(beyond.getAsInt()))return false;
            }
        }
        return true;
    }
    /** Native cushion outline union for the exact dry stable stock subset.
     * A full current-cell body remains outside this receipt: its native
     * suffocating (and other material effects) require a different owner. */
    record CushionOutline(double minY,double maxY,boolean full){
        boolean anchors(double feet,int cellY){
            return maxY>minY&&feet>cellY+minY&&feet-.015625<cellY+maxY;
        }
    }
    private static final CushionOutline EMPTY_CUSHION_OUTLINE=new CushionOutline(0,0,false);
    // The native empty-context outline of each of these stock slab/stair
    // states has the same bounding union as its pinned collision boxes.
    // Partial shapes cannot cover the body by the native suffocation rule.
    // The independent Calx table fixture verifies the complete shape class,
    // including all dry stair orientations and slab variants.
    static CushionOutline staticDryCushionOutline(MovementShapeCatalog shapes,VanillaWorldRegistries registry,int state){
        if(state<0||state>=shapes.stateCount())return null;
        String key=registry.commandText(state);
        if((key.equals("minecraft:air")||key.equals("minecraft:cave_air")||key.equals("minecraft:void_air"))
                &&shapes.byState(state).boxes().isEmpty())return EMPTY_CUSHION_OUTLINE;
        int i=key.indexOf('[');String name=i<0?key:key.substring(0,i);
        boolean slab=name.endsWith("_slab"),stair=name.endsWith("_stairs");
        boolean whole=key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")
                ||key.equals("minecraft:grass_block[snowy=false]");
        if(!whole&&!slab&&!stair||key.contains("waterlogged=true"))return null;
        var boxes=shapes.byState(state).boxes();
        if(boxes.isEmpty())return null;
        if(whole&&(!ResidentSpawnPosition.fullCollision(state)||!boxes.equals(java.util.List.of(new Aabb(0,0,0,1,1,1)))))return null;
        // Native cushion_anchored tests the AABB union of the outline,
        // not an individual collider. All selected shapes are confined
        // to this whole horizontal footprint; no moved or lidded state.
        double minY=1,maxY=0,minX=1,maxX=0,minZ=1,maxZ=0;
        for(var box:boxes){
            minX=Math.min(minX,box.minX());maxX=Math.max(maxX,box.maxX());
            minY=Math.min(minY,box.minY());maxY=Math.max(maxY,box.maxY());
            minZ=Math.min(minZ,box.minZ());maxZ=Math.max(maxZ,box.maxZ());
        }
        if(minX!=0||minZ!=0||maxX!=1||maxZ!=1||minY<0||maxY>1||minY>=maxY)return null;
        boolean full=ResidentSpawnPosition.fullCollision(state);
        return new CushionOutline(minY,maxY,full);
    }
    @Override public Boolean headlessCushionSupport(Vec3 feet){
        // No audience expansion: an actual level player, even a
        // spectator, stops this bounded headless owner.
        if(level.hasRegisteredPlayers()||!shapes.pinnedStock()||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||feet.x()!=floor(feet.x())+.5||feet.z()!=floor(feet.z())+.5
                ||(feet.y()!=floor(feet.y())&&feet.y()!=floor(feet.y())+.5)
                ||feet.y()<minY+1.0||feet.y()>=maxY)return null;
        int x=floor(feet.x()),y=floor(feet.y()),z=floor(feet.z());
        var column=new ChunkPos(x>>4,z>>4);if(!available(column))return null;
        // Native next-down/next-up footprint bounds select one X/Z.
        // At a half-block surface the anchor query starts in this
        // cell; at integer Y it extends into the preceding cell.
        // The actual dry stocked current state also proves no fluid,
        // no fire, and a nonsuffocating (air or partial solid) body.
        try(var reads=new HeldCollisionReads(level)){
            var here=reads.state(new BlockPos(x,y,z));
            if(here.isEmpty())return null;
            var body=staticDryCushionOutline(shapes,registry,here.getAsInt());
            if(body==null||body.full())return null;
            if(feet.y()!=y)return body.anchors(feet.y(),y);
            var below=reads.state(new BlockPos(x,y-1,z));
            if(below.isEmpty())return null;
            var support=staticDryCushionOutline(shapes,registry,below.getAsInt());
            if(support==null)return null;
            return support.anchors(feet.y(),y-1)||body.anchors(feet.y(),y);
        }
    }
    @Override public int minimumY(){return minY;}
    @Override public java.util.List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){
        return blocks(area,true);
    }
    private java.util.List<calcite.game.BodyKinematics.Contact> blocks(Aabb area,boolean missingSolid){
        try(var reads=shapes.pinnedStock()?new HeldCollisionReads(level):null){
            return blocks(area,missingSolid,reads);
        }
    }
    private java.util.List<calcite.game.BodyKinematics.Contact> blocks(Aabb area,boolean missingSolid,HeldCollisionReads reads){
        int x0=floor(area.minX()),x1=floor(area.maxX()),y0=floor(area.minY())-1,y1=floor(area.maxY()),
                z0=floor(area.minZ()),z1=floor(area.maxZ());
        var bounds=colliderBounds(area,x0,y0,z0,x1,y1,z1);
        if(heldAirSweep(bounds,reads))return java.util.List.of();
        var out=new ArrayList<calcite.game.BodyKinematics.Contact>();
        java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit=(pos,shape)->out.add(new calcite.game.BodyKinematics.Contact(pos,shape));
        collectShell(area,x0,y0,z0,x1,y1,z1,bounds,missingSolid,hit,reads);
        return java.util.List.copyOf(out);
    }
    /** A read-only full-row proof, never a load or ticket. Check the whole
     * existing collider shell, including neighboring moving piston/lid rows.
     * Unheld columns, unknown dimensions, and non-stock catalogs must use the
     * same individual block reads and missing-column policy as before. */
    private boolean heldAirRows(ColliderBounds bounds){
        if(!shapes.pinnedStock()||bounds.y0<minY||bounds.y1>=maxY||
                bounds.y0>bounds.y1||bounds.x0>bounds.x1||bounds.z0>bounds.z1)return false;
        try{
            for(int z=bounds.z0>>4;z<=bounds.z1>>4;z++)
                for(int x=bounds.x0>>4;x<=bounds.x1>>4;x++){
                    var held=level.editable(new ChunkPos(x,z));
                    if(held.isEmpty()||!held.orElseThrow().world().stockAirRows(bounds.y0,bounds.y1))return false;
                }
            return true;
        }catch(IOException invalid){
            // The ordinary ordered collector owns read/shape failures. Its
            // corner exclusions may never examine the column of this probe.
            return false;
        }
    }
    /** The existing item collider accepts missing neighboring rows only
     * while its entire center remains in one held column. Prove every
     * physically present row, while leaving absent rows genuinely absent. */
    private boolean heldOrMissingAirRows(ColliderBounds b){
        try{
            for(int z=b.z0>>4;z<=b.z1>>4;z++)for(int x=b.x0>>4;x<=b.x1>>4;x++){
                var pos=new ChunkPos(x,z);var held=level.editable(pos);
                if(held.isPresent()){
                    if(!held.orElseThrow().world().stockAirRows(b.y0,b.y1))return false;
                }else if(level.fullResident(pos))return false;
            }
            return true;
        }catch(IOException invalid){return false;}
    }
    private boolean heldAirSweep(ColliderBounds bounds,HeldCollisionReads reads){
        return heldAirRows(bounds)&&(reads==null||reads.rememberAirSweep(bounds.x0,bounds.y0,bounds.z0,bounds.x1,bounds.y1,bounds.z1));
    }
    private static final int SOURCE_LAVA=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:lava"));
    private Aabb stockWaterSweep(Vec3 at,Vec3 v,double half,double height,double reach,boolean admission){
        return stockNonLavaSweep(at,v,half,height,reach,admission,true);
    }
    private Aabb stockNonLavaSweep(Vec3 at,Vec3 v,double half,double height,double reach,boolean admission,boolean requireWater){
        return stockNonLavaSweep(at,v,half,height,reach,admission,requireWater,false);
    }
    private Aabb stockNonLavaSweep(Vec3 at,Vec3 v,double half,double height,double reach,boolean admission,boolean requireWater,boolean waterNearby){
        return stockPureFluidSweep(at,v,half,height,reach,admission,requireWater,waterNearby,false);
    }
    private Aabb stockPureFluidSweep(Vec3 at,Vec3 v,double half,double height,double reach,boolean admission,
                                     boolean requireFluid,boolean nearby,boolean lava){
        if(!shapes.pinnedStock()||!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()
                ||!(residentFluids instanceof LiveFluidCurrents)
                ||!Double.isFinite(at.x())||!Double.isFinite(at.y())||!Double.isFinite(at.z())
                ||!(Math.abs(v.x())<=.25&&Math.abs(v.y())<=.25&&Math.abs(v.z())<=.25))return null;
        var column=ChunkPos.containing(at.x(),at.z());
        if(!level.fullResident(column)||!admission&&!level.blocksTicking(column))return null;
        // Generic item water still requires actual water feet. The
        // separately proved orb boundary may start in air if the complete
        // same-column neutral shell contains actual ordinary water.
        int stateAtFeet=level.block(new BlockPos(floor(at.x()),floor(at.y()),floor(at.z()))).orElse(-1);
        int type=lava?LAVA_TYPE:WATER_TYPE;
        if(stateAtFeet<0||registry.blockType(stateAtFeet)!=type&&(requireFluid||stateAtFeet!=0))return null;
        var body=new Aabb(at.x()-half,at.y(),at.z()-half,at.x()+half,at.y()+height,at.z()+half);
        // 0.25 incoming + 0.014 current or minimum boost, then up to 0.04 gravity:
        // this enclosure covers the entire one-tick movement whichever way it goes.
        var sweep=body.inflate(reach,reach,reach);var shell=sweep.inflate(1,1,1);
        var border=growthBorder.get();
        if(!column.equals(ChunkPos.containing(shell.minX(),shell.minZ()))||!column.equals(ChunkPos.containing(shell.maxX(),shell.maxZ()))
                ||shell.minY()<minY||shell.maxY()>=maxY||border==null||!border.contains(sweep)||border.close(at.x(),at.z(),sweep))return null;
        // Most ordinary dry orbs are in fluid-free sections. A held
        // exact count rules out nearby water before any scalar shell walk.
        if(nearby&&!residentFluids.hasFluidSections(column.x(),column.z(),floor(shell.minY()),floor(shell.maxY())))return null;
        boolean sawFluid=false;
        try(var proof=new HeldCollisionReads(level)){
            for(int y=floor(shell.minY());y<=floor(shell.maxY());y++)for(int z=floor(shell.minZ());z<=floor(shell.maxZ());z++)
                for(int x=floor(shell.minX());x<=floor(shell.maxX());x++){
                    int state=proof.state(new BlockPos(x,y,z)).orElse(-1);
                    if(state<0)return null;
                    if(state==0)continue;
                    if(registry.blockType(state)==type){sawFluid=true;continue;}
                    if(!inertEscapeCube(state)||new Aabb(x,y,z,x+1,y+1,z+1).intersects(sweep))return null;
                }
        }
        return nearby&&!sawFluid?null:body;
    }
    @Override public boolean nativeOrbBurnDeparture(Vec3 at,Vec3 v){
        // Same already-held neutral air/water sweep and body/eyes as the
        // ordinary orb's boundary owner. This terminal observation needs
        // no nearby water and never activates an ordinary fluid body.
        var body=stockNonLavaSweep(at,v,.25,.5,.30,false,false);if(body==null)return false;
        var delegate=(LiveFluidCurrents)residentFluids;
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan,true);
        var fluid=calcite.game.FluidCurrents.at(reads,body,false,new calcite.game.FluidCurrents.Eyes(
                floor(at.x()),at.y()+(double)calcite.game.ExperienceOrb.EYES,floor(at.z())));
        // No splash, no movement or actual new water/current owner is
        // returned. Native out-of-lava fire_tick retires the old body.
        return reads.valid&&fluid.lavaDepth()==0&&level.acceptResidentReads(plan);
    }
    /** ExperienceOrb.tick_start asks Body.update_fluids before eye buoyancy. The orb
     * intentionally never splashes or advances its body RNG when entering water. */
    @Override public LiveItemEntities.NativeProjectileFluid nativeOrbWater(Vec3 at,Vec3 v,boolean admission){
        // Only an actual ordinary water neighborhood can take this seeded
        // boundary owner. A dry free body far from water keeps its
        // preceding dry read/escape owner unchanged.
        var body=stockNonLavaSweep(at,v,.25,.5,.30,admission,false,true);if(body==null)return null;
        var delegate=(LiveFluidCurrents)residentFluids;
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan,true);
        var fluid=calcite.game.FluidCurrents.at(reads,body,false,new calcite.game.FluidCurrents.Eyes(floor(at.x()),at.y()+(double)calcite.game.ExperienceOrb.EYES,floor(at.z())));
        if(!reads.valid||fluid.lavaDepth()>0||!admission&&!level.acceptResidentReads(plan))return null;
        boolean wet=fluid.waterDepth()>0;
        return new LiveItemEntities.NativeProjectileFluid(wet,fluid.waterEyes(),wet?fluid.waterCurrent().push(.014,false,v):v);
    }
    /** ItemEntity.tick_moving and tick_after each apply water current.
     * The held neutral shell encloses both reads and the complete one-turn
     * sweep; entering/leaving water, a splash, mixed fluids and effects
     * are deliberately not part of this ordinary continuously-wet path. */
    @Override public LiveItemEntities.NativeItemWater nativeItemWater(Vec3 at,Vec3 v,boolean noGravity,boolean admission){
        var body=stockWaterSweep(at,v,.125,.25,.31,admission);if(body==null)return null;
        var delegate=(LiveFluidCurrents)residentFluids;
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan,true);
        var eyes=new calcite.game.FluidCurrents.Eyes(floor(at.x()),at.y()+(double).2125F,floor(at.z()));
        var first=calcite.game.FluidCurrents.at(reads,body,false,eyes);
        if(!reads.valid||first.waterDepth()<=0||first.lavaDepth()>0)return null;
        var requested=first.waterCurrent().push(.014,false,v);
        if(first.waterDepth()>(double).1F){
            double lift=requested.y()<(double).06F?(double).0005F:0.0;
            requested=new Vec3(requested.x()*(double).99F,requested.y()+lift,requested.z()*(double).99F);
        }else if(!noGravity)requested=new Vec3(requested.x(),requested.y()-.04,requested.z());
        var to=new Vec3(at.x()+requested.x(),at.y()+requested.y(),at.z()+requested.z());
        // Resolved move is unchanged in this enclosure; floor/eye math
        // must rebuild the final box at the new feet, not offset old bounds.
        int atEnd=level.block(new BlockPos(floor(to.x()),floor(to.y()),floor(to.z()))).orElse(-1);
        if(atEnd<0||registry.blockType(atEnd)!=WATER_TYPE)return null;
        var end=new Aabb(to.x()-.125,to.y(),to.z()-.125,to.x()+.125,to.y()+.25,to.z()+.125);
        var second=calcite.game.FluidCurrents.at(reads,end,false,
                new calcite.game.FluidCurrents.Eyes(floor(to.x()),to.y()+(double).2125F,floor(to.z())));
        if(!reads.valid||second.waterDepth()<=0||second.lavaDepth()>0)return null;
        var dragged=new Vec3(requested.x()*(double).98F,requested.y()*(double).98F,requested.z()*(double).98F);
        // With a same-column shell every intervening collider/inside read
        // addresses the same cache key; no neighboring ticket is touched.
        if(!admission&&!level.acceptResidentReads(plan))return null;
        return new LiveItemEntities.NativeItemWater(requested,second.waterCurrent().push(.014,false,dragged));
    }
    /** Ordinary unpatched fire-resistant loose item only. The caller
     * separately proves that actual stock default; this supplies its two
     * native lava-current reads and exact nonliving drag in current held
     * neutral lava, never an ignition/damage or fluid-boundary owner. */
    @Override public LiveItemEntities.NativeItemLava nativeItemLava(Vec3 at,Vec3 v,boolean noGravity,boolean admission){
        var body=stockPureFluidSweep(at,v,.125,.25,.31,admission,true,false,true);if(body==null)return null;
        var delegate=(LiveFluidCurrents)residentFluids;
        var plan=residentReadPlan();var reads=new OrdinaryStockFluidReads(delegate,plan,false,false,true);
        var first=calcite.game.FluidCurrents.at(reads,body,false,
                new calcite.game.FluidCurrents.Eyes(floor(at.x()),at.y()+(double).2125F,floor(at.z())));
        if(!reads.valid||first.lavaDepth()<=0||first.waterDepth()>0)return null;
        double scale=delegate.fastLava()?.007:.0023333333333333335;
        var requested=first.lavaCurrent().push(scale,false,v);
        if(first.lavaDepth()>(double).1F){
            double lift=requested.y()<(double).06F?(double).0005F:0.0;
            requested=new Vec3(requested.x()*(double).95F,requested.y()+lift,requested.z()*(double).95F);
        }else if(!noGravity)requested=new Vec3(requested.x(),requested.y()-.04,requested.z());
        var to=new Vec3(at.x()+requested.x(),at.y()+requested.y(),at.z()+requested.z());
        int atEnd=level.block(new BlockPos(floor(to.x()),floor(to.y()),floor(to.z()))).orElse(-1);
        if(atEnd<0||registry.blockType(atEnd)!=LAVA_TYPE)return null;
        var end=new Aabb(to.x()-.125,to.y(),to.z()-.125,to.x()+.125,to.y()+.25,to.z()+.125);
        var second=calcite.game.FluidCurrents.at(reads,end,false,
                new calcite.game.FluidCurrents.Eyes(floor(to.x()),to.y()+(double).2125F,floor(to.z())));
        if(!reads.valid||second.lavaDepth()<=0||second.waterDepth()>0)return null;
        var dragged=new Vec3(requested.x()*(double).98F,requested.y()*(double).98F,requested.z()*(double).98F);
        if(!admission&&!level.acceptResidentReads(plan))return null;
        return new LiveItemEntities.NativeItemLava(requested,second.lavaCurrent().push(scale,false,dragged));
    }
    @Override public boolean nativeOrbLavaShell(Vec3 feet,boolean admission){
        if(!headlessFrameAudienceFree()||!(residentFluids instanceof LiveFluidCurrents)||nativeRainActive.getAsBoolean()
                ||!Double.isFinite(feet.x())||!Double.isFinite(feet.y())||!Double.isFinite(feet.z()))return false;
        // A source lava cell at the orb's feet replaces the preceding
        // fluid current and gravity with the synchronized ±.2F,+.2F bob.
        // Positively prove every cell the .5F body could sweep through;
        // no mixed fluid, block effect, collision, boundary or guess.
        double reach=.25+(double).2F;
        var swept=new Aabb(feet.x()-reach,feet.y(),feet.z()-reach,feet.x()+reach,feet.y()+.5+(double).2F,feet.z()+reach);
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(!column.equals(ChunkPos.containing(swept.minX(),swept.minZ()))||!column.equals(ChunkPos.containing(swept.maxX(),swept.maxZ()))
                ||swept.minY()<minY||swept.maxY()>=maxY||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return false;
        var border=growthBorder.get();if(border==null||!border.contains(swept)||border.close(feet.x(),feet.z(),swept))return false;
        try(var reads=new HeldCollisionReads(level)){
            int x0=floor(swept.minX()),x1=floor(swept.maxX()),z0=floor(swept.minZ()),z1=floor(swept.maxZ());
            for(int y=floor(swept.minY());y<=floor(swept.maxY());y++){
                int uniform=reads.uniformPlane(x0,z0,x1,z1,y);
                if(uniform>=0){if(uniform!=SOURCE_LAVA)return false;}
                else for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)if(reads.state(new BlockPos(x,y,z)).orElse(-1)!=SOURCE_LAVA)return false;
            }
        }
        return true;
    }
    @Override public boolean underwaterEyes(calcite.game.ExperienceOrb orb){
        var p=orb.position();return fluid(new Vec3(p.x(),p.y()+calcite.game.ExperienceOrb.EYES-.125,p.z()))==LiveItemEntities.Fluid.WATER;
    }
    @Override public boolean inLavaBlock(calcite.game.ExperienceOrb orb){return fluid(orb.position())==LiveItemEntities.Fluid.LAVA;}
    private static final float SMALL_BODY_BELOW=.999999F;
    private static final int WATER_TYPE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:water"),
            BUBBLE_TYPE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:bubble_column"),
            LAVA_TYPE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:lava");
    private MovementShapeCatalog.BlockFactors factors(BlockPos at){
        var state=level.block(at);return state.isPresent()?shapes.factors(registry.blockType(state.getAsInt())):MovementShapeCatalog.BlockFactors.DEFAULT;
    }
    private float smallBodySpeed(Vec3 feet,BlockPos below,MovementShapeCatalog.BlockFactors cachedBelow){
        var here=new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z()));var state=level.block(here);
        if(state.isPresent()){
            int type=registry.blockType(state.getAsInt());float speed=shapes.factors(type).speedFactor();
            if(type==WATER_TYPE||type==BUBBLE_TYPE||speed!=1F)return speed;
        }
        return (cachedBelow==null?factors(below):cachedBelow).speedFactor();
    }
    /** Native ExperienceOrb.tick_start/rest on an already-admitted
     * ordinary dry body. Full neutral floor/air geometry and actual
     * clipped endpoint certify the source cache receipt, not a new move. */
    @Override public boolean acceptNativeOrbReadPrefix(calcite.game.ExperienceOrb orb,Vec3 before,Vec3 wanted,double fall){
        if(!headlessFrameAudienceFree()||!(residentFluids instanceof LiveFluidCurrents)||!Double.isFinite(fall)||fall<0
                ||!LiveItemEntities.boundedDryCarry(wanted)||wanted.x()*wanted.x()+wanted.y()*wanted.y()+wanted.z()*wanted.z()>=1)return false;
        var b=simpleDryCover(before,.5,.5,wanted);if(b==null)return false;
        double floorY=Double.NEGATIVE_INFINITY;
        if(!heldAirRows(b))try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++){
                int state=reads.uniformPlane(b.x0,b.z0,b.x1,b.z1,y);
                if(state==0)continue;
                if(state<0||!inertEscapeCube(state)||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)
                        ||y+1.0>before.y())return false;
                floorY=Math.max(floorY,y+1.0);
            }
        }
        var end=orb.position();double gap=floorY-before.y(),dy=Math.max(gap,wanted.y());
        if(orb.onGround()!=(wanted.y()<gap)||!end.equals(new Vec3(before.x()+wanted.x(),before.y()+dy,before.z()+wanted.z())))return false;
        if(orb.onGround()&&(orb.support()==null||orb.support().y()+1.0!=floorY))return false;
        boolean landed=orb.onGround()&&fall+Math.max(0,before.y()-end.y())>0;
        if(landed&&(groundPost==null||!noSlimeReceivers(end)))return false;
        var plan=residentReadPlan();
        if(!baseBodyReads(plan,before,.5F,.5F,0,false))return false;
        var from=new Aabb(before.x()-.25,before.y(),before.z()-.25,before.x()+.25,before.y()+.5,before.z()+.25);
        slimeAskBox(plan,from); // native noCollision, no early solid hit
        plan.load(readBlock(before,0)); // is_lava, even in dry air
        if(wanted.x()!=0||wanted.y()!=0||wanted.z()!=0)slimeAskBox(plan,from.sweep(wanted.x(),wanted.y(),wanted.z()));
        if(orb.onGround()){
            var to=orb.box();
            slimeAskBox(plan,new Aabb(to.minX(),to.minY()-1e-6,to.minZ(),to.maxX(),to.minY(),to.maxZ()));
        }
        var support=orb.support();var effect=StockLanding.onBlock(level,end,support);
        if(support!=null&&support.y()!=floor(end.y()-(double).2F))plan.load(support);
        plan.load(effect); // Body.collide_move
        plan.load(readBlock(end,0)); // speed_factor_at
        if(support!=null&&support.y()!=floor(end.y()-(double)SMALL_BODY_BELOW))plan.load(support);
        plan.load(StockLanding.onBlock(level,end,support,SMALL_BODY_BELOW));
        if(orb.onGround())plan.load(effect); // blocks_act: step_on_block
        var fallback=residentReadPlan();
        ResidentFallContact.acceptedInsideReads(before,.5F,.5F,wanted,
                new Vec3(end.x()-before.x(),end.y()-before.y(),end.z()-before.z()),minY,maxY,fallback);
        NativeInsideReads.append(level,plan,fallback,before,end,.5F,.5F,minY,maxY);
        // Native Body.land asks its effect only for a completed positive
        // fall. The genuine existing landing receipt owns that read and
        // its getChunkNow event, then rain; no fabricated duplicate post.
        return level.acceptResidentReads(plan);
    }
    @Override public void finishNativeOrbReadFriction(calcite.game.ExperienceOrb orb){
        var plan=residentReadPlan();var support=orb.support();
        if(support!=null&&support.y()!=floor(orb.position().y()-(double)SMALL_BODY_BELOW))plan.load(support);
        plan.load(StockLanding.onBlock(level,orb.position(),support,SMALL_BODY_BELOW));
        level.acceptResidentReads(plan);
    }
    @Override public float supportFriction(calcite.game.ExperienceOrb orb,BlockPos support){
        var below=StockLanding.onBlock(level,orb.position(),support,SMALL_BODY_BELOW);
        afterGroundFriction(orb.position(),.5F,below);
        return factors(below).friction();
    }
    @Override public float speedFactor(calcite.game.ExperienceOrb orb,BlockPos support){
        return smallBodySpeed(orb.position(),StockLanding.onBlock(level,orb.position(),support,SMALL_BODY_BELOW),null);
    }
    @Override public LiveItemEntities.ItemSurface itemSurface(Vec3 previous,LiveItemEntities.Move moved){
        var feet=moved.position();
        BlockPos support=null;
        if(moved.onGround()){
            if(moved.supportKnown())support=moved.support();
            else try(var reads=shapes.pinnedStock()?new HeldCollisionReads(level):null){
                support=calcite.game.BodyKinematics.support(probe->blocks(probe,true,reads),box(feet),feet,
                        feet.x()-previous.x(),feet.z()-previous.z(),false).orElse(null);
            }
        }
        var below=StockLanding.onBlock(level,feet,support,SMALL_BODY_BELOW);
        var belowFactors=moved.onGround()?factors(below):null;
        if(moved.onGround())afterGroundFriction(feet,.25F,below);
        return new LiveItemEntities.ItemSurface(smallBodySpeed(feet,below,belowFactors),belowFactors==null?.6F:belowFactors.friction());
    }
    private static Aabb box(Vec3 p){return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);}
    private static int floor(double n){return (int)Math.floor(n);}
    private record ColliderBounds(int x0,int y0,int z0,int x1,int y1,int z1){
        int edges(int x,int y,int z){return (x==x0||x==x1?1:0)+(y==y0||y==y1?1:0)+(z==z0||z==z1?1:0);}
    }
    private ColliderBounds colliderBounds(Aabb area,int x0,int y0,int z0,int x1,int y1,int z1){
        if(grazingEdits==null)return new ColliderBounds(x0,y0,z0,x1,y1,z1);
        // Vanilla's swept_rows includes the epsilon row: a moved fence can project 2.5 blocks
        // up from the moving piston. The extended shell below/beside the old bounds admits only
        // live dynamic shapes, never additional missing-column solid blockers.
        return new ColliderBounds(Math.min(x0,floor(area.minX()-1e-7)-1),Math.min(y0,floor(area.minY()-1e-7)-1),
                Math.min(z0,floor(area.minZ()-1e-7)-1),Math.max(x1,floor(area.maxX()+1e-7)+1),
                Math.max(y1,floor(area.maxY()+1e-7)+1),Math.max(z1,floor(area.maxZ()+1e-7)+1));
    }
    private void collectShell(Aabb area,int x0,int y0,int z0,int x1,int y1,int z1,ColliderBounds bounds,
                              boolean missingSolid,java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit,
                              HeldCollisionReads reads){
        if(collectFlatSweep(area,x0,y0,z0,x1,y1,z1,bounds,hit,reads))return;
        // The encompassing no-load owner spans clip, step and support.
        // No callback/edit or holder transfer runs in this geometry phase.
        for(int z=bounds.z0;z<=bounds.z1;z++)for(int y=bounds.y0;y<=bounds.y1;y++)
            for(int x=bounds.x0;x<=bounds.x1;x++){
                if(y<minY||y>=maxY)continue;
                var pos=new BlockPos(x,y,z);boolean aside=x<x0||x>x1||y<y0||y>y1||z<z0||z>z1;
                collectColliders(reads,pos,area,aside,bounds.edges(x,y,z),missingSolid,hit);
            }
    }
    private long flatSweepRows;
    long flatSweepRows(){return flatSweepRows;}
    /** Native swept_box: a completed read-only FULL row snapshot, then
     * ask_across in source order. Neutral stock whole rows cannot have any
     * projecting/dynamic shape, nor require scalar block-entity lookups.
     * Retain exactly the previous inner-shell contact order and shapes.
     * This is deliberately bounded to the ordinary small body collector. */
    private boolean collectFlatSweep(Aabb area,int x0,int y0,int z0,int x1,int y1,int z1,ColliderBounds b,
                                     java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit,HeldCollisionReads reads){
        if(reads==null||grazingEdits==null||b.y0<minY||b.y1>=maxY||b.y1<b.y0||
                b.y1-b.y0>32||b.x1<b.x0||b.z1<b.z0||b.x1-b.x0>32||b.z1-b.z0>32)return false;
        int[] states=new int[b.y1-b.y0+1];
        java.util.Arrays.fill(states,-1);
        try{
            for(int cz=b.z0>>4;cz<=b.z1>>4;cz++)for(int cx=b.x0>>4;cx<=b.x1>>4;cx++){
                var owner=level.editable(new ChunkPos(cx,cz));
                if(owner.isEmpty())return false;
                var column=owner.orElseThrow().world();
                for(int row=0;row<states.length;row++){
                    int state=column.stockUniformRow(b.y0+row);
                    if(state<0||states[row]>=0&&states[row]!=state)return false;
                    if(states[row]<0&&state!=0&&(!inertEscapeCube(state)||
                            !shapes.byState(state).boxes().equals(java.util.List.of(NEUTRAL_FULL))))return false;
                    states[row]=state;
                }
            }
        }catch(IOException invalid){return false;}
        // The geometric snapshot hasn't touched the native read cache.
        // If a prior scalar query remembered an absent owner, decline.
        if(!reads.rememberWholeSweep(b.x0,b.y0,b.z0,b.x1,b.y1,b.z1))return false;
        flatSweepRows+=states.length;
        for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++){
            int state=states[y-b.y0];if(state==0)continue;
            var shape=shapes.byState(state);
            for(int x=x0;x<=x1;x++)offerCollider(shape.move(x,y,z),new BlockPos(x,y,z),area,hit);
        }
        return true;
    }
    private void collectColliders(HeldCollisionReads reads,BlockPos pos,Aabb area,boolean aside,int edges,boolean missingSolid,
                                  java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit){
        if(aside&&edges==3)return;
        var state=reads==null?level.block(pos):reads.state(pos);int x=pos.x(),y=pos.y(),z=pos.z();
        if(state.isEmpty()){
            if(missingSolid&&!aside)offerCollider(ShapeCollision.Shape.of(new Aabb(x,y,z,x+1,y+1,z+1)),pos,area,hit);
            return;
        }
        int id=state.getAsInt();
        if(grazingEdits!=null&&ResidentPistonShape.moving(id)){
            if(edges==3)return;
            var motion=piston(pos);
            // Native moving_shape absent contributes no collider. Keep each moved piece's voxel grid.
            if(motion!=null)for(var piece:motion.pieces()){
                var shape=shapes.byState(piece.state());
                if(!shape.boxes().isEmpty())offerDynamic(shape.move(piece.x(),piece.y(),piece.z()).move(x,y,z),pos,area,hit);
            }
            return;
        }
        if(grazingEdits!=null&&ResidentSpawnPosition.lidded(id)){
            float progress=grazingEdits.lids.progress(pos);
            if(progress>0){if(edges<2)offerDynamic(ShapeCollision.Shape.of(LiveShulkerLids.box(id,progress).move(x,y,z)),pos,area,hit);return;}
        }
        if(aside)return;
        var shape=shapes.byState(id);
        if(!shape.boxes().isEmpty())offerCollider(shape.move(x,y,z),pos,area,hit);
    }
    private static void offerCollider(ShapeCollision.Shape shape,BlockPos pos,Aabb area,java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit){
        if(ShapeCollision.meetsBlock(shape,pos,area))hit.accept(pos,shape);
    }
    private static void offerDynamic(ShapeCollision.Shape shape,BlockPos pos,Aabb area,java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit){
        for(var part:shape.boxes())if(ShapeCollision.meets(part,area)){hit.accept(pos,shape);return;}
    }
    private static final int[][] ESCAPE_STEPS={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0},{0,1,0}};
    @Override public Vec3 itemEscape(Vec3 position,Vec3 velocity,calcite.world.WorldgenRandom.Legacy random){
        var raw=box(position);var body=raw.deflate(1e-7);
        // Do not guess across unavailable columns; the complete local collision + five sides
        // must be held before we consume any body randomness.
        for(int x=(floor(body.minX()-1e-7)-1)>>4;x<=((floor(body.maxX()+1e-7)+1)>>4);x++)
            for(int z=(floor(body.minZ()-1e-7)-1)>>4;z<=((floor(body.maxZ()+1e-7)+1)>>4);z++)
                if(!available(new ChunkPos(x,z)))return null;
        if(blocks(body).isEmpty())return null;
        return closestSpace(raw,position,velocity,random);
    }
    // Body.closest_space itself is shared by items and orbs; their entry
    // collision, gravity and subsequent collision movement are distinct.
    private Vec3 closestSpace(Aabb raw,Vec3 position,Vec3 velocity,calcite.world.WorldgenRandom.Legacy random){
        double x=position.x(),y=(raw.minY()+raw.maxY())/2.0,z=position.z();
        int px=floor(x),py=floor(y),pz=floor(z);double dx=x-px,dy=y-py,dz=z-pz;
        int best=4;double closest=Double.MAX_VALUE;
        for(int d=0;d<ESCAPE_STEPS.length;d++){
            var step=ESCAPE_STEPS[d];var at=new BlockPos(px+step[0],py+step[1],pz+step[2]);
            int state=at.y()<minY||at.y()>=maxY?0:level.block(at).orElse(-1);
            if(state<0||state>=shapes.stateCount())return null;
            if(fullEscapeBlock(at,state))continue;
            double toward=switch(d){case 0->dz;case 1->1-dz;case 2->dx;case 3->1-dx;default->1-dy;};
            if(toward<closest){closest=toward;best=d;}
        }
        // Body.closest_space's float draw and signed float multiplication shared by both
        // callers. The non-selected components are cut by exactly .75.
        float speed=random.nextFloat()*.2F+.1F;
        double out=(best==0||best==2?-1F:1F)*speed;
        double vx=velocity.x()*.75,vy=velocity.y()*.75,vz=velocity.z()*.75;
        return switch(best){case 0,1->new Vec3(vx,vy,out);case 2,3->new Vec3(out,vy,vz);default->new Vec3(vx,out,vz);};
    }
    private boolean inertEscapeCube(int state){
        if(state<0||state>=shapes.stateCount()||!ResidentSpawnPosition.fullCollision(state))return false;
        String key=registry.commandText(state);
        return key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")
                ||key.equals("minecraft:grass_block[snowy=false]");
    }
    @Override public boolean savedItemEscapeCandidate(Vec3 position){return savedEscapeCandidate(position,.25,.25);}
    @Override public boolean savedOrbEscapeCandidate(Vec3 position){return savedEscapeCandidate(position,.5,.5);}
    private boolean savedEscapeCandidate(Vec3 position,double width,double height){
        if(!shapes.pinnedStock()||residentFluids==null||grazingEdits==null||level.hasRegisteredPlayers())return false;
        // At physical admission only a genuinely overlapping neutral cube
        // earns a private stream. Ordinary air items do not pay a shell scan.
        var box=new Aabb(position.x()-width/2,position.y(),position.z()-width/2,position.x()+width/2,position.y()+height,position.z()+width/2).deflate(1e-7);
        for(int z=floor(box.minZ());z<=floor(box.maxZ());z++)for(int y=floor(box.minY());y<=floor(box.maxY());y++)
            for(int x=floor(box.minX());x<=floor(box.maxX());x++){
                var state=level.block(new BlockPos(x,y,z));
                if(state.isPresent()&&inertEscapeCube(state.getAsInt())&&box.intersects(new Aabb(x,y,z,x+1.,y+1.,z+1.)))return true;
            }
        return false;
    }
    @Override public Vec3 savedItemEscape(Vec3 position,Vec3 velocity,calcite.world.WorldgenRandom.Legacy random){
        return drySavedEscapeShell(position,velocity,.25,.25)?itemEscape(position,velocity,random):null;
    }
    @Override public Vec3 savedOrbEscape(calcite.game.ExperienceOrb orb,calcite.world.WorldgenRandom.Legacy random){
        var p=orb.position();var v=orb.velocity();var body=orb.box();
        if(!drySavedEscapeShell(p,v,.5,.5)||blocks(body).isEmpty()||blocks(body.move(v.x(),v.y(),v.z())).isEmpty())return null;
        // Native ExperienceOrb does NOT set no_physics: this only selects
        // the velocity before its existing real body collision resolution.
        return closestSpace(body,p,v,random);
    }
    private boolean drySavedEscapeShell(Vec3 position,Vec3 velocity,double width,double height){
        if(level.hasRegisteredPlayers()||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||!LiveItemEntities.boundedDryCarry(velocity)||Math.abs(velocity.x())>.31||Math.abs(velocity.y())>.31||Math.abs(velocity.z())>.31)return false;
        // A closest-space draw changes one component to at most .3F and
        // scales the other two by .75. The complete two-block shell about
        // the start contains the five side queries, all possible endpoints
        // and the fluid/inside/border collision footprint without loading.
        var bounds=simpleDryCover(position,width,height,new Vec3(0,0,0));
        if(bounds==null)return false;
        try(var reads=new HeldCollisionReads(level)){
            for(int z=bounds.z0;z<=bounds.z1;z++)for(int y=bounds.y0;y<=bounds.y1;y++)for(int x=bounds.x0;x<=bounds.x1;x++){
                var state=reads.state(new BlockPos(x,y,z));if(state.isEmpty())return false;
                int id=state.getAsInt();if(climbExitAir(id))continue;
                if(!inertEscapeCube(id)||residentFluids.fluid(id).id()!=residentFluids.emptyFluid())return false;
            }
        }
        return true;
    }
    private boolean fullEscapeBlock(BlockPos at,int state){
        if(ResidentPistonShape.moving(state)){var moved=piston(at);return moved!=null&&moved.whole();}
        if(grazingEdits!=null&&ResidentSpawnPosition.lidded(state)&&grazingEdits.lids.progress(at)>0)return false;
        return ResidentSpawnPosition.fullCollision(state);
    }
    @Override public LiveItemEntities.Move move(Vec3 position,Vec3 velocity){
        return moveBody(position,velocity,.25,.25,false,0,false);
    }
    @Override public LiveItemEntities.Move moveItem(Vec3 position,Vec3 velocity,boolean noGravity){
        itemSlimeContact=null;itemBounceIssued=false;itemShelfContact=null;
        return moveBody(position,velocity,.25,.25,true,noGravity?0:.04,true);
    }
    StockHoneyPistonCarry.Surface ordinaryHoneyPistonSurface(BlockPos source,ResidentPistonShape m){
        if(!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()
                ||!StockHoneyPistonCarry.eligible(m))return null;
        var state=level.block(source);var row=grazingEdits.blockEntity(source);
        if(state.isEmpty()||row.isEmpty()||!StockHoneyPistonCarry.row(source,state.getAsInt(),row.get(),m)
                ||!grazingEdits.uniqueBlockEntity(source,row.get())||residentFluids.fluid(state.getAsInt()).id()!=residentFluids.emptyFluid())return null;
        return StockHoneyPistonCarry.surface(source,m,shapes.byState(m.moved()).boxes());
    }
    LiveItemEntities.Move moveItemByHoneyPiston(BlockPos source,ResidentPistonShape m,Vec3 feet,Vec3 velocity,Vec3 asked){
        if(ordinaryHoneyPistonSurface(source,m)==null||asked.y()!=0)return null;
        var cover=simpleDryCover(feet,.25,.25,asked);if(cover==null)return null;
        // Only the one current native moving honey is dynamic. Reuse
        // the existing shove collision kernel after proving no other
        // moving piston, farmland, wet or arbitrary inside effect.
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                var at=new BlockPos(x,y,z);int state=reads.state(at).orElse(-1);
                if(state<0||state>=shapes.stateCount()||residentFluids.fluid(state).id()!=residentFluids.emptyFluid())return null;
                if(at.equals(source)){if(!ResidentPistonShape.moving(state))return null;}
                else if(state!=0&&(!inertEscapeCube(state)||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)))return null;
            }
        }
        var moved=moveItemByPiston(source,m,feet,velocity,asked);
        // Positive surface carry has no obstructed displacement or
        // changed velocity/landing. The separate zero-limit effects
        // branch preserves the already-settled body.
        if(moved==null||!moved.position().equals(new Vec3(feet.x()+asked.x(),feet.y(),feet.z()+asked.z()))
                ||!moved.velocity().equals(velocity)||moved.onGround()||moved.horizontalCollision())return null;
        return moved;
    }
    @Override public List<Aabb> ordinaryPistonPushBoxes(BlockPos source,ResidentPistonShape m){
        if(!shapes.pinnedStock()||residentFluids==null||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||nativeRainActive.getAsBoolean()||m.source()||!inertEscapeCube(m.moved())||m.progress()>=1)return List.of();
        return m.boxes(shapes).stream().map(b->b.move(source.x(),source.y(),source.z())).toList();
    }
    @Override public LiveItemEntities.Move moveItemByPiston(BlockPos source,ResidentPistonShape m,Vec3 feet,Vec3 velocity,Vec3 asked){
        return moveResidentByPiston(source,m,feet,velocity,asked,.25,.25);
    }
    @Override public LiveItemEntities.Move moveResidentByPiston(BlockPos source,ResidentPistonShape m,Vec3 feet,Vec3 velocity,Vec3 asked,double width,double height){
        var b=simpleDryCover(feet,width,height,asked);if(b==null)return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        var colliders=new ArrayList<Aabb>();
        int movement=m.extending()?m.facing():m.facing()^1;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++)for(int z=b.z0;z<=b.z1;z++)for(int x=b.x0;x<=b.x1;x++){
                var pos=new BlockPos(x,y,z);var state=reads.state(pos);if(state.isEmpty())return null;
                int s=state.getAsInt();if(s==0)continue;
                if(s<0||s>=shapes.stateCount()||residentFluids.fluid(s).id()!=residentFluids.emptyFluid())return null;
                if(ResidentPistonShape.moving(s)){
                    var moving=piston(pos);
                    if(moving!=null&&(moving.extending()?moving.facing():moving.facing()^1)==movement
                            &&moving.progress()<1&&(pos.equals(source)||!moving.source()&&inertEscapeCube(moving.moved())))continue;
                    return null;
                }
                if(inertEscapeCube(s)&&shapes.factors(registry.blockType(s)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)
                        ||registry.blockType(s)==FARMLAND&&shapes.byState(s).boxes().equals(List.of(new Aabb(0,0,0,1,.9375,1)))
                        &&shapes.factors(FARMLAND).equals(MovementShapeCatalog.BlockFactors.DEFAULT)){
                    for(var shape:shapes.byState(s).boxes())colliders.add(shape.move(x,y,z));continue;
                }
                return null;
            }
        }
        var moved=ShapeCollision.clipBoxes(colliders,body,asked);
        boolean vertical=asked.y()!=moved.y(),ground=asked.y()<0&&vertical;
        boolean hitX=Math.abs(asked.x()-moved.x())>=1e-5F,hitZ=Math.abs(asked.z()-moved.z())>=1e-5F;
        double vx=hitX?-velocity.x()*0.0:velocity.x();
        double vz=hitZ?-velocity.z()*0.0:velocity.z();
        double vy=vertical?(0.0-velocity.y())*1.0*0.0:velocity.y();
        double resolved=moved.x()*moved.x()+moved.y()*moved.y()+moved.z()*moved.z();
        double requested=asked.x()*asked.x()+asked.y()*asked.y()+asked.z()*asked.z();
        var next=resolved>1e-7||requested-resolved<1e-7?new Vec3(feet.x()+moved.x(),feet.y()+moved.y(),feet.z()+moved.z()):feet;
        if(!ChunkPos.containing(next.x(),next.z()).equals(ChunkPos.containing(feet.x(),feet.z())))return null;
        BlockPos support=null;
        if(ground){
            var landed=body.move(next.x()-feet.x(),next.y()-feet.y(),next.z()-feet.z());
            support=calcite.game.BodyKinematics.support(probe->blocks(probe,false),landed,next,moved.x(),moved.z(),false).orElse(null);
        }
        return new LiveItemEntities.Move(next,new Vec3(vx,vy,vz),ground,support,ground,hitX||hitZ);
    }
    /** Actual existing collision engine, with source shove displacement
     * kept distinct from the item's own pre-push motion. */
    @Override public LiveItemEntities.Move moveItemByLid(BlockPos source,Vec3 feet,Vec3 velocity,Vec3 requested){
        return moveResidentByLid(source,feet,velocity,requested,.25,.25);
    }
    @Override public LiveItemEntities.Move moveResidentByLid(BlockPos source,Vec3 feet,Vec3 velocity,Vec3 requested,double width,double height){
        if(!shapes.pinnedStock()||residentFluids==null||grazingEdits==null||!grazingEdits.stablePassiveSupport()
                ||Math.abs(requested.x())+Math.abs(requested.y())+Math.abs(requested.z())>.12)return null;
        var b=simpleDryCover(feet,width,height,requested);if(b==null)return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++)for(int z=b.z0;z<=b.z1;z++)for(int x=b.x0;x<=b.x1;x++){
                var pos=new BlockPos(x,y,z);var state=reads.state(pos);if(state.isEmpty())return null;
                int s=state.getAsInt();if(s==0)continue;
                if(s<0||s>=shapes.stateCount()||residentFluids.fluid(s).id()!=residentFluids.emptyFluid())return null;
                if(pos.equals(source)&&ResidentSpawnPosition.lidded(s)&&grazingEdits.lids.progress(pos)>0)continue;
                if(inertEscapeCube(s)&&shapes.factors(registry.blockType(s)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))continue;
                if(registry.blockType(s)==FARMLAND&&shapes.byState(s).boxes().equals(List.of(new Aabb(0,0,0,1,.9375,1)))
                        &&shapes.factors(FARMLAND).equals(MovementShapeCatalog.BlockFactors.DEFAULT))continue;
                return null; // no unowned push effects, special restitution or moving block
            }
        }
        var resolved=width==.25&&height==.25?moveItem(feet,requested,false):moveBody(feet,requested,width,height,true,0,true);
        if(!ChunkPos.containing(resolved.position().x(),resolved.position().z()).equals(ChunkPos.containing(feet.x(),feet.z())))return null;
        if(width==.25&&height==.25&&itemSurface(feet,resolved).speed()!=1F)return null;
        var p=resolved.position();
        // Native Body.restitute reads the body's original velocity,
        // not the shulker lid's requested displacement.
        double dx=p.x()-feet.x(),dy=p.y()-feet.y(),dz=p.z()-feet.z();
        double vx=Math.abs(requested.x()-dx)>=1e-5F?-velocity.x()*0.0:velocity.x();
        double vz=Math.abs(requested.z()-dz)>=1e-5F?-velocity.z()*0.0:velocity.z();
        double vy=resolved.onGround()||(requested.y()>0&&Math.abs(requested.y()-dy)>1e-7)?(0.0-velocity.y())*1.0*0.0:velocity.y();
        return new LiveItemEntities.Move(p,new Vec3(vx,vy,vz),resolved.onGround(),resolved.support(),resolved.supportKnown(),resolved.horizontalCollision());
    }
    @Override public calcite.game.BodyKinematics.Fall itemFallWithLid(Aabb body,Vec3 asked,Vec3 actual,double prior,
            boolean ground,double preceding,boolean queued){
        return ResidentFallContact.after(residentFluids,body,asked,actual,prior,ground,preceding,queued);
    }
    @Override public LiveItemEntities.Move moveBody(Vec3 position,Vec3 velocity,double width,double height){
        return moveBody(position,velocity,width,height,false,0,true);
    }
    private ColliderBounds simpleVerticalCover(Vec3 feet,double width,double height,double dy){
        return simpleDryCover(feet,width,height,new Vec3(0,dy,0));
    }
    private ColliderBounds simpleDryCover(Vec3 feet,double width,double height,Vec3 wanted){
        if(!shapes.pinnedStock()||!LiveItemEntities.boundedDryCarry(wanted)||residentFluids==null)return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        var sweep=body.sweep(wanted.x(),wanted.y(),wanted.z());
        // The native hard-collider search also reaches two blocks from the
        // body's feet section. The resident owner verifies the same whole
        // shell across already admitted columns, not merely the source cell.
        var border=growthBorder.get();
        if(border==null||!border.contains(body)||border.close(feet.x(),feet.z(),sweep))return null;
        // Include projecting piston/lid/fence shell and endpoint rounding.
        var cover=LiveItemEntities.dryCarryShell(sweep);
        int x0=floor(cover.minX()),x1=floor(cover.maxX()),y0=floor(cover.minY()),y1=floor(cover.maxY()),
                z0=floor(cover.minZ()),z1=floor(cover.maxZ());
        if(y0<minY||y1>=maxY)return null;
        return new ColliderBounds(x0,y0,z0,x1,y1,z1);
    }
    record RestingItemTurn(Vec3 position,Vec3 velocity,boolean moved){}
    private long nativeRestingItemTurns;
    long nativeRestingItemTurns(){return nativeRestingItemTurns;}
    void commitNativeRestingItem(ChunkPos column){
        // The read-only positive FULL holder/cache proof has just completed.
        if(!level.acceptNativeItemSingleLook(column.x(),column.z()))
            throw new IllegalStateException("proved resting item look changed");
        nativeRestingItemTurns++;
    }
    /** ItemEntity.tick_moving's centered ordinary full-floor branch. Stronger
     * local uniform-row proof, no speculative read-cache update or terrain
     * load. The accepted look and age/merge tail remain with the item owner. */
    RestingItemTurn nativeRestingItem(Vec3 at,Vec3 motion,BlockPos support,Vec3 priorFrom,Vec3 priorTo,boolean rest){
        if(!headlessFrameAudienceFree()||!(residentFluids instanceof LiveFluidCurrents)
                ||nativeRainActive.getAsBoolean()||captureResidentReads||frozenResidentReads
                ||!Double.isFinite(motion.x())||!Double.isFinite(motion.y())||!Double.isFinite(motion.z())
                ||motion.y()>0||motion.y()<-.2)return null;
        var border=growthBorder.get();
        if(border==null||!border.contains(new Aabb(at.x()-2,at.y(),at.z()-2,at.x()+2,at.y()+.25,at.z()+2)))return null;
        int x=floor(at.x()),y=floor(at.y()),z=floor(at.z());
        if(at.y()!=y||!new BlockPos(x,y-1,z).equals(support)
                ||!stillItemCell(priorFrom,priorTo,x,y,z)||!stillItemCell(at,at,x,y,z))return null;
        double mx=Math.abs(motion.x())<1e-7?0:motion.x(),mz=Math.abs(motion.z())<1e-7?0:motion.z();
        var requested=new Vec3(at.x()+mx,at.y(),at.z()+mz);
        if(!rest&&!stillItemCell(at,requested,x,y,z))return null;
        var ask=new Vec3(motion.x(),motion.y()-.04,motion.z());
        var cover=simpleDryCover(at,.25,.25,ask);
        var column=ChunkPos.containing(at.x(),at.z());
        if(cover==null||cover.x0>>4!=column.x()||cover.x1>>4!=column.x()
                ||cover.z0>>4!=column.z()||cover.z1>>4!=column.z())return null;
        // Native look_along must remain the same positive FULL hit. The
        // floor/collider shell here is strictly inside that held column.
        if(!level.currentNativeItemFullHit(column))return null;
        try{
            var loaded=level.editable(column);
            if(loaded.isEmpty())return null;
            var held=loaded.orElseThrow().world();
            int floor=held.stockUniformRow(y-1);
            if(!inertEscapeCube(floor)||!shapes.factors(registry.blockType(floor)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)
                    ||!held.stockAirRows(y,cover.y1))return null;
            for(int yy=cover.y0;yy<y-1;yy++){
                int row=held.stockUniformRow(yy);
                if(row!=0&&!inertEscapeCube(row))return null;
            }
        }catch(IOException invalid){return null;}
        if(rest)return new RestingItemTurn(at,ask,false);
        float grip=.98F*.6F;
        return new RestingItemTurn(mx*mx+mz*mz>1e-7?requested:at,
                new Vec3(motion.x()*(double)grip,0,motion.z()*(double)grip),true);
    }
    /** The native look_along prefix covers each body geometry read before
     * rain. At a one-column miss or all-cached multi-column hit, these
     * reads never change slot order; a failed multi-column look keeps the
     * pre-existing ordinary movement without a fabricated short receipt. */
    @Override public LiveItemEntities.NativeItemReads acceptNativeItemReads(Vec3 before,Vec3 motion,boolean ground,double fall,
            BlockPos support,Vec3 priorFrom,Vec3 priorTo,Vec3 at,Vec3 velocity,LiveItemEntities.Move moved,boolean rest,boolean first){
        if(!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents)||grazingEdits==null
                ||!grazingEdits.stablePassiveSupport()||level.hasRegisteredPlayers())return LiveItemEntities.NativeItemReads.NONE;
        var border=growthBorder.get();
        if(border==null||!border.contains(new Aabb(before.x()-2,before.y(),before.z()-2,before.x()+2,before.y()+.25,before.z()+2)))return LiveItemEntities.NativeItemReads.NONE;
        if(before.y()<minY-64||at.y()>=maxY)return LiveItemEntities.NativeItemReads.NONE;
        double vx=motion.x(),vy=motion.y()-.04,vz=motion.z();
        var ask=new Vec3(vx,vy,vz);
        int bx=floor(before.x()),by=floor(before.y()),bz=floor(before.z());
        boolean missingEdge=false;
        if(ground){
            if(fall!=0||motion.y()>0||motion.y()<-.2||before.y()!=by||support==null
                    ||!support.equals(new BlockPos(bx,by-1,bz))||!stillItemCell(priorFrom,priorTo,bx,by,bz)
                    ||!stillItemCell(before,before,bx,by,bz))return LiveItemEntities.NativeItemReads.NONE;
            double mx=Math.abs(vx)<1e-7?0:vx,mz=Math.abs(vz)<1e-7?0:vz;
            var requested=new Vec3(before.x()+mx,before.y(),before.z()+mz);
            if(!rest&&!stillItemCell(before,requested,bx,by,bz))return LiveItemEntities.NativeItemReads.NONE;
            if(rest){
                if(!at.equals(before)||!velocity.equals(ask))return LiveItemEntities.NativeItemReads.NONE;
            }else{
                var expected=mx*mx+mz*mz>1e-7?requested:before;
                float grip=.98F*.6F;
                if(moved==null||!moved.onGround()||!at.equals(expected)
                        ||!velocity.equals(new Vec3(vx*(double)grip,0.0,vz*(double)grip)))return LiveItemEntities.NativeItemReads.NONE;
            }
            // All possible projecting shapes and inside effects are absent
            // in this exact ordinary neutral floor/air support witness.
            for(int z=bz-1;z<=bz+1;z++)for(int x=bx-1;x<=bx+1;x++){
                var below=level.block(new BlockPos(x,by-1,z));
                if(below.isEmpty()||!inertEscapeCube(below.getAsInt())
                        ||!shapes.factors(registry.blockType(below.getAsInt())).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return LiveItemEntities.NativeItemReads.NONE;
                if(level.block(new BlockPos(x,by,z)).orElse(-1)!=0||level.block(new BlockPos(x,by+1,z)).orElse(-1)!=0)return LiveItemEntities.NativeItemReads.NONE;
            }
        }else{
            if(rest||moved==null||moved.onGround()||Math.abs(vx)>1.5||Math.abs(vy)>2.5||Math.abs(vz)>1.5
                    ||!at.equals(new Vec3(before.x()+vx,before.y()+vy,before.z()+vz))
                    ||!moved.velocity().equals(ask)
                    ||!velocity.equals(new Vec3(vx*(double).98F,vy*(double).98F,vz*(double).98F)))return LiveItemEntities.NativeItemReads.NONE;
            // Stronger than native reached_into: all held rows of the
            // projecting shell are exact stock air, not a local guess.
            var shell=simpleDryCover(before,.25,.25,ask);
            if(shell==null)return LiveItemEntities.NativeItemReads.NONE;
            if(!heldAirRows(shell)){
                var source=ChunkPos.containing(before.x(),before.z());
                if(!source.equals(ChunkPos.containing(at.x(),at.z()))||!level.fullResident(source)
                        ||nativeRainActive.getAsBoolean()||!headlessFrameAudienceFree()||!heldOrMissingAirRows(shell))
                    return LiveItemEntities.NativeItemReads.NONE;
                missingEdge=true;
            }
        }
        double reach=.125+1e-5,nx=before.x()+vx,nz=before.z()+vz;
        int x0=floor(Math.min(before.x(),nx)-reach)-1,x1=floor(Math.max(before.x(),nx)+reach)+1;
        int z0=floor(Math.min(before.z(),nz)-reach)-1,z1=floor(Math.max(before.z(),nz)+reach)+1;
        boolean fast=false;
        if(!first&&!missingEdge){
            int cx0=x0>>4,cx1=x1>>4,cz0=z0>>4,cz1=z1>>4;
            // Common one-column native look_about can do its positive FULL
            // peek directly. No detached plan/map/list or second qualification;
            // multiple held columns keep the existing exact cache plan.
            if(cx0==cx1&&cz0==cz1)fast=level.acceptNativeItemSingleLook(cx0,cz0);
            else{
                var about=residentReadPlan();
                for(int cz=cz0;cz<=cz1;cz++)for(int cx=cx0;cx<=cx1;cx++)about.peek(new BlockPos(cx*16,by,cz*16));
                fast=level.acceptNativeItemLook(about);
            }
        }
        if(!fast){
            // The ordinary dry air path is exact even when the short
            // look_along starts cold at four columns. Its pre-move fluids,
            // noCollision, sweep, speed and inside reads precede rain.
            // Longer fall-reset rays and grounded fall events stay fenced.
            if(ground||fall!=0&&vx*vx+vy*vy+vz*vz>=1)return LiveItemEntities.NativeItemReads.NONE;
            var normal=residentReadPlan(missingEdge);
            if(missingEdge)dryItemFluidReads(normal,before);
            else if(!baseBodyReads(normal,before,.25F,.25F,0,false))return LiveItemEntities.NativeItemReads.NONE;
            var from=box(before);var to=box(at);
            slimeAskBox(normal,from.deflate(1e-7));
            if(vx*vx+vy*vy+vz*vz!=0)slimeAskBox(normal,from.sweep(vx,vy,vz));
            normal.load(readBlock(at,.2F)); // Body.collide_move effect
            normal.load(readBlock(at,0));normal.load(readBlock(at,.999999F)); // speed_factor_at
            var fallback=residentReadPlan(missingEdge);
            ResidentFallContact.acceptedInsideReads(before,.25F,.25F,ask,
                    new Vec3(at.x()-before.x(),at.y()-before.y(),at.z()-before.z()),minY,maxY,fallback);
            if(missingEdge)normal.append(fallback);
            else NativeInsideReads.append(level,normal,fallback,before,at,.25F,.25F,minY,maxY);
            if(!level.acceptResidentReads(normal))return LiveItemEntities.NativeItemReads.NONE;
        }
        acceptNativeSlimeRain(at,.25F,true);
        // Fourth ground turn rereads friction after rain (CAL-3053).
        if(ground&&!rest&&nativeRainActive.getAsBoolean()){
            var friction=residentReadPlan();friction.load(support);level.acceptResidentReads(friction);
        }
        return missingEdge?LiveItemEntities.NativeItemReads.NORMAL_EDGE:fast?LiveItemEntities.NativeItemReads.FAST:LiveItemEntities.NativeItemReads.NORMAL;
    }
    private static boolean stillItemCell(Vec3 from,Vec3 to,int bx,int by,int bz){
        if(from==null||to==null||to.y()-from.y()<0)return false;
        double lo=.125+1e-6,hi=.875-1e-6;
        for(var p:List.of(from,to))if(p.x()<=bx+lo||p.x()>=bx+hi||p.z()<=bz+lo||p.z()>=bz+hi
                ||p.y()<by||p.y()>=by+.75-1e-6)return false;
        return true;
    }
    @Override public void finishNativeItemReads(Vec3 at,LiveItemEntities.NativeItemReads reads){
        if(reads!=LiveItemEntities.NativeItemReads.NORMAL&&reads!=LiveItemEntities.NativeItemReads.NORMAL_EDGE&&!nativeRainActive.getAsBoolean()
                ||grazingEdits==null||!grazingEdits.stablePassiveSupport())return;
        var fluid=residentReadPlan(reads==LiveItemEntities.NativeItemReads.NORMAL_EDGE);
        if(reads==LiveItemEntities.NativeItemReads.NORMAL_EDGE){
            dryItemFluidReads(fluid,at);level.acceptResidentReads(fluid);
        }else if(baseBodyReads(fluid,at,.25F,.25F,0,false))level.acceptResidentReads(fluid);
    }
    private static void dryItemFluidReads(NativeResidentChunkReads.Plan plan,Vec3 feet){
        dryBodyFluidReads(plan,feet,.25F,.25F);
    }
    private static void dryBodyFluidReads(NativeResidentChunkReads.Plan plan,Vec3 feet,float width,float height){
        double half=width/2F;
        var inner=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half).deflate(.001);
        int x0=floor(inner.minX()),z0=floor(inner.minZ());
        int x1=(int)Math.ceil(inner.maxX())-1,z1=(int)Math.ceil(inner.maxZ())-1;
        plan.dryFluid((x0-1)>>4,(z0-1)>>4,(x1+1)>>4,(z1+1)>>4);
    }
    private java.util.function.BooleanSupplier nativeRainActive=()->false;
    private StockSpawnSettings nativeRainClimate;
    private int nativeRainSea;
    @Override public void nativeSlimeRainFacts(java.util.function.BooleanSupplier raining,StockSpawnSettings climate,int sea){
        nativeRainActive=Objects.requireNonNull(raining);nativeRainClimate=Objects.requireNonNull(climate);nativeRainSea=sea;
    }
    @Override public boolean stockSlimeRainSupported(){return nativeRainClimate!=null;}
    @Override public boolean stockZombieDrySun(Vec3 feet,float height){
        if(nativeRainClimate==null||nativeRainActive.getAsBoolean()||grazingEdits==null
                ||!grazingEdits.stablePassiveSupport())return false;
        int y=floor(feet.y());int top=floor(feet.y()+(double)height);
        return y>=minY&&top<maxY&&level.fullResidencyOrder(ChunkPos.containing(feet.x(),feet.z()))>0;
    }
    @Override public void acceptNativeSlimeRain(Vec3 feet,float height,boolean fast){
        if(nativeRainClimate==null||!nativeRainActive.getAsBoolean()||grazingEdits==null||!grazingEdits.stablePassiveSupport())return;
        var block=readBlock(feet,0);var top=new BlockPos(block.x(),floor(feet.y()+(double)height),block.z());
        if(block.y()<minY||top.y()>=maxY)return;
        var column=ChunkPos.containing(feet.x(),feet.z());
        level.acceptNativeSlimeRain(column,fast,()->{
            var rain=residentReadPlan();
            if(!slimeRainsOn(block,rain))slimeRainsOn(top,rain);
            return rain;
        });
    }
    @Override public java.util.Optional<Boolean> ordinaryNativeBodyRain(Vec3 feet,float height){
        if(nativeRainClimate==null||grazingEdits==null||!grazingEdits.stablePassiveSupport())return java.util.Optional.empty();
        var block=readBlock(feet,0);var top=new BlockPos(block.x(),floor(feet.y()+(double)height),block.z());
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(block.y()<minY||top.y()>=maxY||level.fullResidencyOrder(column)==0)return java.util.Optional.empty();
        if(!nativeRainActive.getAsBoolean())return java.util.Optional.of(false);
        var rain=residentReadPlan();
        boolean rained=slimeRainsOn(block,rain)||slimeRainsOn(top,rain);
        return level.acceptNativeSlimeRain(column,false,()->rain)?java.util.Optional.of(rained):java.util.Optional.empty();
    }
    // Native rains_on: light is not a chunk-cache read; rain_top asks
    // FULL first, then biome_at asks BIOMES even where precipitation is snow.
    private boolean slimeRainsOn(BlockPos at,NativeResidentChunkReads.Plan rain){
        if(level.light(at,true)<15)return false;
        rain.load(at);
        if(!level.skyExposed(at))return false;
        rain.biome(at);
        var biome=level.biome(at);
        return biome.isPresent()&&nativeRainClimate.rains(biome.get(),at.x(),at.y(),at.z(),nativeRainSea);
    }
    private NativeResidentChunkReads.Plan residentReadPlan(){return residentReadPlan(false);}
    private NativeResidentChunkReads.Plan residentReadPlan(boolean missingBlocks){
        return new NativeResidentChunkReads.Plan(key->level.fullResidencyOrder(ChunkPos.unpack(key)),missingBlocks);
    }
    /** Native CAL-3225 short slime tick: the real flat generator, matching held
     * 3x3 template and the accepted body witness are jointly required. Never
     * turn a coincidental local slab of stone into a native flat cache receipt. */
    @Override public boolean acceptNativeFlatSlimeReads(Vec3 feet,Vec3 velocity,int size,float movementSpeed,boolean ground,StockSlimeAi.Turn turn){
        if(!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents)||grazingEdits==null
                ||!grazingEdits.stablePassiveSupport()||level.hasRegisteredPlayers())return false;
        var center=ChunkPos.containing(feet.x(),feet.z());
        if(!level.dryFlatAround(center))return false;
        float width=.52F*size,eyes=.325F*size;
        double half=width/2F,speed=(double)movementSpeed;
        var border=growthBorder.get();
        if(border==null||!border.contains(new Aabb(feet.x()-half-4,feet.y(),feet.z()-half-4,
                feet.x()+half+4,feet.y()+width,feet.z()+half+4)))return false;
        int fy=floor(feet.y());
        int max=(int)Math.ceil(feet.y()+width+Math.abs(velocity.y())+33);
        if(feet.y()<=minY+2)return false;
        double rx=half+Math.abs(velocity.x())+speed+1.000001,rz=half+Math.abs(velocity.z())+speed+1.000001;
        int x0=floor(feet.x()-rx),x1=floor(feet.x()+rx),z0=floor(feet.z()-rz),z1=floor(feet.z()+rz);
        if((x0>>4)<center.x()-1||(x1>>4)>center.x()+1||(z0>>4)<center.z()-1||(z1>>4)>center.z()+1)return false;
        var about=residentReadPlan();
        for(int cz=z0>>4;cz<=z1>>4;cz++)for(int cx=x0>>4;cx<=x1>>4;cx++)about.peek(new BlockPos(cx*16,fy,cz*16));
        // Native flat_about happens before its roof, landing and fast-ready
        // tests. Keep the positive look even when the ordinary tick wins;
        // an uncached multi-column look asks nothing.
        boolean looked=level.acceptNativeItemLook(about);
        if(!turn.fastReadEligible())return false;
        try{
            var chunk=level.editable(center).orElseThrow().world();
            int surf=fy;
            while(surf>=fy-(ground?0:3)&&(chunk.stockUniformRow(surf)!=0||chunk.stockUniformRow(surf-1)<=0))surf--;
            if(surf<fy-(ground?0:3)||ground&&feet.y()!=surf||!ground&&feet.y()+(Math.abs(velocity.y())<.003?0:velocity.y())<=surf+1e-6)return false;
            double rise=Math.max(Math.max(velocity.y(),(double).42F),.5)+.1;
            if(rise>=64||!chunk.stockAirRows(surf,(int)Math.ceil(feet.y()+width+rise)))return false;
            String st=registry.commandText(chunk.stockUniformRow(surf-1));
            if(!st.equals("minecraft:stone")&&!st.equals("minecraft:dirt")&&!st.equals("minecraft:bedrock")
                    &&!st.equals("minecraft:grass_block[snowy=false]"))return false;
        }catch(IOException ex){return false;}
        // Top bounds constrain only an uncached flat_to_ask.
        if(looked||max>=maxY)return level.acceptFlatSlimeReads(about,null);
        var exact=residentReadPlan();
        var from=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+width,feet.z()+half);
        if(!baseBodyReads(exact,feet,width,width,eyes,true))return false;
        exact.load(readBlock(feet,0));
        var went=turn.wanted();
        if(went.x()!=0||went.y()!=0||went.z()!=0)slimeAskBox(exact,from.sweep(went.x(),went.y(),went.z()));
        var end=turn.at();
        var to=new Aabb(end.x()-half,end.y(),end.z()-half,end.x()+half,end.y()+width,end.z()+half);
        if(turn.ground())slimeAskBox(exact,new Aabb(to.minX(),to.minY()-1e-6,to.minZ(),to.maxX(),to.minY(),to.maxZ()));
        var here=readBlock(end,0);exact.load(here);
        var fallback=residentReadPlan();
        var moved=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        ResidentFallContact.acceptedInsideReads(feet,width,width,went,moved,minY,maxY,fallback);
        NativeInsideReads.append(level,exact,fallback,feet,end,width,width,minY,maxY);
        exact.load(here);
        return level.acceptFlatSlimeReads(about,exact);
    }
    private static void slimeAskBox(NativeResidentChunkReads.Plan plan,Aabb a){
        int y0=floor(a.minY()-1e-7)-1,y1=Math.max(y0+2,floor(a.maxY()+1e-7)+1);
        plan.air(floor(a.minX()-1e-7)-1,y0,floor(a.minZ()-1e-7)-1,
                floor(a.maxX()+1e-7)+1,y1,floor(a.maxZ()+1e-7)+1);
    }

    private boolean captureResidentReads,frozenResidentReads,readAlive,readEntryGround,readTravel,readMissingBlocks;
    private NativeResidentChunkReads.Plan baseResidentReads,tracedResidentReads;
    private LiveItemEntities.Move tracedResidentMove;
    private boolean tracedFarmShapeCarry;
    @Override public void beginNativeResidentReads(Vec3 feet,float width,float height,float eyes,boolean alive,boolean grounded,boolean travel){
        discardNativeResidentReads();
        if(!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents)||grazingEdits==null
                ||!grazingEdits.stablePassiveSupport())return;
        var plan=residentReadPlan();
        if(!baseBodyReads(plan,feet,width,height,eyes,alive))return;
        // The native grounded entry uses its retained supporting block. Java's
        // old body owner doesn't retain it; an entire one-column foot box
        // proves the actual cache key independently of that missing detail.
        if(travel){
            if(grounded){if(!oneFootColumn(feet,width))return;plan.load(readBlock(feet,.500001F));}
            plan.load(readBlock(feet,0)); // native climb_clamp / on_climbable
        }
        captureResidentReads=true;readAlive=alive;readEntryGround=grounded;readTravel=travel;baseResidentReads=plan;
    }
    /** The uninterrupted accepted bank body carries its real previous
     * support (and horizontal fallback footprint), so friction does not
     * guess the center's side when its feet span two held columns. */
    @Override public boolean beginNativeBankResidentReads(Vec3 feet,float width,float height,float eyes,
            BlockPos support,Vec3 anchor){
        discardNativeResidentReads();
        if(!headlessFrameAudienceFree()||!shapes.pinnedStock()||!(residentFluids instanceof LiveFluidCurrents)
                ||grazingEdits==null||!grazingEdits.stablePassiveSupport()||support==null||anchor==null
                ||feet.y()!=support.y()+1d||!LiveItemEntities.boundedDryCarry(new Vec3(feet.x()-anchor.x(),0,feet.z()-anchor.z())))return false;
        var at=new ChunkPos(support.x()>>4,support.z()>>4);
        if(!residentSearchAccessible(at)||level.fullResidencyOrder(at)==0)return false;
        int st=level.block(support).orElse(-1);
        if(!inertEscapeCube(st)||!shapes.factors(registry.blockType(st)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return false;
        double half=width/2F;
        if(!bankSupportOverlap(feet,half,support)&&!bankSupportOverlap(anchor,half,support))return false;
        var plan=residentReadPlan();
        if(!baseBodyReads(plan,feet,width,height,eyes,true))return false;
        // The prior support's actual column must already be a positive
        // FULL hit of the base phase at this boundary. This is not a
        // second source read or a guessed friction lookup.
        if(!level.allNativeResidentFullAfter(plan,new long[]{at.pack()}))return false;
        plan.load(StockLanding.onBlock(level,feet,support,.500001F));
        plan.load(readBlock(feet,0));
        captureResidentReads=true;readAlive=true;readEntryGround=true;readTravel=true;baseResidentReads=plan;
        return true;
    }
    private static boolean bankSupportOverlap(Vec3 feet,double half,BlockPos support){
        return feet.x()-half<support.x()+1d&&feet.x()+half>support.x()
                &&feet.z()-half<support.z()+1d&&feet.z()+half>support.z();
    }
    private ColliderBounds nativeLivingEdgeCover(Vec3 feet,float width,float height,Vec3 wanted){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||!(residentFluids instanceof LiveFluidCurrents)
                ||wanted.x()*wanted.x()+wanted.y()*wanted.y()+wanted.z()*wanted.z()>=1)return null;
        var center=ChunkPos.containing(feet.x(),feet.z());
        if(!center.equals(ChunkPos.containing(feet.x()+wanted.x(),feet.z()+wanted.z()))||!level.fullResident(center))return null;
        var cover=simpleDryCover(feet,width,height,wanted);
        return cover!=null&&!heldAirRows(cover)&&heldOrMissingAirRows(cover)?cover:null;
    }
    /** Native baseTick for the already-selected ordinary dry farm body:
     * fluid no-load peeks stop at the first missing chunk; living isInWall
     * reads every eye cell with load=true even where no block is returned.
     * The enclosing physically held air proof excludes effects and shapes. */
    @Override public boolean beginNativeLivingEdgeReads(Vec3 feet,float width,float height,float eyes,Vec3 wanted){
        discardNativeResidentReads();
        if(nativeLivingEdgeCover(feet,width,height,wanted)==null)return false;
        var plan=residentReadPlan(true);
        dryBodyFluidReads(plan,feet,width,height);
        double eye=feet.y()+(double)eyes,half=(double)(width*.8F)/2.0;
        for(int y=floor(eye-1e-6/2);y<=floor(eye+1e-6/2);y++)
            for(int z=floor(feet.z()-half);z<=floor(feet.z()+half);z++)
                for(int x=floor(feet.x()-half);x<=floor(feet.x()+half);x++)plan.load(new BlockPos(x,y,z));
        // The goal's actual ordered support probes precede climb_clamp.
        captureResidentReads=true;readAlive=true;readEntryGround=false;readTravel=true;readMissingBlocks=true;baseResidentReads=plan;
        return true;
    }
    @Override public LiveItemEntities.Move simpleDryLivingEdge(Vec3 feet,float width,float height,Vec3 wanted){
        if(!captureResidentReads||!readMissingBlocks||nativeLivingEdgeCover(feet,width,height,wanted)==null)return null;
        baseResidentReads.load(readBlock(feet,0)); // actual post-goal climb_clamp
        // Resolve the actual held-center physical move independently of
        // requests. Java's conservative collision shell may probe outer
        // triple-edge corners which native Cursor3D expressly omits.
        // Here every present row is air and all others truly absent, so
        // the native logical sweep gives the exact no-load source order.
        LiveItemEntities.Move moved;
        captureResidentReads=false;
        try{moved=moveBody(feet,wanted,width,height,false,0,true,true);}
        finally{captureResidentReads=true;}
        if(moved.onGround()||!moved.position().equals(new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z()))
                ||!moved.velocity().equals(wanted))return null;
        var geometry=residentReadPlan(true);
        if(wanted.x()*wanted.x()+wanted.y()*wanted.y()+wanted.z()*wanted.z()!=0){
            double half=width/2F;
            var from=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half);
            slimeAskBox(geometry,from.sweep(wanted.x(),wanted.y(),wanted.z()));
        }
        return tracedMove(moved,geometry);
    }
    @Override public void freezeNativeResidentReads(LiveItemEntities.Move accepted){
        frozenResidentReads=captureResidentReads&&accepted==tracedResidentMove;
        captureResidentReads=false;
    }
    @Override public void discardNativeResidentReads(){
        frozenResidentReads=false;captureResidentReads=false;readMissingBlocks=false;baseResidentReads=null;tracedResidentReads=null;tracedResidentMove=null;tracedFarmShapeCarry=false;
    }
    private LiveItemEntities.Move tracedMove(LiveItemEntities.Move move,NativeResidentChunkReads.Plan plan){
        if(captureResidentReads){tracedResidentMove=move;tracedResidentReads=plan;tracedFarmShapeCarry=false;}
        return move;
    }
    private static BlockPos readBlock(Vec3 feet,float offset){
        return new BlockPos(floor(feet.x()),floor(feet.y()-(double)offset),floor(feet.z()));
    }
    private static boolean oneFootColumn(Vec3 feet,float width){
        double half=width/2F;
        return (floor(feet.x()-half)>>4)==(floor(feet.x()+half)>>4)
                &&(floor(feet.z()-half)>>4)==(floor(feet.z()+half)>>4);
    }
    /** The actual native dry fluid phase first peeks every chunk around its
     * inner box (cz then cx), even when no section contains a fluid. These
     * reads are before the living-only eyes and before movement geometry. */
    private boolean baseBodyReads(NativeResidentChunkReads.Plan plan,Vec3 feet,float width,float height,float eyes,boolean alive){
        double half=width/2F;
        var inner=new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half).deflate(.001);
        int x0=floor(inner.minX()),y0=floor(inner.minY()),z0=floor(inner.minZ());
        int x1=(int)Math.ceil(inner.maxX())-1,y1=(int)Math.ceil(inner.maxY())-1,z1=(int)Math.ceil(inner.maxZ())-1;
        if(y0<minY||y1>=maxY)return false;
        boolean any=false;
        for(int cz=(z0-1)>>4;cz<=(z1+1)>>4;cz++)for(int cx=(x0-1)>>4;cx<=(x1+1)>>4;cx++){
            if(!level.loadedColumn(cx,cz))return false;
            plan.peek(new BlockPos(cx<<4,y0,cz<<4));
            any|=level.fluidSections(cx,cz,y0,y1);
        }
        if(any)for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++){
            var at=new BlockPos(x,y,z);var state=level.block(at);
            if(state.isEmpty()||residentFluids.fluid(state.getAsInt()).id()!=residentFluids.emptyFluid())return false;
            plan.load(at);
        }
        if(alive){
            double eye=feet.y()+(double)eyes,eyeHalf=(double)(width*.8F)/2.0;
            var b=new Aabb(feet.x()-eyeHalf,eye-1e-6/2,feet.z()-eyeHalf,feet.x()+eyeHalf,eye+1e-6/2,feet.z()+eyeHalf);
            if(b.minY()<minY||b.maxY()>=maxY)return false;
            for(int y=floor(b.minY());y<=floor(b.maxY());y++)for(int z=floor(b.minZ());z<=floor(b.maxZ());z++)for(int x=floor(b.minX());x<=floor(b.maxX());x++){
                var at=new BlockPos(x,y,z);var state=level.block(at);
                if(state.isEmpty()||state.getAsInt()<0||state.getAsInt()>=shapes.stateCount())return false;
                // Admit only an unobstructed eyes read. A possible suffocation
                // branch would short-circuit native reads and needs its owner.
                for(var collision:shapes.byState(state.getAsInt()).boxes())if(ShapeCollision.meets(collision.move(x,y,z),b))return false;
                plan.load(at);
            }
        }
        return true;
    }
    private boolean fallAndSpeedReads(NativeResidentChunkReads.Plan plan,LiveItemEntities.Move move,Vec3 feet,float width,boolean grounded,boolean travel,boolean alive,
                                      float height,Vec3 ask,Vec3 actual,boolean stepped,boolean landed){
        return fallAndSpeedReads(plan,move,feet,width,grounded,travel,alive,height,ask,actual,stepped,landed,false,false);
    }
    private boolean fallAndSpeedReads(NativeResidentChunkReads.Plan plan,LiveItemEntities.Move move,Vec3 feet,float width,boolean grounded,boolean travel,boolean alive,
                                      float height,Vec3 ask,Vec3 actual,boolean stepped,boolean landed,boolean bounced,boolean slimeStepOn){
        return fallAndSpeedReads(plan,move,feet,width,grounded,travel,alive,height,ask,actual,stepped,landed,bounced,slimeStepOn,false,false);
    }
    private boolean fallAndSpeedReads(NativeResidentChunkReads.Plan plan,LiveItemEntities.Move move,Vec3 feet,float width,boolean grounded,boolean travel,boolean alive,
                                      float height,Vec3 ask,Vec3 actual,boolean stepped,boolean landed,boolean bounced,boolean slimeStepOn,boolean chickenEmit,boolean flapped){
        var end=move==null?feet:move.position();
        boolean ground=move==null?grounded:move.onGround();
        BlockPos support=move!=null&&move.supportKnown()?move.support():null;
        if(ground&&support==null&&!oneFootColumn(end,width))return false;
        var effect=StockLanding.onBlock(level,end,support);
        if(support!=null&&support.y()!=floor(end.y()-(double).2F))plan.load(support);
        if(travel){
            // Body.collide_move's effect read, then slow_by_block's feet and
            // optional lower block. Standing is same support key here; the
            // unknown living step/event path remains excluded, not invented.
            plan.load(effect);
            if(bounced)eventNowReads(plan,end);
            if(stepped||chickenEmit)plan.load(StockLanding.onBlock(level,end,support,1.0e-5F));
            if(stepped||flapped)eventNowReads(plan,end);
            var here=readBlock(end,0);var state=level.block(here);
            if(state.isEmpty())return false;
            plan.load(here);int type=registry.blockType(state.getAsInt());
            if(type!=WATER_TYPE&&type!=BUBBLE_TYPE&&shapes.factors(type).speedFactor()==1F){
                if(support!=null&&support.y()!=floor(end.y()-(double).500001F))plan.load(support);
                plan.load(StockLanding.onBlock(level,end,support,.500001F));
            }
        }
        if(slimeStepOn)plan.load(effect);
        // Mob.inside_walk gives dead bodies *no* living contacts. Its final
        // check_fall_dy nevertheless reads the effect block for an owned body.
        if(alive){
            var bounds=nativeInsideBounds(feet,width,height,actual);
            if(nativePlainInside(bounds))plan.load(new BlockPos(bounds.x0,bounds.y0,bounds.z0));
            else ResidentFallContact.acceptedInsideReads(feet,width,height,ask,actual,minY,maxY,plan);
        }
        if(support!=null&&support.y()!=floor(end.y()-(double).2F))plan.load(support);
        plan.load(effect);if(landed)eventNowReads(plan,end);return true;
    }
    @Override public boolean acceptNativeResidentReads(LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 ask,Vec3 actual){
        var plan=baseResidentReads;
        var geometry=move==tracedResidentMove?tracedResidentReads:null;
        boolean captured=captureResidentReads||frozenResidentReads,alive=readAlive,grounded=readEntryGround,travel=readTravel;
        discardNativeResidentReads();
        if(!captured||plan==null||travel&&(move==null||geometry==null)||!grazingEdits.stablePassiveSupport())return false;
        if(travel)plan.append(geometry);
        return fallAndSpeedReads(plan,move,feet,width,grounded,travel,alive,height,ask,actual,false,false)&&level.acceptResidentReads(plan);
    }
    /** Actual standing block of the current witnessed dry flight, not
     * an assumed air block from the grounded flag. */
    @Override public Boolean nativeChickenStanding(LiveItemEntities.Move move){
        if(!captureResidentReads||move!=tracedResidentMove)return null;
        var standing=StockLanding.onBlock(level,move.position(),move.supportKnown()?move.support():null,1.0e-5F);
        int state=level.block(standing).orElse(-1);
        return state<0?null:climbExitAir(state)?Boolean.TRUE:
                (inertEscapeCube(state)||tracedFarmShapeCarry&&farmStaticShape(state))?Boolean.FALSE:null;
    }
    @Override public boolean acceptNativeChickenMovement(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted,
                                                          boolean step,boolean landed,boolean flap){
        var end=move.position();var air=nativeChickenStanding(move);
        if(air==null||flap&&!air||step&&(air||!move.onGround())||landed&&!move.onGround()
                ||!headlessFrameAudienceFree()||groundPost==null||!noSlimeReceivers(end)||!oneFootColumn(end,width))return false;
        var support=move.supportKnown()?move.support():null;
        var effect=StockLanding.onBlock(level,end,support);
        int state=level.block(effect).orElse(-1);
        if((step||landed)&&!inertEscapeCube(state)&&!(tracedFarmShapeCarry&&farmStaticShape(state))||step&&!effect.equals(StockLanding.onBlock(level,end,support,1.0e-5F)))return false;
        var plan=baseResidentReads;var geometry=move==tracedResidentMove?tracedResidentReads:null;
        if(!captureResidentReads||plan==null||geometry==null||!readAlive||!readTravel)return false;
        var actual=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        plan.append(geometry);
        if(!fallAndSpeedReads(plan,move,feet,width,readEntryGround,true,true,height,wanted,actual,step,landed,false,false,true,flap)
                ||!level.acceptResidentReads(plan)){discardNativeResidentReads();return false;}
        discardNativeResidentReads();
        if(flap)bodyReceipts.addLast(new GroundLanding(source,end,-1,height,"minecraft:flap"));
        if(step)bodyReceipts.addLast(new GroundLanding(source,end,state,height,"minecraft:step"));
        if(landed)bodyReceipts.addLast(new GroundLanding(source,end,state,height));
        return true;
    }
    @Override public boolean acceptNativeNeutralMovementEvents(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted,boolean step,boolean landed){
        return acceptNeutralMovementEvents(source,move,feet,width,height,wanted,step,landed,true);
    }
    @Override public boolean acceptNativeCorpseStep(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted){
        return acceptNeutralMovementEvents(source,move,feet,width,height,wanted,true,false,false);
    }
    @Override public boolean acceptNativeCorpseLanding(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted){
        return acceptNeutralMovementEvents(source,move,feet,width,height,wanted,false,true,false);
    }
    private boolean acceptNeutralMovementEvents(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted,boolean step,boolean landed,boolean alive){
        if(groundPost==null||!headlessFrameAudienceFree()||!move.onGround()||(!step&&!landed))return false;
        var end=move.position();
        if(!noSlimeReceivers(end)&&(slimeEventReceiver==null||!slimeEventReceiver.test(end)))return false;
        if(!oneFootColumn(end,width))return false;
        var support=move.supportKnown()?move.support():null;
        var effect=StockLanding.onBlock(level,end,support);
        var standing=StockLanding.onBlock(level,end,support,1.0e-5F);
        int state=level.block(effect).orElse(-1);
        // Only the actual typed farm sweep can identify a neutral
        // static slab/stair here. The original standing/effect equality
        // and real event audience/source proof are never relaxed.
        if(!inertEscapeCube(state)&&!(alive&&move==tracedResidentMove&&tracedFarmShapeCarry&&farmStaticShape(state))
                ||step&&!effect.equals(standing))return false;
        if(!alive&&support!=null&&!support.equals(effect))return false;
        var plan=baseResidentReads;var geometry=move==tracedResidentMove?tracedResidentReads:null;
        if(!(captureResidentReads||frozenResidentReads)||plan==null||geometry==null||readAlive!=alive||!readTravel)return false;
        var actual=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        plan.append(geometry);
        if(!fallAndSpeedReads(plan,move,feet,width,readEntryGround,true,alive,height,wanted,actual,step,landed)||!level.acceptResidentReads(plan)){discardNativeResidentReads();return false;}
        discardNativeResidentReads();
        if(step)bodyReceipts.addLast(new GroundLanding(source,end,state,height,"minecraft:step"));
        if(landed)bodyReceipts.addLast(new GroundLanding(source,end,state,height));
        return true;
    }
    private static final int SLIME_FLOOR=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:slime_block"));
    @Override public int nativeLivingSlimeLayer(Vec3 feet,Vec3 wanted){
        if(!headlessFrameAudienceFree()||!LiveItemEntities.boundedDryCarry(wanted)||!Double.isFinite(feet.y())
                ||feet.y()<minY||feet.y()>=maxY)return Integer.MIN_VALUE;
        // Cheap negative for ordinary air/stone before allocating another
        // resident read plan. A candidate is not authority: the full shell
        // and actual support below are still checked on this same turn.
        int x=floor(feet.x()),z=floor(feet.z()),from=Math.max(minY,floor(Math.min(feet.y(),feet.y()+wanted.y())-3.001));
        for(int y=floor(feet.y());y>=from;y--)
            if(level.block(new BlockPos(x,y,z)).orElse(-1)==SLIME_FLOOR)return y;
        return Integer.MIN_VALUE;
    }
    /** The ordinary stock living move owns full (not loose-item .8) restitution,
     * then living travel drag, then the separate slime stepOn horizontal scale.
     * Prove a continuous full slime plane under the entire held dry sweep.
     * BOUNCE is before emit and HIT_GROUND, including zero-distance bounces;
     * the headless cut has no particle audience even on a longer slime fall. */
    @Override public LiveItemEntities.NativeLivingRebound nativeLivingSlimeFloor(java.util.UUID source,Vec3 feet,float width,float height,
            Vec3 wanted,boolean ground,boolean noGravity,double prior,float distance,float nextStep,int layer){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||groundPost==null||bouncePost==null
                ||source==null||!captureResidentReads||!readAlive||!readTravel||!Double.isFinite(prior)||prior<0
                ||!LiveItemEntities.boundedDryCarry(wanted)||layer==Integer.MIN_VALUE)return null;
        var b=simpleDryCover(feet,width,height,wanted);var column=ChunkPos.containing(feet.x(),feet.z());
        if(b==null||(b.x0>>4)!=(b.x1>>4)||(b.z0>>4)!=(b.z1>>4)||!level.blocksTicking(column)
                ||feet.y()<layer+1.0||ground&&feet.y()!=layer+1.0)return null;
        var factors=shapes.factors(registry.blockType(SLIME_FLOOR));
        if(factors.friction()!=.8F||factors.bounceRestitution()!=1F||factors.speedFactor()!=1F
                ||factors.jumpFactor()!=1F||!shapes.byState(SLIME_FLOOR).boxes().equals(List.of(NEUTRAL_FULL)))return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++)for(int z=b.z0;z<=b.z1;z++)for(int x=b.x0;x<=b.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0)return null;
                if(y==layer){if(state!=SLIME_FLOOR)return null;}
                else if(!climbExitAir(state)&&!(y<layer&&inertEscapeCube(state)))return null;
            }
        }
        var move=moveBody(feet,wanted,width,height,false,0,true,true);
        var end=move.position();
        double gap=layer+1.0-feet.y(),dy=Math.max(wanted.y(),gap);
        if(move.onGround()!=(wanted.y()<gap)||!end.equals(new Vec3(feet.x()+wanted.x(),feet.y()+dy,feet.z()+wanted.z()))
                ||!column.equals(ChunkPos.containing(end.x(),end.z()))||move.horizontalCollision()
                ||move.velocity().x()!=wanted.x()||move.velocity().z()!=wanted.z())return null;
        if(move.onGround()&&(!move.supportKnown()||move.support()==null||move.support().y()!=layer))return null;
        double gravity=noGravity?0:.08,restitution=move.onGround()&&-wanted.y()>gravity?1.0:0.0;
        boolean bounced=restitution>0;
        double vy=wanted.y();
        if(move.onGround()){
            double portion=bounced?dy/wanted.y():0.0,compensation=portion*gravity;
            double drag=1.0+portion*((double).98F-1.0);
            vy=(compensation-wanted.y())*drag*restitution;
        }
        float friction=ground?1F-(1F-.8F)*1F:1F;
        float across=friction*(1F-(1F-.91F)*1F);
        double vx=wanted.x()*(double)across,vz=wanted.z()*(double)across;
        vy=(vy-gravity)*(double)(1F-(1F-.98F)*1F);
        if(move.onGround()&&Math.abs(vy)<.1){
            double scale=.4+Math.abs(vy)*.2;
            vx*=scale;vz*=scale;
        }
        double actualDy=end.y()-feet.y(),fall=actualDy<0?prior-actualDy:prior;
        boolean landed=move.onGround()&&fall>0;
        float walked=distance+(float)(Math.sqrt(wanted.x()*wanted.x()+wanted.z()*wanted.z())*(double).6F);
        boolean stepped=move.onGround()&&walked>nextStep;
        if((bounced||landed||stepped)&&!noSlimeReceivers(end)&&(slimeEventReceiver==null||!slimeEventReceiver.test(end)))return null;
        var plan=baseResidentReads;var geometry=move==tracedResidentMove?tracedResidentReads:null;
        if(plan==null||geometry==null)return null;
        plan.append(geometry);
        var actual=new Vec3(end.x()-feet.x(),actualDy,end.z()-feet.z());
        if(!fallAndSpeedReads(plan,move,feet,width,ground,true,true,height,wanted,actual,stepped,landed,bounced,move.onGround())
                ||!level.acceptResidentReads(plan)){discardNativeResidentReads();return null;}
        discardNativeResidentReads();
        if(bounced)bodyReceipts.addLast(new ItemBounce(source,end));
        if(stepped)bodyReceipts.addLast(new GroundLanding(source,end,SLIME_FLOOR,height,"minecraft:step"));
        if(landed)bodyReceipts.addLast(new GroundLanding(source,end,SLIME_FLOOR,height));
        return new LiveItemEntities.NativeLivingRebound(move,new Vec3(vx,vy,vz),move.onGround()?0:fall,walked,stepped);
    }
    @Override public LiveItemEntities.Move simpleDryVertical(Vec3 feet,double width,double height,double dy){
        var bounds=simpleVerticalCover(feet,width,height,dy);
        if(bounds==null)return null;
        // Only air or the two explicitly supported noncolliding inside
        // effects can prove a simple nonlanding move, not arbitrary terrain.
        if(!heldAirRows(bounds)){
            var x0=bounds.x0;var x1=bounds.x1;var y0=bounds.y0;var y1=bounds.y1;var z0=bounds.z0;var z1=bounds.z1;
            try(var reads=new HeldCollisionReads(level)){
                for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
                    var state=reads.state(new BlockPos(x,y,z));
                    if(state.isEmpty())return null;
                    int id=state.getAsInt();
                    if(id<0||id>=shapes.stateCount()||!shapes.byState(id).boxes().isEmpty())return null;
                    if(id!=0){
                        String name=registry.commandText(id);
                        if(!(name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air")
                                ||name.equals("minecraft:cobweb")||name.equals("minecraft:sweet_berry_bush[age=0]")))return null;
                    }
                }
            }
        }
        // Actual stock collector still provides the authoritative result.
        // No synthetic movement is accepted if its clipping differs.
        var moved=moveBody(feet,new Vec3(0,dy,0),width,height);
        return !moved.onGround()&&moved.position().x()==feet.x()&&moved.position().z()==feet.z()
                &&moved.position().y()==feet.y()+dy?moved:null;
    }
    @Override public LiveItemEntities.LivingFall stillDryResidentContact(Aabb body,Vec3 feet,float width,float height,double prior){
        return stillContact(body,feet,width,height,prior,false);
    }
    @Override public LiveItemEntities.LivingFall stillDrySupportedReset(Aabb body,Vec3 feet,float width,float height,double prior){
        if(!(prior>0)||!Double.isFinite(prior)||feet.y()!=Math.floor(feet.y())||body.minY()!=feet.y())return null;
        return stillContact(body,feet,width,height,prior,true);
    }
    boolean stillOwnerTerrainAvailable(){
        return residentFluids instanceof LiveFluidCurrents current&&grazingEdits!=null&&current.ownedBy(grazingEdits);
    }
    private long stillOwnerTerrainUses;
    long stillOwnerTerrainUses(){return stillOwnerTerrainUses;}

    /** Capture a native dry still-body terrain view on the existing actual
     * coordinator. It is consumed synchronously before any later callback or
     * cache acceptance; a fallback world cannot manufacture this cut. */
    ResidentFallContact.StillTerrain prepareStillOwnerTerrain(Aabb body,Vec3 feet,float width,float height,double prior,boolean grounded){
        if(!stillOwnerTerrainAvailable()||grounded&&(!(prior>0)||!Double.isFinite(prior)
                ||feet.y()!=Math.floor(feet.y())||body.minY()!=feet.y()))return null;
        var b=simpleDryCover(feet,width,height,new Vec3(0,0,0));
        if(b==null)return null;
        var cells=new ResidentFallContact.StillCells(feet,width,height);
        if(!qualifyStillContact(body,feet,b,grounded,cells))return null;
        return cells.seal(feet,width,height,prior,grounded);
    }
    LiveItemEntities.LivingFall consumeStillOwnerTerrain(ResidentFallContact.StillTerrain cut){
        if(cut==null)return null;
        var result=cut.contact();
        if(result!=null)stillOwnerTerrainUses++;
        return result;
    }
    private LiveItemEntities.LivingFall stillContact(Aabb body,Vec3 feet,float width,float height,double prior,boolean grounded){
        var b=simpleDryCover(feet,width,height,new Vec3(0,0,0));
        if(b==null||!qualifyStillContact(body,feet,b,grounded,null))return null;
        var contact=ResidentFallContact.afterStillLivingEffects(residentFluids,body,feet,width,height,prior);
        // This projection intentionally does not pass onGround to the fall
        // helper. A contact, not merely landing, must have erased fall.
        if(grounded&&contact.fall().pendingDistance()!=0)return null;
        return contact;
    }
    private boolean qualifyStillContact(Aabb body,Vec3 feet,ColliderBounds b,boolean grounded,ResidentFallContact.StillCells cells){
        // No collision-travel request is invented. Body.finish_moves on
        // a stationary body still visits its deflated endpoint cells;
        // certify every covered stock state and refuse waterlogged or
        // unknown contacts, and any other block overlapping the body.
        try(var reads=new HeldCollisionReads(level)){
            for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                var state=reads.state(new BlockPos(x,y,z));
                if(state.isEmpty())return false;
                int id=state.getAsInt();
                if(id<0||id>=shapes.stateCount())return false;
                if(cells!=null)cells.observe(x,y,z,id);
                // stepOn and on_pos must resolve to an inert full cube. Require
                // support under the entire footprint, not a stale onGround bit.
                boolean support=grounded&&y+1==feet.y()&&x+1.0>body.minX()&&x<body.maxX()
                        &&z+1.0>body.minZ()&&z<body.maxZ();
                if(id==0){if(support)return false;continue;}
                if(residentFluids.fluid(id).id()!=residentFluids.emptyFluid())return false;
                String name=registry.commandText(id);
                if(!support){
                    if((name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air"))
                            &&shapes.byState(id).boxes().isEmpty())continue;
                    if(ResidentFallContact.stationaryResetBlock(id)&&(!grounded||shapes.byState(id).boxes().isEmpty()))continue;
                }
                // Only inert full-cube support outside the actual body;
                // a projecting/inside collider could need another effect.
                boolean neutral=name.equals("minecraft:stone")||name.equals("minecraft:dirt")||name.equals("minecraft:bedrock")
                        ||name.equals("minecraft:grass_block[snowy=false]");
                if(!neutral||!ResidentSpawnPosition.fullCollision(id)
                        ||body.intersects(new Aabb(x,y,z,x+1.0,y+1.0,z+1.0)))return false;
            }
        }
        return true;
    }
    @Override public LiveItemEntities.Move simpleDryClimbExit(Vec3 feet,double width,double height,Vec3 wanted){
        return unblockedDryClimb(feet,width,height,wanted,false);
    }
    @Override public LiveItemEntities.Move simpleDryCorpseClimb(Vec3 feet,double width,double height,Vec3 wanted){
        if(!headlessFrameAudienceFree()||wanted.x()!=0||wanted.z()!=0||wanted.y()>.6)return null;
        return unblockedDryClimb(feet,width,height,wanted,true);
    }
    private boolean stockVine(int state){
        return state>=0&&state<shapes.stateCount()&&registry.blockType(state)==registry.blockTypeId("minecraft:vine")
                &&ResidentFallContact.stockClimbableState(state)&&shapes.byState(state).boxes().isEmpty()
                &&shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT);
    }
    private LiveItemEntities.Move unblockedDryClimb(Vec3 feet,double width,double height,Vec3 wanted,boolean continuousVine){
        if(residentFluids==null||!shapes.pinnedStock())return null;
        // Ordinary air/floor stays on its existing path: don't build
        // the expanded shell unless the held feet cell is climbable.
        var entry=level.block(new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z())));
        if(entry.isEmpty()||!ResidentFallContact.stockClimbableState(entry.getAsInt()))return null;
        var cover=simpleDryCover(feet,width,height,wanted);
        if(cover==null||!continuousVine&&wanted.equals(new Vec3(0,0,0)))return null;
        if(continuousVine&&(!stockVine(entry.getAsInt())||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)))return null;
        double most=(double).15F;
        if(Math.abs(wanted.x())>most||Math.abs(wanted.z())>most||wanted.y() < -most)return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        var sweep=body.sweep(wanted.x(),wanted.y(),wanted.z());
        var end=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        try(var reads=new HeldCollisionReads(level)){
            var start=reads.state(new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z())));
            if(start.isEmpty()||!ResidentFallContact.stockClimbableState(start.getAsInt()))return null;
            // Native movement emission uses on_pos at 1e-5F. A full
            // unblocked airborne exit has no supporting block; require
            // both actual feet and the standing offset in air, avoiding
            // unported climbing step sounds/events regardless of counters.
            var exit=reads.state(new BlockPos(floor(end.x()),floor(end.y()),floor(end.z())));
            var standing=reads.state(new BlockPos(floor(end.x()),floor(end.y()-(double)1.0e-5F),floor(end.z())));
            if(exit.isEmpty()||standing.isEmpty())return null;
            if(continuousVine){
                // Both native standing/effect offsets are the identical
                // ordinary climbable state, including when crossing a Y face.
                var effect=reads.state(new BlockPos(floor(end.x()),floor(end.y()-(double).2F),floor(end.z())));
                if(effect.isEmpty()||exit.getAsInt()!=entry.getAsInt()||standing.getAsInt()!=entry.getAsInt()
                        ||effect.getAsInt()!=entry.getAsInt())return null;
            }else if(!climbExitAir(exit.getAsInt())||!climbExitAir(standing.getAsInt()))return null;
            for(int z=cover.z0;z<=cover.z1;z++)for(int y=cover.y0;y<=cover.y1;y++)for(int x=cover.x0;x<=cover.x1;x++){
                var value=reads.state(new BlockPos(x,y,z));
                if(value.isEmpty())return null;
                int id=value.getAsInt();
                if(id<0||id>=shapes.stateCount())return null;
                if(climbExitAir(id))continue;
                if(residentFluids.fluid(id).id()!=residentFluids.emptyFluid())return null;
                String key=registry.commandText(id);
                int type=registry.blockType(id);
                boolean climbable=continuousVine?id==entry.getAsInt():ResidentFallContact.stockClimbableState(id)
                        &&type!=registry.blockTypeId("minecraft:scaffolding");
                boolean inert=key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")
                        ||key.equals("minecraft:grass_block[snowy=false]");
                if(!(climbable||inert&&ResidentSpawnPosition.fullCollision(id))
                        ||shapes.factors(type).speedFactor()!=1F)return null;
                // No projected/contextual scaffold, wall/step collision,
                // special restitution or unknown body geometry is admitted.
                for(var box:shapes.byState(id).boxes())if(sweep.intersects(box.move(x,y,z)))return null;
            }
        }
        var moved=moveBody(feet,wanted,width,height);
        return !moved.onGround()&&moved.position().equals(end)&&moved.velocity().equals(wanted)?moved:null;
    }
    @Override public boolean acceptNativeCorpseClimb(java.util.UUID source,LiveItemEntities.Move move,Vec3 feet,float width,float height,Vec3 wanted,boolean step){
        if(!headlessFrameAudienceFree()||move.onGround()||move!=tracedResidentMove||readAlive||readEntryGround||!readTravel)return false;
        var end=move.position();
        if(step&&(groundPost==null||!noSlimeReceivers(end)&&(slimeEventReceiver==null||!slimeEventReceiver.test(end))))return false;
        int standing=level.block(StockLanding.onBlock(level,end,null,1.0e-5F)).orElse(-1);
        int effect=level.block(StockLanding.onBlock(level,end,null)).orElse(-1);
        if(!stockVine(standing)||standing!=effect)return false;
        var plan=baseResidentReads;var geometry=tracedResidentReads;
        if(!(captureResidentReads||frozenResidentReads)||plan==null||geometry==null)return false;
        plan.append(geometry);
        var actual=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        if(!fallAndSpeedReads(plan,move,feet,width,false,true,false,height,wanted,actual,step,false)||!level.acceptResidentReads(plan)){
            discardNativeResidentReads();return false;
        }
        discardNativeResidentReads();
        if(step)bodyReceipts.addLast(new GroundLanding(source,end,standing,height,"minecraft:step"));
        return true;
    }
    private boolean climbExitAir(int state){
        if(state==0)return true;
        if(state<0||state>=shapes.stateCount())return false;
        String key=registry.commandText(state);
        return (key.equals("minecraft:air")||key.equals("minecraft:cave_air")||key.equals("minecraft:void_air"))
                &&shapes.byState(state).boxes().isEmpty();
    }
    /** Dry stationary zombie ground-navigation refusal. The body is
     * physically unsupported; a held neutral wall elsewhere in its shell
     * may occlude its target but cannot affect the zero displacement. */
    /** LandRandomPos rejects these ten actual unsupported cells before
     * evaluating path type/malus or walk target value. Do not guess a
     * missing holder, support, fluid, or a different candidate owner. */
    @Override public boolean nativeBlazeLandUnsupported(List<BlockPos> trials){
        if(trials.size()!=10)return false;
        try(var reads=new HeldCollisionReads(level)){
            for(var p:trials){
                if(p.y()<=minY||p.y()>=maxY)return false;
                var below=reads.state(p.offset(0,-1,0));
                if(below.isEmpty()||!climbExitAir(below.getAsInt()))return false;
            }
        }
        return true;
    }
    @Override public boolean nativeAirborneMeleeSpace(Vec3 feet,double width,double height){
        var zero=SavedBodyMotion.REST;
        var cover=simpleDryCover(feet,width,height,zero);
        if(cover==null||residentFluids==null)return false;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        if(!heldAirRows(cover))try(var reads=new HeldCollisionReads(level)){
            for(int z=cover.z0;z<=cover.z1;z++)for(int y=cover.y0;y<=cover.y1;y++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(climbExitAir(state))continue;
                if(state<0||state>=shapes.stateCount()||residentFluids.fluid(state).id()!=residentFluids.emptyFluid())return false;
                if(!registry.commandText(state).equals("minecraft:stone")||!ResidentSpawnPosition.fullCollision(state)
                        ||!shapes.byState(state).boxes().equals(java.util.List.of(new Aabb(0,0,0,1,1,1))))return false;
                // Entire body and immediately supporting face must be free.
                if(body.inflate(ShapeCollision.EPSILON,ShapeCollision.EPSILON,ShapeCollision.EPSILON)
                        .intersects(new Aabb(x,y,z,x+1.0,y+1.0,z+1.0)))return false;
            }
        }
        var moved=moveBody(feet,zero,width,height);
        return !moved.onGround()&&moved.position().equals(feet)&&moved.velocity().equals(zero);
    }
    /** CAL-3242's ordinary flat-roof slime still uses actual Shapes.collide.
     * Only the complete held configured flat template, neutral full cubes,
     * no external actors and a vertically separated roof are accepted. */
    @Override public LiveItemEntities.Move simpleDrySlimeCeiling(Vec3 feet,float width,Vec3 wanted,boolean grounded){
        if(!headlessFrameAudienceFree()||!level.dryFlatAround(ChunkPos.containing(feet.x(),feet.z())))return null;
        var b=simpleDryCover(feet,width,width,wanted);if(b==null)return null;
        if(!ChunkPos.containing(feet.x(),feet.z()).equals(ChunkPos.containing(feet.x()+wanted.x(),feet.z()+wanted.z())))return null;
        double floorY=Double.NEGATIVE_INFINITY,roofY=Double.POSITIVE_INFINITY;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++){
                int state=reads.uniformPlane(b.x0,b.z0,b.x1,b.z1,y);
                if(state==0)continue;
                if(state<0||!nativePlainCell(state)||!inertEscapeCube(state)
                        ||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return null;
                if(y+1.0<=feet.y())floorY=Math.max(floorY,y+1.0);
                else if(y>=feet.y()+(double)width)roofY=Math.min(roofY,y);
                else return null;
            }
        }
        if(!Double.isFinite(roofY)||grounded&&feet.y()!=floorY)return null;
        double dy=Math.max(floorY-feet.y(),Math.min(wanted.y(),roofY-(feet.y()+width)));
        var moved=moveBody(feet,wanted,width,width,false,0,false,true);
        if(moved.horizontalCollision()||moved.onGround()!=(wanted.y()<dy)
                ||!moved.position().equals(new Vec3(feet.x()+wanted.x(),feet.y()+dy,feet.z()+wanted.z()))
                ||moved.velocity().x()!=wanted.x()||moved.velocity().z()!=wanted.z())return null;
        return moved;
    }
    @Override public boolean nativeGroundSlimeHeld(Vec3 feet,float width,boolean grounded){
        // The saved active cube still needs an actual neutral support if
        // it says grounded, not just a guessed floor under its center.
        if(!headlessFrameAudienceFree()||level.dryFlatAround(ChunkPos.containing(feet.x(),feet.z())))return false;
        var probe=nativeGroundAnimalCarry(feet,width,width,new Vec3(0,grounded?-1.0e-4:0,0),grounded,false,false);
        return probe!=null&&probe.move().position().equals(feet)&&probe.move().onGround()==grounded;
    }
    @Override public LiveItemEntities.NativeGroundCarry nativeGroundSlimeCarry(Vec3 feet,float width,Vec3 wanted,boolean grounded,boolean lifted){
        // Same complete held neutral full-cube geometry and .6f stock
        // living step height; only the native scalar path on this owner.
        if(!headlessFrameAudienceFree()||!captureResidentReads||level.dryFlatAround(ChunkPos.containing(feet.x(),feet.z())))return null;
        if(!ChunkPos.containing(feet.x(),feet.z()).equals(ChunkPos.containing(feet.x()+wanted.x(),feet.z()+wanted.z())))return null;
        return nativeGroundAnimalCarry(feet,width,width,wanted,grounded,lifted,false);
    }
    @Override public LiveItemEntities.Move simpleDryAir(Vec3 feet,double width,double height,Vec3 wanted){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null)return null;
        // A whole-row proof is not necessary on the ordinary native
        // collision walk. A held one-column mixed row can prove the actual
        // complete shell contains only air. The normal collider still owns
        // the move and its read order (including wide-shape reach).
        if(!heldAirRows(b)&&!nativeInsideSpan(b,true))return null;
        var moved=moveBody(feet,wanted,width,height);
        return !moved.onGround()&&moved.position().x()==feet.x()+wanted.x()
                &&moved.position().y()==feet.y()+wanted.y()&&moved.position().z()==feet.z()+wanted.z()
                &&moved.velocity().equals(wanted)?moved:null;
    }
    private static final int SOURCE_CACTUS=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:cactus")),
            STOCK_SAND=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:sand"));
    /** Existing plain item in a side-only stock cactus contact, with a
     * physically empty native game-event receiver footprint. */
    /** Real stationary ordinary living cactus contact; its damage comes
     * from the existing living combat owner, not ItemEntity.hurt's rules. */
    /** Existing stationary ordinary frozen animal: the full native inside
     * shell is dry air or stock powder snow. A one-group stationary walk
     * freezes once regardless of touched cells; only powder at the feet
     * applies the sticky multiplier/reset. The special >2.5 fall contact
     * outline, flow/fire, other actors, and nonlocal reads stay excluded. */
    @Override public LiveItemEntities.PowderSnowContact nativeStillPowderSnow(Aabb body,Vec3 feet,float width,float height,
            double fall,boolean admission){
        if(!headlessFrameAudienceFree()||residentFluids==null||residentDamagePost==null||nativeRainActive.getAsBoolean()
                ||!Double.isFinite(fall)||fall<0||fall>2.5)return null;
        var still=new Vec3(0,0,0);var cover=simpleDryCover(feet,width,height,still);
        var col=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)||!level.fullResident(col)
                ||!admission&&!level.blocksTicking(col))return null;
        if(!noSlimeReceivers(feet)&&(slimeEventReceiver==null||!slimeEventReceiver.test(feet)))return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(climbExitAir(state))continue;
                if(state<0||registry.blockType(state)!=POWDER_SNOW||residentFluids.fluid(state).id()!=residentFluids.emptyFluid())return null;
                // Entity-dependent powder-shape walkability/landing is not
                // used by these stationary adult non-wearing bodies.
            }
        }
        var contacts=ResidentFallContact.fullCellContacts(residentFluids,feet,width,height,still,still,POWDER_SNOW);
        if(contacts.isEmpty())return LiveItemEntities.PowderSnowContact.AIR;
        int center=level.block(readBlock(feet,0)).orElse(-1);
        return center>=0&&registry.blockType(center)==POWDER_SNOW?LiveItemEntities.PowderSnowContact.FEET:LiveItemEntities.PowderSnowContact.SIDE;
    }
    @Override public boolean acceptNativeLocalFreeze(Vec3 feet){
        if(!headlessFrameAudienceFree()||!level.blocksTicking(ChunkPos.containing(feet.x(),feet.z())))return false;
        // All actual base, eye, inside, and final fall keys of this local
        // witness are the same held column, before the later freeze damage.
        var plan=residentReadPlan();plan.load(readBlock(feet,0));return level.acceptResidentReads(plan);
    }
    private static final int ORE_STEP_STONE=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")),
            ORE_STEP_GLASS=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:glass"));
    private Runnable oreFaceDraw;
    void oreStepDraws(Runnable draw){oreFaceDraw=Objects.requireNonNull(draw);}
    /** A current retained grounded NoAI body on the actual full ore
     * support, with its entire still inside shell and six neighbor reads
     * held. Full collision is not a proxy for native solidRender. */
    @Override public boolean nativeStillOre(Aabb body,Vec3 feet,float width,float height,boolean admission){
        if(oreFaceDraw==null||!headlessFrameAudienceFree()||residentFluids==null||nativeRainActive.getAsBoolean()
                ||feet.y()!=Math.floor(feet.y()))return false;
        var at=readBlock(feet,.2F);int ore=level.block(at).orElse(-1);
        if(!LiveRedstoneOreTick.handles(ore))return false;
        var cover=simpleDryCover(feet,width,height,SavedBodyMotion.REST);var col=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)||!level.fullResident(col)
                ||!admission&&!level.blocksTicking(col))return false;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(climbExitAir(state))continue;
                // No dynamic, projecting, fluid or block-intersection
                // effect in the live body, or unsupported shape below it.
                if(state<0||y>=feet.y()||ResidentPistonShape.moving(state)||ResidentSpawnPosition.lidded(state)
                        ||state!=ORE_STEP_STONE&&state!=ORE_STEP_GLASS&&!LiveRedstoneOreTick.handles(state))return false;
            }
        }
        return StockOreStep.observe(at,ore,level::block)!=null;
    }
    @Override public boolean queueNativeOreStep(java.util.UUID source,Vec3 feet){
        if(source==null||!bodyReceipts.isEmpty()||oreFaceDraw==null||!acceptStillBodyLocal(feet))return false;
        var at=readBlock(feet,.2F);
        if(!LiveRedstoneOreTick.handles(level.block(at).orElse(-1)))return false;
        bodyReceipts.addLast(new OreStepPost(source,at));return true;
    }
    private void finishOreStep(OreStepPost post)throws IOException{
        // Shown.Lit is reduced after the actual body; like Level.light_ore
        // read the *current* ore and its actual neighbors at that point.
        if(oreFaceDraw==null||!headlessFrameAudienceFree())throw new IOException("lost stock ore owner");
        var at=post.ore();int state=level.block(at).orElse(-1);
        if(!LiveRedstoneOreTick.handles(state))return;
        var cut=StockOreStep.observe(at,state,level::block);
        if(cut==null)throw new IOException("lost held ore neighbor");
        if(cut.before()!=cut.after()){
            var current=level.editable(ChunkPos.containing(at.x(),at.z())).orElse(null);
            if(current==null||!calcite.world.LiveChunkEditor.canReplace(current,new calcite.world.BlockPos(at.x(),at.y(),at.z()),cut.after()))
                throw new IOException("lost held ore lighting edit");
        }
        StockOreStep.draw(cut,oreFaceDraw);
        if(cut.before()!=cut.after()&&grazingEdits.replace(at,cut.after(),3).isEmpty())throw new IOException("stock ore edit refused");
    }
    private static final int MAGMA_STEP=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:magma_block"));
    /** NoAI still skips travel, but Living.step_on_block_fast runs on
     * the actual retained ground. The complete local dry shell makes
     * the cold support fallback at y-.2 and later inside walk exact. */
    @Override public boolean nativeStillMagma(Aabb body,Vec3 feet,float width,float height,boolean admission){
        if(!headlessFrameAudienceFree()||residentFluids==null||residentDamagePost==null||nativeRainActive.getAsBoolean()
                ||feet.y()!=Math.floor(feet.y())||level.block(readBlock(feet,.2F)).orElse(-1)!=MAGMA_STEP)return false;
        var cover=simpleDryCover(feet,width,height,SavedBodyMotion.REST);var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return false;
        if(!noSlimeReceivers(feet)&&(slimeEventReceiver==null||!slimeEventReceiver.test(feet)))return false;
        int floor=(int)feet.y()-1;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(y==floor){if(state!=MAGMA_STEP)return false;}
                else if(!climbExitAir(state))return false;
            }
        }
        return true;
    }
    @Override public boolean acceptStillMagmaLocal(Vec3 feet){return acceptStillBodyLocal(feet);}
    @Override public int nativeStillCactus(Aabb body,Vec3 feet,float width,float height,boolean admission){
        if(!headlessFrameAudienceFree()||residentFluids==null||residentDamagePost==null||nativeRainActive.getAsBoolean())return 0;
        boolean possible=false;
        findCactus:for(int y=floor(body.minY());y<=floor(body.maxY());y++)
            for(int z=floor(body.minZ());z<=floor(body.maxZ());z++)for(int x=floor(body.minX());x<=floor(body.maxX());x++)
                if(level.block(new BlockPos(x,y,z)).orElse(-1)==SOURCE_CACTUS){possible=true;break findCactus;}
        if(!possible)return 0;
        var still=new Vec3(0,0,0);var cover=simpleDryCover(feet,width,height,still);
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return 0;
        if(!noSlimeReceivers(feet)&&(slimeEventReceiver==null||!slimeEventReceiver.test(feet)))return 0;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(climbExitAir(state))continue;
                if(state==STOCK_SAND&&!new Aabb(x,y,z,x+1.0,y+1.0,z+1.0).intersects(body))continue;
                if(state!=SOURCE_CACTUS)return 0;
                for(var part:shapes.byState(state).boxes())if(ShapeCollision.meets(part.move(x,y,z),body.deflate(1e-7)))return 0;
            }
        }
        // No native fall/standing/slowdown or other living contact branch
        // may share this box; cactus has the usual full-cell inside shape.
        if(!climbExitAir(level.block(readBlock(feet,0)).orElse(-1))
                ||!climbExitAir(level.block(readBlock(feet,.2F)).orElse(-1)))return 0;
        return ResidentFallContact.fullCellContacts(residentFluids,feet,width,height,still,still,registry.blockType(SOURCE_CACTUS)).size();
    }
    @Override public boolean acceptStillCactusLocal(Vec3 feet){return acceptStillBodyLocal(feet);}
    private boolean acceptStillBodyLocal(Vec3 feet){
        if(!headlessFrameAudienceFree()||!level.blocksTicking(ChunkPos.containing(feet.x(),feet.z())))return false;
        // Every qualified local base/eye/inside and final fall read has
        // this FULL key. Repeat it after the actual damage dispatcher,
        // exactly as the native remaining contact/check_fall_dy does.
        var plan=residentReadPlan();plan.load(readBlock(feet,0));return level.acceptResidentReads(plan);
    }
    @Override public LiveItemEntities.NativeItemCactus nativeItemCactus(Aabb body,Vec3 feet,Vec3 wanted,int health,boolean noGravity,boolean admission){
        if(health<=0||health>5||!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()
                ||!LiveItemEntities.boundedDryCarry(wanted))return null;
        var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());boolean possible=false;
        findCactus: for(int y=floor(swept.minY());y<=floor(swept.maxY());y++)
            for(int z=floor(swept.minZ());z<=floor(swept.maxZ());z++)
                for(int x=floor(swept.minX());x<=floor(swept.maxX());x++)
                    if(level.block(new BlockPos(x,y,z)).orElse(-1)==SOURCE_CACTUS){possible=true;break findCactus;}
        if(!possible)return null;
        var cover=simpleDryCover(feet,.25,.25,wanted);var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0)return null;
                if(climbExitAir(state))continue;
                if(state==STOCK_SAND&&!new Aabb(x,y,z,x+1.0,y+1.0,z+1.0).intersects(swept))continue;
                if(state!=SOURCE_CACTUS)return null;
                for(var part:shapes.byState(state).boxes())
                    if(ShapeCollision.meets(part.move(x,y,z),body.deflate(1e-7)))return null;
            }
        }
        var moved=moveItem(feet,wanted,noGravity);
        if(moved.onGround()||!column.equals(ChunkPos.containing(moved.position().x(),moved.position().z()))
                ||itemSurface(feet,moved).speed()!=1F||!noSlimeReceivers(moved.position()))return null;
        var delta=new Vec3(moved.position().x()-feet.x(),moved.position().y()-feet.y(),moved.position().z()-feet.z());
        int contacts=ResidentFallContact.fullCellContacts(residentFluids,feet,.25F,.25F,wanted,delta,
                registry.blockType(SOURCE_CACTUS)).size();
        if(contacts<=0)return null;
        int damage=Math.min(health,contacts);
        var plan=residentReadPlan();plan.load(readBlock(feet,0));
        // Native ItemEntity.hurt posts one source-less ENTITY_DAMAGE after
        // each contact, with no sound. All actual listeners were excluded.
        for(int n=0;n<damage;n++)eventNowReads(plan,moved.position());
        if(damage<health)plan.peek(readBlock(moved.position(),0)); // tick_after's dry fluid observation
        return admission||level.acceptResidentReads(plan)?new LiveItemEntities.NativeItemCactus(moved,damage):null;
    }
    private static final int ORDINARY_FIRE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:fire"),
            SOUL_FIRE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:soul_fire");
    /** Existing plain loose-item dry fire turn. Its entire swept body is
     * noncolliding and dry; ordinary neutral support outside the sweep is
     * allowed, but mixed hazards, unknown terrain, peers, and receivers
     * retain the existing fallback. No fire placement, spread or ticket. */
    @Override public LiveItemEntities.NativeItemFire nativeItemFire(Aabb body,Vec3 feet,Vec3 wanted,int fire,int health,
            boolean noGravity,boolean admission){
        if(fire<0||fire>160||health<=0||health>5||!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()
                ||!LiveItemEntities.boundedDryCarry(wanted))return null;
        var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());boolean possible=fire>0;
        findFire: for(int y=floor(swept.minY());y<=floor(swept.maxY())&&!possible;y++)
            for(int z=floor(swept.minZ());z<=floor(swept.maxZ());z++)
                for(int x=floor(swept.minX());x<=floor(swept.maxX());x++){
                    int state=level.block(new BlockPos(x,y,z)).orElse(-1);
                    if(state>=0&&(registry.blockType(state)==ORDINARY_FIRE||registry.blockType(state)==SOUL_FIRE)){
                        possible=true;break findFire;
                    }
                }
        if(!possible)return null;
        var cover=simpleDryCover(feet,.25,.25,wanted);var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return null;
        // Require a single fire material in the whole shell; this makes
        // collector damage count/order exact without conflating mixed fire.
        int fireType=-1;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0)return null;
                if(climbExitAir(state))continue;
                int type=registry.blockType(state);
                if(type==ORDINARY_FIRE||type==SOUL_FIRE){
                    if(!shapes.byState(state).boxes().isEmpty()||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                            ||fireType!=-1&&fireType!=type)return null;
                    fireType=type;continue;
                }
                String key=registry.commandText(state);
                if((ordinaryFrameCube(state)||key.equals("minecraft:soul_soil")||key.equals("minecraft:netherrack"))
                        &&!new Aabb(x,y,z,x+1.0,y+1.0,z+1.0).intersects(swept))continue;
                return null;
            }
        }
        var moved=moveItem(feet,wanted,noGravity);
        if(moved.onGround()||!column.equals(ChunkPos.containing(moved.position().x(),moved.position().z()))
                ||!moved.position().equals(new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z()))
                ||!moved.velocity().equals(wanted)||itemSurface(feet,moved).speed()!=1F
                ||!noSlimeReceivers(feet)||!noSlimeReceivers(moved.position()))return null;
        int before=fire>0&&fire%20==0?1:0;
        int next=Math.max(0,fire-1),damage=0,posts=0;
        if(before<health&&fireType!=-1){
            var actual=new Vec3(moved.position().x()-feet.x(),moved.position().y()-feet.y(),moved.position().z()-feet.z());
            int contacts=ResidentFallContact.fullCellContacts(residentFluids,feet,.25F,.25F,wanted,actual,fireType).size();
            int amount=fireType==SOUL_FIRE?2:1;
            if(contacts>0)next=160;
            for(int n=0;n<contacts&&before+damage<health;n++){damage+=amount;posts++;}
        }
        if(fire==0&&damage==0)return null;
        // Base burn event is made at the prior position; the inside damage
        // events are made at the moved feet. The radius is physically empty,
        // but its ordered native no-load cache reads still occur.
        var plan=residentReadPlan();plan.load(readBlock(feet,0));
        if(before>0)eventNowReads(plan,feet);
        plan.load(readBlock(moved.position(),0));
        for(int n=0;n<posts;n++)eventNowReads(plan,moved.position());
        if(before+damage<health)plan.peek(readBlock(moved.position(),0));
        return admission||level.acceptResidentReads(plan)?new LiveItemEntities.NativeItemFire(moved,next,before,damage):null;
    }
    /** Ordinary side-only honey contact. The physical stock collision engine
     * must accept the movement first; then the native full-cell inside walk
     * can slide down an inset honey side without synthesizing a landing. */
    @Override public LiveItemEntities.NativeItemHoney nativeItemHoney(Aabb body,Vec3 feet,Vec3 wanted,double prior,boolean noGravity,boolean admission){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()
                ||!Double.isFinite(prior)||prior<0||!LiveItemEntities.boundedDryCarry(wanted))return null;
        // Cheap negative on canonical dry admissions; no new holder.
        var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());boolean possible=false;
        findHoney: for(int y=floor(swept.minY());y<=floor(swept.maxY());y++)
            for(int z=floor(swept.minZ());z<=floor(swept.maxZ());z++)
                for(int x=floor(swept.minX());x<=floor(swept.maxX());x++)
                    if(level.block(new BlockPos(x,y,z)).orElse(-1)==HONEY){possible=true;break findHoney;}
        if(!possible)return null;
        var cover=simpleDryCover(feet,.25,.25,wanted);var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return null;
        // No escape, mixed fluid or other inside owner can be needed here.
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0)return null;
                if(climbExitAir(state))continue;
                if(state!=HONEY)return null;
                for(var part:shapes.byState(state).boxes())
                    if(ShapeCollision.meets(part.move(x,y,z),body.deflate(1e-7)))return null;
            }
        }
        var moved=moveItem(feet,wanted,noGravity);
        if(moved.onGround()||!column.equals(ChunkPos.containing(moved.position().x(),moved.position().z()))
                ||itemSurface(feet,moved).speed()!=1F)return null;
        var delta=new Vec3(moved.position().x()-feet.x(),moved.position().y()-feet.y(),moved.position().z()-feet.z());
        var contacts=ResidentFallContact.honeyContacts(residentFluids,feet,.25F,.25F,wanted,delta);
        if(contacts.isEmpty())return null;
        var velocity=moved.velocity();
        for(var contact:contacts){
            var slide=BodyKinematics.honeySlide(contact,moved.position(),.25F,velocity,false);
            if(slide.isPresent()){velocity=slide.orElseThrow();prior=0;}
        }
        double fall=BodyKinematics.fall(prior,delta.y(),false,false,false).pendingDistance();
        // All native terrain read keys were this FULL column, with no
        // event/landing/sound or random draw in ItemEntity's Honey branch.
        var plan=residentReadPlan();plan.load(readBlock(feet,0));
        return admission||level.acceptResidentReads(plan)?new LiveItemEntities.NativeItemHoney(moved,velocity,fall):null;
    }
    /** Living inside_walk applies honey after its own movement and air
     * drag, unlike a loose item. The complete dry vertical side contact
     * or NoAI still box is already held; no landing, spring or mixed
     * inside effect is admitted. All level draws use the original owner. */
    @Override public LiveItemEntities.NativeLivingHoney nativeLivingHoney(Aabb body,Vec3 feet,float width,float height,Vec3 snapped,
            double prior,boolean noGravity,boolean still){
        if(livingHoneyDraws==null||residentFluids==null||!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()
                ||!Double.isFinite(prior)||prior<0||!LiveItemEntities.boundedDryCarry(snapped)
                ||!still&&(snapped.x()!=0||snapped.z()!=0||snapped.y()>0||snapped.y()<-.6))return null;
        var wanted=still?new Vec3(0,0,0):snapped;
        var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());
        // Cheap negative: most living turns never approach honey.
        boolean possible=false;
        findHoney:for(int y=floor(swept.minY());y<=floor(swept.maxY());y++)
            for(int z=floor(swept.minZ());z<=floor(swept.maxZ());z++)for(int x=floor(swept.minX());x<=floor(swept.maxX());x++)
                if(level.block(new BlockPos(x,y,z)).orElse(-1)==HONEY){possible=true;break findHoney;}
        if(!possible)return null;
        var cover=simpleDryCover(feet,width,height,wanted);var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!level.blocksTicking(column))return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(climbExitAir(state))continue;
                if(state!=HONEY||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                        ||!shapes.byState(state).boxes().equals(List.of(new Aabb(.0625,0,.0625,.9375,.9375,.9375))))return null;
                for(var part:shapes.byState(state).boxes())
                    if(ShapeCollision.meets(part.move(x,y,z),swept.deflate(1e-7)))return null;
            }
        }
        var moved=still?new LiveItemEntities.Move(feet,wanted,false):moveBody(feet,wanted,width,height);
        var end=moved.position();
        if(moved.onGround()||!end.equals(new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z()))
                ||!moved.velocity().equals(wanted))return null;
        // Center/standing/speed cells are ordinary air at both ends:
        // no honey top slowdown, standing emission or climb can enter.
        for(var p:List.of(feet,end))for(float offset:new float[]{0,1.0e-5F,.2F,.500001F})
            if(!climbExitAir(level.block(readBlock(p,offset)).orElse(-1)))return null;
        var delta=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        var contacts=ResidentFallContact.honeyContacts(residentFluids,feet,width,height,wanted,delta);
        if(contacts.isEmpty())return null;
        var velocity=still?snapped:new Vec3(0,(wanted.y()-(noGravity?0:.08))*(double)(1F-(1F-.98F)*1F),0);
        boolean slid=false;
        for(var contact:contacts){
            var slide=BodyKinematics.honeySlide(contact,end,width,velocity,false);
            if(slide.isPresent()){velocity=slide.orElseThrow();prior=0;slid=true;}
        }
        double fall=BodyKinematics.fall(prior,delta.y(),false,false,false).pendingDistance();
        if(!acceptNativeResidentReads(still?null:moved,feet,width,height,wanted,delta))return null;
        return new LiveItemEntities.NativeLivingHoney(moved,velocity,fall,slid);
    }
    private static final int WEB_TYPE=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:cobweb");
    @Override public LiveItemEntities.DryInside nativeItemWeb(Aabb body,Vec3 feet,Vec3 wanted,double prior,boolean consumed,boolean admission){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean())return null;
        // Cheap dry admission negative: the native inside walk is bounded
        // by the swept body. Do not scan its large collider shell for every
        // ordinary saved item when no web could have been touched.
        if(!consumed){
            if(!LiveItemEntities.boundedDryCarry(wanted))return null;
            var swept=body.sweep(wanted.x(),wanted.y(),wanted.z());
            boolean possible=false;
            findWeb: for(int y=floor(swept.minY());y<=floor(swept.maxY());y++)
                for(int z=floor(swept.minZ());z<=floor(swept.maxZ());z++)
                    for(int x=floor(swept.minX());x<=floor(swept.maxX());x++){
                        int state=level.block(new BlockPos(x,y,z)).orElse(-1);
                        if(state>=0&&registry.blockType(state)==WEB_TYPE){possible=true;break findWeb;}
                    }
            if(!possible)return null;
        }
        var cover=simpleDryCover(feet,.25,.25,wanted);
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.fullResident(column)||!admission&&!level.blocksTicking(column))return null;
        var hit=simpleDryInside(body,feet,.25F,.25F,wanted,prior,consumed,true);
        if(hit==null)return null;
        // All look/base fluid/collider/inside/speed and final fluid
        // observations are of this same already-held FULL cache key.
        var plan=residentReadPlan();plan.load(readBlock(feet,0));
        return admission||level.acceptResidentReads(plan)?hit:null;
    }
    @Override public LiveItemEntities.DryInside simpleDryInside(Aabb body,Vec3 feet,float width,float height,Vec3 wanted,double prior,
                                                                 boolean consumed){
        return simpleDryInside(body,feet,width,height,wanted,prior,consumed,false);
    }
    private LiveItemEntities.DryInside simpleDryInside(Aabb body,Vec3 feet,float width,float height,Vec3 wanted,double prior,
                                                                 boolean consumed,boolean itemWebOnly){
        if(!Double.isFinite(prior)||prior<0)return null;
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null)return null;
        var end=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        var delta=new Vec3(end.x()-feet.x(),end.y()-feet.y(),end.z()-feet.z());
        boolean noBerryHurt=ResidentFallContact.noBerryHurt(delta);
        // Air, web and supported berry ages are the only cells admitted.
        // Their empty colliders and unit speed factor guarantee there is
        // no blocking, step, bounce or special restitution. Unloaded or
        // unknown neighbors and positive berry damage are not guessed.
        if(!heldAirRows(b)){
            try(var reads=new HeldCollisionReads(level)){
                for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                    var value=reads.state(new BlockPos(x,y,z));
                    if(value.isEmpty())return null;
                    int state=value.getAsInt();
                    if(state<0||state>=shapes.stateCount())return null;
                    if(climbExitAir(state))continue;
                    if(!(itemWebOnly?registry.blockType(state)==WEB_TYPE:ResidentFallContact.dryStickyState(state,noBerryHurt))||!shapes.byState(state).boxes().isEmpty()
                            ||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                            ||shapes.factors(registry.blockType(state)).speedFactor()!=1F)return null;
                }
            }
        }else if(!consumed)return null;
        // step_on's native airborne ordinary lane cannot emit a step
        // on air, web or berry (none is climbable). Still use the real
        // held collision owner and its exact movement agreement.
        var moved=moveBody(feet,wanted,width,height);
        if(moved.onGround()||!moved.position().equals(end)||!moved.velocity().equals(wanted))return null;
        var result=ResidentFallContact.afterDryInsideEffects(residentFluids,body,feet,width,height,wanted,delta,prior);
        // Do not turn a remote sticky cell somewhere in the shell into
        // a general travel receipt. The visit must have yielded a stick,
        // or a real earlier contact's transient multiplier was consumed.
        return consumed||result.stuck()!=LiveItemEntities.ResidentStuck.NONE?new LiveItemEntities.DryInside(moved,result):null;
    }
    @Override public LiveItemEntities.Move simpleDryCorpseInside(Vec3 feet,double width,double height,Vec3 wanted){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null||heldAirRows(b))return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        var span=body.deflate((double)1.0e-5F).sweep(wanted.x(),wanted.y(),wanted.z());
        boolean sticky=false;
        try(var reads=new HeldCollisionReads(level)){
            for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                var value=reads.state(new BlockPos(x,y,z));
                if(value.isEmpty())return null;
                int state=value.getAsInt();
                if(state<0||state>=shapes.stateCount())return null;
                if(climbExitAir(state))continue;
                // Native dead Mob.inside_walk uses an empty contact list.
                // The known neutral shapes contribute neither a collider,
                // speed factor nor airborne step. All berry ages are inert
                // to this already dead body, even if its lateral delta is large.
                if(!ResidentFallContact.dryStickyState(state,true)||!shapes.byState(state).boxes().isEmpty()
                        ||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                        ||shapes.factors(registry.blockType(state)).speedFactor()!=1F)return null;
                if(span.intersects(new Aabb(x,y,z,x+1.0,y+1.0,z+1.0)))sticky=true;
            }
        }
        if(!sticky)return null;
        var moved=moveBody(feet,wanted,width,height);
        var end=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        return !moved.onGround()&&moved.position().equals(end)&&moved.velocity().equals(wanted)?moved:null;
    }
    @Override public LiveItemEntities.Move simpleDryCollision(Vec3 feet,double width,double height,Vec3 wanted){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null||heldAirRows(b))return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        boolean tangent=false;
        try(var reads=new HeldCollisionReads(level)){
            for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                var value=reads.state(new BlockPos(x,y,z));
                if(value.isEmpty())return null;
                int state=value.getAsInt();
                if(state<0||state>=shapes.stateCount())return null;
                if(climbExitAir(state))continue;
                if(residentFluids.fluid(state).id()!=residentFluids.emptyFluid())return null;
                String key=registry.commandText(state);
                if(!(key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")
                        ||key.equals("minecraft:grass_block[snowy=false]"))||!ResidentSpawnPosition.fullCollision(state))return null;
                if(!shapes.byState(state).boxes().equals(java.util.List.of(new Aabb(0,0,0,1,1,1)))
                        ||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return null;
                var cube=new Aabb(x,y,z,x+1.0,y+1.0,z+1.0);
                // Initial deep overlap would need the native push/escape
                // owner. A tiny arithmetic overlap at its exact contact
                // face uses the same 1e-7 collision epsilon.
                if(body.deflate(ShapeCollision.EPSILON).intersects(cube))return null;
                if(body.inflate(ShapeCollision.EPSILON,ShapeCollision.EPSILON,ShapeCollision.EPSILON).intersects(cube))tangent=true;
            }
        }
        // This is the existing actual held collision collector and axial
        // kernel, with only the native airborne living restitution chosen.
        // No ground/step-up, sticky effect or remote solid-only receipt.
        var moved=moveBody(feet,wanted,width,height,false,0,true,true);
        var requestedEnd=new Vec3(feet.x()+wanted.x(),feet.y()+wanted.y(),feet.z()+wanted.z());
        // Mth.equal can preserve the carried component even though the
        // position clipped by less than its f32 threshold.
        return !moved.onGround()&&(tangent||!moved.position().equals(requestedEnd)||!moved.velocity().equals(wanted))?moved:null;
    }
    @Override public LiveItemEntities.NativeGroundCarry nativeGroundAnimalCarry(Vec3 feet,double width,double height,
            Vec3 wanted,boolean entryGround,boolean lifted){
        return nativeGroundAnimalCarry(feet,width,height,wanted,entryGround,lifted,false);
    }
    @Override public LiveItemEntities.NativeGroundCarry nativeFarmShapeCarry(Vec3 feet,double width,double height,
            Vec3 wanted,boolean entryGround,boolean lifted){
        return nativeGroundAnimalCarry(feet,width,height,wanted,entryGround,lifted,false,true);
    }
    @Override public LiveItemEntities.NativeGroundCarry nativeSheepStill(Vec3 feet,double width,double height,Vec3 wanted,
            StockSheepEat.Food food,StockSheepEat.Turn turn){
        if(wanted.x()!=0||wanted.z()!=0||wanted.y()>=0||!captureResidentReads||nativeSheepFood(feet)!=food)return null;
        // Native canUse/meal reads are inside the same body turn.
        // They happen before the actual collision and inside-tail reads;
        // only the one already held center column precedes this event.
        if(turn.checkedFood()){
            var at=readBlock(feet,0);
            baseResidentReads.load(at);
            if(food!=StockSheepEat.Food.PLANT)baseResidentReads.load(at.offset(0,-1,0));
        }
        if(turn.meal()!=StockSheepEat.Food.NONE){
            if(groundPost==null||!noSlimeReceivers(feet))return null;
            eventNowReads(baseResidentReads,feet);
        }
        return nativeGroundAnimalCarry(feet,width,height,wanted,true,false,true);
    }
    private LiveItemEntities.NativeGroundCarry nativeGroundAnimalCarry(Vec3 feet,double width,double height,
            Vec3 wanted,boolean entryGround,boolean lifted,boolean sheep){
        return nativeGroundAnimalCarry(feet,width,height,wanted,entryGround,lifted,sheep,false);
    }
    private LiveItemEntities.NativeGroundCarry nativeGroundAnimalCarry(Vec3 feet,double width,double height,
            Vec3 wanted,boolean entryGround,boolean lifted,boolean sheep,boolean staticForms){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null)return null;
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,
                feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        // Entire existing held dry motion shell, not just the waypoint.
        // The dedicated farm caller additionally proves every cell of
        // each dry native static slab/stair collider. Other callers
        // retain their full-cube gate.
        boolean shaped=false;
        var inside=body.deflate(ShapeCollision.EPSILON);
        try(var reads=new HeldCollisionReads(level)){
            for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0||state>=shapes.stateCount())return null;
                if(climbExitAir(state))continue;
                // Stock short grass is an ordinary noncolliding food,
                // only witnessed in this stationary sheep's feet cell.
                if(sheep&&x==floor(feet.x())&&y==floor(feet.y())&&z==floor(feet.z())&&shortSheepGrass(state))continue;
                if(staticForms&&farmStaticShape(state)){
                    if(residentFluids.fluid(state).id()!=residentFluids.emptyFluid())return null;
                    for(var box:shapes.byState(state).boxes())if(inside.intersects(box.move(x,y,z)))return null;
                    shaped=true;continue;
                }
                if(!inertEscapeCube(state)||residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                        ||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT)
                        ||!shapes.byState(state).boxes().equals(java.util.List.of(NEUTRAL_FULL)))return null;
                var cube=new Aabb(x,y,z,x+1.0,y+1.0,z+1.0);
                if(inside.intersects(cube))return null;
            }
        }
        // A native jump reads the feet and retained supporting block
        // before ordinary friction/air travel in this same held column.
        if(lifted&&captureResidentReads){
            baseResidentReads.load(readBlock(feet,0));
            baseResidentReads.load(readBlock(feet,.500001F));
        }
        calcite.game.BodyKinematics.Move moved;
        var plan=captureResidentReads?residentReadPlan():null;
        try(var reads=new HeldCollisionReads(level,plan)){
            moved=calcite.game.BodyKinematics.resolve(area->blocks(area,true,reads),List.of(),body,feet,wanted,
                    .6F,entryGround,true,false,false,false,false,null);
        }
        var d=moved.displacement();
        var at=moved.updatePosition()?new Vec3(feet.x()+d.x(),feet.y()+d.y(),feet.z()+d.z()):feet;
        double vx=moved.hitX()?-wanted.x()*0.0:wanted.x(),
                vz=moved.hitZ()?-wanted.z()*0.0:wanted.z(),vy=wanted.y();
        if(moved.verticalCollision()&&(wanted.y()!=0||moved.hitX()||moved.hitZ()))
            vy=(0.0-wanted.y())*1.0*0.0;
        var move=tracedMove(new LiveItemEntities.Move(at,new Vec3(vx,vy,vz),moved.onGround(),moved.support(),true,
                moved.hitX()||moved.hitZ()),plan);
        if(captureResidentReads)tracedFarmShapeCarry=shaped;
        return new LiveItemEntities.NativeGroundCarry(move,d);
    }
    private static final Aabb NEUTRAL_FULL=new Aabb(0,0,0,1,1,1),
            NEUTRAL_BOTTOM_SLAB=new Aabb(0,0,0,1,.5,1),NEUTRAL_TOP_SLAB=new Aabb(0,.5,0,1,1,1);
    private static boolean halfGrid(double v){return v==0||v==.5||v==1;}
    @Override public LiveItemEntities.DryFloor simpleDryNeutralShapeCarry(Vec3 feet,double width,double height,
                                                                         Vec3 wanted,boolean entryGround){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null||heldAirRows(b))return null;
        // Default stock adult step height: .6f32. The existing held dry
        // cover projects three blocks above/below the sweep, including
        // the extra step reach and support probe. The level's border and
        // the resident hard-collider/peer proof remain unchanged.
        var body=new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,
                feet.x()+width/2,feet.y()+height,feet.z()+width/2);
        boolean partial=false;
        try(var reads=new HeldCollisionReads(level)){
            for(int z=b.z0;z<=b.z1;z++)for(int y=b.y0;y<=b.y1;y++)for(int x=b.x0;x<=b.x1;x++){
                var value=reads.state(new BlockPos(x,y,z));
                if(value.isEmpty())return null;
                int state=value.getAsInt();
                if(state<0||state>=shapes.stateCount())return null;
                if(climbExitAir(state))continue;
                if(residentFluids.fluid(state).id()!=residentFluids.emptyFluid()
                        ||!shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return null;
                String key=registry.commandText(state);
                var boxes=shapes.byState(state).boxes();
                int props=key.indexOf('[');
                String name=props<0?key:key.substring(0,props);
                boolean isSlab=name.startsWith("minecraft:")&&name.endsWith("_slab");
                boolean isStair=name.startsWith("minecraft:")&&name.endsWith("_stairs");
                if(isStair){
                    // The pinned native stair state has only static half-grid
                    // cuboids. Preserve every box (inner/outer corners need
                    // multiple boxes); an outline or bounding box is not a
                    // substitute for the native collision/step-up kernel.
                    if(key.contains("waterlogged=true")||staticDryCushionOutline(shapes,registry,state)==null
                            ||boxes.size()<2||boxes.size()>8)return null;
                    for(var shape:boxes)if(!halfGrid(shape.minX())||!halfGrid(shape.minY())||!halfGrid(shape.minZ())
                            ||!halfGrid(shape.maxX())||!halfGrid(shape.maxY())||!halfGrid(shape.maxZ()))return null;
                    partial=true;
                }else{
                    if(boxes.size()!=1)return null;
                    var shape=boxes.getFirst();
                    if(isSlab){
                        if(!shape.equals(NEUTRAL_BOTTOM_SLAB)&&!shape.equals(NEUTRAL_TOP_SLAB)&&!shape.equals(NEUTRAL_FULL))return null;
                        partial=true;
                    }else if(!(key.equals("minecraft:stone")||key.equals("minecraft:dirt")||key.equals("minecraft:bedrock")
                            ||key.equals("minecraft:grass_block[snowy=false]"))||!shape.equals(NEUTRAL_FULL)
                            ||!ResidentSpawnPosition.fullCollision(state))return null;
                }
                // Native movement doesn't own initial deep clipping of an
                // ordinary living resident in this dry lane.
                for(var shape:boxes)if(body.deflate(ShapeCollision.EPSILON).intersects(shape.move(x,y,z)))return null;
            }
        }
        // Do not alter the existing non-partial full-cube and air paths.
        if(!partial)return null;
        // Unlike the floor-only shortcut, call the same real collision
        // response as authoritative bodies. BodyKinematics.resolve
        // implements native step_up: collect sorted distinct f32 heights
        // and accept the first improving horizontal travel, with landing
        // displacement relative to the grounded box. All observed blocks
        // have the same native friction/speed, no special landing effect
        // and no entity/border collider can enter the witnessed sweep.
        calcite.game.BodyKinematics.Move moved;
        var plan=captureResidentReads?residentReadPlan():null;
        try(var reads=new HeldCollisionReads(level,plan)){
            moved=calcite.game.BodyKinematics.resolve(area->blocks(area,true,reads),List.of(),body,feet,wanted,
                    .6F,entryGround,true,false,false,false,false,null);
        }
        var d=moved.displacement();
        var next=moved.updatePosition()?new Vec3(feet.x()+d.x(),feet.y()+d.y(),feet.z()+d.z()):feet;
        double vx=moved.hitX()?-wanted.x()*0.0:wanted.x(),
                vz=moved.hitZ()?-wanted.z()*0.0:wanted.z(),vy=wanted.y();
        // Native bounce_after only invokes restitution on a nonzero Y
        // request that clipped, or on horizontal collision. An owned
        // horizontal step can still set vertical_collision independently.
        if(moved.verticalCollision()&&(wanted.y()!=0.0||moved.hitX()||moved.hitZ()))
            vy=(0.0-wanted.y())*1.0*0.0;
        return new LiveItemEntities.DryFloor(tracedMove(new LiveItemEntities.Move(next,new Vec3(vx,vy,vz),moved.onGround(),
                moved.support(),true),plan),.6F,1F,false);
    }
    @Override public LiveItemEntities.Move simpleDryFloor(Vec3 feet,double width,double height,double dy,boolean entryGround){
        return simpleDryFloor(feet,width,height,new Vec3(0,dy,0),entryGround);
    }
    @Override public LiveItemEntities.Move simpleDryFloor(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround){
        var floor=witnessDryFloor(feet,width,height,wanted,entryGround,false);
        return floor==null?null:floor.move();
    }
    @Override public LiveItemEntities.DryFloor simpleDryFloorCarry(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround){
        return witnessDryFloor(feet,width,height,wanted,entryGround,true);
    }
    private LiveItemEntities.DryFloor witnessDryFloor(Vec3 feet,double width,double height,Vec3 wanted,boolean entryGround,boolean surfaceVariants){
        var b=simpleDryCover(feet,width,height,wanted);
        if(b==null||heldAirRows(b))return null;
        // Whole flat layers, never merely the feet's center cell. In
        // addition to neutral stone-like rows, this carry witness admits
        // stable packed/blue ice, and dry soul-sand/honey top layers.
        // Honey's additional positive-fall and stuck exclusions are made
        // by the resident owner, which has the living fall state.
        // No step, hazard, fluid, overhang, rebound or missing read.
        int top=minY-1;
        float topFriction=.6F,topSpeed=1F;
        double topHeight=1.0;
        boolean topHoney=false;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=b.y0;y<=b.y1;y++){
                // Native flat moves read their layer once, including at a
                // chunk edge. Prove the complete layer from held storage;
                // never substitute the first cell for edited terrain. A
                // mixed or unavailable row must use the preceding scalar
                // witness (its covered rectangle may still be uniform).
                int plane=reads.uniformPlane(b.x0,b.z0,b.x1,b.z1,y);
                if(plane<0)for(int z=b.z0;z<=b.z1;z++)for(int x=b.x0;x<=b.x1;x++){
                    var state=reads.state(new BlockPos(x,y,z));
                    if(state.isEmpty())return null;
                    int id=state.getAsInt();
                    if(id<0||id>=shapes.stateCount())return null;
                    if(plane==-1)plane=id;
                    else if(id!=plane)return null;
                }
                if(plane>=shapes.stateCount())return null;
                if(plane==0)continue;
                String name=registry.commandText(plane);
                if(name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air")){
                    if(!shapes.byState(plane).boxes().isEmpty())return null;
                    continue;
                }
                // Native movement factor assertions pin these stock
                // coefficients. A non-full top layer must have the
                // exact stock soul-sand or inset honey collision box.
                if(topHeight!=1.0)return null;
                float friction,speed=1F,jump=1F;
                double boxHeight=1.0,inset=0.0;
                boolean honey=false;
                if(name.equals("minecraft:stone")||name.equals("minecraft:dirt")||name.equals("minecraft:bedrock")
                        ||name.equals("minecraft:grass_block[snowy=false]"))friction=.6F;
                else if(surfaceVariants&&name.equals("minecraft:packed_ice"))friction=.98F;
                else if(surfaceVariants&&name.equals("minecraft:blue_ice"))friction=.989F;
                else if(surfaceVariants&&name.equals("minecraft:soul_sand")){
                    friction=.6F;speed=.4F;boxHeight=.875;
                }else if(surfaceVariants&&name.equals("minecraft:honey_block")){
                    friction=.6F;speed=.4F;jump=.5F;boxHeight=.9375;inset=.0625;honey=true;
                }else return null;
                var factors=shapes.factors(registry.blockType(plane));
                boolean full=boxHeight==1.0?ResidentSpawnPosition.fullCollision(plane):
                        shapes.byState(plane).boxes().equals(java.util.List.of(new Aabb(inset,0,inset,1-inset,boxHeight,1-inset)));
                if(ResidentPistonShape.moving(plane)||ResidentSpawnPosition.lidded(plane)||!full
                        ||factors.friction()!=friction||factors.speedFactor()!=speed||factors.jumpFactor()!=jump
                        ||factors.bounceRestitution()!=0F||factors.fallDistanceReduction()!=0F
                        ||y+boxHeight>feet.y())return null;
                top=y;topFriction=friction;topSpeed=speed;topHeight=boxHeight;topHoney=honey;
            }
        }
        if(top<minY)return null;
        double floor=top+topHeight;
        if(entryGround&&feet.y()!=floor)return null;
        double gap=floor-feet.y();
        boolean land=wanted.y()<gap;
        double resolved=land?gap:wanted.y();
        // Preserve the source's exact-touch distinction: finishing at the
        // floor without changing the requested displacement is not landing.
        var moved=moveBody(feet,wanted,width,height);
        if(moved.onGround()!=land||moved.position().x()!=feet.x()+wanted.x()||moved.position().z()!=feet.z()+wanted.z()
                ||moved.velocity().x()!=wanted.x()||moved.velocity().z()!=wanted.z()
                ||moved.position().y()!=feet.y()+resolved)return null;
        // Body.speed_factor_at first consults the feet cell; if it has
        // unit speed, consults on_pos at the 0.500001f32 offset. Every
        // admitted row spans the full resolved horizontal position, so
        // neither support's X/Z nor an absent support can change this.
        double endY=moved.position().y();
        float endSpeed=floor(endY)==top||floor(endY-(double).500001F)==top?topSpeed:1F;
        return new LiveItemEntities.DryFloor(moved,topFriction,endSpeed,topHoney);
    }
    @Override public LiveItemEntities.Move corpseGroundTravel(Vec3 position,Vec3 velocity,double width,double height){
        // CAL-3051: an immobile (dying) living entity still travels with zero AI
        // input. Witness a neutral, full, dry floor under the complete horizontal
        // sweep. Other travel modes and custom attributes need the full living
        // travel implementation; never substitute the ordinary formula there.
        double y=position.y();
        if(y!=Math.floor(y)||y<=minY||y+height>=maxY||!(velocity.y()<0))return null;
        var body=new Aabb(position.x()-width/2,y,position.z()-width/2,
                position.x()+width/2,y+height,position.z()+width/2);
        var across=body.sweep(velocity.x(),0,velocity.z());
        int x0=floor(across.minX()-1e-7)-1,x1=floor(across.maxX()+1e-7)+1;
        int z0=floor(across.minZ()-1e-7)-1,z1=floor(across.maxZ()+1e-7)+1;
        int row=floor(y)-1,top=floor(across.maxY()+1e-7)+1;
        // Avoid missing terrain and projecting piston/lid/fence shapes from the shell.
        // A full neutral uniform floor and only actual air above makes the source's
        // dry `travelInAir` movement and default drag exact.
        int floorState=-1;
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++){
            var state=level.block(new BlockPos(x,row,z));
            if(state.isEmpty())return null;
            int id=state.getAsInt();
            if(floorState<0){
                String name=registry.commandText(id);
                if(!(name.equals("minecraft:stone")||name.equals("minecraft:dirt")||name.equals("minecraft:bedrock")
                        ||name.equals("minecraft:grass_block[snowy=false]")))return null;
                if(ResidentPistonShape.moving(id)||ResidentSpawnPosition.lidded(id)||!ResidentSpawnPosition.fullCollision(id)
                        ||!shapes.factors(registry.blockType(id)).equals(MovementShapeCatalog.BlockFactors.DEFAULT))return null;
                floorState=id;
            }else if(id!=floorState)return null;
            for(int yy=row+1;yy<=top;yy++)if(level.block(new BlockPos(x,yy,z)).orElse(-1)!=0)return null;
        }
        var moved=moveBody(position,velocity,width,height);
        if(!moved.onGround()||moved.position().y()!=y
                ||moved.position().x()!=position.x()+velocity.x()||moved.position().z()!=position.z()+velocity.z())return null;
        // Native modified_friction with modifier=1, then f32 multiply, then f64 motion.
        float friction=(1F-(1F-.6F)*1F)*(1F-(1F-.91F)*1F);
        float up=1F-(1F-.98F)*1F;
        return tracedMove(new LiveItemEntities.Move(moved.position(),new Vec3(velocity.x()*(double)friction,
                -.08*(double)up,velocity.z()*(double)friction),true,moved.support(),moved.supportKnown()),
                moved==tracedResidentMove?tracedResidentReads:null);
    }
    private LiveItemEntities.Move moveBody(Vec3 position,Vec3 velocity,double width,double height,boolean item,double gravity,
                                          boolean allowHeldCenterEdge){
        return moveBody(position,velocity,width,height,item,gravity,allowHeldCenterEdge,false);
    }
    private LiveItemEntities.Move moveBody(Vec3 position,Vec3 velocity,double width,double height,boolean item,double gravity,
                                          boolean allowHeldCenterEdge,boolean nativeResident){
        // CollisionBlocks.swept_state has no collider where the neighboring
        // chunk is not FULL (cal_2849). Use that geometry for ordinary resident
        // bodies whose entire center path remains in one held column.
        // Moving into a different unheld owner is not supported here.
        var start=ChunkPos.containing(position.x(),position.z());
        var requestedColumn=ChunkPos.containing(position.x()+velocity.x(),position.z()+velocity.z());
        boolean missingSolid=!allowHeldCenterEdge||!start.equals(requestedColumn)||!available(start);
        var body=new Aabb(position.x()-width/2,position.y(),position.z()-width/2,
                position.x()+width/2,position.y()+height,position.z()+width/2);
        var area=body.sweep(velocity.x(),velocity.y(),velocity.z());
        var search=area.inflate(1,1,1);
        var shapesHere=new ArrayList<ShapeCollision.Shape>();
        int x0=floor(search.minX()),x1=floor(search.maxX()),y0=floor(search.minY()),y1=floor(search.maxY()),z0=floor(search.minZ()),z1=floor(search.maxZ());
        var bounds=colliderBounds(area,x0,y0,z0,x1,y1,z1);
        java.util.function.BiConsumer<BlockPos,ShapeCollision.Shape> hit=(pos,shape)->shapesHere.add(shape);
        // One native no-load cache for the actual collision and its related
        // support probes. The body only computes response; it never dispatches
        // plugins, advances tickets or edits terrain until this scope closes.
        var plan=captureResidentReads?residentReadPlan():null;
        try(var reads=shapes.pinnedStock()?new HeldCollisionReads(level,plan):null){
            if(!heldAirSweep(bounds,reads))collectShell(area,x0,y0,z0,x1,y1,z1,bounds,missingSolid,hit,reads);
            Vec3 moved=ShapeCollision.clip(shapesHere,body,velocity);
            boolean vertical=velocity.y()!=moved.y(), ground=velocity.y()<0&&vertical;
            boolean hitX=Math.abs(moved.x()-velocity.x())>=1.0e-5F,
                    hitZ=Math.abs(moved.z()-velocity.z())>=1.0e-5F;
            double vx=hitX?(item||nativeResident?-velocity.x()*0.0:0):velocity.x();
            double vy=ground?velocity.y():vertical?(nativeResident?(0.0-velocity.y())*1.0*0.0:0):velocity.y();
            double vz=hitZ?(item||nativeResident?-velocity.z()*0.0:0):velocity.z();
            double resolved=moved.x()*moved.x()+moved.y()*moved.y()+moved.z()*moved.z();
            double requested=velocity.x()*velocity.x()+velocity.y()*velocity.y()+velocity.z()*velocity.z();
            boolean update=resolved>1.0e-7||requested-resolved<1.0e-7;
            var next=update?new Vec3(position.x()+moved.x(),position.y()+moved.y(),position.z()+moved.z()):position;
            BlockPos support=null,slimeEffect=null,shelfEffect=null;boolean slimeBounced=false,shelfBounced=false;int shelfState=-1;
            if(captureResidentReads&&ground&&!item){
                var at=update?body.move(moved.x(),moved.y(),moved.z()):body;
                support=calcite.game.BodyKinematics.support(probe->blocks(probe,missingSolid,reads),at,next,moved.x(),moved.z(),false).orElse(null);
            }
            if(item&&ground){
                // Body.setOnGroundWithMovement precedes restitution; reuse the exact support
                // for the later speed/friction lookup instead of repeating the shape query.
                var at=update?body.move(moved.x(),moved.y(),moved.z()):body;
                support=calcite.game.BodyKinematics.support(probe->blocks(probe,missingSolid,reads),at,next,moved.x(),moved.z(),false).orElse(null);
                double restitution=0;
                var effect=StockLanding.onBlock(level,next,support);int state=level.block(effect).orElse(-1);
                if(-velocity.y()>gravity){
                    // The stock suppresses_bounce tag is honey_block, whose restitution is zero.
                    restitution=(state<0?MovementShapeCatalog.BlockFactors.DEFAULT:shapes.factors(registry.blockType(state))).bounceRestitution()*.8F;
                }
                if(width==.25&&height==.25&&support!=null&&state==SLIME_FLOOR){slimeEffect=effect;slimeBounced=restitution>0;}
                if(width==.25&&height==.25&&itemShelfState(state)&&(effect.equals(support)
                        ||support==null&&!update&&position.y()+moved.y()==effect.y()+.6875d)){
                    shelfEffect=effect;shelfState=state;shelfBounced=restitution>0;
                }
                // Body.restitute: nonliving block bounce, with the fraction of the tick travelled.
                // A plain floor stops vertical velocity before ItemEntity's own 0.98 drag.
                double portion=restitution>0?moved.y()/velocity.y():0;
                double compensation=portion*gravity;
                double drag=1+portion*((double).98F-1);
                vy=(compensation-velocity.y())*drag*restitution;
            }
            var result=tracedMove(new LiveItemEntities.Move(next,new Vec3(vx,vy,vz),ground,support,(item||captureResidentReads)&&ground,hitX||hitZ),plan);
            if(slimeEffect!=null)itemSlimeContact=new ItemSlimeContact(result,position,velocity,slimeEffect,slimeBounced);
            if(shelfEffect!=null)itemShelfContact=new ItemShelfContact(result,position,velocity,shelfEffect,shelfState,shelfBounced);
            return result;
        }
    }
    /** Thrown.tick_start/go/tick_end: first box bubble query, actual
     * center ray, one direct inside movement and final fluid peeks. Every
     * present row of the complete dry shell is physically held air, and
     * missing rows can only contribute ordinary absent block reads.
     * The already accepted Java ray/end is never replaced. */
    @Override public LiveItemEntities.NativeSnowballReads acceptNativeSnowballDryReads(Vec3 from,Vec3 to,calcite.game.BlockRaycast.Hit ray,boolean first){
        var none=LiveItemEntities.NativeSnowballReads.NONE;
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||!(residentFluids instanceof LiveFluidCurrents)
                ||ray==null||!ray.missed()||ray.border()||!ray.point().equals(to))return none;
        var wanted=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
        if(wanted.x()*wanted.x()+wanted.y()*wanted.y()+wanted.z()*wanted.z()>=4)return none;
        var center=ChunkPos.containing(from.x(),from.z());
        if(!center.equals(ChunkPos.containing(to.x(),to.z()))||!level.fullResident(center))return none;
        var cover=simpleDryCover(from,.25,.25,wanted);
        if(cover==null||!heldOrMissingAirRows(cover))return none;
        var plan=residentReadPlan(true);
        if(first){
            var b=box(from);int x0=floor(b.minX()),x1=floor(b.maxX()),y=floor(b.minY());
            int z0=floor(b.minZ()),z1=floor(b.maxZ());
            // Native BlockScanUtils: section X then Z then Y. Within
            // each section its source FULL key never changes.
            for(int x=x0>>4;x<=x1>>4;x++)for(int z=z0>>4;z<=z1>>4;z++)
                plan.load(new BlockPos(Math.max(x0,x<<4),y,Math.max(z0,z<<4)));
        }
        var exactRay=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public java.util.List<Aabb> boxes(BlockPos at,calcite.game.BlockRaycast.ShapeKind kind){
                plan.load(at);
                return java.util.List.of(); // complete actual held-air/absent proof above
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
        if(!exactRay.equals(ray))return none;
        // Reuse the independently native-audited direct geometry owner
        // (not the living axis legs). The two-block bound precludes the
        // native 16-step inside budget. Here every met block/fluid is
        // actually air or absent, so only its ordered load reads remain.
        NativeInsideReads.direct(plan,from,to,.25F,.25F,minY,maxY);
        dryItemFluidReads(plan,to);
        if(!level.acceptResidentReads(plan))return none;
        // Keep an already-existing seeded fluid continuation only where
        // the old ordinary fluid owner had every actual required holder
        // and its genuine callbacks. No new future splash authority.
        var inner=box(to).deflate(.001);
        int x0=(floor(inner.minX())-1)>>4,x1=((int)Math.ceil(inner.maxX()))>>4;
        int z0=(floor(inner.minZ())-1)>>4,z1=((int)Math.ceil(inner.maxZ()))>>4;
        boolean full=groundPost!=null&&projectileSplashSound!=null;
        for(int z=z0;z<=z1&&full;z++)for(int x=x0;x<=x1&&full;x++)full=level.fullResident(new ChunkPos(x,z))&&level.loadedColumn(x,z);
        return full?LiveItemEntities.NativeSnowballReads.DRY_FLUID_CONTINUITY:LiveItemEntities.NativeSnowballReads.DRY;
    }
    private static final double PRECISE_DISTANCE=0.9999900000002526;
    @Override public double snowballBubbleY(Vec3 from,Vec3 to,double velocity,boolean first){
        // The first-tick scan uses the full inclusive box. The inside walk uses deflated end
        // cells for short movement; a bounded axial long movement visits its swept prism.
        var area=box(to);double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        boolean far=dx*dx+dy*dy+dz*dz>PRECISE_DISTANCE*PRECISE_DISTANCE;
        if(!first){
            double inset=(double)1e-5F;
            if(far){
                if((dx!=0?1:0)+(dy!=0?1:0)+(dz!=0?1:0)>1||Math.abs(dx)+Math.abs(dy)+Math.abs(dz)>8)return velocity;
                area=box(from).deflate(inset).sweep(dx,dy,dz);
            }else area=area.deflate(inset);
        }
        int x0=floor(area.minX()),x1=floor(area.maxX()),y0=floor(area.minY()),y1=floor(area.maxY()),z0=floor(area.minZ()),z1=floor(area.maxZ());
        double result=velocity,firstImpulse=0;int contacts=0;
        // BlockScanUtils: sections x, z, y then cells y, z, x. For the inside walk only equal
        // impulses (or a single one) are admitted here; different steps' exact order needs DDA.
        for(int cx=x0>>4;cx<=x1>>4;cx++)for(int cz=z0>>4;cz<=z1>>4;cz++){
            if(!available(new ChunkPos(cx,cz)))return velocity;
            for(int cy=y0>>4;cy<=y1>>4;cy++)for(int y=Math.max(y0,cy<<4);y<=Math.min(y1,(cy<<4)+15);y++)
                for(int z=Math.max(z0,cz<<4);z<=Math.min(z1,(cz<<4)+15);z++)
                    for(int x=Math.max(x0,cx<<4);x<=Math.min(x1,(cx<<4)+15);x++){
                        if(y<minY||y>=maxY)continue;
                        if(!first&&!far&&!area.intersects(new Aabb(x,y,z,x+1,y+1,z+1)))continue;
                        var p=new BlockPos(x,y,z);var at=level.block(p);if(at.isEmpty())return velocity;
                        int state=at.getAsInt();if(state<0||state>=shapes.stateCount()||registry.blockType(state)!=BUBBLE_TYPE)continue;
                        int above=y+1>=maxY?0:level.block(p.offset(0,1,0)).orElse(-1);if(above<0||above>=shapes.stateCount())return velocity;
                        boolean top=shapes.byState(above).boxes().isEmpty()&&!calcite.world.ChunkProperties.vanilla26_4_1().fluid(above);
                        boolean drag=registry.commandText(state).contains("drag=true");
                        double push=drag?-.03:top?.1:.06;
                        if(!first&&contacts>0&&firstImpulse!=push)return velocity;
                        firstImpulse=push;contacts++;result+=push;
                    }
        }
        return result;
    }
    private LiveBlockUpdates blockImpacts;
    void blockImpacts(LiveBlockUpdates blocks){blockImpacts=Objects.requireNonNull(blocks);}
    @Override public void snowballBlockHit(calcite.game.BlockRaycast.Hit hit)throws IOException {
        if(blockImpacts!=null)blockImpacts.snowballBlockHit(hit);
    }
    @Override public LiveItemEntities.DripleafLandPlan prepareSnowballDripleaf(calcite.game.BlockRaycast.Hit hit,Vec3 from,Vec3 to,long time){
        if(blockImpacts==null||hit==null||hit.missed()||hit.border())return null;
        int s=level.block(hit.block()).orElse(-1);
        if(!LiveBigDripleaf.leaf(s)||!ChunkPos.containing(from.x(),from.z()).equals(ChunkPos.containing(hit.block().x(),hit.block().z()))||
                !hit.equals(traceProjectile(from,to)))return null;
        int receivers=arrowLandSensors(hit.block());
        return receivers<0?null:blockImpacts.prepareProjectileDripleaf(hit.block(),s,receivers,time);
    }
    @Override public boolean commitSnowballDripleaf(LiveItemEntities.DripleafLandPost post)throws IOException{
        return blockImpacts!=null&&blockImpacts.commitProjectileDripleaf(post);
    }
    @Override public boolean bellProjectileCandidate(calcite.game.BlockRaycast.Hit hit){
        if(blockImpacts==null||hit==null||hit.missed()||hit.border())return false;
        var at=hit.block();int state=level.block(at).orElse(-1);
        if(!calcite.world.StockBellShape.properHit(state,hit.face().ordinal(),hit.point().y()-at.y())||
                !blockImpacts.bells.held(at))return false;
        // The current saved snowball owner does not post a general projectile
        // vibration. Prove no receiver in either equal-position radius16 post,
        // allowing only passive canonical bell rows in those held columns.
        for(int x=(at.x()-16)>>4;x<=(at.x()+16)>>4;x++)for(int z=(at.z()-16)>>4;z<=(at.z()+16)>>4;z++){
            var col=new ChunkPos(x,z);var full=level.full(col);
            if(!level.fullResident(col)||full.isEmpty()||full.get().document()==null)return false;
            var raw=full.get().document().tag().children().get("block_entities");
            if(raw==null)continue;
            if(!(raw instanceof calcite.wire.NbtCodec.ListTag rows))return false;
            var positions=new java.util.HashSet<BlockPos>();
            for(var item:rows.elements()){
                if(!(item instanceof calcite.wire.NbtCodec.CompoundTag row)||
                        !(row.children().get("x") instanceof calcite.wire.NbtCodec.IntTag xx)||
                        !(row.children().get("y") instanceof calcite.wire.NbtCodec.IntTag yy)||
                        !(row.children().get("z") instanceof calcite.wire.NbtCodec.IntTag zz))return false;
                var pos=new BlockPos(xx.value(),yy.value(),zz.value());
                if((pos.x()>>4)!=x||(pos.z()>>4)!=z||!positions.add(pos)||!LiveBells.canonical(row,pos)||!blockImpacts.bells.held(pos))return false;
            }
        }
        return true;
    }
    @Override public void snowballBlockHit(calcite.game.BlockRaycast.Hit hit,boolean bell,Vec3 from,Vec3 to)throws IOException{
        if(blockImpacts==null)return;
        // The existing impact callback may have edited its geometry. A new
        // bell reaction needs the exact same live first block hit and receipt.
        if(bell&&(!hit.equals(traceProjectile(from,to))||!bellProjectileCandidate(hit)))return;
        blockImpacts.snowballBlockHit(hit,bell);
    }
    private java.util.function.IntSupplier slimeCramming=()->24;
    void bindSlimeCramming(java.util.function.IntSupplier current){slimeCramming=Objects.requireNonNull(current);}
    @Override public int stockSlimeCramming(){return slimeCramming.getAsInt();}
    @Override public boolean stockSlimeContactListed(ChunkPos column){return level.entitiesListed(column)&&residentSearchAccessible(column);}
    @Override public Boolean stockSlimeSight(Vec3 from,Vec3 to){
        // Same held collider ray owner. Restrict the witness to actual neutral
        // air/full cubes; no projected custom shapes or unloaded-column clip.
        final boolean[] known={true};
        var hit=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public List<Aabb> boxes(BlockPos pos,calcite.game.BlockRaycast.ShapeKind kind){
                if(!residentSearchAccessible(new ChunkPos(pos.x()>>4,pos.z()>>4))){known[0]=false;return List.of();}
                var state=level.block(pos);
                if(state.isEmpty()){known[0]=false;return List.of();}
                int id=state.getAsInt();if(id==0)return List.of();
                String name=registry.commandText(id);
                if(name.equals("minecraft:stone")||name.equals("minecraft:dirt")||name.equals("minecraft:bedrock")
                        ||name.equals("minecraft:grass_block[snowy=false]"))return List.of(new Aabb(0,0,0,1,1,1));
                known[0]=false;return List.of();
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
        return known[0]?hit.missed():null;
    }
    @Override public java.util.Optional<Boolean> nativeFreeRocketRay(Vec3 from,Vec3 asked,LiveItemEntities.Move moved){
        if(!headlessFrameAudienceFree()||nativeRainActive.getAsBoolean()||asked.y()<=0||moved.onGround()
                ||moved.position().y()!=from.y()+asked.y())return java.util.Optional.empty();
        var cover=simpleDryCover(from,.25,.25,asked);var column=ChunkPos.containing(from.x(),from.z());
        if(cover==null||(cover.x0>>4)!=(cover.x1>>4)||(cover.z0>>4)!=(cover.z1>>4)
                ||!level.blocksTicking(column)||!column.equals(ChunkPos.containing(moved.position().x(),moved.position().z())))return java.util.Optional.empty();
        var body=new Aabb(from.x()-.125,from.y(),from.z()-.125,from.x()+.125,from.y()+.25,from.z()+.125);
        // Neutral stone wall or air only; no special inside, struck,
        // portals, fluid, body collision or ground effects are added.
        try(var reads=new HeldCollisionReads(level)){
            for(int y=cover.y0;y<=cover.y1;y++)for(int z=cover.z0;z<=cover.z1;z++)for(int x=cover.x0;x<=cover.x1;x++){
                int state=reads.state(new BlockPos(x,y,z)).orElse(-1);
                if(state<0)return java.util.Optional.empty();
                if(climbExitAir(state))continue;
                if(state!=EMBEDDED_STONE||new Aabb(x,y,z,x+1.0,y+1.0,z+1.0).intersects(body.deflate(1e-7)))return java.util.Optional.empty();
            }
        }
        var end=new Vec3(from.x()+asked.x(),from.y()+asked.y(),from.z()+asked.z());
        var ray=traceProjectile(from,end);
        if(ray.border()||!noSlimeReceivers(moved.position()))return java.util.Optional.empty();
        var plan=residentReadPlan();plan.load(readBlock(from,0));
        if(!ray.missed()){
            var at=ray.block();int state=level.block(at).orElse(-1);
            var center=new Vec3(at.x()+.5,at.y()+.5,at.z()+.5);
            if(state!=EMBEDDED_STONE||!noSlimeReceivers(center))return java.util.Optional.empty();
            // With no receivers, native Projectile.onHit still asks the
            // surrounding held chunks after the visible burst.
            eventNowReads(plan,center);
        }
        return level.acceptResidentReads(plan)?java.util.Optional.of(!ray.missed()):java.util.Optional.empty();
    }
    @Override public boolean smallFireballTooHigh(Vec3 feet){
        // Native Fireball.too_high uses floor(feet.y)>inclusiveTop+30.
        // The Java physical dimension's maxY is exclusive.
        return feet.y()>=(double)maxY+30.0;
    }
    @Override public calcite.game.BlockRaycast.Hit traceSmallFireball(Vec3 from,Vec3 to){
        // Native's block ray sees air above a held dimension's top.
        // Do not reinterpret unknown horizontal owners, lower void, or the
        // unrelated projectile callbacks as positive air.
        return traceProjectile(from,to,from.y()>=maxY||to.y()>=maxY);
    }
    @Override public calcite.game.BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to){
        return traceProjectile(from,to,false);
    }
    private calcite.game.BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to,boolean highAir){
        return calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public java.util.List<Aabb> boxes(BlockPos pos,calcite.game.BlockRaycast.ShapeKind kind){
                var state=level.block(pos);
                if(state.isPresent())return shapes.byState(state.getAsInt()).boxes();
                if(highAir&&pos.y()>=maxY&&level.fullResident(new ChunkPos(pos.x()>>4,pos.z()>>4))
                        &&level.loadedColumn(pos.x()>>4,pos.z()>>4))return java.util.List.of();
                return java.util.List.of(new Aabb(0,0,0,1,1,1));
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
    }
    @Override public boolean spawnPosition(String type,BlockPos at){
        // Read a single resident column. An unheld column or unclassified appended state cannot spawn.
        try{
            var column=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(column.isEmpty())return false;
            var blocks=column.orElseThrow().world();int x=at.x()&15,y=at.y(),z=at.z()&15;
            if(y<=blocks.minY()||y>=blocks.maxYExclusive()-1)return false;
            int floor=blocks.block(x,y-1,z);
            Boolean floorLid=grazingEdits!=null&&ResidentSpawnPosition.lidded(floor)?grazingEdits.lids.active(at.offset(0,-1,0)):null;
            return ResidentSpawnPosition.allows(type,floor,spawnEmptyState(at,blocks.block(x,y,z)),
                    spawnEmptyState(at.offset(0,1,0),blocks.block(x,y+1,z)),floorLid);
        }catch(IOException invalid){throw new IllegalStateException("could not read resident spawn column",invalid);}
    }
    private ResidentPistonShape piston(BlockPos at){
        return grazingEdits==null?null:grazingEdits.blockEntity(at).map(ResidentPistonShape::read).orElse(null);
    }
    private int spawnEmptyState(BlockPos at,int state){
        if(grazingEdits!=null&&ResidentSpawnPosition.lidded(state))
            return grazingEdits.lids.progress(at)>0?0:state;
        if(!ResidentPistonShape.moving(state))return state;
        var motion=piston(at);
        // Only the moving shape's full-cube test can block these types at their feet/head.
        return motion!=null&&!motion.whole()?0:state;
    }
    @Override public boolean drySpawnCell(int x,int y,int z){
        if(y<minY||y>=maxY)return true;
        var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
        var props=calcite.world.ChunkProperties.vanilla26_4_1();int id=state.getAsInt();
        return id>=0&&id<props.stateCount()&&!props.fluid(id);
    }
    @Override public boolean canSpawnBody(BlockPos at,double width,double height){
        double r=width/2;
        var body=new Aabb(at.x()+.5-r,at.y(),at.z()+.5-r,at.x()+.5+r,at.y()+height,at.z()+.5+r);
        return clearSpawnBox(body);
    }
    private boolean clearSpawnBox(Aabb body){
        // The floor predicate has already checked support. Check the body plus the native
        // one-cell collision shell, since a piston's pieces can cross its cell boundary.
        int lx=floor(body.minX()-1e-7)-1,hx=floor(body.maxX()+1e-7)+1,
                lz=floor(body.minZ()-1e-7)-1,hz=floor(body.maxZ()+1e-7)+1;
        int ly=floor(body.minY()-1e-7)-1,hy=floor(body.maxY()+1e-7)+1;
        for(int z=lz;z<=hz;z++)for(int y=ly;y<=hy;y++)for(int x=lx;x<=hx;x++){
            int edges=(x==lx||x==hx?1:0)+(y==ly||y==hy?1:0)+(z==lz||z==hz?1:0);
            if(edges==3||y<minY||y>=maxY)continue;
            var p=new BlockPos(x,y,z);var state=level.block(p);
            if(state.isEmpty()){if(edges==0)return false;continue;}
            int id=state.getAsInt();
            if(id<0||id>=shapes.stateCount())return false;
            java.util.List<Aabb> boxes;
            if(ResidentPistonShape.moving(id)){
                var motion=piston(p);
                if(motion==null)return false;
                boxes=motion.boxes(shapes);
            }else{
                if(edges==2)continue;
                float progress=grazingEdits!=null&&ResidentSpawnPosition.lidded(id)?grazingEdits.lids.progress(p):0;
                boxes=progress>0?java.util.List.of(LiveShulkerLids.box(id,progress)):shapes.byState(id).boxes();
            }
            for(var box:boxes)if(ShapeCollision.meets(body,box.move(x,y,z)))return false;
        }
        return true;
    }
    private static final int GROUND_PATH_GRASS=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
    private static final int GROUND_PATH_DIRT=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:dirt"));
    // Native PathTypeCache keeps A* scratch per level. Only ordinary
    // farm search borrows it here; hostile and other search owners remain.
    private calcite.game.MobPathSearch.FarmScratch farmPathScratch;
    @Override public calcite.game.MobPathSearch.Path nativeGroundAnimalPath(Vec3 feet,BlockPos goal,float width,float height){
        return neutralGroundPath(feet,goal,width,height,16,1,true,3,true,false);
    }
    @Override public calcite.game.MobPathSearch.Path nativeFarmShapePath(Vec3 feet,BlockPos goal,float width,float height){
        return neutralGroundPath(feet,goal,width,height,16,1,true,3,true,true);
    }
    @Override public calcite.game.MobPathSearch.Path nativeGroundBlazePath(Vec3 feet,BlockPos goal,float width,float height){
        return neutralGroundPath(feet,goal,width,height,48,1,false,3,false,false);
    }
    @Override public calcite.game.MobPathSearch.Path nativeGroundZombiePath(Vec3 feet,BlockPos goal,float width,float height,int maxFall){
        return neutralGroundPath(feet,goal,width,height,35,0,false,maxFall,false,false);
    }
    private calcite.game.MobPathSearch.Path neutralGroundPath(Vec3 feet,BlockPos goal,float width,float height,int range,int reach,boolean floats,int maxFall,boolean reuseFarmScratch,boolean staticForms){
        nativeFloatPathCacheUnproved();
        if(!stockGroundNavigation()||width<=0||width>=1||height<=0||height>2
                ||feet.y()<minY+4||feet.y()>=maxY-4||goal.y()<minY+4||goal.y()>=maxY-4
                ||!residentSearchAccessible(ChunkPos.containing(feet.x(),feet.z()))
                ||!residentSearchAccessible(new ChunkPos(goal.x()>>4,goal.z()>>4)))return null;
        // The native evaluator's source keeps its own read-only search
        // region. Only known held neutral cells may complete this receipt;
        // a missing holder is never substituted with air.
        try(var reads=new HeldCollisionReads(level)){
            if(reuseFarmScratch&&farmPathScratch==null)farmPathScratch=new calcite.game.MobPathSearch.FarmScratch();
            return StockGroundPath.find(feet,goal,width,height,minY,shapes,at->{
                int state=reads.state(at).orElse(-1);
                if(state!=EMBEDDED_STONE&&state!=GROUND_PATH_GRASS&&state!=GROUND_PATH_DIRT&&!climbExitAir(state)
                        &&!(staticForms&&farmStaticShape(state)))throw StockGroundPath.Unproved.INSTANCE;
                return state;
            },range,reach,floats,maxFall,reuseFarmScratch?farmPathScratch:null);
        }catch(StockGroundPath.Unproved unproved){return null;}
    }
    private static final int TURTLE_EGG_BLOCK=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:turtle_egg");
    @Override public boolean nativeGroundZombieNoEgg(Vec3 feet){
        // Rings(range=24, first=0, last=3) visits the inclusive 47x47
        // square on seven alternating layers centered one below the mob.
        // Native nearest_block may first prove the sections lack its target.
        // Here uniform row summaries avoid scalar reads on negative rows;
        // mixed rows inspect every actual candidate. An absent holder is
        // not evidence of an empty section and cannot establish this lane.
        if(!stockGroundNavigation())return false;
        int bx=floor(feet.x()),by=floor(feet.y()),bz=floor(feet.z());
        if(by-4<minY||by+4>=maxY)return false;
        long x0=(long)bx-23,x1=(long)bx+23,z0=(long)bz-23,z1=(long)bz+23;
        if(x0<Integer.MIN_VALUE||x1>Integer.MAX_VALUE||z0<Integer.MIN_VALUE||z1>Integer.MAX_VALUE)return false;
        try{
            for(int cx=(int)(x0>>4);cx<=(int)(x1>>4);cx++)for(int cz=(int)(z0>>4);cz<=(int)(z1>>4);cz++){
                var column=new ChunkPos(cx,cz);
                if(level.fullResidencyOrder(column)==0)return false;
                var body=level.editable(column).orElse(null);
                if(body==null)return false;
                var terrain=body.world();
                if(terrain.minY()!=minY||terrain.maxYExclusive()!=maxY)return false;
                int loX=(int)Math.max(0,x0-((long)cx<<4)),hiX=(int)Math.min(15,x1-((long)cx<<4));
                int loZ=(int)Math.max(0,z0-((long)cz<<4)),hiZ=(int)Math.min(15,z1-((long)cz<<4));
                // All-negative is independent of traversal order. No
                // positive candidate is published, even if it is the very
                // first native ring hit. Adjacent cells stay in this holder.
                for(int y=by-4;y<=by+2;y++){
                    int row=terrain.stockUniformRow(y);
                    if(row>=0&&registry.blockType(row)!=TURTLE_EGG_BLOCK)continue;
                    for(int x=loX;x<=hiX;x++)for(int z=loZ;z<=hiZ;z++){
                        if(registry.blockType(terrain.block(x,y,z))!=TURTLE_EGG_BLOCK)continue;
                        if(climbExitAir(terrain.block(x,y+1,z))&&climbExitAir(terrain.block(x,y+2,z)))return false;
                    }
                }
            }
            return true;
        }catch(IOException e){throw new IllegalStateException("could not read held stock egg search region",e);}
    }
    @Override public boolean stockGroundFollow(){return stockGroundNavigation();}
    @Override public StockGroundFollow.Fence nativeGroundFollowFence(Vec3 feet){return groundFence(feet,24,false);}
    /** Rebind an actual unchanged Float path to the existing ordinary
     * dry passive edit/recompute owner only after a complete dry shell
     * and its remaining flat nodes have been physically proved. Never
     * promote an unknown mixed-water path or a changed holder fence. */
    @Override public StockGroundFollow.Fence nativeFloatDryHandoffFence(Vec3 feet,float width,float height,
            StockGroundFollow.Fence prior,List<BlockPos> remaining){
        if(prior==null||prior.farmNeutral()||remaining.isEmpty()||!nativeGroundFollowCurrent(prior)
                ||!headlessFrameAudienceFree()||captureResidentReads||frozenResidentReads
                ||nativeFarmShapeCarry(feet,width,height,SavedBodyMotion.REST,true,false)==null)return null;
        try(var reads=new HeldCollisionReads(level)){
            if(feet.y()!=floor(feet.y())||!inertEscapeCube(reads.state(readBlock(feet,.500001F)).orElse(-1)))return null;
            for(var node:remaining){
                if(node.y()!=feet.y()||!inertEscapeCube(reads.state(node.offset(0,-1,0)).orElse(-1)))return null;
                for(int dy=0;dy<(int)Math.ceil(height);dy++)if(!climbExitAir(reads.state(node.offset(0,dy,0)).orElse(-1)))return null;
            }
        }
        var next=nativePassiveFarmFollowFence(feet);
        if(next==null||!next.farmNeutral()||next.columns().size()!=prior.columns().size())return null;
        for(int i=0;i<next.columns().size();i++){
            var old=prior.columns().get(i);var now=next.columns().get(i);
            if(!old.pos().equals(now.pos())||old.residency()!=now.residency()
                    ||old.residency()!=0&&old.body().get()!=now.body().get())return null;
        }
        return next;
    }
    @Override public StockGroundFollow.Fence nativePassiveFarmFollowFence(Vec3 feet){
        return groundFence(feet,24,headlessFrameAudienceFree());
    }
    @Override public StockGroundFollow.Fence nativeGroundBlazeFence(Vec3 feet){return groundFence(feet,56,false);}
    @Override public StockGroundFollow.Fence nativeGroundZombieFence(Vec3 feet){return groundFence(feet,43,false);}
    private StockGroundFollow.Fence groundFence(Vec3 feet,int radius,boolean farmNeutral){
        if(!stockGroundFollow())return null;
        var rows=new ArrayList<StockGroundFollow.Column>();
        // Native createPath opens maxPathLength + 8 around the body.
        // Record only current published holders and their geometry versions;
        // absence remains absence, never a holder acquisition.
        int bx=floor(feet.x()),bz=floor(feet.z());
        try{
            for(int x=(bx-radius)>>4;x<=(bx+radius)>>4;x++)for(int z=(bz-radius)>>4;z<=(bz+radius)>>4;z++){
                var pos=new ChunkPos(x,z);long stamp=level.fullResidencyOrder(pos);
                if(stamp==0){rows.add(new StockGroundFollow.Column(pos,0,null,0));continue;}
                var body=level.editable(pos).map(calcite.world.SavedChunkFeed.LoadedChunk::world).orElse(null);
                if(body==null)return null;
                rows.add(new StockGroundFollow.Column(pos,stamp,new java.lang.ref.WeakReference<>(body),
                        farmNeutral?body.stockFarmPathVersion():body.blockVersion()));
            }
        }catch(IOException e){throw new IllegalStateException("could not read held neutral navigation region",e);}
        return new StockGroundFollow.Fence(List.copyOf(rows),farmNeutral);
    }
    @Override public StockGroundFollow.Fence nativePassiveFarmAfterEdit(StockGroundFollow.Fence fence,LiveItemEntities.PassiveFarmShape edit){
        return farmAfterEdit(fence,edit,true);
    }
    @Override public StockGroundFollow.Fence nativeFloatAfterEdit(StockGroundFollow.Fence fence,LiveItemEntities.PassiveFarmShape edit){
        return farmAfterEdit(fence,edit,false);
    }
    private StockGroundFollow.Fence farmAfterEdit(StockGroundFollow.Fence fence,LiveItemEntities.PassiveFarmShape edit,boolean neutral){
        if(fence==null||fence.farmNeutral()!=neutral||!headlessFrameAudienceFree())return null;
        var changed=new ChunkPos(edit.at().x()>>4,edit.at().z()>>4);
        var rows=new ArrayList<StockGroundFollow.Column>(fence.columns().size());
        boolean saw=false;
        try{
            for(var row:fence.columns()){
                if(level.fullResidencyOrder(row.pos())!=row.residency())return null;
                if(row.residency()==0){if(row.pos().equals(changed))return null;rows.add(row);continue;}
                var body=level.editable(row.pos()).map(calcite.world.SavedChunkFeed.LoadedChunk::world).orElse(null);
                if(body==null||body!=row.body().get())return null;
                if(!row.pos().equals(changed)){
                    if((neutral?body.stockFarmPathVersion():body.blockVersion())!=row.version())return null;
                    rows.add(row);continue;
                }
                if(body!=edit.body()||row.residency()!=edit.residency()||row.version()!=(neutral?edit.beforeFarm():edit.beforeBlock())
                        ||body.blockVersion()!=edit.beforeBlock()+1||body.stockFarmPathVersion()!=body.blockVersion())return null;
                rows.add(new StockGroundFollow.Column(row.pos(),row.residency(),row.body(),neutral?body.stockFarmPathVersion():body.blockVersion()));saw=true;
            }
        }catch(IOException e){throw new IllegalStateException("could not check committed passive path edit",e);}
        return saw?new StockGroundFollow.Fence(List.copyOf(rows),neutral):null;
    }
    private NativeResidentChunkReads.Plan passiveFarmDispatchReads;
    @Override public boolean beginPassiveFarmDispatch(){
        if(captureResidentReads||passiveFarmDispatchReads!=null||!headlessFrameAudienceFree())return false;
        passiveFarmDispatchReads=residentReadPlan();return true;
    }
    @Override public boolean acceptPassiveFarmDispatch(){
        return passiveFarmDispatchReads!=null&&(passiveFarmDispatchReads.empty()||level.acceptResidentReads(passiveFarmDispatchReads));
    }
    @Override public void discardPassiveFarmDispatch(){passiveFarmDispatchReads=null;}
    @Override public calcite.game.MobPathSearch.Path nativePassiveFarmRepath(Vec3 feet,BlockPos target,float width,float height){
        // Native create_path normalizes the retained target again. The
        // existing ordinary grounded owner only admits a target in
        // known neutral air over full support at the current height.
        if(target==null||target.y()!=feet.y()||!headlessFrameAudienceFree()
                ||!residentSearchAccessible(new ChunkPos(target.x()>>4,target.z()>>4)))return null;
        try(var reads=new HeldCollisionReads(level)){
            for(int y=target.y();y<target.y()+(int)Math.ceil(height);y++)
                if(!climbExitAir(reads.state(new BlockPos(target.x(),y,target.z())).orElse(-1)))return null;
            int under=reads.state(target.offset(0,-1,0)).orElse(-1);
            if(under!=EMBEDDED_STONE&&under!=GROUND_PATH_GRASS&&under!=GROUND_PATH_DIRT)return null;
        }
        var prefix=captureResidentReads?baseResidentReads:passiveFarmDispatchReads;
        var targetCol=new ChunkPos(target.x()>>4,target.z()>>4);
        if(prefix==null||!level.nativeResidentNowAfter(prefix,targetCol.pack()))return null;
        // The projected native now_at establishes a positive hit for
        // the same-column surface reads. open_region's order is x then z,
        // and absent FULL never creates a ticket or a remembered miss.
        var path=nativeGroundAnimalPath(feet,target,width,height);
        if(path==null||path.nodes().stream().anyMatch(n->n.pos().y()!=feet.y()))return null;
        prefix.now(targetCol.x(),targetCol.z());
        int bx=floor(feet.x()),bz=floor(feet.z());
        for(int x=(bx-24)>>4;x<=(bx+24)>>4;x++)for(int z=(bz-24)>>4;z<=(bz+24)>>4;z++)prefix.now(x,z);
        return path;
    }
    @Override public boolean nativeGroundFollowCurrent(StockGroundFollow.Fence fence){
        if(fence==null)return false;
        try{
            for(var row:fence.columns()){
                if(level.fullResidencyOrder(row.pos())!=row.residency())return false;
                if(row.residency()==0)continue;
                var body=level.editable(row.pos()).map(calcite.world.SavedChunkFeed.LoadedChunk::world).orElse(null);
                if(body==null||body!=row.body().get()||(fence.farmNeutral()?body.stockFarmPathVersion():body.blockVersion())!=row.version())return false;
            }
            return true;
        }catch(IOException e){throw new IllegalStateException("could not read held neutral navigation region",e);}
    }
    @Override public boolean nativeAirBreedTarget(Vec3 feet){
        if(!captureResidentReads||readEntryGround||!headlessFrameAudienceFree()
                ||!residentSearchAccessible(ChunkPos.containing(feet.x(),feet.z())))return false;
        var target=readBlock(feet,0);
        // Native ground navigation asks getChunkNow and normalizes
        // downward through the actually held column. Its subsequent
        // createPaths refuses this dry nonriding airborne walker.
        try(var reads=new HeldCollisionReads(level)){
            for(int y=target.y();y>=minY;y--){
                int state=reads.state(new BlockPos(target.x(),y,target.z())).orElse(-1);
                if(climbExitAir(state))continue;
                if(!inertEscapeCube(state))return false;
                baseResidentReads.peek(target);baseResidentReads.load(target);return true;
            }
        }
        return false;
    }
    @Override public BlockPos nativeParentTarget(Vec3 feet,float height){
        if(!captureResidentReads||feet.y()!=Math.floor(feet.y())||!headlessFrameAudienceFree()
                ||!residentSearchAccessible(ChunkPos.containing(feet.x(),feet.z())))return null;
        var at=readBlock(feet,0);
        // Native createPath normalizes this actual adult's block. The
        // bounded ordinary flat target is already air over full neutral
        // support; no speculative normalization or holder request.
        try(var reads=new HeldCollisionReads(level)){
            for(int y=at.y();y<at.y()+(int)Math.ceil(height);y++)
                if(!climbExitAir(reads.state(new BlockPos(at.x(),y,at.z())).orElse(-1)))return null;
            if(!inertEscapeCube(reads.state(at.offset(0,-1,0)).orElse(-1)))return null;
        }
        baseResidentReads.peek(at);baseResidentReads.load(at);
        return at;
    }
    @Override public Double nativeGroundFollowY(Vec3 wanted,float height){
        return groundFollowY(wanted,height,false);
    }
    @Override public Double nativeFarmShapeY(Vec3 wanted,float height){
        return groundFollowY(wanted,height,true);
    }
    private Double groundFollowY(Vec3 wanted,float height,boolean staticForms){
        int x=floor(wanted.x()),y=floor(wanted.y()),z=floor(wanted.z());
        if(!stockGroundNavigation()||!residentSearchAccessible(new ChunkPos(x>>4,z>>4)))return null;
        try(var reads=new HeldCollisionReads(level)){
            boolean air=true;
            // A retained ordinary path must still have actual known
            // headroom and supporting geometry in the current holder.
            for(int at=y;at<y+(int)Math.ceil(height);at++){
                int state=reads.state(new BlockPos(x,at,z)).orElse(-1);
                if(climbExitAir(state))continue;
                if(!staticForms||!terraceCell(state))return null;
                air=false;
            }
            var below=new BlockPos(x,y-1,z);
            int state=reads.state(below).orElse(-1);
            if(air&&(state==EMBEDDED_STONE||state==GROUND_PATH_GRASS||state==GROUND_PATH_DIRT||climbExitAir(state)))return wanted.y();
            if(!staticForms||!captureResidentReads||!farmStaticShape(state))return null;
            // Native getGroundY uses the actual highest collision Y,
            // not the block's integer height or its center footprint.
            double top=0;
            for(var box:shapes.byState(state).boxes())top=Math.max(top,box.maxY());
            baseResidentReads.load(below);
            return y-1.0+top;
        }
    }
    @Override public Boolean nativeFarmShapeJump(Vec3 feet,Vec3 wanted,boolean jumping){
        if(wanted==null||jumping)return false;
        double dx=wanted.x()-feet.x(),dy=wanted.y()-feet.y(),dz=wanted.z()-feet.z();
        if(dx*dx+dy*dy+dz*dz<(double)2.5000003e-7F)return false;
        if(!captureResidentReads)return null;
        var cell=readBlock(feet,0);int state=level.block(cell).orElse(-1);
        if(climbExitAir(state)||state==STROLL_GRASS||state==STROLL_DIRT||state==EMBEDDED_STONE)return false;
        if(!farmStaticShape(state))return null;
        baseResidentReads.load(cell);
        if(dy>(double).6F&&dx*dx+dz*dz<1.0)return false; // primary height jump already owned
        double top=0;
        for(var box:shapes.byState(state).boxes())top=Math.max(top,box.maxY());
        return feet.y()<cell.y()+top;
    }
    @Override public boolean stockGroundNavigation(){return shapes.pinnedStock();}
    @Override public BlockPos groundNavigationTarget(BlockPos at){
        // GroundPathNavigation.createPath first asks getChunkNow at min_y.
        // Do not request/drain a missing holder, or scan unbounded coordinates.
        var col=new ChunkPos(at.x()>>4,at.z()>>4);
        if(!stockGroundNavigation()||at.y()<minY-1||at.y()>maxY||!level.navigationChunkNow(col))return null;
        try{
            var body=level.editable(col).orElse(null);if(body==null)return null;
            var world=body.world();
            if(world.minY()!=minY||world.maxYExclusive()!=maxY)return null;
            Integer y=ResidentGroundNavigation.surface(v->v<minY||v>=maxY?0:
                    world.block(at.x()&15,v,at.z()&15),at.y(),minY,maxY-1);
            return y==null?null:new BlockPos(at.x(),y,at.z());
        }catch(IOException e){throw new IllegalStateException("could not read held ground navigation target",e);}
    }
    @Override public boolean canStand(BlockPos at,double width,double height){
        double r=width/2;
        var body=new Aabb(at.x()+.5-r,at.y()+1e-5,at.z()+.5-r,at.x()+.5+r,at.y()+height,at.z()+.5+r);
        var foot=new Aabb(body.minX(),at.y()-.08,body.minZ(),body.maxX(),at.y(),body.maxZ());
        boolean support=false;
        for(int y=at.y()-1;y<=Math.floor(body.maxY());y++)
            for(int z=(int)Math.floor(body.minZ());z<=(int)Math.floor(body.maxZ());z++)
                for(int x=(int)Math.floor(body.minX());x<=(int)Math.floor(body.maxX());x++){
                    var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
                    var shape=shapes.byState(state.getAsInt()).move(x,y,z);
                    for(var box:shape.boxes()){
                        if(ShapeCollision.meets(box,body))return false;
                        if(box.intersects(foot))support=true;
                    }
                }
        return support;
    }
    @Override public java.util.Optional<java.util.List<String>> structureReferences(BlockPos at){
        return java.util.Optional.of(level.locationReferences(at));
    }
    @Override public boolean netherBricksBelow(BlockPos at){
        var state=level.block(at.offset(0,-1,0));
        return state.isPresent()&&registry.commandText(state.getAsInt()).equals("minecraft:nether_bricks");
    }
    @Override public boolean structureContains(BlockPos at,String structure,boolean piece){return structureContains(at,structure,piece,0);}
    @Override public boolean structureContains(BlockPos at,String structure,boolean piece,int padding){return level.spawnStructureContains(at,structure,piece,padding);}
    @Override public java.util.Optional<String> biome(BlockPos at){return level.biome(at);}
    @Override public java.util.Optional<String> summonFarmBiome(BlockPos at){
        // CAL-3165: native difficulty_at peeks FULL(false), then
        // finalizeSpawn asks BIOMES(false). These farm types do not use
        // the local-difficulty numeric result, but both reads still
        // occupy the source's shared cache. Bind the receipt to the same
        // existing ready generation that supplies the actual biome.
        var plan=residentReadPlan();plan.peek(at);
        var biome=level.biome(at);
        if(biome.isPresent()){
            plan.biome(at);
            level.acceptResidentReads(plan); // both no-load; no UNKNOWN ticket
        }
        return biome;
    }
    private boolean spawnOriginConducts(BlockPos p,int state){
        float progress=grazingEdits!=null&&ResidentSpawnPosition.lidded(state)?grazingEdits.lids.progress(p):0;
        return ResidentSpawnPosition.conductor(state,progress);
    }
    @Override public Optional<BlockPos> initialSpawnOrigin(int x,int z,java.util.random.RandomGenerator random){
        var owned=level.heldSpawnOrigin(x,z,minY,maxY,random,this::spawnOriginConducts);
        return owned.isPresent()?Optional.ofNullable(owned.orElseThrow().position()):
                LiveItemEntities.World.super.initialSpawnOrigin(x,z,random);
    }
    @Override public boolean spawnOriginOpen(BlockPos p){
        return level.spawnOriginOpen(p,state->spawnOriginConducts(p,state));
    }
    @Override public java.util.OptionalInt surface(int x,int z){return level.surface(x,z);}
    @Override public int light(BlockPos at,boolean sky){return level.light(at,sky);}
    @Override public boolean grassBelow(BlockPos at){
        return grassBlock(at.offset(0,-1,0));
    }
    @Override public boolean myceliumBelow(BlockPos at){
        var state=level.block(at.offset(0,-1,0));if(state.isEmpty())return false;
        String text=registry.commandText(state.getAsInt());
        return text.equals("minecraft:mycelium")||text.startsWith("minecraft:mycelium[");
    }
    private boolean shortSheepGrass(int state){
        return state>=0&&state<shapes.stateCount()&&registry.commandText(state).equals("minecraft:short_grass")
                &&shapes.byState(state).boxes().isEmpty()
                &&residentFluids.fluid(state).id()==residentFluids.emptyFluid()
                &&shapes.factors(registry.blockType(state)).equals(MovementShapeCatalog.BlockFactors.DEFAULT);
    }
    @Override public StockSheepEat.Food nativeSheepFood(Vec3 feet){
        if(!headlessFrameAudienceFree()||feet.y()!=Math.floor(feet.y())||residentFluids==null)return null;
        var at=readBlock(feet,0);
        int here=level.block(at).orElse(-1),below=level.block(at.offset(0,-1,0)).orElse(-1);
        if(!inertEscapeCube(below)||here<0||here>=shapes.stateCount())return null;
        if(shortSheepGrass(here))return StockSheepEat.Food.PLANT;
        if(!climbExitAir(here))return null;
        return registry.commandText(below).equals("minecraft:grass_block[snowy=false]")
                ?StockSheepEat.Food.GROUND:StockSheepEat.Food.NONE;
    }
    /** The shared walking/flight lane owns neutral grass/dirt terrain
     * only. The earlier isolated plant or stone-floor stationary owner
     * stays on its own exact source path. */
    @Override public boolean nativeSheepTravelStart(Vec3 feet,float width,float height,boolean ground){
        if(!headlessFrameAudienceFree()||residentFluids==null)return false;
        if(ground){
            if(feet.y()!=Math.floor(feet.y()))return false;
            var cell=readBlock(feet,0);
            try(var reads=new HeldCollisionReads(level)){
                for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                    if(!strollSupport(reads.state(cell.offset(x,-1,z)).orElse(-1),true)
                            ||!climbExitAir(reads.state(cell.offset(x,0,z)).orElse(-1)))return false;
                }
            }
        }
        // The original grass/dirt feet cut is unchanged. A static
        // slab/stair in its surrounding already-held shell can now be
        // proved by the exact same native collider as this travel lane.
        return nativeFarmShapeCarry(feet,width,height,SavedBodyMotion.REST,ground,false)!=null;
    }
    @Override public StockSheepEat.Food nativeSheepTravelFood(Vec3 feet,boolean meal){
        if(!captureResidentReads||!headlessFrameAudienceFree())return null;
        var cell=readBlock(feet,0);int here=level.block(cell).orElse(-1);
        if(here<0||!climbExitAir(here))return null; // ordinary plant owner stays separate
        var below=cell.offset(0,-1,0);int state=level.block(below).orElse(-1);
        if(state<0||!climbExitAir(state)&&!inertEscapeCube(state))return null;
        baseResidentReads.load(cell);baseResidentReads.load(below);
        if(state!=STROLL_GRASS)return StockSheepEat.Food.NONE;
        if(meal){
            if(groundPost==null||!noSlimeReceivers(feet))return null;
            // Native Sheep.ate posts immediately in the goal, before
            // Navigation.tick and travel/step. Preserve this cache prefix.
            eventNowReads(baseResidentReads,feet);
        }
        return StockSheepEat.Food.GROUND;
    }
    @Override public boolean nativeSheepTravelMeal(java.util.UUID source,Vec3 feet,float height)throws IOException{
        if(source==null||groundPost==null||!headlessFrameAudienceFree()||!noSlimeReceivers(feet))return false;
        var cell=readBlock(feet,0);
        if(!climbExitAir(level.block(cell).orElse(-1))||level.block(cell.offset(0,-1,0)).orElse(-1)!=STROLL_GRASS)return false;
        // Only later accepted events of this very body may already be
        // queued. Its pre-travel EAT must be published before them.
        for(var post:bodyReceipts)if(!(post instanceof GroundLanding ground)||!source.equals(ground.source())
                ||!ground.event().equals("minecraft:step")&&!ground.event().equals("minecraft:hit_ground"))return false;
        if(mobGriefing()){
            var target=cell.offset(0,-1,0);
            graze(SheepGrazing.Change.GRASS_TO_DIRT,target);
            if(level.block(target).orElse(-1)!=STROLL_DIRT)return false;
        }
        bodyReceipts.addFirst(new GroundLanding(source,feet,-1,height,"minecraft:eat"));
        return true;
    }
    @Override public boolean nativeSheepMeal(java.util.UUID source,Vec3 feet,float height,StockSheepEat.Food food)throws IOException{
        if(source==null||groundPost==null||food==StockSheepEat.Food.NONE||food!=nativeSheepFood(feet)
                ||!noSlimeReceivers(feet))return false;
        // The current body turn already accepted the actual native food
        // and EAT event reads. Do not publish a second dispatcher walk.
        var at=readBlock(feet,0);
        // Same existing grazing edit path, neutral full support or
        // exact noncolliding short grass. Its native level notification
        // has no connected audience or potential saved receiver here.
        if(mobGriefing()){
            var target=food==StockSheepEat.Food.GROUND?at.offset(0,-1,0):at;
            int next=registry.blockStates().decode(new StringTag(food==StockSheepEat.Food.GROUND?"minecraft:dirt":"minecraft:air"));
            graze(food==StockSheepEat.Food.GROUND?SheepGrazing.Change.GRASS_TO_DIRT:SheepGrazing.Change.BREAK_WITHOUT_DROPS,target);
            if(level.block(target).orElse(-1)!=next)return false;
        }
        bodyReceipts.addLast(new GroundLanding(source,feet,-1,height,"minecraft:eat"));
        return true;
    }
    @Override public boolean grassBlock(BlockPos at){
        var s=level.block(at);
        return s.isPresent()&&registry.commandText(s.getAsInt()).startsWith("minecraft:grass_block");
    }
    @Override public boolean edible(BlockPos at){
        var state=level.block(at);if(state.isEmpty())return false;
        String text=registry.commandText(state.getAsInt());int bracket=text.indexOf('[');
        return switch(bracket<0?text:text.substring(0,bracket)){
            case "minecraft:short_grass","minecraft:short_dry_grass","minecraft:tall_dry_grass","minecraft:fern" -> true;
            default -> false;
        };
    }
    @Override public boolean mobGriefing(){return mobGriefing.getAsBoolean();}
    @Override public boolean mobDrops(){return mobDrops.getAsBoolean();}
    @Override public void ignite(BlockPos hit,calcite.game.FlowingFluid.Direction face)throws IOException{
        if(!mobGriefing()||grazingEdits==null||face==null)return;
        var at=face.move(hit);
        var state=LiveFirePlacement.state(at,level::block,shapes);
        if(state.isPresent())grazingEdits.replace(at,state.getAsInt());
    }
    @Override public void graze(SheepGrazing.Change change,BlockPos at)throws IOException{
        if(!mobGriefing()||grazingEdits==null)return;
        switch(change){
            case NONE -> {}
            case BREAK_WITHOUT_DROPS -> {
                if(edible(at))grazingEdits.replace(at,registry.blockStates().decode(new StringTag("minecraft:air")));
            }
            case GRASS_TO_DIRT -> {
                if(grassBlock(at))grazingEdits.replace(at,registry.blockStates().decode(new StringTag("minecraft:dirt")),2);
            }
        }
    }
    @Override public LiveItemEntities.Fluid fluid(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()+.125),floor(position.z())));
        if(state.isEmpty())return LiveItemEntities.Fluid.NONE;
        String text=registry.commandText(state.getAsInt());
        if(text.equals("minecraft:lava")||text.startsWith("minecraft:lava["))return LiveItemEntities.Fluid.LAVA;
        if(text.equals("minecraft:water")||text.startsWith("minecraft:water[")||text.contains("waterlogged=true")
                ||text.startsWith("minecraft:bubble_column"))return LiveItemEntities.Fluid.WATER;
        return LiveItemEntities.Fluid.NONE;
    }
    @Override public double groundFriction(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()-.01),floor(position.z())));
        if(state.isEmpty())return .6;
        String text=registry.commandText(state.getAsInt());
        if(text.startsWith("minecraft:blue_ice"))return .989;
        if(text.startsWith("minecraft:ice")||text.startsWith("minecraft:packed_ice")||text.startsWith("minecraft:frosted_ice"))return .98;
        if(text.startsWith("minecraft:slime_block"))return .8;
        return .6;
    }
}
