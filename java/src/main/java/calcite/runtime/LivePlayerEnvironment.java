package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayCombatPackets;
import calcite.wire.PlayAttributePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;

/** Environmental state of an ordinary ticketed player, sampled on the world owner. */
final class LivePlayerEnvironment {
    record Rules(boolean drowning, boolean fire, boolean fall) {
        private static final Rules[] MASKS=new Rules[8];
        static { for(int mask=0;mask<8;mask++)MASKS[mask]=new Rules((mask&1)!=0,(mask&2)!=0,(mask&4)!=0); }
        int mask(){return (drowning?1:0)|(fire?2:0)|(fall?4:0);}
        static Rules mask(int mask){
            if(mask<0||mask>=MASKS.length)throw new IllegalArgumentException("invalid environmental rule mask");
            return MASKS[mask];
        }
    }
    private enum Contact {
        NONE(0,false), CACTUS(1,false), CAMPFIRE(1,true), SOUL_CAMPFIRE(2,true);
        final float damage;
        final boolean fire;
        Contact(float damage,boolean fire) { this.damage=damage;this.fire=fire; }
    }
    private record Cell(boolean water, boolean lava, boolean source, boolean bubble, boolean flame, boolean soul,
                        float height,Contact contact) {}
    private static final Cell EMPTY=new Cell(false,false,false,false,false,false,0,Contact.NONE);
    private static final Map<Integer,Cell> CELLS = new ConcurrentHashMap<>();
    private int fire, sentAir=300, sentFrozen;
    private int frostSpeedTicks;
    private long frostSpeedRevision;
    private boolean freezeShown,frostOwnerSeen;
    // The accepted command's native transient speed modifier belongs to
    // an exact stock body owner only once the complete source settles.
    private boolean stockSprint,stockSwim,stockSprintSpeedOwner;
    private long stockSprintRevision,stockSprintFlagRevision;
    private static final String SPRINT_SPEED="minecraft:sprinting";
    private final boolean ordinarySpeedBase,ordinaryServerBody,ordinaryLavaFire,ordinaryLavaDamage;
    private final StockPlayerRespiration respiration=new StockPlayerRespiration();
    void bindStockRespiration(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException{respiration.bind(registry);}
    boolean stockRespirationEligible(StockPlayInventoryOwner inv){return respiration.eligible(inv);}
    private static boolean ordinaryServerBody(CompoundTag saved){
        if(saved==null)return true;
        var fields=saved.children();var attrs=fields.get("attributes");
        if(attrs!=null&&(!(attrs instanceof ListTag list)||!list.elements().isEmpty()))return false;
        for(var key:List.of("RootVehicle","Vehicle","ShoulderEntityLeft","ShoulderEntityRight","shoulder_entity_left",
                "shoulder_entity_right","FallFlying","NoGravity","NoPhysics","SleepingX","sleeping_pos",
                "current_explosion_impact_pos")){
            var value=fields.get(key);if(value!=null&&number(value,Double.NaN)!=0)return false;
        }
        return ordinarySpeedBase(saved);
    }
    private static final double STOCK_WALK_SPEED=(double).1F;
    private static final int MOVEMENT_SPEED=26;
    private static final String SPEED_NAME="minecraft:movement_speed",FROST_SPEED="minecraft:powder_snow";
    private static boolean ordinarySpeedBase(CompoundTag saved){
        if(saved==null)return true;
        if(saved.children().get("abilities") instanceof CompoundTag abilities){
            var walk=abilities.children().get("walkSpeed");
            if(walk!=null&&number(walk,Double.NaN)!=STOCK_WALK_SPEED)return false;
        }else if(saved.children().containsKey("abilities"))return false;
        var attrs=saved.children().get("attributes");
        if(attrs==null)return true;
        if(!(attrs instanceof ListTag list))return false;
        for(var row:list.elements()){
            if(!(row instanceof CompoundTag tag)||!(tag.children().get("id") instanceof StringTag name))return false;
            if(!name.value().equals(SPEED_NAME)&&!name.value().equals("movement_speed")&&!name.value().equals(":movement_speed"))continue;
            var base=tag.children().get("base");
            if(base!=null&&number(base,Double.NaN)!=STOCK_WALK_SPEED)return false;
            var mods=tag.children().get("modifiers");
            if(mods!=null&&(!(mods instanceof ListTag entries)||!entries.elements().isEmpty()))return false;
        }
        return true;
    }
    private boolean ordinaryFrozenOwner(StockPlayVitals vitals,StockPlayInventoryOwner inventory){
        int frozen=vitals.status().frozen();
        // The whole ordinary no-powder branch has only the native transient
        // penalty. A custom walk base/modifier or active effects aren't owned here.
        return frozen>=0&&frozen<=140&&ordinarySpeedBase&&vitals.effects().chain().effects().isEmpty()
                &&StockEquipmentSlots.packetModifiers(inventory.equipment(),SPEED_NAME).isEmpty();
    }
    private static double frostPenalty(int ticks){return (double)(-.05F*(ticks/140F));}
    boolean hasFrostSpeed(){return frostSpeedTicks>0||stockSprintSpeedOwner;}
    long frostSpeedRevision(){return frostSpeedRevision;}
    double movementSpeed(Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack> equipment){
        return StockEquipmentSlots.attribute(equipment,SPEED_NAME,
                frostOwnerSeen||stockSprintSpeedOwner?STOCK_WALK_SPEED+frostPenalty(frostSpeedTicks):.1)*
                (stockSprint?1.0+(double).3F:1.0);
    }
    PlayAttributePackets.Attribute frostAttribute(Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack> equipment){
        var mods=StockEquipmentSlots.packetModifiers(equipment,SPEED_NAME);
        if(frostSpeedTicks>0){
            var current=new ArrayList<>(mods);
            current.removeIf(m->m.id().equals(FROST_SPEED));
            current.add(new PlayAttributePackets.Modifier(FROST_SPEED,frostPenalty(frostSpeedTicks),PlayAttributePackets.Operation.ADD_VALUE));
            mods=current;
        }
        if(stockSprint){
            var current=new ArrayList<>(mods);
            current.removeIf(m->m.id().equals(SPRINT_SPEED));
            current.add(new PlayAttributePackets.Modifier(SPRINT_SPEED,(double).3F,PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL));
            mods=current;
        }
        return new PlayAttributePackets.Attribute(MOVEMENT_SPEED,STOCK_WALK_SPEED,mods);
    }
    private boolean sentBurning;
    private boolean inWater,climbing;
    private double fall;
    private calcite.game.Vec3 previousPosition,fallStart;
    private TicketedStockLevel previousLevel;
    // The ordinary air/water phase proves at most one accepted axial leg. A discontinuity
    // (including server movement after the last packet) is not a new weather owner.
    private calcite.game.Vec3 insideTickFeet,insideFrom,insideTo;
    private TicketedStockLevel insideLevel;
    private boolean insideInvalid,quietAccepted,travelReadUnproved;
    // The wet base can continue only after an actual completed dry/wet
    // body + inside source. No first-tick or NBT water history is guessed.
    private boolean travelBaseKnown,travelWasWet,travelDryAfterWater,travelDryAfterSlowFall,travelWasLava,travelDryAfterLava,stockLavaBaseBurning;
    /** Only a known ordinary held dry or lava body (or its actual first
     * loaded clear stock source); never guess a lost wet or fire history. */
    boolean stockLavaCandidate(AuthoritativeMovement.Snapshot motion){
        boolean first=!travelBaseKnown&&previousLevel==null&&insideTickFeet==null&&insideFrom==null&&insideLevel==null;
        return ordinaryServerBody&&ordinaryLavaFire&&!travelReadUnproved&&!insideInvalid&&(travelBaseKnown||first)
                &&!travelWasWet&&!travelDryAfterWater&&!touchedWater&&(fire<=0||travelWasLava||travelDryAfterLava)
                &&motion.loaded()&&!motion.awaitingTeleport()&&!motion.physics().onGround()
                &&motion.physics().supportingBlock()==null&&motion.profile().mode()==AuthoritativeMovement.Mode.SURVIVAL
                &&motion.profile().body().equals(AuthoritativeMovement.Body.PLAYER)
                &&(enteredWater==null||!enteredWater.watches());
    }
    boolean ordinaryLavaDamage(){return ordinaryLavaDamage;}
    boolean stockFireDryCandidate(AuthoritativeMovement.Snapshot motion){
        return stockLavaCandidate(motion)&&travelBaseKnown&&(travelWasLava||travelDryAfterLava)&&fire>0;
    }
    boolean stockDrownCandidate(AuthoritativeMovement.Snapshot motion){
        return ordinaryServerBody&&travelBaseKnown&&!travelReadUnproved&&!insideInvalid&&fire<=0
                &&motion.loaded()&&!motion.awaitingTeleport()&&motion.profile().body().alive()
                &&(enteredWater==null||!enteredWater.watches());
    }
    /** Already witnessed dry free flight or the actual first clear-air
     * loaded stock body (not a restart after unrepresented reads).
     * A prior fall advancement
     * observer's callbacks/rewards are not part of this body cut; never
     * consume its real trigger merely to admit a movement effect. */
    boolean stockSlowFallCandidate(AuthoritativeMovement.Snapshot motion){
        boolean first=ordinaryServerBody&&!travelBaseKnown&&!travelReadUnproved&&!insideInvalid
                &&previousLevel==null&&insideTickFeet==null&&insideFrom==null&&insideLevel==null&&fire<=0
                &&motion.loaded()&&!motion.awaitingTeleport()&&motion.profile().body().alive()
                &&(enteredWater==null||!enteredWater.watches());
        return (stockDrownCandidate(motion)||first)&&!travelWasWet&&!travelDryAfterWater&&!touchedWater
                &&!motion.physics().onGround()&&motion.physics().supportingBlock()==null
                &&motion.profile().mode()==AuthoritativeMovement.Mode.SURVIVAL
                &&motion.profile().body().equals(AuthoritativeMovement.Body.PLAYER)
                &&(fallStart==null||!completedFallObserved);
    }
    private static boolean ordinaryInside(AuthoritativeMovement.Snapshot motion){return ordinaryInside(motion,false);}
    private static boolean ordinaryInside(AuthoritativeMovement.Snapshot motion,boolean ownedSwim){
        var p=motion.profile();var b=p.body();var posture=p.posture();
        return (p.mode()==AuthoritativeMovement.Mode.SURVIVAL||p.mode()==AuthoritativeMovement.Mode.ADVENTURE)&&
                b.alive()&&!b.noPhysics()&&!b.gliding()&&!b.spinning()&&!p.abilities().flying()&&
                !posture.riding()&&!posture.sleeping()&&!posture.changingDimension()&&!posture.credits()&&!posture.waitingForRespawn()&&
                b.scale()==1F&&(b.pose()==calcite.game.PlayerPose.STANDING||b.pose()==calcite.game.PlayerPose.CROUCHING||
                        ownedSwim&&b.pose()==calcite.game.PlayerPose.SWIMMING);
    }
    private void recordInsideMove(AuthoritativeMovement.Snapshot motion,calcite.game.Vec3 from,TicketedStockLevel level){
        if(!level.quietPlayerWeather())return;
        var to=motion.position();double x=to.x()-from.x(),y=to.y()-from.y(),z=to.z()-from.z();
        if(insideFrom!=null||insideLevel!=null&&insideLevel!=level||insideTickFeet!=null&&!insideTickFeet.equals(from)||
                !ordinaryInside(motion)||(x!=0?1:0)+(y!=0?1:0)+(z!=0?1:0)>1||!(Math.abs(x)+Math.abs(y)+Math.abs(z)<=8)||
                from.x()+x!=to.x()||from.y()+y!=to.y()||from.z()+z!=to.z())insideInvalid=true;
        insideFrom=from;insideTo=to;insideLevel=level;
    }
    private static final int STOCK_WATER=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:water"),
            STOCK_POWDER=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:powder_snow");
    private static final java.util.Set<String> FREEZE_IMMUNE=java.util.Set.of("minecraft:leather_boots","minecraft:leather_leggings",
            "minecraft:leather_chestplate","minecraft:leather_helmet","minecraft:leather_horse_armor");
    private static boolean freezeImmuneWear(StockPlayInventoryOwner inventory){
        var equipment=inventory.equipment();
        for(var slot:new calcite.game.PlayerInventory.Equipment[]{calcite.game.PlayerInventory.Equipment.FEET,
                calcite.game.PlayerInventory.Equipment.LEGS,calcite.game.PlayerInventory.Equipment.CHEST,
                calcite.game.PlayerInventory.Equipment.HEAD,calcite.game.PlayerInventory.Equipment.BODY}){
            var stack=equipment.get(slot);
            if(stack!=null&&FREEZE_IMMUNE.contains(calcite.world.StockItemData.name(stack.item())))return true;
        }
        return false;
    }
    private static boolean plainPowder(int state){
        return state>0&&VanillaWorldRegistries.v26_4_1().blockType(state)==STOCK_POWDER;
    }
    private static boolean plainWater(int state){
        return state>0&&VanillaWorldRegistries.v26_4_1().blockType(state)==STOCK_WATER;
    }
    private boolean quietInside(AuthoritativeMovement.Snapshot motion,TicketedStockLevel level,StockPlayVitals vitals,StockPlayInventoryOwner inventory,int initialFire,boolean ownedSwim,calcite.game.Vec3 shapeAsked,LiveFluidCurrents shapeWater)
            throws IOException{
        var to=motion.position();quietAccepted=false;
        try{
            int frozen=vitals.status().frozen();
            if(!level.quietPlayerWeather()||insideInvalid||initialFire>1||fire>0||vitals.health()<=0||frozen!=0&&!ordinaryFrozenOwner(vitals,inventory)||
                    !ordinaryInside(motion,ownedSwim)||insideLevel!=null&&insideLevel!=level||
                    insideTo!=null&&!insideTo.equals(to)||insideTo==null&&insideTickFeet!=null&&!insideTickFeet.equals(to))return false;
            var from=insideFrom==null?to:insideFrom;
            if(Math.abs(to.x())>=29_999_990||Math.abs(to.z())>=29_999_990||Math.abs(to.y())>=20_000_000)return false;
            var chunk=level.editable(calcite.world.ChunkPos.containing(to.x(),to.z()));
            if(chunk.isEmpty())return false;
            var column=chunk.get().world();var box=motion.box().deflate((double)1.0e-5F);
            var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(calcite.world.ChunkPos.unpack(k)));
            var walk=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(calcite.world.ChunkPos.unpack(k)));
            var pose=motion.profile().body().pose();
            if(shapeWater!=null){
                // Actual certified wet shape turn. Keep fluid contact
                // traversal separate from generic accepted-client legs.
                if(frozen!=0||shapeAsked==null)return false;
                var inside=StockPlayerWetGeometry.inside(level,shapeWater,from,to,shapeAsked,column,plan,walk,pose);
                if(inside!=null&&level.acceptResidentReads(plan)){quietAccepted=true;fire=-20;return inside;}
                return false;
            }
            if(shapeAsked!=null){
                // A separately certified ordinary static shape body has
                // no block/inside effects. Walk the real native asked-axis
                // path, including neutral stone cells, at the same held
                // cut. Never apply this to the generic accepted-client leg.
                if(frozen!=0||!StockPlayerStaticTravel.inside(level,from,to,shapeAsked,column,plan,walk,pose,ownedSwim))
                    return false;
                if(level.acceptResidentReads(plan)){quietAccepted=true;fire=-20;}
                return false;
            }
            calcite.game.Aabb start=null;
            calcite.game.Vec3 delta=null;
            boolean waterBlock=false,wet=false,powderBlock=false;
            int powderSteps=0,lastPowderStep=-1;
            for(var met:calcite.game.InsideTraversal.intersected(from,to,box).met()){
                var at=met.position();int state=level.block(at).orElse(-1);
                // No unknown, waterlogged, bubble, lava or mixed powder/water
                // collector effects are admitted by this owner.
                boolean powder=plainPowder(state);
                if(state!=0&&!powder&&!plainWater(state))return false;
                walk.load(at);
                if(state==0)continue;
                if(start==null){
                    start=pose.box(from,1F);
                    delta=new calcite.game.Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
                }
                if(powder){
                    if(waterBlock)return false;
                    powderBlock=true;
                    // at a fall above 2.5, native powder snow has a .9f inside
                    // height; otherwise every visited stock powder block touches.
                    var shape=calcite.game.InsideContactGeometry.insideShape(state,fall);
                    if(shape.isEmpty()||calcite.game.InsideContactGeometry.sweptInto(start,delta,shape.get(),at)){
                        if(lastPowderStep!=met.step()){powderSteps++;lastPowderStep=met.step();}
                    }
                    continue;
                }
                if(powderBlock)return false;
                waterBlock=true;
                // Native fluid_met reads the actual fluid above before its shape
                // test, even if an earlier cell already extinguished the body.
                var upper=at.offset(0,1,0);int above=level.block(upper).orElse(-1);
                if(above!=0&&!plainWater(above))return false;
                walk.load(upper);
                float height=above==0?cell(state).height():1F;
                wet|=calcite.game.InsideContactGeometry.sweptInto(start,delta,List.of(
                        new calcite.game.Aabb(0,0,0,1,height,1)),at);
            }
            var feet=new BlockPos(floor(to.x()),floor(to.y()),floor(to.z()));
            int nextFrozen=Math.max(0,frozen-2);
            if(powderSteps>0){
                // Native player_powder_snow looks at the current feet in
                // each Touched.PowderSnow callback, and returns before the
                // stuck multiplier/fall reset/particle RNG if they are out.
                if(level.block(feet).orElse(-1)!=0||!ordinaryFrozenOwner(vitals,inventory))return false;
                walk.load(feet); // adjacent repeats of this same FULL read are equivalent
                if(!freezeImmuneWear(inventory))nextFrozen=Math.min(140,frozen+powderSteps);
                // The positive freeze damage owner is not proved. The cap
                // is fully owned if the actual level's game rule spares it.
                if(nextFrozen==140&&level.stockPlayerFreezeDamage())return false;
            }
            if(waterBlock||powderBlock)plan.append(walk); // native read_air must fail in this case
            else NativeInsideReads.append(level,plan,walk,from,to,pose.width(1F),pose.height(1F),column.minY(),column.maxYExclusive());
            level.appendPlayerRain(feet,floor(to.y()+pose.height(1F)),plan);
            // Native plain Water FluidState.entityInside contributes only EXTINGUISH.
            // With nonpositive fire after fire_tick this neither hisses nor draws;
            // after_inside sets the player's immunity wait even on a missed fluid shape.
            if(level.acceptResidentReads(plan)){
                quietAccepted=true;fire=-20;
                // Powder freeze happens before EXTINGUISH in each collector
                // step; Living.ai_end retains it in snow unless immune. Air
                // or water thaw only after after_inside. No false hiss/RNG.
                if(frozen>0||nextFrozen>0){
                    // Native Attributes.replace is dirty even where the full
                    // 140-tick modifier is replaced with identical bytes.
                    if(nextFrozen>0||frostSpeedTicks!=0)frostSpeedRevision++;
                    frostSpeedTicks=nextFrozen;
                    vitals.status().setFrozen(frostSpeedTicks);freezeShown=true;frostOwnerSeen=true;
                }
                return wet;
            }
            return false;
        }finally{insideTickFeet=to;insideLevel=level;insideFrom=null;insideTo=null;insideInvalid=false;}
    }
    private boolean touchedWater,inLava;
    private StockEnteredWater enteredWater;
    void bindEnteredWater(java.util.function.BooleanSupplier active,Runnable entered){
        if(enteredWater!=null)throw new IllegalStateException("water entry observer already bound");
        enteredWater=new StockEnteredWater(active,entered);
    }
    private java.util.function.BiConsumer<calcite.game.Vec3,calcite.game.Vec3> completedFall=(from,to)->{};
    private boolean completedFallObserved;
    void completedFall(java.util.function.BiConsumer<calcite.game.Vec3,calcite.game.Vec3> observer){
        completedFall=java.util.Objects.requireNonNull(observer);completedFallObserved=true;
    }

    LivePlayerEnvironment(CompoundTag saved) {
        ordinarySpeedBase=ordinarySpeedBase(saved);ordinaryServerBody=ordinaryServerBody(saved);
        ordinaryLavaFire=saved==null||!saved.children().containsKey("HasVisualFire")||
                number(saved.children().get("HasVisualFire"),Double.NaN)==0;
        ordinaryLavaDamage=saved==null||List.of("Silent","Invulnerable","invulnerable_time").stream().allMatch(k->
                !saved.children().containsKey(k)||number(saved.children().get(k),Double.NaN)==0);
        if(saved==null)return;
        var fields=saved.children();
        fire=(int)number(fields.get("Fire"),-20);
        sentFrozen=(int)number(fields.get("TicksFrozen"),0);freezeShown=sentFrozen>0&&sentFrozen<=140;
        fall=number(fields.get("fall_distance"),number(fields.get("FallDistance"),0));
        if(!Double.isFinite(fall)||fall<0||fall>1024||fire>32767||fire<Short.MIN_VALUE)
            throw new IllegalArgumentException("unsupported saved environmental state");
    }
    private static double number(Tag tag,double fallback) {
        return switch(tag) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case FloatTag n -> n.value(); case DoubleTag n -> n.value(); case null, default -> fallback;
        };
    }
    private static Cell cell(int state) {
        return CELLS.computeIfAbsent(state,id->{
            String text=VanillaWorldRegistries.v26_4_1().commandText(id);
            boolean water=text.startsWith("minecraft:water[")||text.contains("waterlogged=true")
                    ||text.startsWith("minecraft:bubble_column[")||text.startsWith("minecraft:seagrass")
                    ||text.startsWith("minecraft:tall_seagrass")||text.startsWith("minecraft:kelp");
            boolean lava=text.startsWith("minecraft:lava[");
            boolean bubble=text.startsWith("minecraft:bubble_column");
            boolean soul=text.startsWith("minecraft:soul_fire");
            boolean flame=soul||text.startsWith("minecraft:fire[")||text.equals("minecraft:fire");
            int level=0, at=text.indexOf("level=");
            if((water||lava)&&at>=0) {
                int end=at+6;while(end<text.length()&&Character.isDigit(text.charAt(end)))end++;
                try{level=Integer.parseInt(text.substring(at+6,end));}catch(NumberFormatException ignored){}
            }
            boolean source=(water||lava)&&level==0;
            float height=(water||lava)?(level==0||level>=8?8:8-level)/9F:0;
            var contact=switch(blockName(text)) {
                case "minecraft:cactus" -> Contact.CACTUS;
                case "minecraft:campfire" -> hasProperty(text,"lit","true")?Contact.CAMPFIRE:Contact.NONE;
                case "minecraft:soul_campfire" -> hasProperty(text,"lit","true")?Contact.SOUL_CAMPFIRE:Contact.NONE;
                default -> Contact.NONE;
            };
            return new Cell(water,lava,source,bubble,flame,soul,height,contact);
        });
    }
    private static Cell at(TicketedStockLevel level,int x,int y,int z) {
        OptionalInt state=level.block(new BlockPos(x,y,z));
        return state.isEmpty()?EMPTY:cell(state.getAsInt());
    }
    private static int floor(double n){return (int)Math.floor(n);}
    private static boolean sameFluid(Cell a,Cell b,boolean water){return water?a.water()&&b.water():a.lava()&&b.lava();}
    private static double top(TicketedStockLevel level,int x,int y,int z,Cell c,boolean water) {
        return (double)y+(sameFluid(c,at(level,x,y+1,z),water)?1.0:c.height());
    }
    private static double cameraWaterTop(TicketedStockLevel level,int x,int y,int z,Cell cell) {
        if(cell.source()) {
            var roof=level.block(new BlockPos(x,y+1,z));
            if(roof.isPresent()) {
                int state=roof.getAsInt();
                String block=VanillaWorldRegistries.v26_4_1().commandText(state);
                if(!block.startsWith("minecraft:moving_piston")&&!block.contains("shulker_box"))
                    for(var shape:StockShapes.CATALOG.byState(state).boxes())
                        if(shape.minY()<=0&&shape.minX()<=0&&shape.maxX()>=1&&shape.minZ()<=0&&shape.maxZ()>=1)
                            return y+1;
            }
        }
        return top(level,x,y,z,cell,true);
    }
    private static final class StockShapes {
        static final MovementShapeCatalog CATALOG=load();
        private static MovementShapeCatalog load() {
            try{return MovementShapeCatalog.builtin();}
            catch(IOException missing){throw new java.io.UncheckedIOException(missing);}
        }
    }
    private static String blockName(String state) {
        int end=state.indexOf('[');
        return end<0?state:state.substring(0,end);
    }
    private static boolean hasProperty(String state,String key,String value) {
        String property=key+"="+value;
        return state.contains("["+property+",")||state.contains(","+property+",")
                ||state.endsWith("["+property+"]")||state.endsWith(","+property+"]");
    }

    private static int fallDamage(TicketedStockLevel level,AuthoritativeMovement.Snapshot motion,
                                  StockPlayInventoryOwner inventory,double distance) {
        if(motion.profile().abilities().mayFly()||distance<=0)return 0;
        var on=StockLanding.onBlock(level,motion.position(),motion.physics().supportingBlock());
        var equipment=inventory.equipment();
        double safe=StockEquipmentSlots.attribute(equipment,"minecraft:safe_fall_distance",3);
        double multiplier=StockEquipmentSlots.attribute(equipment,"minecraft:fall_damage_multiplier",1);
        return StockLanding.damage(level.block(on).orElse(0),StockShapes.CATALOG,distance,safe,multiplier);
    }
    private boolean visibleBurning(){return travelWasLava||travelDryAfterLava?stockLavaBaseBurning:fire>0;}
    private byte flags(AuthoritativeMovement.Snapshot motion) {
        var pose=motion.profile().body().pose();
        return (byte)((visibleBurning()?1:0)|(pose==calcite.game.PlayerPose.CROUCHING?2:0)
                |(stockSprint?8:0)|(stockSwim||pose==calcite.game.PlayerPose.SWIMMING?16:0)|(motion.profile().body().gliding()?128:0));
    }
    List<PlayEntityMetadata.Field> metadata(int air,int frozen,AuthoritativeMovement.Snapshot motion) {
        var fields=List.of(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny(flags(motion))),
                new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,air)),
                new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,motion.profile().body().pose().wireId())));
        if(!freezeShown)return fields;
        var all=new ArrayList<>(fields);all.add(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,frozen)));return all;
    }
    byte[] glideMetadata(int entity,AuthoritativeMovement.Snapshot motion)throws IOException {
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,List.of(
                new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny(flags(motion))),
                new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,motion.profile().body().pose().wireId())))));
    }
    void reset() { respiration.reset();fire=-20;forgetMovement();travelReadUnproved=false;sentAir=300;sentBurning=false;sentFrozen=0;frostSpeedTicks=0;frostOwnerSeen=false;stockSprint=stockSwim=stockSprintSpeedOwner=false;stockSprintRevision=stockSprintFlagRevision=0;inWater=false;inLava=false;climbing=false; }
    double fallDistance(){return fall;}
    void resetFall(){fall=0;fallStart=null;}
    void clampGlidingFall(double vy){if(vy>-.5&&fall>1)fall=1;}
    void forgetMovement(){insideTickFeet=insideFrom=insideTo=null;insideLevel=null;insideInvalid=false;resetFall();previousPosition=null;previousLevel=null;touchedWater=false;travelBaseKnown=false;travelWasWet=false;travelDryAfterWater=false;travelDryAfterSlowFall=false;travelWasLava=travelDryAfterLava=stockLavaBaseBurning=false;
        if(enteredWater!=null)enteredWater.reset();}
    private void landed(calcite.game.Vec3 position,StockPlayVitals vitals){
        var start=fallStart;
        resetFall();
        if(start!=null&&vitals.health()>0)completedFall.accept(start,position);
    }

    /** Native checks damage on each accepted move; the advancement origin is separate from that distance. */
    private calcite.game.PlayerHurt.Result move(AuthoritativeMovement.Snapshot motion,TicketedStockLevel level,
            calcite.game.Vec3 previous,boolean sampledWater,boolean sampledLava,calcite.game.FluidCurrents.Blocks cells,
            Rules rules,StockPlayVitals vitals,StockPlayInventoryOwner inventory){
        var feet=motion.position();
        if(previousLevel!=null&&previousLevel!=level)resetFall();
        previousLevel=level;previousPosition=feet;
        double dy=feet.y()-previous.y();
        if(dy<0&&cells!=null){
            var contacted=PlayerFallContacts.onWay(level,cells,previous,motion,fall);
            if(contacted.reset())landed(feet,vitals);
            touchedWater|=contacted.water();
        }
        // Calx chunks_about_loaded: do not assess landing in an unloaded bordering column.
        var box=motion.box().inflate(1,1,1);
        for(int x=floor(box.minX())>>4;x<=floor(Math.ceil(box.maxX()))>>4;x++)
            for(int z=floor(box.minZ())>>4;z<=floor(Math.ceil(box.maxZ()))>>4;z++)
                if(!level.loadedColumn(x,z)){
                    if(dy>0)landed(feet,vitals);
                    return null;
                }
        if(dy<0)fall-=dy;
        if(sampledWater||touchedWater)fall=0; // not resetFall(): keep the origin until an actual reset.
        else if(sampledLava)fall*=.5;
        calcite.game.PlayerHurt.Result hit=null;
        if(motion.physics().onGround()){
            int damage=fallDamage(level,motion,inventory,fall);
            if(rules.fall()&&damage>0)hit=vitals.environmentHit(damage,inventory,LiveCombatEnchantments.Source.FALL,false);
            landed(feet,vitals);
        }else if(dy>0)landed(feet,vitals);
        return hit;
    }

    List<byte[]> acceptedMove(int entity,AuthoritativeMovement.Snapshot motion,calcite.game.Vec3 previous,
            TicketedStockLevel level,calcite.game.FluidCurrents.Blocks cells,Rules rules,StockPlayVitals vitals,
            StockPlayInventoryOwner inventory)throws IOException{
        // A lethal vitals effect can run before the movement profile's death settles.
        // Native player_inside uses current player_alive, not an earlier body snapshot.
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive()||!(vitals.health()>0))return List.of();
        recordInsideMove(motion,previous,level);
        if(enteredWater!=null)enteredWater.accepted(motion,previous,level);
        var hit=move(motion,level,previous,inWater,inLava,cells,rules,vitals,inventory);
        if(hit==null||!hit.accepted())return List.of();
        var packets=new ArrayList<byte[]>();
        inventory.broadcastCommandInventory(packets::add);
        if(hit.full())packets.add(new PlayCombatPackets.HurtAnimation(entity,0).encode());
        packets.add(vitals.healthPacket());
        return packets;
    }
    boolean inWater(){return inWater;}
    boolean climbing(){return climbing;}
    /** The projectile sets fire before damage, restoring the old value if the hit is rejected. */
    int ignite(int ticks) {
        int previous=fire;
        fire=Math.max(fire,Math.clamp(ticks,0,Short.MAX_VALUE));
        return previous;
    }
    void restoreFire(int previous) { fire=previous; }
    CompoundTag write(CompoundTag prior) {
        var fields=new LinkedHashMap<>(prior.children());
        fields.put("Fire",new ShortTag((short)fire));fields.put("fall_distance",new DoubleTag(fall));
        return new CompoundTag(fields);
    }

    List<byte[]> tick(int entity,AuthoritativeMovement.Snapshot motion,TicketedStockLevel level,Rules rules,
                      StockPlayVitals vitals,StockPlayInventoryOwner inventory,
                      java.util.function.Consumer<byte[]> tracked)throws IOException {
        return tick(entity,motion,level,rules,vitals,inventory,tracked,null);
    }
    List<byte[]> tick(int entity,AuthoritativeMovement.Snapshot motion,TicketedStockLevel level,Rules rules,
                      StockPlayVitals vitals,StockPlayInventoryOwner inventory,
                      java.util.function.Consumer<byte[]> tracked,StockPlayerTravel.Source travel)throws IOException {
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive()||!(vitals.health()>0)){
            // Native can run an in-level own tick while the client is
            // still loading. This unrepresented source must not provide
            // a precise earlier water/splash random history.
            if(travel!=null){
                travel.motion().retireStockWaterPose();
                if(travel.random()!=null)travel.random().unproved();
            }
            if(stockSprint)frostSpeedRevision++;
            stockSprint=stockSwim=stockSprintSpeedOwner=false;
            respiration.failed(respiration.cut(inventory),inventory);
            forgetMovement();return List.of();
        }
        boolean waterObserver=enteredWater!=null&&enteredWater.watches();
        if(enteredWater!=null)enteredWater.tick(motion,level);
        var box=motion.box().deflate((double)1e-5F);
        boolean water=false,lava=false,flame=false,soul=false;
        List<Contact> contacts=null;
        for(int y=floor(box.minY());y<Math.ceil(box.maxY());y++)
            for(int x=floor(box.minX());x<Math.ceil(box.maxX());x++)
                for(int z=floor(box.minZ());z<Math.ceil(box.maxZ());z++) {
                    var c=at(level,x,y,z);
                    if(c.water()&&top(level,x,y,z,c,true)>box.minY())water=true;
                    if(c.lava()&&top(level,x,y,z,c,false)>box.minY())lava=true;
                    if(c.flame()){flame=true;soul|=c.soul();}
                    if(c.contact()!=Contact.NONE) {
                        if(contacts==null)contacts=new ArrayList<>();
                        contacts.add(c.contact());
                    }
                }
        inWater=water;inLava=lava;
        var feetState=level.block(new BlockPos(floor(motion.position().x()),floor(motion.position().y()),floor(motion.position().z())));
        String feetBlock=feetState.isPresent()?blockName(VanillaWorldRegistries.v26_4_1().commandText(feetState.getAsInt())):"";
        climbing=feetBlock.equals("minecraft:ladder")||feetBlock.equals("minecraft:vine")
                ||feetBlock.equals("minecraft:scaffolding")||feetBlock.equals("minecraft:twisting_vines")
                ||feetBlock.equals("minecraft:twisting_vines_plant")||feetBlock.equals("minecraft:weeping_vines")
                ||feetBlock.equals("minecraft:weeping_vines_plant")||feetBlock.equals("minecraft:cave_vines")
                ||feetBlock.equals("minecraft:cave_vines_plant");
        var packets=new ArrayList<byte[]>();
        boolean full=false, hurt=false;
        if(vitals.stockBreathingPending()&&(travel==null||waterObserver||fire>0||lava||flame||climbing||contacts!=null))
            vitals.finishDeferredBaseFood().ifPresent(packets::add);
        boolean protectedFire=vitals.effects().chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE);
        int initialFire=fire;
        var equipmentCut=travel!=null&&travel.drowningType()>=0?respiration.cut(inventory):null;
        boolean stockEquipment=equipmentCut!=null||respiration.bareEligible(inventory);
        var gearUpdates=new ArrayList<PlayAttributePackets.Attribute>();
        Runnable equipmentBase=()->gearUpdates.addAll(respiration.settle(equipmentCut,inventory));
        // Native fire base before effects/travel, and LavaHurt only
        // on the actual later inside cut. The ordinary nonlethal offer
        // must be valid at its phase, with the private cursor returned.
        StockPlayerTravel.Turn lavaTurn=null,fireTurn=null;
        StockPlayerFireDamage lavaDamage=null,baseDamage=null;
        boolean fireSourceReady=vitals.stockLavaPending()&&travel!=null&&!water&&!flame&&!climbing&&contacts==null
                &&!waterObserver&&vitals.status().frozen()==0&&stockLavaCandidate(motion)
                &&(!rules.fire()||ordinaryLavaDamage&&!travel.items().listensForPlayerDamage())
                &&stockEquipment&&StockPlayerTravel.empty(inventory)
                &&(insideLevel==null||insideLevel==level)
                &&(insideTickFeet==null||insideTickFeet.equals(motion.position()))
                &&(insideFrom==null||insideFrom.equals(motion.position())&&insideTo.equals(motion.position()))
                &&(previousLevel==null||previousLevel==level&&previousPosition.equals(motion.position()));
        if(fireSourceReady&&lava){
            // Native Fire Resistance used by LavaHurt after countdown,
            // unlike the periodic base on_fire below.
            var offered=rules.fire()?StockPlayerFireDamage.prepare(travel,entity,vitals,inventory,
                    StockPlayerFireDamage.Kind.LAVA,vitals.effects().stockFireResistanceAfterCountdown(),tracked,packets):null;
            if(!rules.fire()||offered!=null){
                lavaTurn=StockPlayerLavaTravel.begin(travel,entity,motion,level,offered,()->{
                    if(fire>0)fire--;
                    stockLavaBaseBurning=fire>0;
                    vitals.status().setAir(300);vitals.finishStockBreathingBase();equipmentBase.run();
                });
                if(lavaTurn!=null)lavaDamage=offered;
            }
        }else if(fireSourceReady&&!lava&&stockFireDryCandidate(motion)){
            boolean due=rules.fire()&&fire>0&&fire%20==0;
            var entering=motion.position();
            var offered=due?StockPlayerFireDamage.prepare(travel,entity,vitals,inventory,StockPlayerFireDamage.Kind.ON_FIRE,
                    vitals.effects().chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE),tracked,packets):null;
            if(!due||offered!=null){
                fireTurn=travel.beginDryFire(entity,motion,level,offered,()->{
                    if(offered!=null)offered.apply(entering);
                    if(fire>0)fire--;
                    stockLavaBaseBurning=fire>0;
                    vitals.status().setAir(300);vitals.finishStockBreathingBase();equipmentBase.run();
                });
                if(fireTurn!=null)baseDamage=offered;
            }
        }
        if(lavaTurn==null&&fireTurn==null){
            // The previous actual lava flag is not authority for an
            // unsupported new body. Keep its legacy fallback unchanged.
            travelWasLava=travelDryAfterLava=stockLavaBaseBurning=false;
            if(vitals.stockLavaPending()){
                vitals.finishDeferredBaseFood().ifPresent(packets::add);
                protectedFire=vitals.effects().chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE);
            }
            if(fire>0) {
                if(fire%20==0&&!lava&&rules.fire()&&!protectedFire) {
                    var hit=vitals.environmentHit(1,inventory,LiveCombatEnchantments.Source.ON_FIRE,false);hurt|=hit.accepted();full|=hit.full();
                }
                fire--;
            } else if(fire<0)fire++;
            boolean contactHurt=false;
            if(contacts!=null&&!motion.profile().body().noPhysics()&&motion.profile().mode()==AuthoritativeMovement.Mode.SURVIVAL) {
                for(var contact:contacts) {
                    if(vitals.health()<=0)break;
                    if(contact.fire&&(!rules.fire()||protectedFire))continue;
                    var hit=vitals.environmentHit(contact.damage,inventory,true,contact.fire);
                    contactHurt|=hit.accepted();hurt|=hit.accepted();full|=hit.full();
                }
            }
            if(water)fire=Math.min(fire,0);
            if(lava||flame) {
                fire=Math.max(fire,lava?300:160);
                if(rules.fire()&&!protectedFire) {
                    var hit=vitals.environmentHit(lava?4:soul?2:1,inventory,true,true);
                    hurt|=hit.accepted();full|=hit.full();
                }
            }
        }
        long priorFrostSpeed=frostSpeedRevision;
        boolean priorSprint=stockSprint,priorSwim=stockSwim;
        long priorSprintFlags=stockSprintFlagRevision;
        var priorPose=motion.profile().body().pose();
        boolean touchedInside;
        // Exact local dry or already witnessed free-water body. Positive
        // material STEP, SPLASH and SWIM require the physical empty
        // receiver cut and the current registered sound owner.
        // Its server leg is NOT acceptedMove: native owned=false never
        // increases the player's fall or client movement counters here.
        StockPlayerTravel.Turn carried=lavaTurn!=null?lavaTurn:fireTurn;
        StockPlayerWaterTravel.Wet wet=null;
        StockPlayerTravel.DrySprint drySprint=null;
        boolean dryAirOwned=carried!=null,drySlowFallOwned=false;
        StockPlayerDrowning drowning=null;
        boolean dryExitSource=travelBaseKnown&&(travelWasWet||travelDryAfterWater);
        boolean slowFallContinuation=travelBaseKnown&&travelDryAfterSlowFall;
        // Native player_base_hurts reads the pre-countdown chain, while
        // Living.travel uses the chain after player_tick_effects.
        boolean breathing=vitals.stockBreathingPending();
        boolean baseBreathes=breathing&&vitals.effects().stockBreathesNow();
        boolean dolphinGrace=breathing&&vitals.effects().stockGraceAfterCountdown();
        boolean slowFallBase=breathing&&vitals.effects().stockSlowFallOnly();
        boolean slowFallAfter=slowFallBase&&vitals.effects().stockSlowFallAfterCountdown();
        // A first already supported dry full-air body may carry a passive
        // aquatic effect; it supplies no unobserved prior wet history.
        boolean dryAnchorBreathing=travel!=null&&travel.drowningType()>=0&&!travelBaseKnown&&!water&&vitals.effects().stockPassiveAquaticOnly();
        if(carried==null&&travel!=null&&ordinaryServerBody&&!travelReadUnproved&&initialFire<=1&&fire<=0&&!lava&&!flame&&!climbing
                &&contacts==null&&vitals.status().frozen()==0&&(vitals.effects().chain().effects().isEmpty()||breathing||dryAnchorBreathing)
                &&!insideInvalid&&(insideLevel==null||insideLevel==level)
                &&(insideTickFeet==null||insideTickFeet.equals(motion.position()))
                &&(insideFrom==null||insideFrom.equals(motion.position())&&insideTo.equals(motion.position()))
                &&(previousLevel==null||previousLevel==level&&previousPosition.equals(motion.position()))
                &&stockEquipment){
            if(slowFallBase){
                // Native base air precedes effect countdown; aiStep resets
                // fall at the actual entering feet only if the retained
                // effect survives the current countdown. No proof from a
                // ground, wet, unknown-history, or external trigger cut.
                if(!water&&!waterObserver&&initialFire<=0&&vitals.status().air()==300
                        &&stockSlowFallCandidate(motion)&&StockPlayerTravel.empty(inventory)){
                    carried=travel.beginSlowFall(entity,motion,level,slowFallAfter,()->{
                        vitals.status().setAir(300);vitals.finishStockBreathingBase();
                        if(vitals.effects().chain().has(calcite.game.MobEffects.Kind.SLOW_FALLING)!=slowFallAfter)
                            throw new IllegalStateException("stale stock slow-falling cut");
                        equipmentBase.run();
                        if(slowFallAfter)resetFall();
                    });
                    dryAirOwned=drySlowFallOwned=carried!=null;
                }
            }else if(water&&travelBaseKnown&&!waterObserver&&initialFire<=0){
                if(!breathing&&vitals.status().air()==-19)drowning=StockPlayerDrowning.prepare(travel,entity,motion,vitals,inventory,rules,tracked,packets,equipmentCut);
                wet=travel.beginWater(entity,motion,level,travelWasWet,vitals.status().air(),baseBreathes,
                        equipmentCut==null?0:equipmentCut.bonus(),equipmentCut==null?0F:equipmentCut.waterEfficiency(),dolphinGrace,fallStart==null||!completedFallObserved,
                        !breathing||vitals.stockSurfaceBreathingReady(),vitals.status()::setAir,()->{
                    vitals.finishStockBreathingBase();
                    if(vitals.effects().chain().has(calcite.game.MobEffects.Kind.DOLPHINS_GRACE)!=dolphinGrace)
                        throw new IllegalStateException("stale stock water effect cut");
                    equipmentBase.run();
                },drowning);
                if(wet!=null)carried=wet.body();
            }else if(!water&&(!touchedWater||travelBaseKnown&&travelWasWet)){
                int air=vitals.status().air();
                // After expiry the previous exact clear-air base still
                // peeks the actual fluid sections. Do not restart its
                // ordinary shortcut and issue an unrelated UNKNOWN.
                if(slowFallContinuation&&!waterObserver&&air==300&&stockSlowFallCandidate(motion)
                        &&vitals.effects().chain().effects().isEmpty()&&StockPlayerTravel.empty(inventory)){
                    carried=travel.beginSlowFall(entity,motion,level,false,()->{
                        vitals.status().setAir(300);equipmentBase.run();
                    });
                    dryAirOwned=drySlowFallOwned=carried!=null;
                }
                if(carried==null){
                    if(travel.motion().stockSprintSeen()&&travelBaseKnown&&!waterObserver&&air>=-19&&air<=300){
                        // Native sprint_particle consults the preceding
                        // dry/wet base before current fluids. On a wet exit
                        // the old short dimensions remain through travel.
                        drySprint=travel.beginDrySprint(entity,motion,level,()->{
                            vitals.status().setAir(Math.min(300,air+4));vitals.finishStockBreathingBase();equipmentBase.run();
                        },travelWasWet);
                        if(drySprint!=null){carried=drySprint.body();dryAirOwned=true;}
                    }else if((dryExitSource||breathing)&&!waterObserver&&air>=-19&&air<=300){
                        // The native base query peeks current FULL before the
                        // dry body. Even after its first dry turn, retain the
                        // continuous proved fluid/air history, not a fresh
                        // body-only receipt from an unrelated dry cell.
                        var reads=StockPlayerWaterTravel.dryExitReads(travel,motion,level);
                        if(reads!=null){
                            carried=travel.begin(entity,motion,level,()->{
                                vitals.status().setAir(Math.min(300,air+4));vitals.finishStockBreathingBase();equipmentBase.run();
                            },reads);
                            dryAirOwned=carried!=null;
                        }
                    }else if(!dryExitSource&&!travel.motion().stockSprintSeen()&&air==300)
                        carried=travel.beginInitial(entity,motion,level,equipmentBase);
                }
            }
        }
        if(carried==null)respiration.failed(equipmentCut,inventory);
        if(travel!=null&&carried==null)travel.motion().retireDryServerEmission();
        travelBaseKnown=false;
        try{
            if(carried!=null){
                insideFrom=motion.position();motion=carried.snapshot();insideTo=motion.position();insideLevel=level;
            }
            if(lavaTurn!=null||fireTurn!=null){
                // Real preflight inside cut, after body_back/current view.
                // Lava ignites before its ordinary nonlethal damage;
                // clear air retains its positive base fire, or waits -20.
                if(lavaTurn!=null){
                    fire=Math.max(fire,300);
                    if(lavaDamage!=null)lavaDamage.apply(motion.position());
                }else if(fire<=0)fire=-20;
                quietAccepted=true;touchedInside=false;
                insideTickFeet=motion.position();insideLevel=level;insideFrom=insideTo=null;insideInvalid=false;
            }else if(wet!=null&&wet.bubbles()!=null){
                // Native body_back after each Touched.Bubble, before the
                // extinguish collector and pose/snap. Surface particles
                // use the actual current body and level cursor; only
                // submerged contacts reset fall. The real prior fall
                // observer is fenced at preparation.
                for(var contact:wet.bubbles().contacts()){
                    carried.finishBubbleContact(contact);
                    if(contact.above())wet.presentation().emit(contact.at());
                    else resetFall();
                }
                motion=carried.snapshot();fire=-20;quietAccepted=true;touchedInside=wet.bubbles().water();
                insideTickFeet=motion.position();insideLevel=level;insideFrom=insideTo=null;insideInvalid=false;
            }else touchedInside=quietInside(motion,level,vitals,inventory,initialFire,wet!=null||drySprint!=null&&drySprint.wetExit(),
                    carried==null?null:carried.shapeAsked(),carried==null?null:carried.shapeWater());
            // Unrepresented prior inside callbacks may have left a
            // persistent native stuck/body effect. Don't restart a dry
            // travel witness from a later air cell with unknown history.
            if(!quietAccepted)travelReadUnproved=true;
            travelBaseKnown=carried!=null&&quietAccepted;
            travelWasWet=travelBaseKnown&&wet!=null;
            travelWasLava=travelBaseKnown&&lavaTurn!=null;
            travelDryAfterLava=travelBaseKnown&&fireTurn!=null&&fire>0;
            travelDryAfterWater=travelBaseKnown&&wet==null&&dryExitSource&&dryAirOwned;
            travelDryAfterSlowFall=travelBaseKnown&&wet==null&&drySlowFallOwned;
            if(travelWasWet){
                // Native update_pose uses the temporary feet. The held
                // water source checked both height envelopes there; the
                // receipt installs the new dimensions before absSnapTo.
                carried.finishWaterPose();
                stockSwim=wet.swimming();stockSprint=wet.sprint();stockSprintSpeedOwner=wet.sprintRevision()>0;stockSprintFlagRevision=wet.sprintFlagRevision();
                if(stockSprintRevision!=wet.sprintRevision()){
                    stockSprintRevision=wet.sprintRevision();frostSpeedRevision++;
                }
            }else if(travelBaseKnown&&drySprint!=null){
                if(drySprint.wetExit())carried.finishWaterPose();
                stockSwim=false;stockSprint=drySprint.sprint();stockSprintSpeedOwner=drySprint.sprintRevision()>0;
                stockSprintFlagRevision=drySprint.sprintFlagRevision();
                if(stockSprintRevision!=drySprint.sprintRevision()){
                    stockSprintRevision=drySprint.sprintRevision();frostSpeedRevision++;
                }
            }
        }finally{
            if(carried!=null){
                carried.close();motion=carried.snapshot();insideTickFeet=motion.position();
            }
        }
        if(!travelWasWet&&!(travelBaseKnown&&drySprint!=null)&&(stockSprint||stockSwim||stockSprintSpeedOwner)){
            // Outside the proved owner the previous legacy ordinary
            // environment owns the pose. Do not assert an exact swim.
            if(travel!=null){travel.motion().retireStockWaterPose();motion=travel.motion().snapshot();}
            if(stockSprint)frostSpeedRevision++;
            stockSprint=stockSwim=stockSprintSpeedOwner=false;
        }
        var feet=motion.position();
        var status=vitals.status();
        if(wet==null&&!dryAirOwned){
            // An unsupported boundary stays with the preexisting fallback;
            // settle its deferred ordinary food before fallback hurts.
            vitals.finishDeferredBaseFood().ifPresent(packets::add);
            int ex=floor(feet.x()),ez=floor(feet.z());
            double eye=feet.y()+(float)motion.profile().body().pose().eyeHeight(motion.profile().body().scale());
            int ey=floor(eye);var eyeCell=at(level,ex,ey,ez);
            boolean underwater=eyeCell.water()&&!eyeCell.bubble()&&eye<=cameraWaterTop(level,ex,ey,ez,eyeCell);
            var effects=vitals.effects().chain();
            boolean breathes=effects.has(calcite.game.MobEffects.Kind.CONDUIT_POWER)
                    ||effects.has(calcite.game.MobEffects.Kind.WATER_BREATHING);
            if(underwater&&!breathes) {
                int air=status.air()-1;
                if(air<=-20) {
                    air=0;
                    var bubbles=calcite.wire.PlayJoinBootstrap.writeEntityEvent(
                            new calcite.wire.PlayJoinBootstrap.EntityEvent(entity,(byte)67));
                    tracked.accept(bubbles);
                    packets.add(bubbles);
                    if(rules.drowning()) {
                        var hit=vitals.environmentHit(2,inventory,LiveCombatEnchantments.Source.DROWN,false);
                        hurt|=hit.accepted();full|=hit.full();
                    }
                }
                status.setAir(air);
            } else if(status.air()<300)status.setAir(Math.min(300,status.air()+4));
        } // Actual wet or witnessed dry-exit base supplied eye/air before travel.

        // A move through water remains wet until the next fluid sample. A saved fall origin
        // is tracked at the player tick (Calx track_fall_start), including later water entry.
        if(previousLevel!=null&&previousLevel!=level)resetFall();
        if(previousLevel==level&&previousPosition!=null&&!previousPosition.equals(feet)){
            // Owner-produced motion outside the client route is sampled once; accepted client
            // packets already ran move above and cannot be counted again here.
            if(Math.abs(feet.y()-previousPosition.y())>8)resetFall();
            else{
                var hit=move(motion,level,previousPosition,water,lava,null,rules,vitals,inventory);
                if(hit!=null){hurt|=hit.accepted();full|=hit.full();}
            }
        }
        previousPosition=feet;previousLevel=level;
        // Native player_fluids at the next base tick clears this latch, not
        // the end of player_inside. The next accepted fall still sees it.
        touchedWater=touchedInside;
        if(fall>0&&fallStart==null)fallStart=feet;
        // Exact stock base drowning/breathing precedes travel and the
        // native food step; health sees the settled net final state.
        var surfaceEffectFields=wet!=null&&wet.presentation()!=null?vitals.takeSurfaceBreathingPresentation():List.<PlayEntityMetadata.Field>of();
        vitals.finishDeferredBaseFood().ifPresent(packets::add);
        if(hurt)inventory.broadcastCommandInventory(packets::add);
        if(full)packets.add(new PlayCombatPackets.HurtAnimation(entity,0).encode());
        if(hurt)packets.add(vitals.healthPacket());
        boolean burning=visibleBurning();
        // The native player_freezing zero fast path removes the transient
        // penalty even when another existing owner already cleared freezing.
        if(status.frozen()==0&&frostSpeedTicks!=0){frostSpeedTicks=0;frostSpeedRevision++;}
        boolean frozenDirty=freezeShown&&sentFrozen!=status.frozen();
        boolean motionFlagsDirty=priorSprintFlags!=stockSprintFlagRevision||priorSprint!=stockSprint||priorSwim!=stockSwim;
        boolean poseDirty=priorPose!=motion.profile().body().pose()||priorSwim&&!stockSwim;
        boolean drownHealth=drowning!=null&&drowning.healthDirty(),drownAbsorption=drowning!=null&&drowning.absorptionDirty();
        boolean fireHealth=lavaDamage!=null&&lavaDamage.healthDirty()||baseDamage!=null&&baseDamage.healthDirty();
        if(status.air()!=sentAir||burning!=sentBurning||frozenDirty||motionFlagsDirty||poseDirty||drownHealth||drownAbsorption||fireHealth||!surfaceEffectFields.isEmpty()) {
            var fields=new ArrayList<PlayEntityMetadata.Field>();
            if(burning!=sentBurning||motionFlagsDirty)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny(flags(motion))));
            if(status.air()!=sentAir)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,status.air())));
            if(poseDirty)fields.add(new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,motion.profile().body().pose().wireId())));
            if(frozenDirty)fields.add(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,status.frozen())));
            if(drownHealth||fireHealth)fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(status.health())));
            fields.addAll(surfaceEffectFields);
            if(drownAbsorption)fields.add(new PlayEntityMetadata.Field(17,new PlayEntityMetadata.Decimal(status.absorption())));
            packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,fields)));
            sentAir=status.air();sentBurning=burning;if(frozenDirty)sentFrozen=status.frozen();
        }
        // Network.send_living_changes orders dirty metadata before attributes.
        if(priorFrostSpeed!=frostSpeedRevision)packets.add(PlayAttributePackets.write(
                new PlayAttributePackets.Update(entity,List.of(frostAttribute(inventory.equipment())))));
        if(!gearUpdates.isEmpty()){
            var update=PlayAttributePackets.write(new PlayAttributePackets.Update(entity,gearUpdates));
            tracked.accept(update);packets.add(update);
        }
        // Native syncVelocity is feedback of the settled velocity,
        // not a push or a change to accepted client motion.
        if(lavaDamage!=null&&lavaDamage.full()||baseDamage!=null&&baseDamage.full()){
            var v=motion.physics().velocity();
            var packet=calcite.wire.PlayEntityPackets.write(new calcite.wire.PlayEntityPackets.Velocity(entity,false,
                    new calcite.wire.PackedVelocity.Vec(v.x(),v.y(),v.z())));
            tracked.accept(packet);packets.add(packet);
        }
        return packets;
    }
}
